/* Shared data-driven tournament bracket renderer. Match records remain the source of truth. */
(function(){
 const esc=s=>String(s??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
 const done=m=>m&&['finished','completed','forfeit'].includes(String(m.status||'').toLowerCase());
 function render(container,config,matches,teamName,teamVisual,rankings={}){
  if(!container)return;
  if(!config){container.innerHTML='';return}
  if(typeof config.image==='string'&&/^\\/bracket\\/[A-Za-z0-9._/-]+\\.(?:png|jpe?g|webp)$/i.test(config.image)){
   const title=esc(config.imageTitle||'Tournament Bracket'),alt=esc(config.imageAlt||config.imageTitle||'Tournament bracket');
   container.innerHTML='<section class="bracket-section bracket-image-section"><header class="bracket-heading"><div><span class="bracket-eyebrow">TOURNAMENT BRACKET</span><h2>'+title+'</h2></div><div class="bracket-image-controls" aria-label="Image zoom controls"><button type="button" data-zoom="out" aria-label="Zoom out">−</button><button type="button" data-zoom="reset">Fit</button><button type="button" data-zoom="in" aria-label="Zoom in">+</button></div></header><div class="bracket-image-viewport" tabindex="0"><img class="bracket-static-image" src="'+esc(config.image)+'" alt="'+alt+'" draggable="false"></div></section>';
   const viewport=container.querySelector('.bracket-image-viewport'),img=container.querySelector('.bracket-static-image');
   let zoom=1;
   const applyZoom=()=>{img.style.width=(zoom*100)+'%';img.style.maxWidth=zoom===1?'100%':'none'};
   container.querySelectorAll('[data-zoom]').forEach(button=>button.addEventListener('click',()=>{
    const action=button.dataset.zoom;
    zoom=action==='reset'?1:Math.max(1,Math.min(3,zoom+(action==='in'?.25:-.25)));
    applyZoom();
   }));
   return;
  }
  if(!Array.isArray(config.brackets)||!config.brackets.length){container.innerHTML='';return}
  const byId=new Map((matches||[]).map(m=>[m.id||m.match_id,m]));
  const sourceBrackets=config.brackets;
  const doubleElimination=sourceBrackets.some(bracket=>String(bracket.type||'').toLowerCase()==='double_elimination');
  // Single-elimination event configs may combine their rounds into one Playoffs section.
  // Double elimination must retain its upper/lower/final lanes instead of flattening them.
  let brackets=sourceBrackets;
  if(config.combineSections===true&&!doubleElimination&&sourceBrackets.length>1){
   brackets=[{
    id:'combined-playoffs',name:'Playoffs',type:sourceBrackets[0].type||'Tournament',
    connectors:false,
    rounds:sourceBrackets.flatMap(bracket=>bracket.rounds||[])
   }];
  }
  if(doubleElimination){
   brackets=sourceBrackets.flatMap(bracket=>{
    const rounds=bracket.rounds||[];
    if(!rounds.some(round=>round.lane))return [{...bracket,connectors:bracket.connectors!==false}];
    const lanes={upper:[],lower:[],final:[],other:[]};
    rounds.forEach((round,index)=>{
     const lane=String(round.lane||'').toLowerCase();
     const target=lane==='qualifier'||lane==='upper'?'upper':lane==='lower'?'lower':lane==='final'?'final':'other';
     lanes[target].push({...round,_order:index});
    });
    const groups=[];
    [['upper','Upper Bracket'],['lower','Lower Bracket'],['final','Grand Final'],['other',bracket.name||'Other Stages']].forEach(([key,name])=>{
     if(!lanes[key].length)return;
     const ordered=lanes[key].sort((a,b)=>(Number(a.column)||a._order+1)-(Number(b.column)||b._order+1)||a._order-b._order)
      .map(({_order,...round})=>round);
     groups.push({id:bracket.id+'-'+key,name,type:bracket.type,connectors:bracket.connectors!==false,rounds:ordered});
    });
    return groups;
   });
  }
  const definitions=new Map();brackets.forEach(b=>(b.rounds||[]).forEach(r=>(r.matches||[]).forEach(m=>definitions.set(m.match_id,m))));
  const resolve=(slot,seen=new Set())=>{
   if(!slot)return null;
   if(slot.type==='bye')return {bye:true,resolved:true,id:''};
   if(slot.type==='team')return {id:slot.id,resolved:true};
   if(slot.type==='group_rank'){const list=rankings[slot.group_id]||[];return list[slot.rank-1]?{id:list[slot.rank-1],resolved:true}:null}
   if(slot.type==='winner'||slot.type==='loser'){
    if(seen.has(slot.match_id))return null;
    const m=byId.get(slot.match_id);
    if(!done(m)){
     const upstream=definitions.get(slot.match_id);if(!upstream)return null;
     const nextSeen=new Set(seen);nextSeen.add(slot.match_id);
     const a=resolve(upstream.team1,nextSeen),b=resolve(upstream.team2,nextSeen);
     if(a?.bye&&b?.resolved)return slot.type==='winner'?b:a;
     if(b?.bye&&a?.resolved)return slot.type==='winner'?a:b;
     return null;
    }
    const a=Number(m.team1Score??m.team1_score),b=Number(m.team2Score??m.team2_score);
    if(!Number.isFinite(a)||!Number.isFinite(b)||a===b)return null;
    const first=a>b,winner=slot.type==='winner';
    return {id:(first===winner)?(m.team1Id||m.team1_id):(m.team2Id||m.team2_id),resolved:true};
   }
   return null;
  };
  const participant=(slot,score,isWinner,isLoser)=>{
   const p=resolve(slot);
   let label=p?.bye?'BYE':p?(teamName(p.id)||p.id||'TBD'):'To be determined';
   const visual=p&&!p.bye&&teamVisual?teamVisual(p.id):'';
   return '<div class="bracket-side '+(isWinner?'is-winner':isLoser?'is-loser':'')+'"><span class="bracket-participant">'+visual+'<b>'+esc(label)+'</b></span><strong>'+((score!==null&&score!==undefined)?esc(score):'–')+'</strong></div>';
  };
  container.innerHTML=brackets.map(bracket=>
   '<section class="bracket-section"><header class="bracket-heading"><div><span class="bracket-eyebrow">TOURNAMENT BRACKET</span><h2>'+esc(bracket.name||bracket.id)+'</h2></div><span class="bracket-format">'+esc(bracket.type||'Tournament').replaceAll('_',' ')+'</span></header>'+
   '<div class="bracket-rounds">'+(bracket.rounds||[]).map((round,index)=>
    '<section class="bracket-round"><div class="bracket-round-heading"><span class="bracket-round-index">'+String(index+1).padStart(2,'0')+'</span><h3>'+esc(round.name||round.id)+'</h3></div><div class="bracket-round-matches">'+(round.matches||[]).map(def=>{
     const m=byId.get(def.match_id),finished=done(m),a=Number(m?.team1Score??m?.team1_score),b=Number(m?.team2Score??m?.team2_score);
     const hasScore=finished&&Number.isFinite(a)&&Number.isFinite(b),firstWon=hasScore&&a>b,secondWon=hasScore&&b>a;
     const status=String(m?.status||'scheduled').toLowerCase(),statusText=finished?'COMPLETED':status==='live'?'LIVE':'UPCOMING';
     return '<article class="bracket-match'+(finished?' is-complete':'')+'" data-match="'+esc(def.match_id)+'">'+
      '<div class="bracket-match-top"><span class="bracket-match-label">'+esc(def.label||'')+'</span><span>'+esc(statusText)+'</span></div>'+
      participant(def.team1,hasScore?a:null,firstWon,secondWon)+
      participant(def.team2,hasScore?b:null,secondWon,firstWon)+
     '</article>';
    }).join('')+'</div></section>').join('')+'</div></section>'
  ).join('');
  container.querySelectorAll('.bracket-rounds').forEach(track=>{track.scrollLeft=0});
  const draw=()=>{
   container.querySelectorAll('.bracket-rounds').forEach((track,bi)=>{
    const bracket=brackets[bi];
    if(bracket.connectors===false){track.querySelector('.bracket-connectors')?.remove();return;}
    const bounds=track.getBoundingClientRect();
    let paths='';
    (bracket.rounds||[]).forEach(round=>(round.matches||[]).forEach(def=>{
     const target=track.querySelector('[data-match="'+CSS.escape(def.match_id)+'"]');if(!target)return;
     ['team1','team2'].forEach(side=>{
      const slot=def[side];if(!slot||!['winner','loser'].includes(slot.type))return;
      const source=track.querySelector('[data-match="'+CSS.escape(slot.match_id)+'"]');if(!source)return;
      const sourceMatch=byId.get(slot.match_id);
      const sa=Number(sourceMatch?.team1Score??sourceMatch?.team1_score),sb=Number(sourceMatch?.team2Score??sourceMatch?.team2_score);
      const hasResult=done(sourceMatch)&&Number.isFinite(sa)&&Number.isFinite(sb)&&sa!==sb;
      let sourceSide=source;
      if(hasResult){
       const firstWon=sa>sb,sourceRow=(slot.type==='winner'?(firstWon?0:1):(firstWon?1:0));
       sourceSide=source.querySelectorAll('.bracket-side')[sourceRow];
      }
      const targetRow=side==='team1'?0:1;
      const targetSide=target.querySelectorAll('.bracket-side')[targetRow];
      if(!sourceSide||!targetSide)return;
      const a=sourceSide.getBoundingClientRect(),b=targetSide.getBoundingClientRect();
      const x1=a.right-bounds.left+track.scrollLeft,y1=a.top+a.height/2-bounds.top;
      const x2=b.left-bounds.left+track.scrollLeft,y2=b.top+b.height/2-bounds.top;
      const outcome=slot.type==='winner'?'winner':'loser';
      const gap=x2-x1;
      const lane=x1+gap*(outcome==='winner'?.38:.68);
      paths+='<path class="bracket-path-'+outcome+'" d="M '+x1+' '+y1+' H '+lane+' V '+y2+' H '+x2+'"/>';
     });
    }));
    let svg=track.querySelector('.bracket-connectors');
    if(!svg){svg=document.createElementNS('http://www.w3.org/2000/svg','svg');svg.setAttribute('class','bracket-connectors');track.prepend(svg)}
    svg.setAttribute('width',track.scrollWidth);svg.setAttribute('height',track.clientHeight);svg.setAttribute('viewBox','0 0 '+track.scrollWidth+' '+track.clientHeight);
    svg.innerHTML=paths;
   });
  };
  requestAnimationFrame(draw);
  if(!container._bracketResize){container._bracketResize=new ResizeObserver(()=>requestAnimationFrame(draw));container._bracketResize.observe(container)}
  container.querySelectorAll('.bracket-rounds').forEach(track=>track.addEventListener('scroll',()=>requestAnimationFrame(draw),{passive:true}));
 }
 window.JongraiBracket={render};
})();