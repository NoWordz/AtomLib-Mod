from pathlib import Path
import json,subprocess,sys,math,hashlib
d=Path("build/reuse17")
e=Path("docs/evidence/2026-12-17-layer-view")
def sha(p):return hashlib.sha256(p.read_bytes()).hexdigest()
allruns={}
for name in sys.argv[1:]:
 p=d/name/'report'
 info=json.loads((p/'run.json').read_text())
 assert info['exit']==0 and (p/'pass').exists() and info['jfr']
 assert info['mods']['starter.jar']==sha(d/'A6/mods/starter.jar')
 jar='atomlib-Fabric-1.21.1-v0.11.0.jar'
 assert info['mods'][jar]==sha(d/('nativeA' if name.startswith('A') else 'players')/jar)
 rows=[x.split(',') for x in subprocess.check_output(['java','-cp',str(d),'AuditRead',str(p/'render.jfr')],text=True).splitlines()]
 assert len(rows)==1202 and all(r[0]==('prepare','draw')[i%2] and r[3]=='orbit' and r[5]=='true' for i,r in enumerate(rows))
 assert [(i,r[4]) for i,r in enumerate(rows) if int(r[4])]==[(0,'2'),(602,'1')]
 frames=json.loads((p/'frames.json').read_text())
 assert len(frames)==601
 vals=dict(interval=frames,prepare=[int(x[1]) for x in rows[::2]],draw=[int(x[1]) for x in rows[1::2]],borrow=[int(x[2]) for x in rows[1::2]])
 vals['page']=[a+b for a,b in zip(vals['prepare'],vals['draw'])]
 allruns[name]=vals
def summary(v):
 v=sorted(v)
 return [v[math.ceil(len(v)*q)-1]/1e6 for q in [.5,.95]]
results={}
for n,vs in allruns.items():
 results[n]={'first':{k:v[0]/1e6 for k,v in vs.items()},'animation':{k:summary(v[1:301]) for k,v in vs.items()},'paused':{k:summary(v[302:]) for k,v in vs.items()}}
 print(n,results[n])
if len(results)==4:
 for group in 'AB':
  vs=[v for n,v in allruns.items() if n[0]==group]
  results[group]={state:{k:summary([x for v in vs for x in v[k][s]]) for k in vs[0]} for state,s in [('animation',slice(1,301)),('paused',slice(302,None))]}
  print(group,results[group])
 (e/'audit.json').write_text(json.dumps(results,indent=2))
