from pathlib import Path
import json,subprocess,math,sys
d=Path('build/reuse17')
results={}
def ms(x):return round(x/1e6,6)
def stats(v):
 v=sorted(v)
 return [ms(v[math.ceil(len(v)*q)-1]) for q in (.5,.95)]
for name in sys.argv[1:]:
 p=d/name/'report'
 run=json.loads((p/'run.json').read_text())
 assert run['exit']==0 and (p/'pass').exists()
 rows=[i.split(',') for i in subprocess.check_output(['java','-cp',str(d),'Read',str(p/'render.jfr')],text=True).splitlines()]
 frames=json.loads((p/'frames.json').read_text())
 assert len(frames)==601 and len(rows)==1202
 assert all(r[0]==('prepare','draw')[i%2] and r[3]=='orbit' for i,r in enumerate(rows))
 a,b,c=[[int(r[j]) for r in rows[k::2]] for k,j in [(0,1),(1,1),(1,2)]]
 values=[frames,a,b,c]
 results[name]=dict(start=run['start'],mods=run['mods'],first=[ms(x[0]) for x in values],animation=[stats(x[1:301]) for x in values],paused=[stats(x[302:]) for x in values])
 print(name,results[name]['first'],results[name]['animation'],results[name]['paused'])
assert len({r['mods']['starter.jar'] for r in results.values()})==1
Path('docs/evidence/2026-12-17-layer-view/results.json').write_text(json.dumps(results,indent=2))
