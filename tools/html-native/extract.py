"""Export the trusted local FF sketch. Only the CSS material, no page pixels, goes to inputs/."""
import argparse
import base64
import hashlib
import json
from pathlib import Path
from urllib.parse import urlsplit
from urllib.request import url2pathname

from playwright.sync_api import sync_playwright

SIZES = ((375, 812), (1440, 900), (800, 600), (667, 375), (513, 719), (1187, 807))


def save_json(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + '\n', encoding='utf8')


def capture(sketch, out, edge):
    script = Path(__file__).with_suffix('.js').read_text('utf-8-sig')
    assets = out / 'inputs'
    refs = out / 'reference'
    for path in (refs, assets):
        path.mkdir(parents=True, exist_ok=False)
    index = sketch / 'cards-refined/index.html'
    sources = {}

    def route(request):
        url = urlsplit(request.request.url)
        if url.scheme == 'file' and not url.netloc:
            file = Path(url2pathname(url.path)).resolve()
            if file.is_relative_to(sketch) and file.is_file():
                sources[file.relative_to(sketch).as_posix()] = hashlib.sha256(file.read_bytes()).hexdigest()
                return request.continue_()
        return request.abort()

    cases = {}
    with sync_playwright() as pw:
        browser = pw.chromium.launch(executable_path=edge, headless=True)
        for w, h in SIZES:
            page = browser.new_page(viewport=dict(width=w, height=h), device_scale_factor=1,
                                    service_workers='block')
            page.route('**/*', route)
            errors = []
            page.on('pageerror', lambda e: errors.append(str(e)))
            page.set_default_timeout(8000)
            page.goto(index.as_uri())
            page.wait_for_selector('.photo-card')
            page.wait_for_function("document.querySelector('#app').style.transform==='rotate(0deg)'")
            page.locator('nav [data-page=settings]').click()
            page.wait_for_selector('.settings-card')
            for on in (False, True):
                if on:
                    page.locator('#reduce-motion').click()
                page.mouse.move(1, 1)
                page.evaluate("""async()=>{await document.fonts.ready;
                  await Promise.allSettled(document.getAnimations().map(a=>a.finished))}""")
                page.wait_for_timeout(350)
                name = f'settings-{w}-{"on" if on else "off"}'
                data = page.evaluate(script)
                if errors or data['reduced'] != on:
                    raise RuntimeError((name, errors, data['reduced']))
                tile = base64.b64decode(data.pop('tile'), validate=True)
                if cases and tile != (assets / 'grain.png').read_bytes():
                    raise RuntimeError('Material changed between cases')
                if not cases:
                    (assets / 'grain.png').write_bytes(tile)
                save_json(assets / (name+'.json'), data.pop('scene'))
                page.screenshot(path=refs/(name+'.png'), clip=data['clip'])
                cases[name] = data
                print(name, data['clip'], flush=True)
            page.close()
        save_json(refs/'index.json', dict(browser=browser.version, sources=sources, cases=cases))
        browser.close()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('sketches', type=Path, help='Trusted local Framefolio framefolio-sketches directory')
    parser.add_argument('output', type=Path)
    parser.add_argument('--edge', default='C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe')
    args = parser.parse_args()
    capture(args.sketches.resolve(), args.output, args.edge)
