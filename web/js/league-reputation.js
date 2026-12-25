shell('/league/elo/leagues');
const lrRows=document.getElementById('lrRows');
const lrNum=n=>Number(n||0).toLocaleString(undefined,{maximumFractionDigits:1});
const lrLogo=name=>name?`<img src="/teams/${encodeURIComponent(name)}" alt="" loading="lazy" onerror="this.style.visibility='hidden'">`:'<span></span>';
const lrFinish={champion:()=>t('lr.champion','Champion'),final:()=>t('lr.final','Final'),playoffs:()=>t('lr.playoffs','Playoffs')};
function lrClub(c,i){
 const events=c.events.map(e=>`<li><span>${esc(e.event)}${e.finish?` <em>${esc(lrFinish[e.finish]())}</em>`:''}</span><span>${e.wins}${e.draws?'–'+e.draws:''}–${e.losses}</span><b>${lrNum(e.points)}</b></li>`).join('');
 return `<div class="lr-club"><div class="lr-club-head">${lrLogo(c.logo)}<strong>${esc(c.name)}${i===0&&c.points>0?` <em class="lr-carry">${esc(t('lr.carry','Carry'))}</em>`:''}</strong><b>${lrNum(c.points)} ${esc(t('lr.pts','pts'))}</b></div><ul>${events}</ul></div>`;
}
function lrLeague(l){
 const sum=l.years.map(y=>`${y.year}: ${t('lr.sum','{p} points ÷ {n} clubs',{p:lrNum(y.points),n:y.teams})}${y.weight<1?' × '+Math.round(y.weight*100)+'%':''}`).join(' · ');
 const record=`${l.wins}${l.draws?'–'+l.draws:''}–${l.losses}`;
 return `<details class="lr-league"><summary><span class="lr-rank">${l.rank}</span>${l.logo?`<img class="lr-logo" src="/leagues/${encodeURIComponent(l.logo)}" alt="" loading="lazy" onerror="this.style.visibility='hidden'">`:'<span></span>'}<span class="lr-name"><strong>${esc(l.name)}</strong><small>${esc(t('lr.record','Series against other leagues: {r}',{r:record}))}${l.titles?' · '+'🏆'.repeat(l.titles):''}</small></span><span class="lr-score">${lrNum(l.score)}</span></summary>
  <div class="lr-body"><p>${esc(sum)}</p>${l.clubs.map(lrClub).join('')}</div></details>`;
}
(async()=>{
 const d=await call('/api/league-reputation');
 lrRows.innerHTML=Array.isArray(d)&&d.length?d.map(lrLeague).join(''):`<p class="elo-empty">${esc(t('lr.none','No international results yet.'))}</p>`;
})();
