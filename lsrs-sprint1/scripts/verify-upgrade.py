#!/usr/bin/env python3
"""Real file-H2 V1/V2 -> V3 upgrade and restart check; only fresh temp data is used."""
from pathlib import Path
import hashlib,json,os,shutil,subprocess,tempfile,time,urllib.request,urllib.error,zipfile
root=Path(__file__).resolve().parent.parent
jar=Path(os.environ.get('LSRS_TEST_JAR',root/'build/libs/lsrs-sprint1.jar')).resolve()
java=os.environ.get('LSRS_JAVA','java');port=int(os.environ.get('LSRS_UPGRADE_PORT','18090'));base=f'http://127.0.0.1:{port}'
secret='upgrade-fixture-only-stable-signing-key-2026'
checks=[];server=None
opener=urllib.request.build_opener(urllib.request.ProxyHandler({}))
def api(path,token=None,body=None,method=None):
 headers={'Content-Type':'application/json'}
 if token:headers['Authorization']='Bearer '+token
 req=urllib.request.Request(base+path,data=None if body is None else json.dumps(body).encode(),headers=headers,method=method or ('GET' if body is None else 'POST'))
 try:
  with opener.open(req,timeout=10) as r:return r.status,json.load(r)
 except urllib.error.HTTPError as e:return e.code,json.load(e)
def login(email):
 code,data=api('/api/auth/tokens',body={'identifier':email,'password':'Migration123!'})
 assert code==200,(code,data)
 return data['accessToken']
def stop():
 global server
 if server:
  server.terminate()
  try:server.wait(timeout=15)
  except subprocess.TimeoutExpired:server.kill();server.wait(timeout=5)
  server=None
with tempfile.TemporaryDirectory(prefix='lsrs-upgrade-') as tmp:
 temp=Path(tmp);libs=temp/'libs';libs.mkdir();logs=[]
 try:
  with zipfile.ZipFile(jar) as z:
   for item in z.namelist():
    if item.startswith('BOOT-INF/lib/') and item.endswith('.jar'):(libs/Path(item).name).write_bytes(z.read(item))
  db=f'jdbc:h2:file:{temp}/existing;DB_CLOSE_ON_EXIT=FALSE;LOCK_TIMEOUT=10000'
  setup=subprocess.run([java,'-cp',str(libs/'*'),str(root/'scripts/MigrationFixture.java'),db,str(root/'src/main/resources/db/migration'),secret],text=True,capture_output=True)
  (root/'reports').mkdir(exist_ok=True)
  (root/'reports/sprint2-upgrade-fixture.log').write_text(setup.stdout+setup.stderr)
  assert setup.returncode==0,setup.stderr
  checks.append('Created genuine Flyway V1/V2 file database with existing users, hashed password, seat QR, policy and reservation')
  def start(index):
   global server
   f=open(root/f'reports/sprint2-upgrade-server-{index}.log','w');logs.append(f)
   server=subprocess.Popen([java,'-jar',str(jar),'--spring.profiles.active=local',f'--server.port={port}',f'--app.public-base-url={base}',f'--spring.datasource.url={db}',f'--app.jwt.secret={secret}',f'--app.mail.outbox-directory={temp}/mail'],cwd=temp,stdout=f,stderr=subprocess.STDOUT)
   limit=time.monotonic()+60
   while time.monotonic()<limit:
    if server.poll() is not None:raise RuntimeError('Server failed; see upgrade server log')
    try:
     if api('/api/app-info')[0]==200:
      login('admin@example.test');return
    except (OSError,AssertionError):pass
    time.sleep(.2)
   raise RuntimeError('Startup timed out')
  start(1);student=login('existing@example.test');admin=login('admin@example.test')
  me=api('/api/me',student)[1];assert me['noShowCount']==2 and me['id']==1
  old=api('/api/reservations/1',student)[1];assert old['status']=='RESERVED' and old['seatCode']=='C03'
  checks.append('V3 upgraded automatically; existing account/password/no-show count/reservation IDs and status preserved')
  qr=opener.open(urllib.request.Request(base+'/api/admin/seats/1/qr.png',headers={'Authorization':'Bearer '+admin})).read()
  assert qr.startswith(b'\x89PNG');before=hashlib.sha256(qr).hexdigest()
  checks.append('Existing seat QR signing key remains usable')
  body={'mode':'NORMAL','versionNo':1,'normalMaxMinutes':300,'examMaxMinutes':150,'graceMinutes':3,'noShowThreshold':2,'restrictionDays':1}
  code,policy=api('/api/admin/policies',admin,body,'PUT');assert code==200 and policy['versionNo']==2
  code,_=api('/api/admin/demo/clock',admin,{'additionalMinutes':16});assert code==404
  checks.append('Local profile exposes no demo clock endpoint')
  stop();start(2);student=login('existing@example.test');admin=login('admin@example.test')
  policy=api('/api/admin/policies',admin)[1]
  assert all(policy[k]==v for k,v in body.items() if k!='versionNo') and policy['versionNo']==2
  after=api('/api/reservations/1',student)[1]
  assert after['checkInDeadlineAt']==old['checkInDeadlineAt'] and after['policyVersion']==1
  checks.append('Full numeric policy survives restart; old reservation keeps original policy and check-in deadline')
  qr=opener.open(urllib.request.Request(base+'/api/admin/seats/1/qr.png',headers={'Authorization':'Bearer '+admin})).read()
  assert hashlib.sha256(qr).hexdigest()==before
  checks.append('QR image is unchanged after restart')
  stop()
  (root/'reports/sprint2-upgrade.json').write_text(json.dumps({'pass':True,'checks':checks},ensure_ascii=False,indent=2))
  print(json.dumps({'pass':True,'checks':checks},ensure_ascii=False,indent=2))
 except Exception as error:
  (root/'reports/sprint2-upgrade.json').write_text(json.dumps({'pass':False,'checks':checks,'error':str(error)},ensure_ascii=False,indent=2));raise
 finally:
  stop()
  for f in logs:f.close()
