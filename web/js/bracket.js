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
   if(slot.type==='group_rank'){
    const list=rankings[slot.group_id]||[];
    return list[slot.rank-1]?{id:list[slot.rank-1],resolved:true}:null;
   }
   if(slot.type==='winner'||slot.type==='loser'){
    if(seen.has(slot.match_id))return null;
    const m=byId.get(slot.match_id);
    if(!done(m)){
     const upstream=definitions.get(slot.match_id);
     if(!upstream)return null;
     const nextSeen=new Set(seen);nextSeen.add(slot.match_id);
     const a=resolve(upstream.team1,nextSeen),b=resolve(upstream.team2,nextSeen);
     if(a?.bye&&b?.resolved)return slot.type==='winner'?b:a;
     if(b?.bye&&a?.resolved)return slot.type==='winner'?a:b;
     return null;
    }
    const a=Number(m.team1Score??m.team1_score),b=Number(m.team2Score??m.team2_score);
    if(!Number.isFinite(a)||!Number.isFinite(b)||a===b)return null;
    const first=a>b, winner=slot.type==='winner';
    return {id:(first===winner)?(m.team1Id||m.team1_id):(m.team2Id||m.team2_id),resolved:true};
   }
   return null;
  };
  const participant=(slot)=>{
   const p=resolve(slot);
   if(!p)return '<span class="bracket-tbd">To be determined</span>';
   if(p.bye)return '<span class="bracket-bye">BYE</span>';
   const id=p.id||'';
   return '<span class="bracket-participant">'+(teamVisual?teamVisual(id):'')+'<b>'+esc(teamName(id)||id||'TBD')+'</b></span>';
  };
  container.innerHTML=config.brackets.map(bracket=>
   '<section class="bracket-section"><header class="bracket-heading"><h2>'+esc(bracket.name||bracket.id)+'</h2><span>'+esc(bracket.type||'Tournament bracket').replaceAll('_',' ')+'</span></header>'+
   '<div class="bracket-rounds">'+(bracket.rounds||[]).map(round=>
    '<section class="bracket-round"><h3>'+esc(round.name||round.id)+'</h3><div class="bracket-round-matches">'+(round.matches||[]).map(def=>{
     const m=byId.get(def.match_id), finished=done(m), a=Number(m?.team1Score??m?.team1_score),b=Number(m?.team2Score??m?.team2_score);
     const hasScore=finished&&Number.isFinite(a)&&Number.isFinite(b);
     const firstWon=hasScore&&a>b,secondWon=hasScore&&b>a;
     return '<article class="bracket-match" data-match="'+esc(def.match_id)+'">'+
      '<div class="bracket-match-id">'+esc(def.match_id)+'</div>'+
      '<div class="bracket-side '+(firstWon?'is-winner':secondWon?'is-loser':'')+'">'+participant(def.team1)+'<strong>'+(hasScore?a:'–')+'</strong></div>'+
      '<div class="bracket-side '+(secondWon?'is-winner':firstWon?'is-loser':'')+'">'+participant(def.team2)+'<strong>'+(hasScore?b:'–')+'</strong></div>'+
      '<div class="bracket-match-status">'+esc(m?.status||'Not started')+'</div></article>';
    }).join('')+'</div></section>').join('')+'</div></section>'
  ).join('');
 }
 window.JongraiBracket={render};
})();