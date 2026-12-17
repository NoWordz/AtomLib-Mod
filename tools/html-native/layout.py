"""Collect independent live HTML geometry, CSS constraints and compare the Java/Yoga solve."""
import argparse
from pathlib import Path
from urllib.parse import urlsplit
from urllib.request import url2pathname
import json
from playwright.sync_api import sync_playwright
from extract import SIZES, save_json


def capture(root, target, edge):
    def local(route):
        url = urlsplit(route.request.url)
        if url.scheme=='file' and not url.netloc and Path(url2pathname(url.path)).resolve().is_relative_to(root):
            return route.continue_()
        return route.abort()

    rules, web = {}, {}
    with sync_playwright() as pw:
        b = pw.chromium.launch(executable_path=edge)
        for w,h in SIZES:
            page = b.new_page(viewport={'width':w, 'height':h}, reduced_motion='reduce', service_workers='block')
            page.route('**/*', local)
            page.set_default_timeout(6000)
            page.goto((root/'cards-refined/index.html').as_uri())
            page.locator('.photo-card').first.wait_for()
            for name in ['gallery','maker','templates','settings']:
                if name=='maker':
                    page.locator('.photo-card').first.click()
                elif name!='gallery':
                    page.locator(f'nav [data-page={name}]').click()
                page.locator(f'#{name}-page').wait_for()
                page.evaluate('document.fonts.ready')
                keys = {'album':'.app','chrome':'.sidebar','title':'.topbar'}
                if name=='maker':
                    dockParts = page.evaluate("""()=>{
                      const css=q=>getComputedStyle(document.querySelector(q));
                      const strip=css('.template-strip'), choice=css('.template-choice');
                      const padding=s=>parseFloat(s.paddingTop)+parseFloat(s.paddingBottom);
                      return [padding(css('.template-dock')), parseFloat(css('.dock-heading').height),
                        padding(strip),padding(choice),parseFloat(choice.borderTopWidth)+parseFloat(choice.borderBottomWidth),
                        parseFloat(css('.template-choice canvas').height),parseFloat(choice.rowGap),parseFloat(choice.lineHeight)];
                    }""")
                    keys.update(header='.maker-toolbar', dock='.template-dock')
                if name=='settings':
                    keys.update(card='.settings-card')
                    for i in range(5):
                        keys[f'row{i}'] = f'.settings-card .setting-row:nth-child({i+1})'
                        keys[f'control{i}'] = keys[f'row{i}']+' :is(select,.toggle,kbd)'
                    style = page.evaluate("""()=>{
                      const css=q=>getComputedStyle(document.querySelector('.settings-card'+q));
                      const card=css(''), row=css(' .setting-row'), px=parseFloat;
                      return {max:px(card.maxWidth), margin:px(card.marginTop),
                        dx:px(card.paddingLeft)+px(card.borderLeftWidth),
                        dy:px(card.paddingTop)+px(card.borderTopWidth), height:px(row.minHeight),
                        items:[...document.querySelectorAll('.settings-card .setting-row')].map(r=>{
                          const s=getComputedStyle(r.querySelector('select,.toggle,kbd'));
                          return [px(s.width),px(s.height),px(getComputedStyle(r).borderBottomWidth)];
                        })};
                    }""")
                    rules[str(w)] = {'viewportHeight':h, 'dockParts':dockParts, **style}
                web[f'{w}:{name}'] = {key:page.locator(q).bounding_box() for key,q in keys.items()}
            page.close()
            print('captured',w,h,flush=True)
        b.close()
    target.mkdir(parents=True,exist_ok=False)
    save_json(target/'styles.json',rules)
    save_json(target/'geometry.json',web)


def compare(target, result):
    web = json.loads((target/'geometry.json').read_text())
    java = json.loads(result.read_text())
    if web.keys()!=java.keys() or len(web)!=24:
        raise ValueError('Expected six sizes by four pages')
    rows=[]
    for case, boxes in web.items():
        for name, rect in boxes.items():
            for attr, expected in rect.items():
                actual = java[case][name][attr]
                rows.append(dict(case=case, box=name, attr=attr, html=expected, java=actual,
                                 delta=abs(actual-expected)))
    # Keep the unmodified FF result and compare the independent CSS-based reconstruction separately.
    dock=[]
    for case, boxes in web.items():
        if case.endswith(':maker'):
            for attr, expected in boxes['dock'].items():
                actual=java[case]['derivedDock'][attr]
                dock.append(dict(case=case,attr=attr,html=expected,java=actual,delta=abs(actual-expected)))
    save_json(result.with_name('derived-dock.json'),dock)
    print('Independent dock reconstruction',len(dock),'max',max(v['delta'] for v in dock))
    save_json(result.with_name('layout-errors.json'),rows)
    print('Coordinate checks',len(rows),'nonzero',sum(x['delta']!=0 for x in rows))
    for x in sorted(rows,key=lambda x:-x['delta'])[:10]:
        print(x)


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('path',type=Path)
    group=p.add_mutually_exclusive_group(required=True)
    group.add_argument('--sketches',type=Path)
    group.add_argument('--compare',type=Path)
    p.add_argument('--edge',default='C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe')
    args=p.parse_args()
    if args.sketches:
        capture(args.sketches.resolve(),args.path,args.edge)
    else:
        compare(args.path,args.compare)
