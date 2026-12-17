from pathlib import Path
import json,hashlib,zipfile,math
d=Path("build/reuse17")
e=Path("docs/evidence/2026-12-17-layer-view")
def sha(p):return hashlib.sha256(p.read_bytes()).hexdigest()
def q(v):
 v=sorted(v)
 return [round(v[math.ceil(len(v)*p)-1]/1e6,6) for p in [.5,.95,.99]]
def stats(v):return dict(animation=q(v[0]),paused=q(v[1]))
raw={}
summary={}
for n in ['A10','B10','B11','A11']:
 p=d/n/'report'
 info=json.loads((p/'run.json').read_text())
 assert info['exit']==0 and not info['jfr'] and (p/'pass').exists() and not (p/'render.jfr').exists()
 assert (p/'observed.txt').read_text().endswith('false')
 assert 'Created Skija Minecraft GL context via LWJGL' in (d/n/'client.log').read_text(errors='replace')
 with zipfile.ZipFile(d/n/'mods/probe.jar') as z,zipfile.ZipFile(d/'B8/mods/probe.jar') as ref:
  assert all(z.read(k)==ref.read(k) for k in ref.namelist())
 jar='atomlib-Fabric-1.21.1-v0.11.0.jar'
 assert info['mods'][jar]==sha(d/('nativeA' if n.startswith('A') else 'players')/jar)
 assert info['mods']['starter.jar']==sha(d/'A6/mods/starter.jar')
 frames=json.loads((p/'frames.json').read_text())
 assert len(frames)==601 and min(frames)>0
 raw[n]=[frames[1:301],frames[302:]]
 summary[n]=dict(first=frames[0]/1e6,**stats(raw[n]))
 print(n,summary[n])
for group in 'AB':
 summary[group]=stats([[x for n in raw if n[0]==group for x in raw[n][i]] for i in [0,1]])
 print(group,summary[group])
(e/'ordinary.json').write_text(json.dumps(summary,indent=2))
