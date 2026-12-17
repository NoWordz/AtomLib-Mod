"""Time control only. Browser reference samples never enter the Java player."""
import argparse
import base64
import math
from pathlib import Path
from extract import save_json
from playwright.sync_api import sync_playwright

START = r"""() => {
 const q=s=>document.querySelector(s);
 const num=s=>Number.parseFloat(s);
 const recipe=a=>{
   const t=a.effect.getTiming(), [start,end]=a.effect.getKeyframes();
   if (a.effect.getKeyframes().length!==2 || t.iterations!==1 || t.direction!=='normal')
     throw Error('Expected a simple pair of keyframes');
   const easing=t.easing==='linear'?start.easing:t.easing;
   const aliases={'ease-in-out':[.42,0,.58,1],ease:[.25,.1,.25,1],linear:[0,0,1,1]};
   const bezier=aliases[easing]??easing.match(/^cubic-bezier\((.*)\)$/)[1].split(',').map(Number);
   return {delay:t.delay,duration:t.duration,bezier,start,end};
 };
 const clock=animations=>{
   for(const a of animations){a.pause();a.currentTime=0}
   window.seek=t=>{for(const a of animations)if(a.playState!=='idle')
     a.currentTime=Math.min(t,a.effect.getComputedTiming().endTime)};
 };
 const css=(selector,pseudo)=>getComputedStyle(q(selector),pseudo);
 const mat=(selector,pseudo)=>new DOMMatrix(css(selector,pseudo).transform);
 const rgba=c=>c.match(/\d+/g).map(Number);
 const ctl='#auto-toggle + .toggle';
 window.flip=()=>{
   const target=q(ctl);
   getComputedStyle(target,'::after').transform;
   q('#auto-toggle').click();
   const list=target.getAnimations({subtree:true});
   clock(list);
   const thumb=recipe(list.find(a=>a.transitionProperty==='transform'));
   const color=recipe(list.find(a=>a.transitionProperty==='background-color'));
   const dx=k=>new DOMMatrix(k.transform).e;
   return {thumb:{...thumb,from:dx(thumb.start),to:dx(thumb.end)},
     color:{...color,from:rgba(color.start.backgroundColor),to:rgba(color.end.backgroundColor)}};
 };
 window.readToggle=()=>({thumb:mat(ctl,'::after').e,color:rgba(css(ctl).backgroundColor)});
 q('nav [data-page=settings]').click();
 const list=document.getAnimations().filter(a=>!(a instanceof CSSTransition));
 clock(list);
 const by=selector=>recipe(list.find(a=>a.effect.target===q(selector)));
 const page=by('#settings-page'), card=by('.settings-card'), edge=by('.page-edge');
 const start=page.start.transform.match(/^perspective\(([\d.]+)px\) translateX\(([\d.]+)px\) rotateY\(([\d.]+)deg\)$/);
 if(!start || !page.start.transformOrigin.startsWith('0%')) throw Error(JSON.stringify(page));
 const end=page.end.transform.match(/^perspective\(([\d.]+)px\) translateX\(0px\) rotateY\(0deg\)$/);
 if(!end || card.end.transform!=='none') throw Error('New endpoint');
 const origin=css('#settings-page').transformOrigin.split(' ').map(num);
 window.readPage=()=>{
   const v=mat('#settings-page');
   return {pageX:v.m41,cosY:v.m11,perspectiveX:v.m14,pageAlpha:+css('#settings-page').opacity,
     cardY:mat('.settings-card').f,cardAlpha:+css('.settings-card').opacity,
     edgeX:q('.page-edge')?mat('.page-edge').e:0,
     edgeRight:q('.page-edge')?q('.page-edge').getBoundingClientRect().right:0};
 };
 return {page:{...page,distance:+start[1],dx:+start[2],angle:+start[3],origin},
   card:{...card,dy:new DOMMatrix(card.start.transform).f},
   edge:{...edge,dx:new DOMMatrix(edge.start.transform).e}};
}"""


def capture(sketch, out, edge):
    from urllib.parse import urlsplit
    from urllib.request import url2pathname
    def local(route):
        url = urlsplit(route.request.url)
        if (url.scheme == 'file' and not url.netloc and
                Path(url2pathname(url.path)).resolve().is_relative_to(sketch)):
            return route.continue_()
        return route.abort()

    dest = out/'motion-inputs'
    ref = out/'motion-web'
    for path in (dest, ref):
        path.mkdir(parents=True, exist_ok=False)
    extract = Path(__file__).with_name('extract.js').read_text('utf8')
    with sync_playwright() as p:
        b = p.chromium.launch(executable_path=edge)
        for width, height in [(375, 812), (1440, 900)]:
            page = b.new_page(viewport=dict(width=width, height=height), service_workers='block')
            page.set_default_timeout(6000)
            page.route('**/*', local)
            page.goto((sketch/'cards-refined/index.html').as_uri())
            page.wait_for_selector('.photo-card')
            page.wait_for_function("document.querySelector('#app').style.transform==='rotate(0deg)'")
            page.mouse.move(1,1)
            # Measure once in the settled state, then perform a real gallery -> settings turn.
            page.locator('nav [data-page=settings]').click()
            page.wait_for_timeout(650)
            data = page.evaluate(extract)
            page.locator('nav [data-page=gallery]').click()
            page.wait_for_timeout(650)
            page.mouse.move(1,1)
            tile = base64.b64decode(data['tile'], validate=True)
            if (dest/'grain.png').exists() and (dest/'grain.png').read_bytes() != tile:
                raise ValueError('Texture mismatch')
            (dest/'grain.png').write_bytes(tile)
            measured = {}
            gallery = page.evaluate(Path(__file__).with_name("gallery.js").read_text("utf-8-sig"), data["clip"])
            source = page.evaluate("window.FramefolioReference")
            if not source.startswith('data:image/jpeg;base64,'):
                raise ValueError('Expected FF JPEG source')
            jpeg = base64.b64decode(source.split(',')[1], validate=True)
            if jpeg != (sketch/'assets/reference.jpeg').read_bytes():
                raise ValueError('The reference JPEG changed')
            (dest/'photo.jpg').write_bytes(jpeg)
            recipe = page.evaluate(START)
            recipe['gallery'] = gallery
            clip = data['clip']
            origin = page.evaluate("""()=>{const e=document.querySelector('#settings-page');
                const s=document.querySelector('.workspace').getBoundingClientRect();
                return [s.x+e.offsetLeft,s.y+e.offsetTop]}""")
            recipe['pivot'] = [origin[i]-clip[k]+recipe['page']['origin'][i] for i,k in enumerate(('x','y'))]
            recipe['scene'] = data['scene']
            recipe['pageTimes'] = [0,45,75,120,180,220,260,300,340,380,420,460,475,485,490]
            recipe['switchTimes'] = [0,20,40,80,120,160,200,240,250]
            for ms in recipe['pageTimes']:
                page.evaluate('(t)=>seek(t)',ms)
                sample = page.evaluate('readPage()')
                sample['edgeRight'] -= clip['x']
                key = f'page-{width}-{ms}'
                measured[key] = sample
                page.screenshot(path=ref/(key+'.png'), clip=clip)
            page.wait_for_timeout(120)
            page.locator('#current-template').select_option(index=1)
            page.mouse.move(1,1)
            card = page.evaluate(extract)
            recipe['switchScene'] = card['scene']
            switch = card['nodes']['control0']
            recipe['toggleBox'] = [math.floor(switch[k]+0.5) for k in ('x','y','w','h')]
            x,y,w,h = recipe['toggleBox']
            detail = dict(x=clip['x']+x-4,y=clip['y']+y-4,width=w+8,height=h+8)
            for state in ('forward','reverse'):
                recipe[state] = page.evaluate('flip()')
                for ms in recipe['switchTimes']:
                    page.evaluate('(t)=>seek(t)',ms)
                    key = f'{state}-{width}-{ms}'
                    measured[key] = page.evaluate('readToggle()')
                    page.screenshot(path=ref/(key+'.png'), clip=detail)
                page.wait_for_timeout(90)
            page.locator('#reduce-motion').click()
            reduced = page.evaluate("""()=>{const e=document.querySelector('#auto-toggle + .toggle');
             document.querySelector('#auto-toggle').click();
             const a=e.getAnimations({subtree:true});
             return {x:new DOMMatrix(getComputedStyle(e,'::after').transform).e,
             transforms:a.filter(t=>t.transitionProperty==='transform').length}}""")
            if reduced['transforms'] or reduced['x']!=recipe['forward']['thumb']['to']:
                raise AssertionError(reduced)
            measured['reduced'] = reduced
            save_json(dest/f'{width}.json',recipe)
            save_json(ref/f'{width}.json',measured)
            print(width,recipe['pivot'],recipe['forward'],measured[f'page-{width}-220'])
            page.close()
        b.close()


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('sketches',type=Path)
    parser.add_argument('output',type=Path)
    parser.add_argument('--edge', default='C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe')
    args = parser.parse_args()
    capture(args.sketches.resolve(),args.output,args.edge)
