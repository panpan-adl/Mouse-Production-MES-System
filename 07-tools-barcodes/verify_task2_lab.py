"""Exercise real Nginx, two Java nodes, MySQL and Redis with disposable fixtures."""
import collections
import concurrent.futures
import datetime
import json
import os
import secrets
import socket
import subprocess
import time
import urllib.error
import urllib.request

import bcrypt
from stage1_database import ROOT, sql

DATABASE = os.environ.get("MES_TASK2_DATABASE", "mouse_mes")
if not DATABASE.replace("_", "").isalnum():
    raise ValueError("Invalid database name")
STATE = json.loads((ROOT / ".runtime/task2/state.json").read_text(encoding="utf-8-sig"))
BASE = STATE["url"]
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
REPORT = {"startedAt": datetime.datetime.now().astimezone().isoformat(), "checks": [],
          "ipHashSources": "simulated source IPs on loopback-only port 8093"}


def check(condition, name, **details):
    if not condition:
        raise AssertionError(name + " " + json.dumps(details, ensure_ascii=False))
    REPORT["checks"].append({"name": name, **details})
    print("PASS", name)


def database(query):
    return sql(query, DATABASE)


def scalar(query):
    return database(query).strip().splitlines()[-1]


def quoted(value):
    return "CONVERT(0x" + str(value).encode("utf-8").hex() + " USING utf8mb4)"


def redis(*arguments):
    with socket.create_connection(("127.0.0.1", 6379), timeout=5) as client:
        parts = [str(argument).encode() for argument in arguments]
        client.sendall(b"*" + str(len(parts)).encode() + b"\r\n" +
                       b"".join(b"$" + str(len(p)).encode() + b"\r\n" + p + b"\r\n" for p in parts))
        stream = client.makefile("rb")

        def read():
            line = stream.readline()
            kind, value = line[:1], line[1:-2]
            if kind == b"$":
                size = int(value)
                if size < 0:
                    return None
                result = stream.read(size)
                stream.read(2)
                return result.decode()
            if kind == b"*":
                return [read() for _ in range(int(value))]
            if kind == b":":
                return int(value)
            if kind == b"+":
                return value.decode()
            raise RuntimeError("Redis diagnostic command failed")

        return read()


def api(path, token=None, body=None, method=None, base=BASE, headers=None):
    request_headers = {"Content-Type": "application/json", "Connection": "close", **(headers or {})}
    if token:
        request_headers["Authorization"] = "Bearer " + token
    request = urllib.request.Request(base + "/api" + path, headers=request_headers,
                                    data=json.dumps(body).encode() if body is not None else None,
                                    method=method)
    try:
        with OPENER.open(request, timeout=15) as reply:
            raw, status, response_headers = reply.read(), reply.status, dict(reply.headers)
    except urllib.error.HTTPError as error:
        raise AssertionError("HTTP " + str(error.code) + " for " + path) from None
    data = json.loads(raw) if raw else None
    if isinstance(data, dict) and "code" in data:
        if data["code"] != 200:
            raise AssertionError(path + " rejected: " + str(data.get("msg", data.get("message"))))
        data = data.get("data")
    return data, response_headers, status


def strategy(name):
    result = subprocess.run(["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                             str(ROOT / "08-environment/Set-Task2-Balancing.ps1"), "-Strategy", name],
                            cwd=ROOT, capture_output=True)
    if result.returncode:
        raise RuntimeError("Strategy switch failed: " + result.stderr.decode(errors="replace"))
    time.sleep(0.5)


def create_user(role, suffix):
    code = next(str(i) for i in range(990001, 991000)
                if scalar("SELECT COUNT(*) FROM t_user WHERE user_code=" + quoted(i)) == "0")
    username = "task2_verify_" + suffix + "_" + secrets.token_hex(4)
    password = secrets.token_urlsafe(24)
    encoded = "{bcrypt}" + bcrypt.hashpw(password.encode(), bcrypt.gensalt(rounds=10)).decode()
    database("INSERT INTO t_user(user_code,username,password,real_name,role_id,status,deleted) VALUES(" +
             ",".join([quoted(code), quoted(username), quoted(encoded), quoted("任务二临时验收账号"), str(role), "1", "0"]) + ")")
    identifier = int(scalar("SELECT id FROM t_user WHERE username=" + quoted(username)))
    fixtures.append((identifier, username, code))
    actor, _, _ = api("/auth/login", body={"userCode": code, "password": password})
    tokens.append(actor["token"])
    return actor["token"]


fixtures = []
tokens = []
product_id = None
product_code = "TASK2-" + secrets.token_hex(6)
report_dir = ROOT / ".runtime/task2"
report_dir.mkdir(parents=True, exist_ok=True)
try:
    admin = create_user(9, "admin")
    worker = create_user(3, "worker")
    strategy("round_robin")
    replies = [api("/task2/instance", admin)[0]["instance"] for _ in range(16)]
    check(set(replies) == {"node-a", "node-b"}, "Round robin reaches both real Java instances",
          counts=dict(collections.Counter(replies)))
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as clients:
        shared_sessions = list(clients.map(
            lambda index: (index % 2, api("/products", (admin, worker)[index % 2])[1]["X-MouseMES-Instance"]),
            range(16)))
    concurrent_sessions = list(shared_sessions)
    # Confirm each individual token remains usable on both nodes, independent of
    # how the simultaneous requests happened to interleave in round robin.
    for index, token in enumerate((admin, worker)):
        shared_sessions.extend((index, api("/products", token)[1]["X-MouseMES-Instance"]) for _ in range(2))
    accounts = []
    for index, role in enumerate(("管理员", "操作工")):
        counts = dict(collections.Counter(node for actor, node in shared_sessions if actor == index))
        accounts.append({"userCode": fixtures[index][2], "role": role, "temporary": True,
                         "concurrentRequestCount": sum(actor == index for actor, _ in concurrent_sessions),
                         "crossNodeCheckCount": 2, "nodeRequests": counts})
    check(all(set(account["nodeRequests"]) == {"node-a", "node-b"} for account in accounts),
          "Two users share Redis login state across nodes", accounts=accounts,
          concurrentRequests=16, crossNodeChecks=4)

    evidence, _, _ = api("/task2/evidence", admin)
    check(evidence.get("state", {}).get("ports") == [8087, 8088],
          "Verification page reads real deployment evidence")
    live, _, _ = api("/task2/live", admin)
    check(len(live["nodes"]) == 2 and all(node["reachable"] for node in live["nodes"]),
          "Overview probes both real backend nodes")
    check(all("?" not in event["path"] and "Authorization" not in event for event in live["events"]),
          "Overview exposes bounded access evidence without credentials")
    try:
        api("/task2/evidence", worker)
        raise RuntimeError("Non-administrator unexpectedly read deployment evidence")
    except AssertionError as rejected:
        check("HTTP 403" in str(rejected), "Non-administrators cannot access the verification console")

    # A blank PNG must reach the actual inference pipeline and return a quality rejection,
    # never an unavailable-service response. No face template or employee record is changed.
    import base64
    import struct
    import zlib
    def png_chunk(kind, content):
        return struct.pack(">I", len(content)) + kind + content + struct.pack(">I", zlib.crc32(kind + content))
    blank_png = (b"\x89PNG\r\n\x1a\n" + png_chunk(b"IHDR", struct.pack(">IIBBBBB", 320, 320, 8, 2, 0, 0, 0)) +
                 png_chunk(b"IDAT", zlib.compress((b"\0" + bytes(320 * 3)) * 320)) + png_chunk(b"IEND", b""))
    request = urllib.request.Request(BASE + "/api/users/face/photo/check",
        data=json.dumps({"photo": "data:image/png;base64," + base64.b64encode(blank_png).decode()}).encode(),
        headers={"Authorization": "Bearer " + admin, "Content-Type": "application/json"})
    with OPENER.open(request, timeout=15) as reply:
        face_result = json.load(reply)
    check(face_result.get("code") == 400 and "不可用" not in face_result.get("msg", ""),
          "Photo enrollment reaches inference and rejects a blank image normally", reason=face_result.get("msg"))

    strategy("least_conn")
    log_files = [ROOT / ".runtime/logs/task2-lb-a.stdout.log", ROOT / ".runtime/logs/task2-lb-b.stdout.log"]
    previous = [f.read_text(encoding="utf-8", errors="replace").count("Task2 hold START") for f in log_files]
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        held = pool.submit(api, "/task2/instance?delayMs=2000", admin)
        deadline = time.monotonic() + 3
        while time.monotonic() < deadline:
            now = [f.read_text(encoding="utf-8", errors="replace").count("Task2 hold START") for f in log_files]
            if now != previous:
                break
            time.sleep(0.02)
        fast = [api("/task2/instance", admin)[0]["instance"] for _ in range(6)]
        held_node = held.result()[0]["instance"]
    check(all(node != held_node for node in fast), "Least connections avoids the node with an active request",
          heldNode=held_node, quickRequests=fast)

    strategy("ip_hash")
    assignments = {}
    for index in range(12):
        source = "10." + str(index + 20) + ".1.10"
        nodes = [api("/task2/instance", admin, base="http://127.0.0.1:8093",
                     headers={"X-Task2-Test-Client-IP": source})[0]["instance"] for _ in range(4)]
        check(len(set(nodes)) == 1, "IP hash is stable for simulated client " + source, node=nodes[0])
        assignments[source] = nodes[0]
    check(set(assignments.values()) == {"node-a", "node-b"}, "IP hash distributes simulated clients",
          assignments=assignments)
    direct_nodes = [api("/task2/instance", admin, headers={"X-Task2-Test-Client-IP": source})[0]["instance"]
                    for source in assignments]
    check(len(set(direct_nodes)) == 1, "Normal listener ignores the simulated-client header")

    strategy("round_robin")
    unit = scalar("SELECT uom_name FROM t_uom WHERE is_deleted=0 ORDER BY id LIMIT 1")
    product, _, _ = api("/products", admin, body={
        "productCode": product_code, "productName": "任务二缓存验收临时产品",
        "productType": "1", "unit": unit, "costPrice": 10, "sellingPrice": 20,
        "status": 1, "description": "before-update"})
    product_id = product["id"]
    detail = "/products/" + str(product_id)
    a, b = "http://127.0.0.1:8087", "http://127.0.0.1:8088"
    api("/task2/cache/" + str(product_id) + "/evict", admin, method="POST")
    original, first, _ = api(detail, admin)
    cached, second, _ = api(detail, admin)
    check(first.get("X-MouseMES-Cache") == "MISS" and second.get("X-MouseMES-Cache") == "HIT"
          and first.get("X-MouseMES-Instance") != second.get("X-MouseMES-Instance"),
          "First product request reads MySQL; the other node hits shared Redis",
          firstNode=first.get("X-MouseMES-Instance"), secondNode=second.get("X-MouseMES-Instance"),
          firstResult=first.get("X-MouseMES-Cache"), secondResult=second.get("X-MouseMES-Cache"), productId=product_id)
    ttl = redis("TTL", "mousemes:task2:product:" + str(product_id) + ":detail")
    check(0 < ttl <= 300, "Product cache has a bounded TTL", ttlSeconds=ttl)
    api("/task2/cache/" + str(product_id) + "/evict", admin, method="POST")
    unchanged, cleared, _ = api(detail, admin)
    check(cleared.get("X-MouseMES-Cache") == "MISS" and unchanged == original,
          "Interactive cache verification evicts cache without modifying product data")
    original["description"] = "after-update"
    api(detail, admin, original, "PUT", base=b)
    changed, miss, _ = api(detail, admin, base=a)
    again, hit, _ = api(detail, admin, base=b)
    check(changed["description"] == again["description"] == "after-update" and
          miss.get("X-MouseMES-Cache") == "MISS" and hit.get("X-MouseMES-Cache") == "HIT",
          "Product mutation invalidates both nodes after commit")

    catalog, _, _ = api("/foundation/catalog", admin)
    definition = next(item for item in catalog if item["key"] == "products")
    foundation_products, _, _ = api("/foundation/products", admin)
    row = next(item for item in foundation_products if item["id"] == product_id)
    fields = {field["name"]: row.get(field["name"]) for field in definition["fields"]}
    fields["product_name"] = "任务二通过产品工艺页面更新"
    api("/foundation/products/" + str(product_id), admin, fields, "PUT", base=a)
    from_ui, headers, _ = api(detail, admin, base=b)
    check(from_ui["productName"] == fields["product_name"] and headers.get("X-MouseMES-Cache") == "MISS",
          "Product-and-process configuration updates invalidate the same business cache")
    api(detail, admin, method="DELETE", base=b)
    removed, headers, _ = api(detail, admin, base=a)
    check(removed is None and headers.get("X-MouseMES-Cache") == "MISS",
          "Deleting a cached product cannot return its stale value")
    REPORT["success"] = True
finally:
    cleanup_errors = []
    if product_id is not None:
        try:
            database("DELETE FROM t_product WHERE id=" + str(product_id) + " AND product_code=" + quoted(product_code))
            redis("DEL", "mousemes:task2:product:" + str(product_id) + ":detail",
                  "mousemes:task2:product:" + str(product_id) + ":revision")
        except Exception as error:
            cleanup_errors.append(type(error).__name__)
    for token in tokens:
        try:
            redis("DEL", "user:token:" + token)
        except Exception as error:
            cleanup_errors.append(type(error).__name__)
    for identifier, username, code in fixtures:
        try:
            database("DELETE FROM t_user WHERE id=" + str(identifier) + " AND username=" + quoted(username))
            redis("DEL", "user:info:" + code)
        except Exception as error:
            cleanup_errors.append(type(error).__name__)
    try:
        strategy("round_robin")
    except Exception as error:
        cleanup_errors.append(type(error).__name__)
    REPORT["finishedAt"] = datetime.datetime.now().astimezone().isoformat()
    REPORT["cleanupErrors"] = cleanup_errors
    REPORT["fixtureAccountsRemoved"] = len(fixtures)
    REPORT["success"] = bool(REPORT.get("success")) and not cleanup_errors
    (report_dir / "verification.json").write_text(json.dumps(REPORT, ensure_ascii=False, indent=2), encoding="utf-8")
    if cleanup_errors:
        raise RuntimeError("Fixture cleanup requires attention: " + ",".join(cleanup_errors))

print("All task-two live checks passed. Evidence: .runtime/task2/verification.json")
