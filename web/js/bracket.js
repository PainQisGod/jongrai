/* Shared data-driven tournament bracket renderer. Match records remain the source of truth. */
(function(){
 const esc=s=>String(s??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
 const done=m=>m&&['finished','completed','forfeit'].includes(String(m.status||'').toLowerCase());
 function render(container,config,matches,teamName,teamVisual,rankings={}){
  if(!container)return;
  if(!config){container.innerHTML='';return}
  const sourceBrackets=Array.isArray(config.brackets)?config.brackets:[];
  const doubleElimination=sourceBrackets.some(bracket=>String(bracket.type||'').toLowerCase()==='double_elimination');
  if(!doubleElimination&&typeof config.image==='string'&&/^\/bracket\/[A-Za-z0-9._/-]+\.(?:png|jpe?g|webp)$/i.test(config.image)){
   const title=esc(config.imageTitle||'Tournament Bracket'),alt=esc(config.imageAlt||config.imageTitle||'Tournament bracket');
   container.innerHTML='<section class="bracket-section bracket-image-section"><header class="bracket-heading"><div><span class="bracket-eyebrow">TOURNAMENT BRACKET</span><h2>'+title+'</h2></div><div class="bracket-image-controls" aria-label="Image zoom controls"><button type="button" data-zoom="out" aria-label="Zoom out">−</button><button type="button" data-zoom="reset">Fit</button><button type="button" data-zoom="in" aria-label="Zoom in">+</button></div></header><div class="bracket-image-viewport" tabindex="0"><img class="bracket-static-image" src="'+esc(config.image)+'" alt="'+alt+'" draggable="false"></div></section>';
   const img=container.querySelector('.bracket-static-image');
   let zoom=1;
   const applyZoom=()=>{img.style.width=(zoom*100)+'%';img.style.maxWidth=zoom===1?'100%':'none'};
   container.querySelectorAll('[data-zoom]').forEach(button=>button.addEventListener('click',()=>{
    const action=button.dataset.zoom;
    zoom=action==='reset'?1:Math.max(1,Math.min(3,zoom+(action==='in'?.25:-.25)));
    applyZoom();
   }));
   return;
  }
  if(!sourceBrackets.length){container.innerHTML='';return}
  const byId=new Map((matches||[]).map(m=>[m.id||m.match_id,m]));
  // Single-elimination event configs may combine their rounds into one Playoffs section.
  // Double elimination is one connected visual bracket with upper/lower lanes.
  let brackets=sourceBrackets;
  if(config.combineSections===true&&!doubleElimination&&sourceBrackets.length>1){
   brackets=[{
    id:'combined-playoffs',name:'Playoffs',type:sourceBrackets[0].type||'Tournament',
    connectors:sourceBrackets.every(bracket=>bracket.connectors!==false),
    rounds:sourceBrackets.flatMap(bracket=>bracket.rounds||[])
   }];
  }
  // Normalize each double-elimination bracket independently. Never merge
  // separate regional brackets into one shared upper/lower grid.
  brackets=brackets.map(bracket=>{
   if(String(bracket.type||'').toLowerCase()!=='double_elimination')return bracket;
   const laneOrder={upper:0,qualifier:0,lower:1,final:2,other:3};
   const laneCounts={upper:0,qualifier:0,lower:0,final:0,other:0};
   const rounds=(bracket.rounds||[]).map((round,roundIndex)=>{
    const hint=(String(round.lane||'')+' '+String(round.name||'')+' '+String(bracket.id||'')+' '+String(bracket.name||'')).toLowerCase();
    let lane=String(round.lane||'').toLowerCase();
    if(!['upper','lower','qualifier','final'].includes(lane)){
     if(/grand\\s*final|\\bfinal\\b/.test(hint)&&!/lower\\s*final|upper\\s*final/.test(hint))lane='final';
     else if(/lower/.test(hint))lane='lower';
     else if(/qualifier|play.?in/.test(hint))lane='qualifier';
     else lane='upper';
    }
    const explicit=Number(round.column);
    return {...round,_lane:lane,_column:explicit>0?explicit:null,_sequence:roundIndex};
   });
   // Infer missing columns within this bracket only.
   rounds.filter(round=>round._lane!=='final').sort((a,b)=>a._sequence-b._sequence).forEach(round=>{
    if(!round._column)round._column=++laneCounts[round._lane];
    else laneCounts[round._lane]=Math.max(laneCounts[round._lane],round._column);
   });
   const lastColumn=Math.max(0,...Object.values(laneCounts));
   rounds.filter(round=>round._lane==='final').forEach((round,index)=>{
    if(!round._column)round._column=lastColumn+index+1;
   });
   rounds.sort((a,b)=>a._column-b._column||(laneOrder[a._lane]??3)-(laneOrder[b._lane]??3)||a._sequence-b._sequence);
   return {...bracket,_doubleElimination:true,rounds};
  });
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
   '<div class="bracket-rounds'+(bracket._doubleElimination?' is-double-elimination':'')+'">'+(bracket.rounds||[]).map((round,index)=>
    '<section class="bracket-round"'+(bracket._doubleElimination?' data-lane="'+esc(round._lane)+'" style="grid-column:'+round._column+';grid-row:'+(round._lane==='lower'?'2':round._lane==='final'?'1 / span 2':'1')+'"':(index===bracket.rounds.length-1?' data-lane="final"':''))+'><div class="bracket-round-heading"><span class="bracket-round-index">'+String(index+1).padStart(2,'0')+'</span><h3>'+esc(round.name||round.id)+'</h3></div><div class="bracket-round-matches">'+(round.matches||[]).map(def=>{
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
  /* A round that holds a placement match (a third-place match: both teams are losers of earlier
     matches) next to its main match (the grand final): the main match is centred between the two
     matches that feed it, level with the semifinals, and the placement match sits below it. */
  const placeMatches=(track,bracket)=>{
   (bracket.rounds||[]).forEach(round=>{
    const defs=round.matches||[];
    const placement=defs.filter(d=>d.team1?.type==='loser'&&d.team2?.type==='loser');
    const main=defs.find(d=>!placement.includes(d)&&[d.team1,d.team2].some(t=>t?.type==='winner'));
    if(!placement.length||!main)return;
    const card=track.querySelector('[data-match="'+CSS.escape(main.match_id)+'"]');if(!card)return;
    const list=card.parentElement;
    list.classList.add('has-placement');
    // only the grand final gets the gold championship frame; the placement match stays a plain card
    card.classList.add('is-championship');
    card.closest('.bracket-round')?.classList.add('has-placement');
    card.style.marginTop='0px';
    const feeders=[main.team1,main.team2].filter(t=>t?.type==='winner')
     .map(t=>track.querySelector('[data-match="'+CSS.escape(t.match_id)+'"]')).filter(Boolean);
    if(!feeders.length)return;
    const middle=feeders.reduce((sum,f)=>{const r=f.getBoundingClientRect();return sum+r.top+r.height/2},0)/feeders.length;
    const top=card.getBoundingClientRect().top;
    card.style.marginTop=Math.max(0,middle-card.offsetHeight/2-top)+'px';
   });
  };
  const draw=()=>{
   container.querySelectorAll('.bracket-rounds').forEach((track,bi)=>{
    const bracket=brackets[bi];
    placeMatches(track,bracket);
    const linked=bracket.connectors!==false;
    track.classList.toggle('has-connectors',linked);   // connectors replace the plain column dividers
    if(!linked){track.querySelector('.bracket-connectors')?.remove();return;}
    const bounds=track.getBoundingClientRect();
    let paths='';
    (bracket.rounds||[]).forEach(round=>(round.matches||[]).forEach(def=>{
     const target=track.querySelector('[data-match="'+CSS.escape(def.match_id)+'"]');if(!target)return;
     ['team1','team2'].forEach(side=>{
      // Lines follow winners only. A loser dropping into the lower bracket often lands in the same or an
      // earlier column, so its line would run backwards across the cards; brackets conventionally leave it out.
      const slot=def[side];if(!slot||slot.type!=='winner')return;
      const source=track.querySelector('[data-match="'+CSS.escape(slot.match_id)+'"]');if(!source)return;
      // Every line looks the same: it leaves the middle of the source card (between its two team rows),
      // runs level, bends a fixed short distance before the next card, and enters that card at the
      // row the team takes there. The winning row is already highlighted on the card itself.
      const rows=source.querySelectorAll('.bracket-side');
      const targetSide=target.querySelectorAll('.bracket-side')[side==='team1'?0:1];
      if(rows.length<2||!targetSide)return;
      const top=rows[0].getBoundingClientRect(),bottom=rows[rows.length-1].getBoundingClientRect();
      const card=source.getBoundingClientRect(),b=targetSide.getBoundingClientRect();
      const x1=card.right-bounds.left+track.scrollLeft,y1=(top.top+bottom.bottom)/2-bounds.top;
      // Stop at the edge of the target's round: the grand final sits in its own gold box, and a line
      // that ran on to the inner card would bend right on that box's border.
      const entry=(target.closest('.bracket-round')||target).getBoundingClientRect().left;
      const x2=Math.min(entry,b.left)-bounds.left+track.scrollLeft,y2=b.top+b.height/2-bounds.top;
      if(x2<=x1)return;   // never draw a line backwards (target not to the right of its source)
      const bend=x2-Math.min((x2-x1)/2,18);
      paths+='<path class="bracket-path-winner" d="M '+x1+' '+y1+' H '+bend+' V '+y2+' H '+x2+'"/>';
     });
    }));
    let svg=track.querySelector('.bracket-connectors');
    if(!svg){svg=document.createElementNS('http://www.w3.org/2000/svg','svg');svg.setAttribute('class','bracket-connectors');track.prepend(svg)}
    svg.setAttribute('width',track.scrollWidth);svg.setAttribute('height',track.clientHeight);svg.setAttribute('viewBox','0 0 '+track.scrollWidth+' '+track.clientHeight);
    svg.innerHTML=paths;
   });
  };
  requestAnimationFrame(draw);
  // One size watcher per container, always calling the drawing code of the bracket shown now. It used to
  // keep the first render's code, so after switching event or season (or opening the Bracket tab after
  // choosing one) it redrew a bracket no longer on screen and the lines disappeared.
  container._bracketDraw=draw;
  if(!container._bracketResize){container._bracketResize=new ResizeObserver(()=>requestAnimationFrame(()=>container._bracketDraw&&container._bracketDraw()));container._bracketResize.observe(container)}
  container.querySelectorAll('.bracket-rounds').forEach(track=>track.addEventListener('scroll',()=>requestAnimationFrame(draw),{passive:true}));
 }
 window.JongraiBracket={render};
})();