from pathlib import Path

import json,sys
d=Path('build/phase-detail')
dest=Path('docs/evidence/2026-12-13-phase-detail')
def read(path):
 return sorted(json.loads(path.read_text(encoding='utf8').split('id="source">')[1].split('</script>')[0])['rows'],key=lambda r:r[0])
def stats(rows):
 def sumrow(i):return sum(r[i] for r in rows)
 p=dict(n=len(rows),total=sumrow(4))
 if rows[0][1]=='P':
  for i,k in [(9,'layout'),(10,'build'),(11,'dynamic'),(12,'region'),(18,'cache'),(19,'raster'),(20,'borrow'),(21,'composite')]:
   if rows[0][i]!=None:p[k]=sumrow(i)
  p['other']=p['total']-sum(v for k,v in p.items() if k not in {'n','total'})
  assert all(r[4]>=sum(r[9:13])+sum(x or 0 for x in r[18:22]) for r in rows)
 else:
  for i,k in [(16,'capture'),(17,'normalize'),(18,'reset'),(19,'restore'),(10,'rebuild'),(11,'painter'),(12,'submit')]:
   p[k]=sumrow(i)
  assert sum(p[k] for k in ['capture','normalize','reset','restore'])==sumrow(9)
 p['p50']=sorted(r[4] for r in rows)[(len(rows)-1)//2]
 p['p95']=sorted(r[4] for r in rows)[(len(rows)*95-1)//100]
 return p
def analyze(name):
 rows=read(d/(name+'.html'))
 host=next(r[3] for r in rows if r[2]=='atomlibstarter' and r[1]=='P')
 rows=[r for r in rows if r[3]==host and r[2]=='atomlibstarter' and r[1] in ('P','G')]
 assert all(r[6] for r in rows)
 p=[r for r in rows if r[1]=='P']
 prep=[r for r in p if r[5]=='prepare']
 dr=[r for r in p if r[5]=='draw']
 main=[r for r in rows if r[5]=='main']
 layers=[r for r in rows if r[5]=='layer']
 assert len(main)==len(prep)==len(dr) and len(layers)==4
 assert all(sum(1 for e in prep if e[0]<=r[0] and r[0]+r[4]/1e6<=e[0]+e[4]/1e6)==1 for r in layers)
 result={'host':host,'unit':'ns'}
 for k,a in dict(page=p,prepare=prep,present=dr,firstPrepare=prep[:1],firstPresent=dr[:1],afterFirstPair=sorted(prep[1:]+dr[1:],key=lambda r:r[0]),main=main,layer=layers,firstSky=layers[:1]).items():
  result[k]=stats(a)
  print(name,k,'ms', {j:round(x/1e6,4) for j,x in result[k].items() if j!='n'})
 if name=='previous':
  assert result['page']['other']==206309600 and layers[0][7]=='orbit/sky'
 else:
  assert result['page']['borrow']>0 and result['page']['raster']>=result['layer']['submit']
 (dest/(name+'.json')).write_text(json.dumps(result,indent=2)+'\n')
for name in sys.argv[1:]:analyze(name)
