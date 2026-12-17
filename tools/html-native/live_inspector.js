// In a trusted draft's DevTools console, evaluate this file to start. Escape removes the overlay.
// No network requests, form data, text content, stylesheet mutations or automatic storage.
(() => {
  const key = Symbol.for('atomlib.draft-inspector');
  window[key]?.stop();
  const host = document.createElement('div');
  host.style.cssText = 'position:fixed;inset:0;z-index:2147483647;pointer-events:none;contain:strict';
  const shadow = host.attachShadow({mode:'closed'});
  const border = document.createElement('div');
  const label = document.createElement('pre');
  border.style.cssText = 'position:absolute;outline:1px solid #f95687';
  label.style.cssText = 'position:absolute;margin:0;background:#121b28f5;color:#eef9ff;padding:10px;font:12px/1.45 monospace;white-space:pre-wrap;max-width:min(410px,80vw);overflow-wrap:anywhere';
  shadow.append(border,label);
  document.documentElement.append(host);
  let x = 0, y = 0, id = 0, frozen = false;
  const targets = new Map();
  const describe = e => e.getAttribute('data-atom-role') || e.id || e.localName + [...e.classList].map(s=>'.'+s).join('');
  const pixels = e => {
    const r=e.getBoundingClientRect(), d=devicePixelRatio;
    return [r.x*d,r.y*d,r.width*d,r.height*d];
  };
  function snapshot() {
    const boxes = Object.create(null);
    for (const [node, name] of targets) {
      if (node.isConnected) (boxes[name] ??= []).push(pixels(node));
    }
    return boxes;
  }
  // Computed values only. Java fragments contain validated numbers and fixed class names.
  function recipe(e, name) {
    const s=getComputedStyle(e), warnings=[];
    const number=(v,unit='')=>{
      if(!v.endsWith(unit))throw Error('expected '+unit);
      const n=parseFloat(v);
      if(!Number.isFinite(n) || Number(v.slice(0,v.length-unit.length))!==n)throw Error('invalid number');
      return n;
    };
    const px=v=>number(v,'px')+'f';
    const color=v=>{
      const m=/^rgba?\(([\d., ]+)\)$/.exec(v);
      if(!m)throw Error('requires sRGB');
      const parts=m[1].split(',').map(x=>number(x.trim()));
      if(![3,4].includes(parts.length))throw Error('invalid color');
      const bytes=[Math.round((parts[3]??1)*255),...parts.slice(0,3)];
      if(!bytes.every(n=>Number.isInteger(n)&&n>=0&&n<=255))throw Error('invalid channel');
      return '0x'+bytes.map(n=>n.toString(16).padStart(2,'0')).join('');
    };
    const list=v=>v.split(/,\s*(?![^()]*\))/);
    function fill(){
      if(s.backgroundImage==='none')return 'new Solid('+color(s.backgroundColor)+')';
      const gradient=/^linear-gradient\((.*)\)$/.exec(s.backgroundImage);
      if(!gradient)throw Error('texture or multiple layers');
      if(s.backgroundOrigin!=='border-box' && (s.backgroundOrigin!=='padding-box' ||
          ['Top','Right','Bottom','Left'].some(side=>s['border'+side+'Width']!=='0px')))
        throw Error('gradient origin differs from border box');
      const stops=list(gradient[1]);
      const angle=stops[0].endsWith('deg')?number(stops.shift(),'deg'):180;
      const values=stops.map((stop,i)=>{
        const m=/^(rgba?\([^)]+\))(?: ([\d.]+%))?$/.exec(stop);
        if(!m || (!m[2] && i!==0 && i!==stops.length-1))throw Error('unsupported gradient stop');
        const offset=m[2]?number(m[2],'%')/100:(i===0?0:1);
        if(offset>1)throw Error('gradient outside bounds');
        const argb=color(m[1]);
        if(!argb.startsWith('0xff'))throw Error('translucent gradient needs separate background');
        return {offset,argb};
      });
      if(values.some((v,i)=>i && values[i-1].offset>v.offset))throw Error('nonmonotonic stops');
      const java=values.map(v=>'new Stop('+v.offset+'f,'+v.argb+')');
      return 'new LinearGradient('+angle+'f,java.util.List.of('+java.join(',')+'))';
    }
    function border(){
      const sides=['Top','Right','Bottom','Left'].map(side=>{
        const key='border'+side;
        if(s[key+'Width']==='0px')return 'Border.NONE';
        if(s[key+'Style']!=='solid')throw Error('non-solid border');
        return 'new Border('+px(s[key+'Width'])+','+color(s[key+'Color'])+')';
      });
      if(new Set(sides).size!==1)throw Error('different sides');
      return sides[0];
    }
    function shadows(){
      const result=s.boxShadow==='none'?[]:list(s.boxShadow).map(item=>{
        const m=/^(rgba?\([^)]+\)) (.+?)( inset)?$/.exec(item);
        if(!m)throw Error('unsupported shadow');
        const lengths=m[2].split(' ').map(px);
        if(lengths.length!==4)throw Error('expected four lengths');
        return 'new Shadow('+[...lengths,color(m[1]),!!m[3]].join(',')+')';
      });
      return 'java.util.List.of('+result.join(',')+')';
    }
    const part=(key,fn)=>{
      try{return fn();}catch(err){warnings.push(key+': '+err.message);return null;}
    };
    const parts={
      fill:part('background',fill),
      corners:part('corners',()=> 'new Corners('+['TopLeft','TopRight','BottomRight','BottomLeft']
        .map(side=>px(s['border'+side+'Radius'])).join(',')+')'),
      border:part('border',border),
      shadows:part('shadows',shadows)
    };
    if(s.opacity!=='1'||s.transform!=='none'||s.filter!=='none'||s.mixBlendMode!=='normal')
      warnings.push('apply group opacity, transform, filter or blending separately');
    if(s.backgroundClip!=='border-box'||s.backgroundSize!=='auto'||s.backgroundPosition!=='0% 0%')
      warnings.push('check background bounds and positioning separately');
    const curves={ease:[.25,.1,.25,1],linear:[0,0,1,1],'ease-in':[.42,0,1,1],
      'ease-out':[0,0,.58,1],'ease-in-out':[.42,0,.58,1]};
    const at=(value,i)=>{const items=list(value);return items[i%items.length];};
    const transitions=list(s.transitionProperty).map((property,i)=>{
      const easing=at(s.transitionTimingFunction,i);
      const curve=part('timing',()=>{
        const m=/^cubic-bezier\((.*)\)$/.exec(easing);
        const points=m?list(m[1]).map(x=>number(x)):curves[easing];
        if(points?.length!==4)throw Error('unsupported '+easing);
        return 'new CubicBezier('+points.join(',')+')';
      });
      return {property,duration:at(s.transitionDuration,i),delay:at(s.transitionDelay,i),curve};
    });
    const values=Object.values(parts);
    return {name,cssSize:[s.width,s.height],parts,warnings,transitions,
      surface:values.includes(null)?null:'new SurfaceStyle('+values.join(',')+')'};
  }
  function recipes(){
    return [...targets].filter(([e])=>e.isConnected).map(([e,name])=>recipe(e,name));
  }
  function pick(x,y) {
    const node=document.elementFromPoint(x,y);
    return node?.closest('[data-atom-role],button,input,select,textarea,[role],a,label') || node;
  }
  function paint() {
    if (!host.isConnected) { stop(); return; }
    const e=pick(x,y);
    if (e && !frozen) {
      const s=getComputedStyle(e),r=e.getBoundingClientRect();
      Object.assign(border.style,{left:r.x+'px',top:r.y+'px',width:r.width+'px',height:r.height+'px'});
      const anim=e.getAnimations().map(a => {
        const t=a.effect?.getComputedTiming();
        return [a.transitionProperty || a.animationName || 'WAAPI',t?.duration+'ms',t?.easing].join(' ');
      });
      const txt=[describe(e)+(targets.has(e)?' ✓':''), 'px   '+pixels(e).map(n=>n.toFixed(2)).join('  '),
        'box  '+s.display+'   gap '+s.gap+'   padding '+s.padding, 'font '+s.fontSize+' '+s.fontWeight+' '+s.fontFamily,
        'fill '+s.backgroundColor+'   radius '+s.borderRadius,'shadow '+s.boxShadow, 'transform '+s.transform,
        ...anim, 'Alt+单击 标记区域   Alt+F 暂停   Esc 退出'].join('\n');
      if (label.textContent!==txt) label.textContent=txt;
      label.style.left=(x>innerWidth/2?8:Math.max(8,innerWidth-label.offsetWidth-8))+'px';
      label.style.top=(y>innerHeight/2?8:Math.max(8,innerHeight-label.offsetHeight-8))+'px';
    }
    id=requestAnimationFrame(paint);
  }
  function pointer(e){x=e.clientX;y=e.clientY;}
  function mark(e){
    if(!e.altKey || frozen)return;
    const node=pick(e.clientX,e.clientY);
    if(!node)return;
    e.preventDefault();e.stopImmediatePropagation();
    if(targets.has(node))targets.delete(node);else targets.set(node,describe(node));
  }
  function keyboard(e){
    if(e.key==='Escape'){e.preventDefault();e.stopImmediatePropagation();stop();}
    else if(e.altKey && e.code==='KeyF'){e.preventDefault();frozen=!frozen;}
  }
  function stop(){
    cancelAnimationFrame(id);host.remove();
    window.removeEventListener('pointermove',pointer,true);
    window.removeEventListener('click',mark,true);
    window.removeEventListener('keydown',keyboard,true);
    if(window[key]?.stop===stop)delete window[key];
    targets.clear();
  }
  window.addEventListener('pointermove',pointer,true);
  window.addEventListener('click',mark,true);
  window.addEventListener('keydown',keyboard,true);
  window[key]={snapshot,recipes,stop};
  paint();
  return window[key];
})();
