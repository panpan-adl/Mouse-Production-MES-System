"""One-time configuration for the real mouse_mes_restore schema; no retained SQL backup."""
from pathlib import Path
import json,os,secrets,subprocess,socket,time,re
ROOT=Path(__file__).resolve().parents[1];RUN=ROOT/'.runtime/mysql-replication';RUN.mkdir(parents=True,exist_ok=True)
C=json.loads((ROOT/'08-environment/config.local.json').read_text());OLD=json.loads((ROOT/'.runtime/readwrite/state.json').read_text());B=Path(C['mysqlHome'])/'bin';DB='mouse_mes_restore'
if (RUN/'state.json').exists():raise SystemExit('Formal replication already configured; do not reinitialize')
with socket.socket() as sock:
 if sock.connect_ex(('127.0.0.1',3307))==0:raise SystemExit('3307 occupied; stop and identify service before configuration')
S={'database':DB,'sourcePort':3306,'replicaPort':3307,'replicaRootPassword':OLD['replicaRootPassword'],'appPassword':secrets.token_hex(24),'replicationPassword':secrets.token_hex(16)}
(RUN/'pending.json').write_text(json.dumps(S,indent=2),encoding='utf-8')
def sql(q,port=3306,password=None,db=None):
 env=os.environ.copy();env['MYSQL_PWD']=password if password is not None else C['databasePassword']
 r=subprocess.run([str(B/'mysql.exe'),'-h127.0.0.1','-P'+str(port),'-uroot','--default-character-set=utf8mb4','-N']+([db] if db else []),input=q if isinstance(q,bytes) else q.encode(),env=env,capture_output=True)
 if r.returncode:raise RuntimeError(r.stderr.decode(errors='replace'))
 return r.stdout.decode('utf-8')
assert sql('SELECT @@log_bin,@@server_id').strip()=='1\t1'
assert sql("SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name='mouse_mes_restore'").strip()=='1'
ini=RUN/'replica.ini';data=ROOT/'.runtime/readwrite/data'
ini.write_text('[mysqld]\nbasedir='+str(Path(C['mysqlHome'])).replace('\\','/')+'\ndatadir='+str(data).replace('\\','/')+'\nport=3307\nbind-address=127.0.0.1\nmysqlx=0\nserver-id=3307\nrelay-log=relay-bin\nreplicate-wild-do-table=mouse_mes_restore.%\nskip-replica-start=OFF\nevent-scheduler=OFF\nread-only=ON\nsuper-read-only=ON\nlog-error='+str(RUN/'replica.err').replace('\\','/')+'\n',encoding='utf-8')
proc=subprocess.Popen([str(B/'mysqld.exe'),'--defaults-file='+str(ini)],creationflags=subprocess.CREATE_NO_WINDOW,stdout=(RUN/'mysqld.out').open('ab'),stderr=subprocess.STDOUT);S['replicaPid']=proc.pid
for _ in range(60):
 try:sql('SELECT 1',3307,S['replicaRootPassword']);break
 except Exception:
  if proc.poll() is not None:raise RuntimeError('Replica exited; inspect replica.err')
  time.sleep(1)
else:raise RuntimeError('Replica not ready')
if sql("SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name='mouse_mes_restore'",3307,S['replicaRootPassword']).strip()!='0':raise RuntimeError('Replica schema exists; refusing overwrite')
sql("CREATE USER 'mes_repl'@'127.0.0.1' IDENTIFIED BY '"+S['replicationPassword']+"'; GRANT REPLICATION SLAVE ON *.* TO 'mes_repl'@'127.0.0.1'; CREATE USER 'mes_app'@'127.0.0.1' IDENTIFIED BY '"+S['appPassword']+"'; GRANT ALL PRIVILEGES ON mouse_mes_restore.* TO 'mes_app'@'127.0.0.1'")
tmp=RUN/'transfer.sql';env=os.environ.copy();env['MYSQL_PWD']=C['databasePassword']
try:
 with tmp.open('wb') as out:
  r=subprocess.run([str(B/'mysqldump.exe'),'-h127.0.0.1','-uroot','--default-character-set=utf8mb4','--single-transaction','--quick','--source-data=2','--set-gtid-purged=OFF',DB],env=env,stdout=out,stderr=subprocess.PIPE)
 if r.returncode:raise RuntimeError(r.stderr.decode(errors='replace'))
 raw=tmp.read_bytes();m=re.search(rb"SOURCE_LOG_FILE='([^']+)', SOURCE_LOG_POS=(\d+)",raw)
 if not m:raise RuntimeError('No snapshot coordinates')
 sql('SET GLOBAL super_read_only=OFF; SET GLOBAL read_only=OFF; CREATE DATABASE mouse_mes_restore CHARACTER SET utf8mb4',3307,S['replicaRootPassword']);sql(raw,3307,S['replicaRootPassword'],DB)
 sql("CREATE USER 'mes_app'@'127.0.0.1' IDENTIFIED BY '"+S['appPassword']+"'; GRANT SELECT ON mouse_mes_restore.* TO 'mes_app'@'127.0.0.1'; CHANGE REPLICATION SOURCE TO SOURCE_HOST='127.0.0.1',SOURCE_PORT=3306,SOURCE_USER='mes_repl',SOURCE_PASSWORD='"+S['replicationPassword']+"',SOURCE_LOG_FILE='"+m[1].decode()+"',SOURCE_LOG_POS="+m[2].decode()+",GET_SOURCE_PUBLIC_KEY=1; START REPLICA; SET GLOBAL read_only=ON; SET GLOBAL super_read_only=ON",3307,S['replicaRootPassword'])
 S.update(logFile=m[1].decode(),logPosition=int(m[2]));(RUN/'state.json').write_text(json.dumps(S,indent=2),encoding='utf-8')
finally:
 if tmp.exists():tmp.unlink()
for _ in range(30):
 status=sql('SHOW REPLICA STATUS',3307,S['replicaRootPassword'])
 if sql("SELECT COUNT(*) FROM performance_schema.replication_connection_status WHERE SERVICE_STATE='ON'",3307,S['replicaRootPassword']).strip()=='1' and sql("SELECT COUNT(*) FROM performance_schema.replication_applier_status WHERE SERVICE_STATE='ON'",3307,S['replicaRootPassword']).strip()=='1':break
 time.sleep(1)
else:raise RuntimeError('Replication unhealthy')
(RUN/'replication-status.txt').write_text(status,encoding='utf-8');print('Real schema replication ready: mouse_mes_restore on 3306 -> 3307; transfer file removed')
