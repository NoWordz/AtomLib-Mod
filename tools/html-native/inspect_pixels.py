"""Offline, unaligned RGBA comparison. Defaults rank differences, without a pass threshold."""
import argparse
import hashlib
import json
import math
from pathlib import Path

import numpy as np
from PIL import Image
from skimage.metrics import structural_similarity


def load(path):
    with Image.open(path) as im:
        if im.mode not in ('RGB', 'RGBA') or getattr(im, 'n_frames', 1) != 1:
            raise ValueError(f'{path}: use a single 8-bit RGB or RGBA frame')
        return np.asarray(im.convert('RGBA'))


def parse_rect(rect, width, height):
    if not isinstance(rect, list) or len(rect) != 4 or not all(type(n) is int for n in rect):
        raise ValueError(f'Expected integer [x, y, width, height]: {rect}')
    x, y, w, h = rect
    if min(x, y) < 0 or min(w, h) <= 0 or x+w > width or y+h > height:
        raise ValueError(f'Outside the frame: {rect}')
    return np.s_[y:y+h, x:x+w]


def summarize(a, b):
    delta = np.abs(b.astype(np.int16)-a)
    changed = delta.any(axis=2)
    score = None
    if min(a.shape[:2]) >= 7:
        score = float(structural_similarity(a[:, :, :3], b[:, :, :3], channel_axis=2, data_range=255))
    return dict(rgb_ssim=score, rgb_mae=float(delta[:, :, :3].mean()),
                alpha_mae=float(delta[:, :, 3].mean()), peak_rgba=int(delta.max()),
                changed=int(changed.sum()), pixels=int(changed.size))


def find_windows(a, b, tile, limit):
    # Integral sums evaluate every possible position, including defects straddling a grid boundary.
    # Each result must be disjoint from higher-ranked windows of the same size.
    height, width = a.shape[:2]
    size = min(tile, height, width)
    error = np.abs(b.astype(np.int16)-a).max(axis=2)
    integral = np.pad(error, ((1, 0), (1, 0))).cumsum(0, dtype=np.int64).cumsum(1)
    scores = integral[size:, size:] - integral[:-size, size:] - integral[size:, :-size] + integral[:-size, :-size]
    windows = []
    for _ in range(limit):
        y, x = map(int, np.unravel_index(scores.argmax(), scores.shape))
        if scores[y, x] <= 0:
            break
        box = [x, y, size, size]
        region = parse_rect(box, width, height)
        da = error[region]
        py, px = map(int, np.unravel_index(da.argmax(), da.shape))
        windows.append(dict(rect=box, peak_xy=[x+px, y+py],
                            expected=a[y+py, x+px].tolist(), actual=b[y+py, x+px].tolist(),
                            **summarize(a[region], b[region])))
        scores[max(0, y-size+1):y+size, max(0, x-size+1):x+size] = 0
    return windows


def compare(a, b, regions, sizes=(8, 24, 64), limit=6):
    if a.shape != b.shape:
        raise ValueError(f'Frame sizes differ: {a.shape} vs {b.shape}. No alignment or resizing performed.')
    if not isinstance(regions, dict) or not all(isinstance(k, str) and k.strip() for k in regions):
        raise ValueError('Expected named regions')
    if not sizes or any(type(n) is not int or n <= 0 for n in sizes) or limit <= 0:
        raise ValueError('Positive tile sizes and limit required')
    h, w = a.shape[:2]
    named = {}
    for name, rect in regions.items():
        where = parse_rect(rect, w, h)
        named[name] = dict(rect=rect, **summarize(a[where], b[where]))
    windows = {str(t): find_windows(a, b, t, limit) for t in sorted({min(t, h, w) for t in sizes})}
    return dict(width=w, height=h, exact=bool(np.array_equal(a,b)), frame=summarize(a,b),
                regions=named, hotspots=windows)


def layout_checks(a, b, layout):
    """Boxes from DOM export, either name -> [[x,y,w,h],...] or name -> {x,y,w,h}."""
    if not isinstance(layout, dict):
        raise ValueError('Expected a layout object')
    height, width = a.shape[:2]
    checks = {}
    for key, values in layout.items():
        if not key.strip():
            raise ValueError('Empty layout key')
        if isinstance(values, dict):
            values = [[values[k] for k in ('x','y','w','h')]]
        if not isinstance(values, list):
            raise ValueError(f'Expected rectangle list for {key}')
        for i, rect in enumerate(values):
            name = f'{key}[{i}]'
            if (not isinstance(rect, list) or len(rect) != 4
                    or not all(type(n) in (int,float) and np.isfinite(n) for n in rect)
                    or min(rect[2:]) < 0):
                raise ValueError(f'Invalid layout rectangle for {name}')
            x,y,w,h=rect
            l,t=max(0,math.floor(x)),max(0,math.floor(y))
            r,d=min(width,math.ceil(x+w)),min(height,math.ceil(y+h))
            if r<=l or d<=t or not w or not h:
                checks[name]=dict(original=rect,visible=False)
                continue
            def sample(x,y,w,h):
                q=np.s_[y:y+h,x:x+w]
                return dict(rect=[x,y,w,h],**summarize(a[q],b[q]))
            # Score boundaries even if unrelated parts of the page dominate the global ranking.
            horizontal=min(8,d-t)
            vertical=min(8,r-l)
            bands=dict(top=sample(l,t,r-l,horizontal),bottom=sample(l,d-horizontal,r-l,horizontal),
                       left=sample(l,t,vertical,d-t),right=sample(r-vertical,t,vertical,d-t))
            checks[name]=dict(visible=True,original=rect,whole=sample(l,t,r-l,d-t),edges=bands)
    return checks


def visual_report(path, paths, report):
    import base64
    # Embed the source files without resampling. Never execute labels supplied by a layout.
    images = ['data:image/png;base64,' + base64.b64encode(p.read_bytes()).decode('ascii') for p in paths]
    rows=[('Frame', [0,0,report['width'],report['height']], report['frame'])]
    rows.extend((key,s['rect'],s) for key,s in report['regions'].items())
    for size, samples in report['hotspots'].items():
        rows.extend((f'{size}px / {i+1}',s['rect'],s) for i,s in enumerate(samples))
    for key,item in report.get('layout',{}).items():
        if item['visible']:
            rows.append((key,item['whole']['rect'],item['whole']))
            rows.extend((key+' / '+edge,s['rect'],s) for edge,s in item['edges'].items())
    data=json.dumps([rows,images],allow_nan=False).replace('<','\\u003c')
    html=Path(__file__).with_name('pixel_report.html').read_text('utf8')
    path.write_text(html.replace('/*REPORT*/',data),encoding='utf8')


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('reference', type=Path)
    p.add_argument('actual', type=Path)
    p.add_argument('--regions', type=Path, help='JSON object mapping names to [x,y,w,h] in device pixels')
    p.add_argument('--layout', type=Path, help='Optional DOM rectangles in reference-frame coordinates')
    p.add_argument('--html', type=Path, help='Write a self-contained local viewer for 8-bit PNG inputs')
    p.add_argument('--tiles', type=int, nargs='+', default=[8,24,64])
    p.add_argument('--limit', type=int, default=6)
    p.add_argument('--out', type=Path, required=True)
    p.add_argument('--exact', action='store_true', help='Fail on any differing RGBA component')
    p.add_argument('--min-ssim', type=float, help='Apply to full frame and each named region, not auto-ranked tiles')
    p.add_argument('--min-edge-ssim', type=float, help='Check visible layout edges with at least 7x7 pixels')
    opt = p.parse_args()
    if opt.min_edge_ssim is not None and (not opt.layout or not -1 <= opt.min_edge_ssim <= 1):
        p.error('An edge bound needs --layout and a value in [-1,1]')
    if opt.min_ssim is not None and not -1 <= opt.min_ssim <= 1:
        p.error('Expected a structural similarity bound in [-1,1]')
    if opt.html and opt.html.resolve()==opt.out.resolve():
        p.error('Report outputs must differ')
    if {f.resolve() for f in (opt.out,opt.html) if f} & {f.resolve() for f in (opt.reference, opt.actual, opt.regions, opt.layout) if f}:
        p.error('Output must differ from inputs')
    regions = json.loads(opt.regions.read_text('utf-8-sig')) if opt.regions else {}
    a,b=load(opt.reference),load(opt.actual)
    report = compare(a,b,regions,opt.tiles,opt.limit)
    if opt.layout:
        report['layout']=layout_checks(a,b,json.loads(opt.layout.read_text('utf-8-sig')))
    if opt.html:
        if any(p.read_bytes()[:8]!=b'\x89PNG\r\n\x1a\n' for p in (opt.reference,opt.actual)):
            p.error('The viewer requires PNG files')
        visual_report(opt.html,(opt.reference,opt.actual),report)
    report['sha256'] = {k: hashlib.sha256(v.read_bytes()).hexdigest() for k,v in
                        [('reference',opt.reference),('actual',opt.actual)]}
    failed = []
    if opt.exact and not report['exact']:
        failed.append('RGBA')
    if opt.min_ssim is not None:
        for key, sample in [('frame', report['frame']), *report['regions'].items()]:
            if sample['rgb_ssim'] is None or sample['rgb_ssim'] < opt.min_ssim:
                failed.append(key)
    if opt.min_edge_ssim is not None:
        checked = 0
        for name, item in report['layout'].items():
            if item['visible']:
                for key, edge in item['edges'].items():
                    if edge['rgb_ssim'] is not None:
                        checked += 1
                        if edge['rgb_ssim'] < opt.min_edge_ssim:
                            failed.append(f'{name} / {key}')
        if not checked:
            failed.append('no measurable layout edges')
        report['checked_edges'] = checked
    report['failed'] = failed
    opt.out.write_text(json.dumps(report, ensure_ascii=False, indent=2, allow_nan=False)+'\n', encoding='utf8')
    print('frame', report['frame'])
    for key, windows in report['hotspots'].items():
        if windows:
            print('tile', key, 'worst', windows[0]['rect'], 'peak', windows[0]['peak_xy'])
    if failed:
        raise SystemExit('Outside requested comparison bounds: ' + ', '.join(failed))


if __name__ == '__main__':
    main()
