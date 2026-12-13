"""Verify real configured schema using a uniquely named disposable order; no production or stock actions."""
import json,os,subprocess,time,uuid,urllib.request,urllib.error
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1];RUN=ROOT/'.runtime/mysql-replication';S=json.loads((RUN/'state.json').read_text());C=json.loads((ROOT/'08-environment/config.local.json').read_text());DB=S['database'];assert DB=='mouse_mes_restore'
BASE='http://127.0.0.1:8080/api';OP=urllib.request.build_opener(urllib.request.ProxyHandler({}));token=None;oid=None;checks=[]
def check(value,name):
 if not value:raise AssertionError(name)
 checks.append(name);print('PASS '+name,flush=True)
def sql(q,port=3306,user='root',password=None):
 env=os.environ.copy();env['MYSQL_PWD']=password if password is not None else (C['databasePassword'] if port==3306 else S['replicaRootPassword'])
 r=subprocess.run([str(Path(C['mysqlHome'])/'bin/mysql.exe'),'-h127.0.0.1','-P'+str(port),'-u'+user,'--default-character-set=utf8mb4','-N',DB,'-e',q],env=env,capture_output=True,text=True)
 return r

def api(path,data=None,method=None):
 h={'Content-Type':'application/json'}
 if token:h['Authorization']='Bearer '+token
 request=urllib.request.Request(BASE+path,headers=h,data=json.dumps(data).encode() if data is not None else None,method=method or ('POST' if data is not None else 'GET'))
 try:
  with OP.open(request,timeout=15) as r:return json.load(r)
 except urllib.error.HTTPError as e:return json.load(e)
def success(j):
 check(j.get('code')==200,'API success');return j.get('data')
def replicated(expected):
 for _ in range(100):
  r=sql('SELECT COUNT(*) FROM t_order WHERE id='+str(oid)+' AND '+expected,3307)
  if r.returncode==0 and r.stdout.strip()=='1':return True
  time.sleep(.1)
 return False
report={'database':DB,'checks':checks,'passed':False}
try:
 check(sql('SELECT @@port,@@server_id').stdout.strip()=='3306\t1','Primary node identity')
 check(sql('SELECT @@port,@@server_id,@@super_read_only',3307).stdout.strip()=='3307\t3307\t1','Replica identity and super_read_only')
 login=api('/auth/login',{'userCode':'109001','password':'123456'});token=success(login)['token']
 no='RW-'+uuid.uuid4().hex[:12];d=success(api('/orders',{'orderNo':no,'customerName':'ReadWrite acceptance only','productName':'Test fixture','quantity':2,'unitPrice':10,'totalAmount':20,'remark':'rw-test'}));oid=d['id'];report.update(orderId=oid,orderNo=no)
 check(replicated('quantity=2'),'Application insert replicated')
 d=success(api('/orders/'+str(oid)));check(d['orderNo']==no,'Ordinary application detail read succeeds')
 d=success(api('/orders/'+str(oid),{'quantity':3,'totalAmount':30,'remark':'rw-updated'},'PUT'));check(d['quantity']==3,'Write transaction returns updated data')
 check(replicated('quantity=3'),'Application update replicated')
 d=success(api('/orders/'+str(oid)));check(d['quantity']==3,'Replica application read sees update')
 d=success(api('/orders/'+str(oid)+'?consistency=primary'));check(d['quantity']==3,'Explicit primary consistency read')
 bad=api('/orders/'+str(oid),{'quantity':99,'orderStatus':3},'PUT');check(bad.get('code')!=200,'Invalid transaction rejected')
 check(sql('SELECT quantity FROM t_order WHERE id='+str(oid)).stdout.strip()=='3','Rejected mutation leaves primary unchanged')
 check(sql('UPDATE t_order SET quantity=9 WHERE id='+str(oid),3307,'mes_app',S['appPassword']).returncode!=0,'Replica application writes rejected')
 logs=(ROOT/'.runtime/logs/backend.stdout.log').read_text(encoding='utf-8',errors='replace').splitlines();evidence=[l for l in logs if 'ReadWriteEvidence' in l and ('/api/orders' in l)]
 check(any('GET /api/orders/'+str(oid)+' route=replica' in l and 'port=3307' in l for l in evidence),'Actual GET connection identity is replica 3307')
 check(any('POST /api/orders route=primary' in l and 'port=3306' in l for l in evidence),'Actual POST connection identity is primary 3306')
 check(any('PUT /api/orders/'+str(oid)+' route=primary' in l and 'port=3306' in l for l in evidence),'Actual PUT connection identity is primary 3306')
 (RUN/'routing-evidence.txt').write_text('\n'.join(evidence),encoding='utf-8')
finally:
 if oid:
  j=api('/orders/'+str(oid),method='DELETE');check(j.get('code')==200,'Fixture logical deletion')
  check(replicated('deleted=1'),'Application deletion replicated')
 if token:api('/auth/logout',{})
 (RUN/'verification.json').write_text(json.dumps(report,indent=2,ensure_ascii=False),encoding='utf-8')
report['passed']=True
(RUN/'verification.json').write_text(json.dumps(report,indent=2,ensure_ascii=False),encoding='utf-8')
print('Read/write verification complete')
