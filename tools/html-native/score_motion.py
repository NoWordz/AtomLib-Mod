"""Compare FF animation channels, unmasked crops and exposed incoming content separately."""
import argparse
import math
from pathlib import Path

from compare import load, rgb, metrics, digest
from extract import save_json


def evaluate(capture, native):
    web = capture/'motion-web'
    result = {}
    for width in (375, 1440):
        recipe = load(capture/'motion-inputs'/f'{width}.json')
        reference = load(web/f'{width}.json')
        replay = load(native/f'{width}.json')
        keys = {f'{name}-{width}-{t}' for name in ('page','forward','reverse')
                for t in recipe['pageTimes' if name=='page' else 'switchTimes']}
        if set(replay)!=keys or set(reference)!=keys|{'reduced'} or len(keys)!=33:
            raise ValueError('Incomplete tracks')
        data = {}
        maxima = {}
        for key, actual in replay.items():
            ref = reference[key]
            if set(actual) != set(ref)-{'edgeRight'}:
                raise ValueError(key)
            errors = {}
            for k in actual:
                if k=='color':
                    delta=max(abs(x-y) for x,y in zip(actual[k],ref[k],strict=True))
                else:
                    delta=abs(actual[k]-ref[k])
                if not math.isfinite(delta):
                    raise ValueError((key,k))
                errors[k]=delta
                maxima[k]=max(maxima.get(k,0), delta)
            png=key+'.png'
            b=rgb(native/png)
            h,w=b.shape[:2]
            is_page=key.startswith('page')
            entry=data[key]=dict(errors=errors,native_sha256=digest(native/png))
            a=rgb(web/png)
            entry['html_sha256']=digest(web/png)
            if is_page:
                entry['whole']=metrics(a,b,(0,0,w,h))
                # The real outgoing gallery and its 96px moving gradient cover the incoming sheet.
                # Chromium's edge bounding rect alone determines visibility, before reading the error.
                start=min(w,max(0,math.ceil(ref['edgeRight'])))
                entry['exposed']=metrics(a,b,(start,0,w,h))
            else:
                x,y,cw,ch=recipe['toggleBox']
                cut=b[y-4:y+ch+4,x-4:x+cw+4]
                entry['toggle']=metrics(a,cut,(0,0,cw+8,ch+8))
        print(width,'max',maxima)
        for region in ('whole','exposed','toggle'):
            scores = [(v[region]['ssim'],k) for k,v in data.items() if v.get(region)]
            print(region,len(scores),min(scores),max(scores))
        result[width]=dict(maxima=maxima,samples=data,reduced_web_only=reference['reduced'])
    return result


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('capture', type=Path)
    p.add_argument('native', type=Path)
    p.add_argument('output', type=Path)
    args=p.parse_args()
    save_json(args.output,evaluate(args.capture,args.native))
