// Adapter for the outgoing FF gallery. Source assets and DOM geometry only.
clip => {
  const q = s => document.querySelector(s);
  const cs = (s,p) => getComputedStyle(q(s),p);
  const px = parseFloat, ops=[];
  const clear='#00000000', push=o=>ops.push(o);
  const rgb = s => {
    const c=s.match(/[\d.]+/g).map(Number);
    return '#'+[...c.slice(0,3),Math.round((c[3]??1)*255)].map(n=>n.toString(16).padStart(2,'0')).join('');
  };
  const rect = s => {
    const r=q(s).getBoundingClientRect();
    return {x:r.x-clip.x,y:r.y-clip.y,w:r.width,h:r.height};
  };
  const snap = ({x,y,w,h})=>({x:Math.round(x),y:Math.round(y),w:Math.round(x+w)-Math.round(x),h:Math.round(y+h)-Math.round(y)});
  const shadow = s => s==='none'?[]:s.split(/,\s*(?=rgb)/).map(layer=>{
    const a=layer.match(/^(rgba?\([^)]+\)) (.+?)( inset)?$/);
    const [dx,dy,blur,spread]=a[2].split(' ').map(px);
    return {dx,dy,blur,spread,color:rgb(a[1]),inset:!!a[3]};
  });
  function box(r,s,extra={}) {
    push({type:'box',...r,fill:rgb(s.backgroundColor),grain:false,radius:px(s.borderTopLeftRadius),
          border:px(s.borderTopWidth),stroke:rgb(s.borderTopColor),shadows:shadow(s.boxShadow),...extra});
  }
  const line=(x,y,w,h,color,dashed=false)=>push({type:'line',x,y,w,h,dashed,color});
  const gradient=(r,angle,colors,stops)=>push({type:'gradient',...r,angle,colors,stops});
  function path(x,y,svg,stroke,border,fill=clear,scale=1) {
    push({type:'path',x,y,scale,svg,stroke,border,fill});
  }
  function text(r,s,value,family='Microsoft YaHei',color=rgb(s.color)) {
    const size=px(s.fontSize),weight=Number(s.fontWeight);
    if (!size) return;
    const ctx=document.createElement('canvas').getContext('2d');
    ctx.font=s.fontWeight+' '+s.fontSize+' '+s.fontFamily;
    const m=ctx.measureText(value);
    const baseline=Math.round(r.y+(r.h+m.fontBoundingBoxAscent-m.fontBoundingBoxDescent)/2);
    push({type:'text',...r,text:value,family,size,weight,baseline,color});
  }
  const rot=(x,y,angle)=>push({type:'rotate',x,y,angle});
  const pop=()=>push({type:'pop'});
  // Recover pre-transform child centres without removing any transform or changing the DOM.
  function group(selector) {
    const s=cs(selector), b=rect(selector), w=px(s.width),h=px(s.height);
    const m=new DOMMatrix(s.transform),[ox,oy]=s.transformOrigin.split(' ').map(px);
    const center=m.transformPoint({x:w/2-ox,y:h/2-oy});
    const x=b.x+b.w/2-center.x,y=b.y+b.h/2-center.y;
    rot(x,y,Math.atan2(m.b,m.a)*180/Math.PI);
    return child=>{
      const s=cs(child),b=rect(child);
      const v=m.inverse().transformPoint({x:b.x+b.w/2-x,y:b.y+b.h/2-y});
      return snap({x:x+v.x-px(s.width)/2,y:y+v.y-px(s.height)/2,w:px(s.width),h:px(s.height)});
    };
  }
  const back=rect('.workspace');
  const page=rect('.gallery-page');
  box(page,cs('.workspace'),{grain:true,radius:0,shadows:[]});
  const search=rect('.search');
  box(search,cs('.search'));
  text(rect('#search'),cs('#search'),q('#search').placeholder,'Microsoft YaHei',rgb(cs('#search','::placeholder').color));
  const lens=rect('.search svg');
  path(lens.x,lens.y+(lens.h-lens.w)/2,'M18 10A8 8 0 1 0 2 10A8 8 0 1 0 18 10M16 16l6 6','#646b5eff',1.7,clear,lens.w/24);
  const sel=rect('#sort');
  box(sel,cs('#sort'));
  const label=rect('.sort-label');
  text(label,cs('.sort-label'),'排序');
  text({...sel,x:sel.x+11},cs('#sort'),q('#sort').selectedOptions[0].text);
  push({type:'arrow',x:sel.x+sel.w-25,y:sel.y+sel.h/2-4,w:12,h:8,color:'#536b51ff'});
  const count=rect('#photo-count');
  text(count,cs('#photo-count'),q('#photo-count').innerText);
  const add=rect('.import-button');
  box(add,cs('.import-button'));
  gradient({x:add.x+2,y:add.y+2,w:add.w-4,h:add.h-3},180,['#fffef8ff','#f1ebdcff'],[0,1]);
  const plus=rect('.import-button svg');
  path(plus.x,plus.y,'M12 5V19M5 12H19','#394d36ff',1.7,clear,plus.w/24);
  text({...add,x:plus.x+plus.w+8},cs('.import-button'),'放入照片');
  const spread=rect('.spread'), paper=cs('.spread');
  if(paper.backgroundImage!=='none'){
    line(spread.x,spread.y,spread.w,spread.h,rgb(paper.backgroundColor));
    gradient(spread,180,['#cbbc9e1c',clear],[0,.06]);
    gradient(spread,90,['#957c5010',clear,clear,'#94774909','#8b714723','#59452b61','#fffdf6ff','#cdbfa34d',clear,clear,'#957c5012'],
      [0,.03,.46,.48,.4965,.4996,.5013,.5046,.54,.97,1]);
  }
  line(spread.x,spread.y,spread.w,1,rgb(paper.borderTopColor));
  const photo=group('.photo-card'), card=photo('.photo-card');
  box(card,cs('.photo-card'));
  push({type:'photo',...photo('.photo-card canvas')});
  const title=photo('.photo-meta strong'), date=photo('.photo-meta span');
  text(title,cs('.photo-meta strong'),q('.photo-meta strong').textContent,'SimSun');
  text(date,cs('.photo-meta span'),q('.photo-meta span').textContent,'Consolas');
  const tape=cs('.photo-card','::after');
  const tr=snap({x:card.x+1+px(tape.left),y:card.y+1+px(tape.top),w:px(tape.width),h:px(tape.height)});
  rot(tr.x+tr.w/2,tr.y+tr.h/2,-2);
  box(tr,tape,{grain:true,border:0});
  for(let x=0;x<tr.w;x+=5)line(tr.x+x,tr.y,1,tr.h,'#ffffff35');
  for(const y of [tr.y,tr.y+tr.h-1])line(tr.x,y,tr.w,1,'#7f94675e');
  pop();pop();
  const tile=group('.import-tile'), r=tile('.import-tile'), st=cs('.import-tile');
  gradient(r,150,['#eae5d36b','#f6f2e5be'],[0,1]);
  box(r,st,{grain:true,border:0});
  for(const y of [r.y,r.y+r.h-1])line(r.x,y,r.w,1,'#a8a18aff',true);
  for(const x of [r.x,r.x+r.w-1])for(let i=0;i<r.h-3;i+=5)line(x,r.y+i,1,3,'#a8a18aff');
  path(r.x+16,r.y+16,'M0 20V0H20','#bcb79fff',1);
  const icon=tile('.import-tile svg'), ratio=Math.min(icon.w/60,icon.h/52);
  const ix=icon.x+(icon.w-60*ratio)/2,iy=icon.y+(icon.h-52*ratio)/2;
  function svg(node) {
    const m=node.hasAttribute("transform");
    if(m && node.tagName==='g') {
      const a=node.getAttribute('transform').match(/-?[\d.]+/g).map(Number);
      rot(ix+ratio*a[1],iy+ratio*a[2],a[0]);
    }
    const n=k=>Number(node.getAttribute(k));
    let d=node.getAttribute('d');
    if(node.tagName==='circle') d='M'+(n('cx')-n('r'))+' '+n('cy')+'a'+n('r')+' '+n('r')+' 0 1 0 '+(2*n('r'))+' 0a'+n('r')+' '+n('r')+' 0 1 0 '+(-2*n('r'))+' 0Z';
    if(node.tagName==='rect') d='M'+n('x')+' '+n('y')+'h'+n('width')+'v'+n('height')+'h-'+n('width')+'Z';
    const style=getComputedStyle(node);
    if(d)path(ix,iy,d,rgb(style.stroke),px(style.strokeWidth),style.fill==='none'?clear:rgb(style.fill),ratio);
    [...node.children].forEach(svg);
    if(m && node.tagName==='g')pop();
  }
  [...q('.import-tile svg').children].forEach(svg);
  text(tile('.import-tile span'),cs('.import-tile span'),'放入照片');
  pop();
  return {ops,left:back.x,pageWidth:back.w,edgeWidth:96,
    edgeColors:[clear,'#a18d661a','#fff9e9a6','#a99a7970','#5d47232e',clear],
    edgeStops:[0,.32,.48,.50,.51,.88]};
}
