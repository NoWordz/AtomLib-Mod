"""Audit original FF evidence, or compare independent native frames to live HTML."""
import argparse
import hashlib
import json
from pathlib import Path

import numpy as np
from PIL import Image
from skimage.metrics import structural_similarity

SIZES = {1440: (1440, 900), 800: (800, 600), 375: (375, 812), 667: (667, 375)}


def load(path):
    return json.loads(path.read_text(encoding='utf-8-sig'))


def rgb(path):
    with Image.open(path) as image:
        if 'A' in image.getbands() and image.getchannel('A').getextrema() != (255, 255):
            raise ValueError(f'Expected an opaque FF frame: {path}')
        return np.asarray(image.convert('RGB'))


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def region(bounds, shape, outer=None):
    x, y, w, h = map(round, bounds)
    l, t, r, b = outer or (0, 0, shape[1], shape[0])
    return max(x, l), max(y, t), min(r, x+w), min(b, y+h)


def metrics(a, b, rect):
    if a.shape != b.shape:
        raise ValueError((a.shape, b.shape))
    x, y, r, d = rect
    if min(d-y, r-x) < 7:
        return None
    aa, bb = a[y:d, x:r], b[y:d, x:r]
    delta = np.abs(aa.astype(np.int16)-bb)
    return dict(xyxy=rect, ssim=float(structural_similarity(aa, bb, channel_axis=2, data_range=255)),
                mae=float(delta.mean()), max_channel=int(delta.max()),
                different_pixels=int(np.count_nonzero(delta.any(axis=2))), pixels=int(aa.shape[0]*aa.shape[1]))


def history(root):
    evidence = {}
    names = {f'{p}-{w}' for p in ('gallery', 'maker', 'templates', 'settings', 'drawer')
             for w in SIZES if (p, w) != ('drawer', 1440)}
    for variant in ('game', 'minimum'):
        recorded = load(root / variant / 'ssim.json')
        if set(recorded) != names:
            raise ValueError('Historical case set changed')
        checks = evidence[variant] = {}
        for name in sorted(names):
            web = root/'web'/(name+'.png')
            game = root/variant/(name+'.png')
            ref = load(web.with_suffix('.json'))
            a, b = rgb(web), rgb(game)
            if a.shape[1::-1] != SIZES[int(name.split('-')[1])]:
                raise ValueError(web)
            crop = region(ref['.app'][0], a.shape)
            result = metrics(a, b, crop)
            error = abs(result['ssim'] - recorded[name])
            if error > 1e-12:
                raise ValueError((name, variant, error))
            boxes = {}
            if variant == 'game':
                for key, rects in ref.items():
                    if key in ('.app', '.page-rule'):
                        continue
                    for i, rect in enumerate(rects):
                        value = metrics(a, b, region(rect, a.shape, crop))
                        if value:
                            boxes[f'{key}:{i}'] = value
            checks[name] = dict(**result, recorded=recorded[name], error=error,
                                web_sha256=digest(web), game_sha256=digest(game), regions=boxes)
        low = min(checks, key=lambda k: checks[k]['ssim'])
        print(variant, len(checks), low, checks[low]['ssim'], 'max error', max(x['error'] for x in checks.values()))
    return evidence


def compare(root, output, prior):
    index = load(root/'reference/index.json')['cases']
    names = {f'settings-{w}-{s}' for w in (*SIZES, 513, 1187) for s in ('on', 'off')}
    if set(index) != names or {p.stem for p in output.glob('*.png')} != names:
        raise ValueError('Expected exactly twelve cases')
    results = {}
    for name in sorted(index):
        data = index[name]
        ref, candidate = (d/(name+'.png') for d in (root/'reference', output))
        a, b = rgb(ref), rgb(candidate)
        clip = data['clip']
        h, w = a.shape[:2]
        if (h, w) != (clip['height'], clip['width']):
            raise ValueError(clip)
        boxes = {}
        for key, r in data['nodes'].items():
            m = metrics(a, b, region([r[k] for k in ('x', 'y', 'w', 'h')], a.shape))
            if m:
                boxes[key] = m
        result = metrics(a, b, (0, 0, w, h))
        row = results[name] = dict(**result, regions=boxes, html_sha256=digest(ref), native_sha256=digest(candidate))
        if name.endswith('-off') and prior and int(name.split('-')[1]) in SIZES:
            old = name.removesuffix('-off')+'.png'
            x, y = clip['x'], clip['y']
            old_ref = rgb(prior/'web'/old)[y:y+h, x:x+w]
            old_game = rgb(prior/'game'/old)[y:y+h, x:x+w]
            row['identical_reference'] = bool(np.array_equal(old_ref, a))
            row['reference_drift'] = metrics(old_ref, a, (0, 0, w, h))
            row['native_against_historical_web'] = metrics(old_ref, b, (0, 0, w, h))
            row['historical_same_region'] = metrics(old_ref, old_game, (0, 0, w, h))
        print(name, 'SSIM %.5f MAE %.3f' % (result['ssim'], result['mae']), 'card %.5f switch %.5f' %
              (boxes['card']['ssim'], boxes['control3']['ssim']), row.get('identical_reference', ''))
    for width in (*SIZES, 513, 1187):
        pair = [f'settings-{width}-{state}' for state in ('off', 'on')]
        if index[pair[0]]['clip'] != index[pair[1]]['clip']:
            raise ValueError('State comparison requires the same visible crop')
        for kind in (root/'reference', output):
            off, on = (rgb(kind/(n+'.png')) for n in pair)
            x,y,r,d = results[pair[0]]['regions']['control3']['xyxy']
            if np.array_equal(off[y:d,x:r], on[y:d,x:r]):
                raise ValueError(f'{kind} toggle did not change at {width}')
    return results


if __name__ == '__main__':
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument('--history', type=Path, help='Framefolio/docs/evidence/atom-ui')
    args.add_argument('--capture', type=Path, help='Development export directory')
    args.add_argument('--native', type=Path, help='Native output directory')
    args.add_argument('--out', type=Path, required=True)
    opt = args.parse_args()
    if opt.capture and opt.native:
        scores = compare(opt.capture, opt.native, opt.history)
    elif opt.history and not opt.capture and not opt.native:
        scores = history(opt.history)
    else:
        args.error('Pass --history or both --capture and --native')
    opt.out.write_text(json.dumps(scores, ensure_ascii=False, indent=2)+'\n', encoding='utf8')
