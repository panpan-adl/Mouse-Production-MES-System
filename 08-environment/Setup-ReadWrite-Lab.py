"""Create an isolated source schema and a new loopback-only MySQL replica. Never overwrite data."""
from pathlib import Path
import json,os,subprocess,secrets,re,time,socket
ROOT=Path(__file__).resolve().parents[1]
C=json.loads((ROOT/'08-environment/config.local.json').read_text(encoding='utf-8-sig'))
BIN=Path(C['mysqlHome'])/'bin'; RUN=ROOT/'.runtime/readwrite';RUN.mkdir(parents=True,exist_ok=True)
DB='mouse_mes_rw_lab';SOURCE='mouse_mes_acceptance_20261208'
env=os.environ.copy();env['MYSQL_PWD']=C['databasePassword']
def sql(q,port=3306,db=None,password=None):
 e=env.copy()
 if password is not None:e['MYSQL_PWD']=password
 r=subprocess.run([str(BIN/'mysql.exe'),'-h127.0.0.1','-P'+str(port),'-uroot','--default-character-set=utf8mb4','-N']+([db] if db else []),input=q if isinstance(q,bytes) else q.encode(),env=e,capture_output=True)
 if r.returncode:raise RuntimeError(r.stderr.decode(errors='replace'))
 return r.stdout.decode('utf-8')
def dump(db,file,coords=False):
 with file.open('wb') as out:
  r=subprocess.run([str(BIN/'mysqldump.exe'),'-h127.0.0.1','-uroot','--default-character-set=utf8mb4','--single-transaction','--quick','--set-gtid-purged=OFF']+(['--source-data=2'] if coords else [])+[db],env=env,stdout=out,stderr=subprocess.PIPE)
 if r.returncode:raise RuntimeError(r.stderr.decode(errors='replace'))
if (RUN/'state.json').exists():raise SystemExit('Existing lab state found; use existing deployment, do not overwrite')
with socket.socket() as s:
 if s.connect_ex(('127.0.0.1',3307))==0:raise SystemExit('Port 3307 occupied')
exists=sql("SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name='"+DB+"'").strip()!='0'
if exists and not (RUN/'replication-snapshot.sql').exists():raise SystemExit('Existing schema without known snapshot; refusing overwrite')
if (RUN/'data').exists():raise SystemExit('Replica data directory exists; refusing initialization')
print('Backing up isolated source and creating dedicated schema',flush=True)
if not exists:
 dump(SOURCE,RUN/'source-backup.sql');sql('CREATE DATABASE '+DB+' CHARACTER SET utf8mb4');sql((RUN/'source-backup.sql').read_bytes(),db=DB)
replication=secrets.token_hex(16);replicaRoot=secrets.token_hex(24);app=secrets.token_hex(24)
sql("CREATE USER IF NOT EXISTS 'mes_rw_repl'@'127.0.0.1' IDENTIFIED BY '"+replication+"'; GRANT REPLICATION SLAVE ON *.* TO 'mes_rw_repl'@'127.0.0.1'; CREATE USER IF NOT EXISTS 'mes_rw_app'@'127.0.0.1' IDENTIFIED BY '"+app+"'; GRANT ALL PRIVILEGES ON "+DB+".* TO 'mes_rw_app'@'127.0.0.1'")
sql("ALTER USER 'mes_rw_repl'@'127.0.0.1' IDENTIFIED BY '"+replication+"'; ALTER USER 'mes_rw_app'@'127.0.0.1' IDENTIFIED BY '"+app+"'")
dump(DB,RUN/'replication-snapshot.sql',True)
text=(RUN/'replication-snapshot.sql').read_bytes().decode('latin1');m=re.search(r"SOURCE_LOG_FILE='([^']+)', SOURCE_LOG_POS=(\d+)",text)
if not m:raise RuntimeError('Snapshot missing replication coordinates')
ini=RUN/'replica.ini'
ini.write_text('[mysqld]\nbasedir='+str(Path(C['mysqlHome'])).replace('\\','/')+'\ndatadir='+str(RUN/'data').replace('\\','/')+'\nport=3307\nbind-address=127.0.0.1\nmysqlx=0\nserver-id=3307\nrelay-log=relay-bin\nreplicate-wild-do-table='+DB+'.%\nskip-replica-start=ON\nevent-scheduler=OFF\nlog-error='+str(RUN/'replica.err').replace('\\','/')+'\n',encoding='utf-8')
r=subprocess.run([str(BIN/'mysqld.exe'),'--defaults-file='+str(ini),'--initialize-insecure'],capture_output=True)
if r.returncode:raise RuntimeError(r.stderr.decode(errors='replace'))
creation=subprocess.CREATE_NO_WINDOW if os.name=='nt' else 0
proc=subprocess.Popen([str(BIN/'mysqld.exe'),'--defaults-file='+str(ini)],stdout=(RUN/'mysqld.out').open('ab'),stderr=subprocess.STDOUT,creationflags=creation)
for _ in range(90):
 try:sql('SELECT 1',3307,password='');break
 except Exception:
  if proc.poll() is not None:raise RuntimeError('Replica exited; inspect replica.err')
  time.sleep(1)
else:raise RuntimeError('Replica startup timed out')
(RUN/'pending-credentials.json').write_text(json.dumps({'replicaRootPassword':replicaRoot,'appPassword':app,'replicationPassword':replication}),encoding='utf-8')
sql("ALTER USER 'root'@'localhost' IDENTIFIED BY '"+replicaRoot+"'",3307,password='')
sql('CREATE DATABASE '+DB+' CHARACTER SET utf8mb4',3307,password=replicaRoot);sql((RUN/'replication-snapshot.sql').read_bytes(),3307,DB,replicaRoot)
sql("CREATE USER IF NOT EXISTS 'mes_rw_app'@'127.0.0.1' IDENTIFIED BY '"+app+"'; GRANT SELECT ON "+DB+".* TO 'mes_rw_app'@'127.0.0.1'; CHANGE REPLICATION SOURCE TO SOURCE_HOST='127.0.0.1', SOURCE_PORT=3306, SOURCE_USER='mes_rw_repl', SOURCE_PASSWORD='"+replication+"', SOURCE_LOG_FILE='"+m[1]+"', SOURCE_LOG_POS="+m[2]+", GET_SOURCE_PUBLIC_KEY=1; START REPLICA; SET GLOBAL read_only=ON; SET GLOBAL super_read_only=ON",3307,password=replicaRoot)
state={'database':DB,'sourcePort':3306,'replicaPort':3307,'replicaPid':proc.pid,'replicaRootPassword':replicaRoot,'appPassword':app,'replicationPassword':replication,'logFile':m[1],'logPosition':int(m[2])}
(RUN/'state.json').write_text(json.dumps(state,indent=2),encoding='utf-8')
for _ in range(30):
 status=sql('SHOW REPLICA STATUS',3307,password=replicaRoot)
 # Full named output is recorded without credentials by mysql SHOW REPLICA STATUS.
 r=subprocess.run([str(BIN/'mysql.exe'),'-h127.0.0.1','-P3307','-uroot','-e',r'SHOW REPLICA STATUS\G'],env={**env,'MYSQL_PWD':replicaRoot},capture_output=True,text=True)
 if 'Replica_IO_Running: Yes' in r.stdout and 'Replica_SQL_Running: Yes' in r.stdout:break
 time.sleep(1)
(RUN/'replication-status.txt').write_text(r.stdout,encoding='utf-8');print('Replica ready; source 3306 / replica 3307 / schema '+DB,flush=True)
