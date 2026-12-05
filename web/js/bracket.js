/* Shared data-driven tournament bracket renderer. Match records remain the source of truth. */
(function(){
 const esc=s=>String(s??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
 const done=m=>m&&['finished','completed','forfeit'].includes(String(m.status||'').toLowerCase());
 function render(container,config,matches,teamName,teamVisual,rankings={}){
  if(!container)return;
  if(!config||!Array.isArray(config.brackets)||!config.brackets.length){container.innerHTML='';return}
  const byId=new Map((matches||[]).map(m=>[m.id||m.match_id,m]));
  const definitions=new Map();(config.brackets||[]).forEach(b=>(b.rounds||[]).forEach(r=>(r.matches||[]).forEach(m=>definitions.set(m.match_id,m))));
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
  container.innerHTML=config.brackets.map(bracket=>
   '<section class="bracket-section"><header class="bracket-heading"><div><span class="bracket-eyebrow">TOURNAMENT BRACKET</span><h2>'+esc(bracket.name||bracket.id)+'</h2></div><span class="bracket-format">'+esc(bracket.type||'Tournament').replaceAll('_',' ')+'</span></header>'+
   '<div class="bracket-rounds">'+(bracket.rounds||[]).map((round,index)=>
    '<section class="bracket-round"><div class="bracket-round-heading"><span class="bracket-round-index">'+String(index+1).padStart(2,'0')+'</span><h3>'+esc(round.name||round.id)+'</h3></div><div class="bracket-round-matches">'+(round.matches||[]).map(def=>{
     const m=byId.get(def.match_id),finished=done(m),a=Number(m?.team1Score??m?.team1_score),b=Number(m?.team2Score??m?.team2_score);
     const hasScore=finished&&Number.isFinite(a)&&Number.isFinite(b),firstWon=hasScore&&a>b,secondWon=hasScore&&b>a;
     const status=String(m?.status||'scheduled').toLowerCase(),statusText=finished?'COMPLETED':status==='live'?'LIVE':'UPCOMING';
     return '<article class="bracket-match'+(finished?' is-complete':'')+'" data-match="'+esc(def.match_id)+'">'+
      '<div class="bracket-match-top"><span>'+esc(statusText)+'</span></div>'+
      participant(def.team1,hasScore?a:null,firstWon,secondWon)+
      participant(def.team2,hasScore?b:null,secondWon,firstWon)+
     '</article>';
    }).join('')+'</div></section>').join('')+'</div></section>'
  ).join('');
 }
 window.JongraiBracket={render};
})();