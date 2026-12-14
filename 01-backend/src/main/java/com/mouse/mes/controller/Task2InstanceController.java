package com.mouse.mes.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mouse.mes.dto.LoginResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

/** Administrator-only bounded request used to verify least-connections routing. */
@RestController
@ConditionalOnProperty(name = "mes.task2.enabled", havingValue = "true")
public class Task2InstanceController {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(Task2InstanceController.class);
    private final ObjectMapper json;
    private final String instance;

    public Task2InstanceController(ObjectMapper json, @Value("${mes.instance-id:default}") String instance) {
        this.json = json;
        this.instance = instance;
    }

    @GetMapping("/api/task2/instance")
    public Object instance(@RequestParam(defaultValue = "0") int delayMs, HttpServletRequest request)
            throws InterruptedException {
        requireAdministrator(request);
        if (delayMs < 0 || delayMs > 2000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (delayMs > 0) log.info("Task2 hold START instance={} delayMs={}", instance, delayMs);
        Thread.sleep(delayMs);
        return Map.of("instance", instance, "delayMs", delayMs);
    }

    private void requireAdministrator(HttpServletRequest request) {
        LoginResponse actor = json.convertValue(request.getAttribute("userInfo"), LoginResponse.class);
        if (actor == null || !Long.valueOf(9).equals(actor.getRoleId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.mouse.mes.service.ProductCache productCache;

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.data.redis.core.StringRedisTemplate redis;

    @GetMapping("/api/task2/live")
    public Object live(@RequestParam(required = false) Long productId, HttpServletRequest request) throws java.io.IOException {
        requireAdministrator(request);
        var nodes = new java.util.ArrayList<Map<String,Object>>();
        for (int port : new int[]{8087,8088}) {
            var node = new java.util.LinkedHashMap<String,Object>();
            node.put("instance", port == 8087 ? "node-a" : "node-b");
            node.put("port", port);
            java.net.HttpURLConnection connection = null;
            try {
                connection = (java.net.HttpURLConnection) new java.net.URI("http://127.0.0.1:"+port+"/api/products").toURL().openConnection(java.net.Proxy.NO_PROXY);
                connection.setConnectTimeout(800); connection.setReadTimeout(800);
                int status = connection.getResponseCode();
                node.put("reachable", status == 401 && node.get("instance").equals(connection.getHeaderField("X-MouseMES-Instance")));
                node.put("httpStatus", status);
            } catch (Exception unavailable) { node.put("reachable", false); }
            finally { if(connection != null) connection.disconnect(); }
            nodes.add(node);
        }
        var events = new java.util.ArrayList<Map<String,Object>>();
        String strategy = "";
        var stateFile = java.nio.file.Path.of("..", ".runtime", "task2", "state.json");
        if(java.nio.file.Files.isRegularFile(stateFile)) {
            var state = json.readTree(java.nio.file.Files.readString(stateFile).replace("\uFEFF", ""));
            strategy = state.path("strategy").asText();
            var logFile = java.nio.file.Path.of(state.path("runtime").asText()).resolve("logs/access.jsonl");
            if(java.nio.file.Files.isRegularFile(logFile)) {
                try(var file = new java.io.RandomAccessFile(logFile.toFile(), "r")) {
                    long offset = Math.max(0, file.length()-262144);
                    file.seek(offset);
                    byte[] buffer = new byte[(int)Math.min(262144,file.length()-offset)];
                    file.readFully(buffer);
                    String[] lines = new String(buffer, java.nio.charset.StandardCharsets.UTF_8).split("\n");
                    for(int i=offset>0?1:0;i<lines.length;i++) {
                        try {
                            var entry = json.readTree(lines[i]);
                            String target=entry.path("request").asText().split(" ").length>1?entry.path("request").asText().split(" ")[1]:"";
                            if(!target.startsWith("/api/") || target.startsWith("/api/task2/live") || target.startsWith("/api/task2/evidence"))continue;
                            var safe = new java.util.LinkedHashMap<String,Object>();
                            for(String key:java.util.List.of("time","client","listener","instance","status","cache","upstream","upstream_time"))safe.put(key,entry.path(key).asText());
                            safe.put("path",target.split("\\?")[0]);
                            events.add(safe);
                        } catch (com.fasterxml.jackson.core.JsonProcessingException incompleteLine) { /* Ignore a line being written. */ }
                    }
                }
            }
        }
        var result = new java.util.LinkedHashMap<String,Object>();
        result.put("observedAt", java.time.OffsetDateTime.now().toString());
        result.put("nodes",nodes);
        result.put("strategy",strategy);
        result.put("events",events.subList(Math.max(0,events.size()-100),events.size()));
        if(productId != null) {
            if(productId<1)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            try {
                Long ttl=redis.getExpire("mousemes:task2:product:"+productId+":detail");
                result.put("cache",Map.of("productId",productId,"ttl",ttl==null?-2:ttl,"available",true));
            } catch (Exception unavailable) { result.put("cache",Map.of("available",false)); }
        }
        return result;
    }

    @GetMapping("/api/task2/evidence")
    public Object evidence(HttpServletRequest request) throws java.io.IOException {
        requireAdministrator(request);
        var root = java.nio.file.Path.of("..", ".runtime", "task2");
        var result = new java.util.LinkedHashMap<String, Object>();
        for (String name : java.util.List.of("state", "verification")) {
            var file = root.resolve(name + ".json");
            if (java.nio.file.Files.isRegularFile(file)) {
                String content = java.nio.file.Files.readString(file).replace("\uFEFF", "");
                result.put(name, json.readValue(content, Map.class));
            }
        }
        result.put("servedBy", instance);
        return result;
    }

    /** Clear only this business cache so an administrator can reproduce MISS then HIT. */
    @PostMapping("/api/task2/cache/{id}/evict")
    public Object evict(@PathVariable long id, HttpServletRequest request) {
        requireAdministrator(request);
        if (id < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        productCache.beforeWrite(id);
        return Map.of("evicted", id);
    }
}
