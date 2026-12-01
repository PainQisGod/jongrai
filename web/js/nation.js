/* National tournament archive UI. Reads the event CSV files served from data/national-events. */
const EVENT_BASE='/national-data/asian-games/2026';
const $n=id=>document.getElementById(id);
const escN=s=>String(s??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
function parseCsv(text){
  const rows=[];let row=[],field='',quoted=false;
  for(let i=0;i<text.length;i++){
    const c=text[i];
    if(quoted){if(c==='"'&&text[i+1]==='"'){field+='"';i++}else if(c==='"')quoted=false;else field+=c}
    else if(c==='"')quoted=true;
    else if(c===','){row.push(field);field=''}
    else if(c==='\n'){row.push(field);if(row.some(v=>v.trim())&&!row[0].trim().startsWith('#'))rows.push(row);row=[];field=''}
    else if(c!=='\r')field+=c;
  }
  if(field.length||row.length){row.push(field);if(row.some(v=>v.trim())&&!row[0].trim().startsWith('#'))rows.push(row)}
  return rows;
}
async function csv(name){const r=await fetch(EVENT_BASE+'/'+name,{cache:'no-cache'});if(!r.ok)throw new Error(name+' could not load ('+r.status+')');return parseCsv(await r.text())}
const num=v=>Number.parseInt(v,10)||0;
const list=v=>String(v||'').split(';').map(x=>x.trim()).filter(Boolean);
function panelMessage(id,title,message){$n(id).innerHTML='<div class="competition-card competition-empty-state"><h2>'+escN(title)+'</h2><p>'+escN(message)+'</p></div>'}
function teamName(id){return nationalTeams[id]?.country_name||nationalTeams[id]?.team_name||id||'TBD'}
function countryFlag(id){
 const team=nationalTeams[id],code=String(team?.country_code||'').toLowerCase();
 return code?'<img class="competition-flag" src="https://flagcdn.com/24x18/'+escN(code)+'.png" srcset="https://flagcdn.com/48x36/'+escN(code)+'.png 2x" alt="" loading="lazy" width="24" height="18">':'';
}
function countryLabel(id){return '<span class="competition-country-label">'+countryFlag(id)+'<b>'+escN(teamName(id))+'</b></span>'}
let nationalTeams={},nationalMatches=[],nationalDrafts=[];
function renderNationalStandings(){
 const stats={};
 Object.values(nationalTeams).forEach(t=>stats[t.team_id]={id:t.team_id,group:t.group||'',played:0,w:0,l:0,gf:0,ga:0});
 nationalMatches.filter(m=>m.stage==='group'&&(m.status==='finished'||m.status==='completed')).forEach(m=>{
  const a=stats[m.team1_id]||(stats[m.team1_id]={id:m.team1_id,group:nationalTeams[m.team1_id]?.group||'',played:0,w:0,l:0,gf:0,ga:0});
  const b=stats[m.team2_id]||(stats[m.team2_id]={id:m.team2_id,group:nationalTeams[m.team2_id]?.group||'',played:0,w:0,l:0,gf:0,ga:0});
  a.played++;b.played++;a.gf+=m.team1_score;a.ga+=m.team2_score;b.gf+=m.team2_score;b.ga+=m.team1_score;
  if(m.team1_score>m.team2_score){a.w++;b.l++}else if(m.team2_score>m.team1_score){b.w++;a.l++}
 });
 const groups=[...new Set(Object.values(stats).map(s=>s.group).filter(Boolean))].sort();
 const sortRows=rows=>rows.sort((a,b)=>b.w-a.w||((b.gf-b.ga)-(a.gf-a.ga))||b.gf-a.gf||teamName(a.id).localeCompare(teamName(b.id)));
 const table=rows=>'<div class="competition-table-wrap"><table class="competition-table"><thead><tr><th>#</th><th>Country</th><th>P</th><th>W</th><th>L</th><th>GF</th><th>GA</th><th>GD</th><th>PTS</th></tr></thead><tbody>'+rows.map((s,i)=>'<tr><td><b class="competition-rank">'+(i+1)+'</b></td><td>'+countryLabel(s.id)+'</td><td>'+s.played+'</td><td class="competition-win">'+s.w+'</td><td class="competition-loss">'+s.l+'</td><td>'+s.gf+'</td><td>'+s.ga+'</td><td class="'+(s.gf-s.ga>0?'competition-gd-positive':s.gf-s.ga<0?'competition-gd-negative':'')+'">'+(s.gf-s.ga>0?'+':'')+(s.gf-s.ga)+'</td><td><b class="competition-points">'+s.w+'</b></td></tr>').join('')+'</tbody></table></div>';
 $n('standingsPanel').innerHTML='<div class="competition-data-heading"><h2>Group-stage standings</h2><span>'+Object.keys(stats).length+' teams · 4 groups</span></div>'+groups.map(group=>{
  const rows=sortRows(Object.values(stats).filter(s=>s.group===group));
  return '<section class="group-standing"><h3>Group '+escN(group)+'</h3>'+table(rows)+'</section>';
 }).join('')+'<p class="competition-footnote">Standings are calculated from completed group-stage matches. Points: 1 per series win.</p>';
}
function renderNationalMatches(){
 const order={group:0,playoff:1};
 const rows=[...nationalMatches].sort((a,b)=>(order[a.stage]??9)-(order[b.stage]??9)||a.scheduled_time.localeCompare(b.scheduled_time)||a.match_number-b.match_number);
 if(!rows.length){panelMessage('matchesPanel','Matches','No matches have been added to this event yet.');return}
 $n('matchesPanel').innerHTML='<div class="competition-data-heading"><h2>Match results</h2><span>'+rows.length+' matches</span></div>'+['group','playoff'].map(stage=>{
  const matches=rows.filter(m=>m.stage===stage);if(!matches.length)return'';
  return '<section class="competition-match-section"><h3>'+(stage==='group'?'Group Stage':'Playoffs')+'</h3><div class="competition-match-list">'+matches.map(m=>{
   const done=m.status==='finished'||m.status==='completed',s1=m.team1_score,s2=m.team2_score;
   return '<article class="competition-match"><div class="competition-match-meta"><span>'+(done?'Completed':escN(m.status))+'</span><span>'+escN(m.scheduled_time)+(m.best_of?' · Bo'+m.best_of:'')+'</span></div><div class="competition-match-score"><b class="'+(done&&s1>s2?'winner':'')+'">'+countryLabel(m.team1_id)+'</b><strong>'+ (done?s1+' : '+s2:'vs')+'</strong><b class="'+(done&&s2>s1?'winner':'')+'">'+countryLabel(m.team2_id)+'</b></div>'+(m.mvp?'<div class="competition-match-mvp">MVP: '+escN(m.mvp)+'</div>':'')+'</article>';
  }).join('')+'</div></section>';
 }).join('');
}
function renderNationalTeams(){
 const teams=Object.values(nationalTeams).sort((a,b)=>a.country_name.localeCompare(b.country_name));
 $n('teamsPanel').innerHTML='<div class="competition-data-heading"><h2>Participating teams</h2><span>'+teams.length+' national teams</span></div><div class="competition-team-grid">'+teams.map(t=>'<article class="competition-team-card"><img class="competition-flag competition-team-flag" src="https://flagcdn.com/40x30/'+escN(String(t.country_code).toLowerCase())+'.png" srcset="https://flagcdn.com/80x60/'+escN(String(t.country_code).toLowerCase())+'.png 2x" alt="'+escN(t.country_name)+' flag" loading="lazy" width="40" height="30"><div><h3>'+escN(t.country_name)+'</h3><p>'+escN(t.team_name)+'</p></div><span class="competition-team-status">'+escN(t.status)+'</span></article>').join('')+'</div>';
}
function renderNationalDrafts(){
 if(!nationalDrafts.length){panelMessage('draftsPanel','Drafts','No game draft records have been added yet. Add one row per game to drafts.csv and this section will display picks, bans, winners and MVPs.');return}
 const matchById=Object.fromEntries(nationalMatches.map(m=>[m.match_id,m]));
 const groups={};nationalDrafts.forEach(d=>(groups[d.match_id]??=[]).push(d));
 $n('draftsPanel').innerHTML='<div class="competition-data-heading"><h2>Draft records</h2><span>'+nationalDrafts.length+' games</span></div>'+Object.entries(groups).map(([id,games])=>{
  const m=matchById[id];games.sort((a,b)=>a.game_number-b.game_number);
  return '<section class="competition-draft-match"><h3>'+escN(teamName(m?.team1_id||games[0].blue_team_id))+' vs '+escN(teamName(m?.team2_id||games[0].red_team_id))+'</h3><div class="competition-draft-games">'+games.map(d=>'<article class="competition-draft-game"><b>Game '+d.game_number+'</b><div><small>Blue picks</small><p>'+escN(list(d.blue_picks).join(' · ')||'—')+'</p></div><div><small>Red picks</small><p>'+escN(list(d.red_picks).join(' · ')||'—')+'</p></div><div><small>Bans</small><p>'+escN(list(d.blue_bans).join(' · ')||'—')+' / '+escN(list(d.red_bans).join(' · ')||'—')+'</p></div><footer>'+(d.winner_team_id?'Winner: '+escN(teamName(d.winner_team_id)):'Winner not recorded')+(d.mvp?' · MVP: '+escN(d.mvp):'')+'</footer></article>').join('')+'</div></section>';
 }).join('');
}
function renderNationalHeroes(){
 if(!nationalDrafts.length){panelMessage('heroesPanel','Hero statistics','Hero pick, ban and win statistics will appear once draft records are added.');return}
 const h={};let games=0;
 nationalDrafts.forEach(d=>{games++;const blueWon=d.winner_team_id&&d.winner_team_id===d.blue_team_id,redWon=d.winner_team_id&&d.winner_team_id===d.red_team_id;
  list(d.blue_picks).forEach(name=>{const x=h[name]??(h[name]={name,picks:0,bans:0,wins:0});x.picks++;if(blueWon)x.wins++});
  list(d.red_picks).forEach(name=>{const x=h[name]??(h[name]={name,picks:0,bans:0,wins:0});x.picks++;if(redWon)x.wins++});
  [...list(d.blue_bans),...list(d.red_bans)].forEach(name=>{const x=h[name]??(h[name]={name,picks:0,bans:0,wins:0});x.bans++});
 });
 const rows=Object.values(h).sort((a,b)=>b.picks-a.picks||b.bans-a.bans||a.name.localeCompare(b.name));
 $n('heroesPanel').innerHTML='<div class="competition-data-heading"><h2>Hero statistics</h2><span>'+games+' games with draft data</span></div><div class="competition-table-wrap"><table class="competition-table"><thead><tr><th>#</th><th>Hero</th><th>Picks</th><th>Bans</th><th>Wins</th><th>Pick rate</th></tr></thead><tbody>'+rows.map((x,i)=>'<tr><td>'+(i+1)+'</td><td><b>'+escN(x.name)+'</b></td><td>'+x.picks+'</td><td>'+x.bans+'</td><td>'+x.wins+'</td><td>'+((x.picks/games*100)||0).toFixed(1)+'%</td></tr>').join('')+'</tbody></table></div><p class="competition-footnote">Win counts include only games with a recorded winner. Pick rate is picks divided by games with draft data.</p>';
}
async function loadNationalEvent(){
 try{
  const [teams,matches,drafts]=await Promise.all([csv('teams.csv'),csv('matches.csv'),csv('drafts.csv')]);
  nationalTeams=Object.fromEntries(teams.map(r=>[r[0],{team_id:r[0],event_id:r[1],country_code:r[2],country_name:r[3],team_name:r[4],coach:r[5],status:r[6],group:r[7]||''}]));
  nationalMatches=matches.map(r=>({match_id:r[0],event_id:r[1],season:r[2],round:num(r[3]),match_number:num(r[4]),team1_id:r[5],team2_id:r[6],team1_score:num(r[7]),team2_score:num(r[8]),status:r[9],scheduled_time:r[10],completed_time:r[11],stage:r[12],best_of:num(r[13]),mvp:r[14]||''}));
  nationalDrafts=drafts.map(r=>({draft_id:r[0],match_id:r[1],event_id:r[2],season:r[3],game_number:num(r[4]),blue_team_id:r[5],red_team_id:r[6],blue_bans:r[7],red_bans:r[8],blue_picks:r[9],red_picks:r[10],blue_side:r[11],winner_team_id:r[12],patch:r[13],map:r[14],duration:r[15],mvp:r[16]}));
  renderNationalStandings();renderNationalMatches();renderNationalTeams();renderNationalDrafts();renderNationalHeroes();
 }catch(e){['standingsPanel','matchesPanel','teamsPanel','draftsPanel','heroesPanel'].forEach(id=>panelMessage(id,'Could not load national event data',e.message));}
}
document.querySelectorAll('#nationalTabs .tab').forEach(button=>button.addEventListener('click',()=>{
 const tab=button.dataset.tab;
 document.querySelectorAll('#nationalTabs .tab').forEach(item=>{const active=item===button;item.classList.toggle('active',active);item.setAttribute('aria-selected',String(active))});
 document.querySelectorAll('.competition-panel').forEach(panel=>panel.hidden=panel.id!==tab+'Panel');
}));
loadNationalEvent();
