// FF cards-refined adapter. Reads the live layout without adding nodes to the page.
async () => {
  const one = (root, selector) => {
    const found = root.querySelectorAll(selector);
    if (found.length !== 1) throw Error(selector + ': expected one node');
    return found[0];
  };
  const card = one(document, '.settings-card');
  const page = one(document, '.settings-page');
  const sheet = one(document, '.workspace');
  const c = card.getBoundingClientRect(), p = page.getBoundingClientRect();
  // Visible card plus the available shadow margin, clipped to its scrolling ancestor.
  const left = Math.ceil(Math.max(p.left, c.left - 24));
  const top = Math.ceil(Math.max(p.top, c.top - 24));
  const right = Math.floor(Math.min(p.left + page.clientWidth, c.right + 24));
  const bottom = Math.floor(Math.min(p.top + page.clientHeight, c.bottom + 32));
  if (right <= left || bottom <= top || window.devicePixelRatio !== 1)
    throw Error(JSON.stringify({c,p,left,right,top,bottom,dpr:window.devicePixelRatio}));
  const ops = [], nodes = {};
  const ctx = document.createElement('canvas').getContext('2d');
  const px = v => {
    if (!/^-?[\d.]+px$/.test(v) || !Number.isFinite(parseFloat(v))) throw Error('Bad px: ' + v);
    return parseFloat(v);
  };
  const color = value => {
    const parts = /^rgba?\(([\d., ]+)\)$/.exec(value)?.[1].split(',').map(Number);
    if (!parts || ![3,4].includes(parts.length)) throw Error('Unexpected color ' + value);
    return '#' + [...parts.slice(0,3), Math.round((parts[3] ?? 1)*255)]
      .map(v => v.toString(16).padStart(2,'0')).join('');
  };
  const shadows = s => s === 'none' ? [] : s.split(/,\s*(?=rgba?\()/).map(layer => {
    const a = /^(rgba?\([^)]+\)) (.+?)( inset)?$/.exec(layer);
    if (!a) throw Error('Bad shadow: ' + layer);
    const vals = a[2].split(' ').map(px);
    if (vals.length !== 4) throw Error(layer);
    const [dx,dy,blur,spread] = vals;
    return {dx,dy,blur,spread,color:color(a[1]),inset:!!a[3]};
  });
  const rect = r => ({x:r.x-left,y:r.y-top,w:r.width,h:r.height});
  const snap = ({x,y,w,h}) => ({x:Math.round(x),y:Math.round(y),
    w:Math.round(x+w)-Math.round(x),h:Math.round(y+h)-Math.round(y)});
  const mark = (id, el) => nodes[id] = rect(el.getBoundingClientRect());
  const grain = getComputedStyle(card).backgroundImage;
  if (!grain.startsWith('url("data:image/svg+xml,') ||
      !getComputedStyle(sheet).backgroundImage.startsWith(grain.split('")')[0]+'")'))
    throw Error('Expected the original shared SVG paper');
  function box(r, s, tiled=false, radius=null) {
    if (s.opacity !== '1' || s.filter !== 'none') throw Error('Unsupported opacity or filter');
    const border = px(s.borderTopWidth);
    const radiusCss = s.borderTopLeftRadius;
    ops.push({type:'box',...snap(r),fill:color(s.backgroundColor),grain:tiled,
      radius:radius ?? (radiusCss === '50%' ? r.w/2 : px(radiusCss)),
      border,stroke:color(s.borderTopColor),shadows:shadows(s.boxShadow)});
  }
  function label(id, el) {
    const r = mark(id, el), s = getComputedStyle(el), select = el.tagName === 'SELECT';
    const text = select ? el.selectedOptions[0].text : el.textContent;
    const size = px(s.fontSize), weight = Number(s.fontWeight);
    const families = s.fontFamily.split(',').map(t=>t.trim().replaceAll('"',''));
    ctx.font = s.fontWeight + ' ' + s.fontSize + ' ' + s.fontFamily;
    const m = ctx.measureText(text);
    const range = new Range();
    const baseline = Math.round(r.y + (r.h + m.fontBoundingBoxAscent - m.fontBoundingBoxDescent)/2);
    // First font for ASCII, YaHei fallback for CJK. Exact run offsets from DOM Range.
    for (const run of text.matchAll(/[\x00-\x7f]+|[^\x00-\x7f]+/g)) {
      const latin = run[0].charCodeAt(0)<128;
      const family = families[latin ? 0 : 1];
      let x, w;
      if (select) {
        x = r.x + px(s.paddingLeft) + px(s.borderLeftWidth) + ctx.measureText(text.slice(0,run.index)).width;
        w = ctx.measureText(run[0]).width;
      } else {
        range.setStart(el.firstChild,run.index);
        range.setEnd(el.firstChild,run.index+run[0].length);
        if (range.getClientRects().length !== 1) throw Error('Expected a single line: ' + text);
        const bounds = rect(range.getBoundingClientRect());
        x = bounds.x; w = bounds.w;
      }
      if (!family) throw Error('Missing family for ' + text);
      ops.push({type:'text',x,y:r.y,w,h:r.h,text:run[0],family,size,weight,baseline,color:color(s.color)});
    }
  }
  // Uniform-radius op. The 667px case exposes the workspace bottom corners;
  // the rectangular approximation there stays in the comparison.
  box(mark('workspace',sheet),getComputedStyle(sheet),true,0);
  box(mark('card',card),getComputedStyle(card),true);
  const rows = [...card.querySelectorAll('.setting-row')];
  if (rows.length!==5) throw Error('FF setting rows changed');
  rows.forEach((row,i) => {
    const r=mark('row'+i,row), s=getComputedStyle(row);
    if (s.borderBottomStyle==='dashed') {
      const h=px(s.borderBottomWidth);
      ops.push({type:'line',...snap({...r,y:r.y+r.h-h,h}),color:color(s.borderBottomColor),dashed:true});
    } else if (s.borderBottomStyle!=='none') throw Error(s.borderBottomStyle);
    label('label'+i,one(row,'strong'));
    const el=one(row,'.toggle,select,kbd'), style=getComputedStyle(el);
    const b=mark('control'+i,el);
    box(b,style);
    if (el.classList.contains('toggle')) {
      const a=getComputedStyle(el,'::after');
      const matrix=a.transform==='none'?new DOMMatrix():new DOMMatrix(a.transform);
      if (!matrix.is2D || matrix.a!==1 || matrix.d!==1 || matrix.b || matrix.c)
        throw Error('Only translation supported for toggle');
      box({x:b.x+px(a.left)+matrix.e,y:b.y+px(a.top)+matrix.f,w:px(a.width),h:px(a.height)},a);
    } else {
      label('value'+i,el);
      if (el.tagName==='SELECT') {
        const svg=new DOMParser().parseFromString(decodeURIComponent(style.backgroundImage.split(',').slice(1).join(',').split('")')[0]),'image/svg+xml');
        const path=one(svg,'path'), root=svg.documentElement;
        if(path.getAttribute('d')!=='m1 1 5 5 5-5'||path.getAttribute('stroke-width')!=='1.7')
          throw Error('Select arrow changed');
        const w=Number(root.getAttribute('width')),h=Number(root.getAttribute('height'));
        const inset=px(style.backgroundPositionX.match(/- ([\d.]+px)/)[1]);
        ops.push({type:'arrow',x:b.x+b.w-px(style.borderRightWidth)-inset-w,
          y:Math.round(b.y+(b.h-h)/2),w,h,color:path.getAttribute('stroke')+'ff'});
      }
    }
  });
  const img=new Image();
  img.src=grain.match(/^url\("(data:image\/svg\+xml,[^"]+)"\)/)[1];
  await img.decode();
  const tile=document.createElement('canvas');
  tile.width=img.naturalWidth;tile.height=img.naturalHeight;
  if (tile.width!==160 || tile.height!==160) throw Error('Unexpected tile');
  tile.getContext('2d').drawImage(img,0,0);
  return {scene:{width:right-left,height:bottom-top,ops},nodes,
    clip:{x:left,y:top,width:right-left,height:bottom-top},
    tile:tile.toDataURL().split(',')[1],reduced:one(card,'#reduce-motion').checked};
}
