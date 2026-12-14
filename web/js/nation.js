/* National tournament archive UI. The server reads data/national-events (events.csv and each event's folder) and
   serves it through /api/national-*; standings and stages come from the same calculation as the club pages. */
let nationalEvents=[],currentNationalGroup='',currentNationalEventId='';
const $n=id=>document.getElementById(id);
const escN=s=>String(s??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
/* Edition status badge, the same one the league and international season buttons show. */
const EDITION_TAG={completed:'completed',active:'active',ongoing:'active',live:'active',scheduled:'upcoming',upcoming:'upcoming'};
const editionTag=status=>{const k=EDITION_TAG[String(status||'').toLowerCase()];if(!k)return '';const en={completed:'Completed',active:'Live',upcoming:'Upcoming'}[k];return '<span class="season-st st-'+k+'">'+escN(t('pl.season.'+k,en))+'</span>'};
async function api(path){const r=await fetch(path,{cache:'no-cache'});let d;try{d=await r.json()}catch(e){throw new Error(path+' could not load ('+r.status+')')}if(d&&d.error)throw new Error(d.error);if(!r.ok)throw new Error(path+' could not load ('+r.status+')');return d}
/* API records in the field names this page has always used. */
const evOf=e=>({event_id:e.id,event_group:e.group,event_name:e.name,edition:e.edition,host:e.host,start_date:e.startDate,end_date:e.endDate,status:e.status,logo:e.logo||'',points_rule:e.pointsRule||''});
const teamOf=x=>({team_id:x.id,event_id:x.eventId,country_code:x.countryCode,country_name:x.countryName,team_name:x.teamName,coach:x.coach,status:x.status,group:x.group||''});
const matchOf=m=>({match_id:m.id,event_id:m.leagueId,season:m.season,round:m.week,match_number:m.day,team1_id:m.team1Id,team2_id:m.team2Id,team1_score:m.team1Score,team2_score:m.team2Score,status:String(m.status||'').toLowerCase(),scheduled_time:m.scheduledTime,completed_time:m.completedTime,match_type:m.matchType,stage:m.matchType,best_of:m.bestOf,mvp:m.mvp||'',table_stage:(m.stage||'').trim(),stage_group:(m.stageGroup||'').trim()});
const draftOf=d=>({draft_id:d.id,match_id:d.matchId,event_id:d.leagueId,season:d.season,game_number:d.gameNumber,blue_team_id:d.blueTeamId,red_team_id:d.redTeamId,blue_bans:(d.blueBans||[]).join(';'),red_bans:(d.redBans||[]).join(';'),blue_picks:(d.bluePicks||[]).join(';'),red_picks:(d.redPicks||[]).join(';'),blue_side:d.blueSide,winner_team_id:d.winnerTeamId,patch:d.patch,map:d.map,duration:d.duration>0?d.duration:'',mvp:d.mvp});
const list=v=>String(v||'').split(';').map(x=>x.trim()).filter(Boolean);
function panelMessage(id,title,message){$n(id).innerHTML='<div class="competition-card competition-empty-state"><h2>'+escN(title)+'</h2><p>'+escN(message)+'</p></div>'}
function teamName(id){return nationalTeams[id]?.country_name||nationalTeams[id]?.team_name||id||'TBD'}
function countryFlag(id){
 const team=nationalTeams[id],code=String(team?.country_code||'').trim();
 return code?flagSvg(code,team?.country_name||team?.team_name||code,'competition-flag'):'';
}
function countryLabel(id){return '<span class="competition-country-label">'+countryFlag(id)+'<b>'+escN(teamName(id))+'</b></span>'}
let nationalTeams={},nationalMatches=[],nationalDrafts=[],nationalStandings=[],nationalStages=[];
function renderNationalSelectors(){
 const groups=[...new Set(nationalEvents.map(e=>e.event_group))];
 const selected=nationalEvents.find(e=>e.event_id===currentNationalEventId)||nationalEvents[0];
 $n('nationalEventBar').innerHTML=groups.map(group=>{const event=nationalEvents.find(e=>e.event_group===group);return '<button type="button" class="league-btn'+(group===currentNationalGroup?' active':'')+'" data-group="'+escN(group)+'" aria-pressed="'+(group===currentNationalGroup)+'">'+(event.logo?'<img src="https://raw.githubusercontent.com/PainQisGod/jongrai/main/web/league/'+encodeURIComponent(event.logo)+'" alt="" width="24" height="24" loading="lazy">':'')+escN(event.event_name)+'</button>'}).join('');
 $n('nationalEventBar').querySelectorAll('button').forEach(btn=>btn.addEventListener('click',()=>{currentNationalGroup=btn.dataset.group;const choices=nationalEvents.filter(e=>e.event_group===currentNationalGroup).sort((a,b)=>String(b.edition).localeCompare(String(a.edition),undefined,{numeric:true}));currentNationalEventId=choices[0]?.event_id||'';renderNationalSelectors();loadNationalEventData()}));
 const editions=nationalEvents.filter(e=>e.event_group===currentNationalGroup).sort((a,b)=>String(b.edition).localeCompare(String(a.edition),undefined,{numeric:true}));
 $n('nationalEditionBar').innerHTML='<span class="season-lbl">'+t('nt.edition','Edition')+'</span>'+editions.map(e=>'<button type="button" class="season-btn'+(e.event_id===currentNationalEventId?' active':'')+'" data-event="'+escN(e.event_id)+'" aria-pressed="'+(e.event_id===currentNationalEventId)+'">'+escN(e.edition)+editionTag(e.status)+'</button>').join('');
 $n('nationalEditionBar').querySelectorAll('button').forEach(btn=>btn.addEventListener('click',()=>{currentNationalEventId=btn.dataset.event;renderNationalSelectors();loadNationalEventData()}));
}

/* Standings stages, as on the league pages: the server sends the main group-stage table (stage "") and one table per
   named stage (match column 16), split by stage group (column 17) when the matches have one. Rows arrive ranked. */
let nationalStage='';
function nationalStageRows(stage){
 return nationalStandings.filter(s=>(s.stage||'')===stage)
  .map(s=>({id:s.teamId,group:s.group||'',played:s.played,w:s.won,l:s.lost,d:s.draw,gf:s.gf,ga:s.ga,points:s.points}));
}
function renderNationalStandings(){
 const stages=nationalStages;
 if(!stages.includes(nationalStage))nationalStage='';
 const sortRows=rows=>rows;   // already ranked by the server, tiebreakers included
 const table=rows=>'<div class="stand-wrap"><table class="stand group-table"><thead><tr><th class="c-pos">#</th><th class="c-team">'+t('pl.col.team','Team')+'</th><th title="Matches played">'+t('pl.col.p','P')+'</th><th title="Wins">'+t('pl.col.w','W')+'</th><th title="Draws">'+t('pl.col.d','D')+'</th><th title="Losses">'+t('pl.col.l','L')+'</th><th title="Games won">GF</th><th title="Games lost">GA</th><th title="Game difference">GD</th><th title="Points">'+t('pl.col.pts','Pts')+'</th></tr></thead><tbody>'+rows.map((x,i)=>'<tr><td class="c-pos"><span class="rank'+(i<3?' r'+(i+1):'')+'">'+(i+1)+'</span></td><td class="c-team"><div class="team-cell">'+countryFlag(x.id).replace('competition-flag','team-logo')+'<div><div class="team-name">'+escN(teamName(x.id))+'</div><div class="team-short">'+escN(nationalTeams[x.id]?.team_name||nationalTeams[x.id]?.country_code||'')+'</div></div></div></td><td>'+x.played+'</td><td class="win'+(!x.w?' dim':'')+'">'+x.w+'</td><td class="draw'+(!x.d?' dim':'')+'">'+x.d+'</td><td class="loss'+(!x.l?' dim':'')+'">'+x.l+'</td><td>'+x.gf+'</td><td>'+x.ga+'</td><td class="'+(x.gf-x.ga>0?'win':x.gf-x.ga<0?'loss':'dim')+'">'+(x.gf-x.ga>0?'+':'')+(x.gf-x.ga)+'</td><td><span class="pts">'+x.points+'</span></td></tr>').join('')+'</tbody></table></div>';
 const rows=nationalStageRows(nationalStage);
 const groups=[...new Set(rows.map(x=>x.group).filter(Boolean))].sort();
 const groupWord=t('nt.group','Group');
 const head=g=>nationalStage?escN(nationalStage)+(g?' · '+groupWord+' '+escN(g):''):(g?groupWord+' '+escN(g):escN(t('nt.groupStage','Group Stage')));
 const bar=stages.length?'<div class="stage-bar">'+[['',t('nt.groupStage','Group Stage')],...stages.map(x=>[x,x])].map(([k,n])=>'<button type="button" class="season-btn'+(k===nationalStage?' active':'')+'" data-stage="'+escN(k)+'" aria-pressed="'+(k===nationalStage)+'">'+escN(n)+'</button>').join('')+'</div>':'';
 const body=groups.length
  ?groups.map(g=>'<section class="group-standing"><h3>'+head(g)+'</h3>'+table(sortRows(rows.filter(x=>x.group===g)))+'</section>').join('')
  :(rows.length?'<section class="group-standing"><h3>'+head('')+'</h3>'+table(sortRows(rows))+'</section>':'');
 $n('standingsPanel').innerHTML=bar+body;
 $n('standingsPanel').querySelectorAll('.stage-bar button').forEach(btn=>btn.onclick=()=>{nationalStage=btn.dataset.stage;renderNationalStandings()});
}

const heroIcons={};
const mapIcon=m=>m&&!/^default/i.test(m)?'<img class="map-ic" src="/icons/'+encodeURIComponent(m.trim().replace(/ /g,'_'))+'.png" alt="" onerror="this.remove()">':'';
const fmtDur=s=>{const n=Number(s)||0;return n>0?String(Math.floor(n/60)).padStart(2,'0')+':'+String(n%60).padStart(2,'0'):String(s||'')};
function heroFallback(img){const span=document.createElement('span');span.className=img.className+' hero-ic-miss';span.textContent=(img.alt||'').slice(0,2);img.replaceWith(span)}
function heroHtml(name,side=''){
 const h=heroIcons[String(name).toLowerCase()]||{icon:'',slug:''};
 const pic=h.icon?'<img class="hero-ic '+side+'" src="/icons/'+escN(h.icon)+'" alt="'+escN(name)+'" loading="lazy" onerror="heroFallback(this)">':'<span class="hero-ic hero-ic-miss '+side+'">'+escN(String(name).slice(0,2))+'</span>';
 return h.slug?'<a class="hero-link" href="/heroes/'+escN(h.slug)+'" title="'+escN(name)+'">'+pic+'</a>':'<span class="hero-link" title="'+escN(name)+'">'+pic+'</span>';
}
function formatNationalDateTime(value){
 const m=/^([0-9]{4})-([0-9]{2})-([0-9]{2})\s*-?\s*(\d{1,2}:\d{2})\s*(\w+)?/.exec(String(value||''));
 // Match the Professional League: English keeps the zone code; Khmer translates it via tz.<code>.
 return m?fmtDate(`${m[1]}-${m[2]}-${m[3]}`)+` - ${m[4]}${m[5]?' '+t('tz.'+m[5],m[5]):''}`:String(value||'');
}
function matchCountry(id,state){
 const team=nationalTeams[id]||{country_name:id,country_code:''};
 const flag=countryFlag(id);
 return '<div class="match-team '+state+'"><div class="match-logo">'+flag+'</div><span class="match-team-tx"><span class="match-team-name">'+escN(team.country_name||id)+'</span></span></div>';
}
function nWhen(v){
 const m=/^([0-9]{4})-([0-9]{2})-([0-9]{2})\s*-?\s*(\d{1,2}:\d{2})\s*(\w+)?/.exec(String(v||''));
 return m?{day:m[1]+'-'+m[2]+'-'+m[3],time:m[4],tz:m[5]?t('tz.'+m[5],m[5]):''}:{day:'',time:'',tz:''};
}
function nByDay(items,timeOf){const days=new Map();items.forEach(x=>{const d=nWhen(timeOf(x)).day||'tbd';if(!days.has(d))days.set(d,[]);days.get(d).push(x)});return[...days]}
const nDayHead=day=>'<div class="mday"><h4>'+(day==='tbd'?escN(t('pl.dateTbc','Date to be confirmed')):escN(fmtDate(day)))+'</h4></div>';
const nRowWhen=v=>{const w=nWhen(v);return '<div class="mrow-when"><b>'+escN(w.time||'—')+'</b>'+(w.tz?'<small>'+escN(w.tz)+'</small>':'')+'</div>'};
function renderNationalMatches(){
 const panel=$n('matchesPanel');
 const isGroup=m=>m.match_type==='group'||m.match_type==='regular';
 const rows=[...nationalMatches].sort((a,b)=>(Number(!isGroup(a))-Number(!isGroup(b)))||String(a.scheduled_time||'').localeCompare(String(b.scheduled_time||''))||a.match_number-b.match_number);
 if(!rows.length){panelMessage('matchesPanel',t('nt.matches','Matches'),t('nt.noMatches','No matches have been added to this event yet.'));return}
 const statusClass={finished:'completed',completed:'completed',forfeit:'completed',scheduled:'scheduled',live:'live',postponed:'postponed',cancelled:'cancelled'};
 const statusLabel=v=>t('pl.status.'+v,v);
 const roundNames={'upper quarterfinal':'Upper Bracket Quarterfinals','upper semifinal':'Upper Bracket Semifinals','upper final':'Upper Bracket Final','lower quarterfinal':'Lower Bracket Quarterfinals','lower semifinal':'Lower Bracket Semifinals','lower final':'Lower Bracket Final','play-in semifinal':'Play-in Semifinals','play-in final':'Play-in Final','play-in':'Play-in','last chance':'Last Chance','grand final':'Grand Final','quarterfinal':'Quarterfinals','semifinal':'Semifinals','final':'Final'};
 const roundLabel=value=>{const key=String(value||'playoff').toLowerCase().replace(/\\s+/g,'-');return t('pl.round.'+key,roundNames[String(value||'').toLowerCase()]||String(value||'Playoffs').replace(/\\b\\w/g,c=>c.toUpperCase()))};
 const stageNames=[...new Set(rows.map(m=>m.table_stage).filter(Boolean))];
 const groups=[{id:'group',title:t('nt.groupStage','Group Stage'),items:rows.filter(m=>isGroup(m)&&!m.table_stage)},
  ...stageNames.map(st=>({id:'stage',title:st,items:rows.filter(m=>m.table_stage===st)})),
  {id:'playoffs',title:t('nt.playoffs','Playoffs'),items:rows.filter(m=>!isGroup(m)&&!m.table_stage)}];
 panel.innerHTML='<div id="matchesList">'+groups.map(group=>{
  if(!group.items.length)return'';
  const row=m=>{
   const done=['finished','completed','forfeit'].includes(m.status),live=m.status==='live',s1=m.team1_score,s2=m.team2_score;
   const bo=m.best_of?'Bo'+m.best_of:'';
   const scored=done||(live&&s1>=0&&s2>=0);
   const score=scored?'<span class="'+(s1>s2?'w':'')+'">'+s1+'</span><i>:</i><span class="'+(s2>s1?'w':'')+'">'+s2+'</span>':'<em>'+escN(t('pl.vs','vs'))+'</em>';
   const round=isGroup(m)?'':roundLabel(m.match_type);
   const at=m.status==='scheduled'?matchEpoch(m.scheduled_time):NaN;
   const tag=done?'':!isNaN(at)&&at>Date.now()-6*3600e3?'<span class="mrow-cd" data-start="'+at+'">'+escN(countdownShort(at-Date.now()))+'</span>':'<span class="mrow-status '+(statusClass[m.status]||'')+'">'+escN(statusLabel(m.status))+'</span>';
   return '<div class="mrow" id="nmatch-'+escN(m.match_id)+'">'+nRowWhen(m.scheduled_time)+matchCountry(m.team1_id,'l '+(done&&s1<s2?'is-lose':''))+'<div class="mrow-score">'+score+'</div>'+matchCountry(m.team2_id,'r '+(done&&s2<s1?'is-lose':''))
    +'<div class="mrow-meta">'+(round?'<span class="mrow-round">'+escN(round)+'</span>':'')+(bo?'<span class="mrow-bo">'+bo+'</span>':'')+tag+'</div></div>';
  };
  return '<section class="match-stage-section"><h3>'+escN(group.title)+'</h3><div class="mday-grid">'+nByDay(group.items,m=>m.scheduled_time).map(([day,ms])=>'<div class="mday-group">'+nDayHead(day)+'<div class="mrows">'+ms.map(row).join('')+'</div></div>').join('')+'</div></section>';
 }).join('')+'</div>';
}

function renderNationalTeams(){
 const teams=Object.values(nationalTeams).sort((a,b)=>a.country_name.localeCompare(b.country_name));
 if(!teams.length){panelMessage('teamsPanel',t('nt.teams','Teams'),t('nt.noTeams','No teams have been added to this event yet.'));return}
 $n('teamsPanel').innerHTML='<div class="grid" id="teamsGrid" style="display:grid;grid-template-columns:repeat(auto-fill,minmax(220px,1fr));gap:10px">'+teams.map(team=>'<div class="card" style="text-align:center">'+flagSvg(team.country_code,team.country_name,'national-team-flag')+'<div class="team-name">'+escN(team.country_name)+'</div><div class="team-short">'+escN(team.team_name||team.country_code)+'</div>'+(team.coach?'<div class="team-short" style="margin-top:4px">'+t('pl.coach','Coach: {c}',{c:escN(team.coach)})+'</div>':'')+(team.group?'<div class="team-short" style="margin-top:4px">'+t('nt.group','Group')+' '+escN(team.group)+'</div>':'')+'<div style="margin-top:8px"><span class="badge" style="background:'+ (team.status==='active'?'var(--blue)':'var(--mut)')+'">'+escN(t('pl.team.'+team.status,team.status))+'</span></div></div>').join('')+'</div>';
}

function teamBox(id,right,state=''){
 const team=nationalTeams[id]||{country_name:id,country_code:''},flag=countryFlag(id);
 const full=team.country_name||id,short=team.team_name||team.country_code||full;
 const names='<span class="nm nm-short" title="'+escN(full)+'">'+escN(short)+'</span><span class="nm nm-full">'+escN(full)+'</span>';
 return '<div class="mc-team'+(right?' right':'')+(state?' '+state:'')+'">'+(right?flag+names:names+flag)+'</div>';
}
function gameBlock(d,leftId){
 const leftBlue=d.blue_team_id===leftId,lSide=leftBlue?'blue':'red',rSide=leftBlue?'red':'blue';
 const lp=leftBlue?list(d.blue_picks):list(d.red_picks),rp=leftBlue?list(d.red_picks):list(d.blue_picks);
 const lb=leftBlue?list(d.blue_bans):list(d.red_bans),rb=leftBlue?list(d.red_bans):list(d.blue_bans);
 const lWon=d.winner_team_id===leftId,known=!!d.winner_team_id;
 const res=won=>known?'<span class="mc-res '+(won?'W':'L')+'">'+(won?t('pl.w','W'):t('pl.l','L'))+'</span>':'<span></span>';
 return '<div class="mc-game"><div class="mc-row">'+res(lWon)+'<div class="mc-picks'+(known?(lWon?' won':' lost'):'')+'">'+lp.map(h=>heroHtml(h,lSide)).join('')+'</div><div class="mc-center"><b>'+escN(fmtDur(d.duration)||'-')+'</b><small>'+t('pl.game','Game {n}',{n:d.game_number})+'</small></div><div class="mc-picks right'+(known?(lWon?' lost':' won'):'')+'">'+rp.map(h=>heroHtml(h,rSide)).join('')+'</div>'+res(!lWon)+'</div><div class="mc-row mc-bans"><span></span><div class="mc-picks">'+lb.map(h=>heroHtml(h,lSide)).join('')+'</div><div class="mc-center">'+t('pl.bans','Bans')+'</div><div class="mc-picks right">'+rb.map(h=>heroHtml(h,rSide)).join('')+'</div><span></span></div><div class="mc-foot">'+(d.map?'<div class="mc-map"><span><i>'+t('pl.map','Map')+'</i> '+mapIcon(d.map)+' '+escN(d.map)+'</span></div>':'')+(d.mvp?'<div class="mc-mvp">'+t('pl.mvp','MVP')+': <b>'+escN(d.mvp)+'</b></div>':'<div class="mc-mvp none">'+t('pl.mvpNone','MVP: not recorded')+'</div>')+'</div></div>';
}
function nationalMatchDraftCard(m,games){
 const leftId=m?.team1_id||games[0].blue_team_id,rightId=m?.team2_id||games[0].red_team_id;
 const done=m&&['finished','completed','forfeit'].includes(m.status);
 let ls=done?m.team1_score:games.filter(g=>g.winner_team_id===leftId).length;
 let rs=done?m.team2_score:games.filter(g=>g.winner_team_id===rightId).length;
 const patches=[...new Set(games.map(g=>g.patch).filter(Boolean))];
 const bo=m?.best_of?'Bo'+m.best_of:'';
 const patch=patches.length?'<small class="pt">'+t('pl.patch','Patch')+' '+patches.map(escN).join(' · ')+'</small>':'';
 const matchMvp=m?.mvp?'<div class="mc-mvp match">'+t('pl.matchMvp','Match MVP')+': <b>'+escN(m.mvp)+'</b></div>':'';
 const lanes=['EXP','Jungle','Mid','Roam','Gold'].map(l=>'<span>'+escN(t('lane.'+l.toLowerCase(),l))+'</span>').join('');
 const meta=(bo?'<span class="mrow-bo">'+bo+'</span>':'')+(patches.length?'<span class="mrow-patch">'+t('pl.patch','Patch')+' '+patches.map(escN).join(' · ')+'</span>':'');
 return '<details class="mc"'+(m?' id="mc-'+escN(m.match_id)+'"':'')+'><summary class="mrow">'+nRowWhen(m?.scheduled_time)+teamBox(leftId,false,ls<rs?'is-lose':'')+'<div class="mrow-score"><span class="'+(ls>rs?'w':'')+'">'+ls+'</span><i>:</i><span class="'+(rs>ls?'w':'')+'">'+rs+'</span></div>'+teamBox(rightId,true,rs<ls?'is-lose':'')
  +'<div class="mrow-meta">'+meta+'<span class="mc-more" data-show="'+escN(t('pl.showDraft','Show draft'))+'" data-hide="'+escN(t('pl.hideDraft','Hide draft'))+'"></span></div></summary>'
  +'<div class="mc-body"><div class="mc-row mc-lanes"><span></span><div class="mc-picks">'+lanes+'</div><div class="mc-center"></div><div class="mc-picks right">'+lanes+'</div><span></span></div>'+games.map(g=>gameBlock(g,leftId)).join('')+matchMvp+'</div></details>';
}

function renderNationalDrafts(){
 if(!nationalDrafts.length){panelMessage('draftsPanel',t('nt.drafts','Drafts'),t('nt.noDrafts','No game draft records have been added yet.'));return}
 const matchById=Object.fromEntries(nationalMatches.map(m=>[m.match_id,m])),groups={};
 nationalDrafts.forEach(d=>(groups[d.match_id]??=[]).push(d));
 const cards=Object.entries(groups).map(([id,games])=>({m:matchById[id],g:games.sort((a,b)=>a.game_number-b.game_number)})).sort((a,b)=>String(a.m?.scheduled_time||'').localeCompare(String(b.m?.scheduled_time||'')));
 $n('draftsPanel').innerHTML='<div id="draftsList">'+nByDay(cards,c=>c.m?.scheduled_time).map(([day,cs])=>'<div class="mday-group">'+nDayHead(day)+'<div class="mrows">'+cs.map(c=>nationalMatchDraftCard(c.m,c.g)).join('')+'</div></div>').join('')+'</div>';
}
let nationalHeroSort={key:'presence',dir:-1},nationalHeroMin=5,nationalHeroScope='event',nationalAllDrafts=null;
async function refreshNationalHeroes(){
 if(nationalHeroScope==='all'&&!nationalAllDrafts){
  try{nationalAllDrafts=(await api('/api/national-drafts')).map(draftOf)}catch(e){console.error(e);nationalAllDrafts=[]}
 }
 renderNationalHeroes();
}
function renderNationalHeroes(){
 const heroDrafts=nationalHeroScope==='all'?(nationalAllDrafts||[]):nationalDrafts;
 if(!heroDrafts.length){panelMessage('heroesPanel',t('nt.heroStats','Hero statistics'),t('nt.noHeroes','Hero statistics will appear once draft records are added.'));return}
 const h={};let games=0;
 heroDrafts.forEach(d=>{
  games++;
  const winner=d.winner_team_id;
  [[d.blue_picks,d.blue_team_id],[d.red_picks,d.red_team_id]].forEach(([picks,team])=>{
   list(picks).forEach(name=>{const x=h[name]??(h[name]={name,picks:0,bans:0,wins:0,decided:0});x.picks++;if(winner){x.decided++;if(winner===team)x.wins++}});
  });
  [...list(d.blue_bans),...list(d.red_bans)].forEach(name=>{const x=h[name]??(h[name]={name,picks:0,bans:0,wins:0,decided:0});x.bans++});
 });
 const rows=Object.values(h).map(x=>({...x,pickRate:x.picks/games,banRate:x.bans/games,presence:(x.picks+x.bans)/games,winRate:x.decided>=nationalHeroMin?x.wins/x.decided:null}));
 const {key,dir}=nationalHeroSort;
 rows.sort((a,b)=>{
  const av=key==='name'?a.name:a[key],bv=key==='name'?b.name:b[key];
  if(av===null||av===undefined)return bv===null||bv===undefined?a.name.localeCompare(b.name):1;
  if(bv===null||bv===undefined)return -1;
  return dir*(key==='name'?av.localeCompare(bv):av-bv)||b.presence-a.presence||a.name.localeCompare(b.name);
 });
 const headers=[['name',t('pl.col.hero','Hero')],['picks',t('pl.col.picks','Picks')],['pickRate',t('pl.col.pickPct','Pick %')],['bans',t('pl.col.bans','Bans')],['banRate',t('pl.col.banPct','Ban %')],['presence',t('pl.col.presence','Presence')],['wins',t('pl.col.heroWins','Wins')],['winRate',t('pl.col.winPct','Win %')]];
 const head=headers.map(([key,label])=>'<th data-sort="'+key+'"'+(key===nationalHeroSort.key?' class="sorted" data-dir="'+(dir<0?'▼':'▲')+'"':'')+'>'+label+'</th>').join('');
 const pct=v=>v===null?'—':(v*100).toFixed(1)+'%';
 $n('heroesPanel').innerHTML='<div class="hs-controls"><label><span>'+t('pl.hs.scope','Data from')+'</span> <select id="nationalHsScope"><option value="event"'+(nationalHeroScope==='event'?' selected':'')+'>'+t('nt.thisEdition','This edition')+'</option><option value="all"'+(nationalHeroScope==='all'?' selected':'')+'>'+t('nt.allEvents','All national events')+'</option></select></label><label><span>'+t('pl.hs.min','Show win % from')+'</span> <select id="nationalHsMin">'+[1,3,5,10].map(n=>'<option value="'+n+'"'+(n===nationalHeroMin?' selected':'')+'>'+t('pl.hs.picksN','{n}+ picks',{n})+'</option>').join('')+'</select></label><span>'+t('pl.hs.games','{n} games',{n:games})+'</span></div><div class="stand-wrap"><table class="stand hs"><thead><tr><th class="c-pos">#</th>'+head+'</tr></thead><tbody>'+rows.map((x,i)=>'<tr><td class="c-pos">'+(i+1)+'</td><td class="c-team"><div class="hs-hero">'+heroHtml(x.name)+'<span class="team-name"><a class="hs-name" href="'+(heroIcons[String(x.name).toLowerCase()]?.slug?'/heroes/'+escN(heroIcons[String(x.name).toLowerCase()].slug):'#')+'">'+escN(x.name)+'</a></span></div></td><td>'+x.picks+'</td><td>'+pct(x.pickRate)+'</td><td>'+x.bans+'</td><td>'+pct(x.banRate)+'</td><td><span class="pts">'+pct(x.presence)+'</span></td><td>'+x.wins+'</td><td class="'+(x.winRate===null?'dim':x.winRate>.5?'win':x.winRate<.5?'loss':'')+'">'+pct(x.winRate)+'</td></tr>').join('')+'</tbody></table></div><p class="hs-note">'+t('pl.hs.note','Pick %, ban % and presence are shares of all games in this season. Win % is wins divided by picks and only shows once a hero has enough picks.')+'</p>';
 $n('nationalHsMin').addEventListener('change',e=>{nationalHeroMin=Number(e.target.value)||5;renderNationalHeroes()});
 $n('nationalHsScope').addEventListener('change',e=>{nationalHeroScope=e.target.value;refreshNationalHeroes()});
 $n('heroesPanel').querySelectorAll('th[data-sort]').forEach(th=>th.addEventListener('click',()=>{const key=th.dataset.sort;nationalHeroSort=nationalHeroSort.key===key?{key,dir:-nationalHeroSort.dir}:{key,dir:key==='name'?1:-1};renderNationalHeroes()}));
}


/* Group finishing order for bracket seeding: the main table only, so stage tables never seed the playoffs. */
function nationalGroupRankings(){
 const result={};
 nationalStageRows('').filter(r=>r.group).forEach(r=>(result[r.group]??=[]).push(r.id));
 return result;
}
async function loadNationalBracket(){
 const tab=$n('nationalBracketTab'),panel=$n('bracketPanel');
 try{
  const response=await fetch('/api/national-bracket?event='+encodeURIComponent(currentNationalEventId),{cache:'no-cache'});
  if(!response.ok)throw new Error('No bracket configuration');
  const config=await response.json();
  if(!Array.isArray(config.brackets)||!config.brackets.length)throw new Error('Empty bracket configuration');
  config.combineSections=true;
  tab.hidden=false;
  window.JongraiBracket.render($n('bracketContent'),config,nationalMatches,
   id=>teamName(id),id=>countryFlag(id),nationalGroupRankings());
 }catch(e){
  tab.hidden=true;panel.hidden=true;$n('bracketContent').innerHTML='';
  if(tab.classList.contains('active')){
   document.querySelectorAll('#nationalTabs .tab').forEach(item=>{
    const active=item.dataset.tab==='standings';
    item.classList.toggle('active',active);item.setAttribute('aria-selected',String(active));
   });
   ['standings','matches','teams','drafts','heroes','bracket'].forEach(key=>{const p=$n(key+'Panel');if(p)p.hidden=key!=='standings'});
  }
 }
}
async function loadNationalEventData(){
 const event=nationalEvents.find(e=>e.event_id===currentNationalEventId);
 if(!event)return;
 ['standingsPanel','matchesPanel','teamsPanel','draftsPanel','heroesPanel'].forEach(id=>panelMessage(id,t('nt.loading','Loading'),t('nt.loadingData','Loading event data…')));
 try{
  const data=await api('/api/national-event?event='+encodeURIComponent(event.event_id));
  nationalTeams=Object.fromEntries((data.teams||[]).map(x=>[x.id,teamOf(x)]));
  nationalMatches=(data.matches||[]).map(matchOf);
  nationalDrafts=(data.drafts||[]).map(draftOf);
  nationalStandings=data.standings||[];
  nationalStages=data.stages||[];
  try{const heroes=await fetch('/api/heroes').then(r=>r.ok?r.json():[]);if(Array.isArray(heroes))heroes.forEach(h=>heroIcons[String(h.name).toLowerCase()]={icon:h.icon||'',slug:h.slug||''})}catch(e){}
  renderNationalStandings();renderNationalMatches();renderNationalTeams();renderNationalDrafts();await loadNationalBracket();await refreshNationalHeroes();
 }catch(e){console.error(e);['standingsPanel','matchesPanel','teamsPanel','draftsPanel','heroesPanel'].forEach(id=>panelMessage(id,t('nt.loadError','Could not load national event data'),e.message));}
}
async function loadNationalEvent(){
 await i18nReady();
 try{
  nationalEvents=(await api('/api/national-events')).map(evOf);
  if(!nationalEvents.length)throw new Error('No national events are listed in events.csv');
  // ?event=<id>&match=<id> (links from the home page) opens that event and that match
  const params=new URLSearchParams(location.search),wanted=nationalEvents.find(e=>e.event_id===params.get('event'));
  currentNationalGroup=(wanted||nationalEvents[0]).event_group;
  const choices=nationalEvents.filter(e=>e.event_group===currentNationalGroup).sort((a,b)=>String(b.edition).localeCompare(String(a.edition),undefined,{numeric:true}));
  currentNationalEventId=wanted?wanted.event_id:choices[0]?.event_id||'';
  renderNationalSelectors();
  await loadNationalEventData();
  if(wanted&&params.get('match'))focusNationalMatch(params.get('match'));
 }catch(e){console.error(e);['standingsPanel','matchesPanel','teamsPanel','draftsPanel','heroesPanel'].forEach(id=>panelMessage(id,t('nt.loadError','Could not load national event data'),e.message));}
}


function setNationalTab(name){
 document.querySelectorAll('#nationalTabs .tab').forEach(item=>{
  const active=item.dataset.tab===name;
  item.classList.toggle('active',active);
  item.setAttribute('aria-selected',String(active));
 });
 ['standings','matches','teams','drafts','heroes','bracket'].forEach(key=>{const panel=$n(key+'Panel');if(panel)panel.hidden=key!==name});
}
/* Opens the Matches tab on one match and makes it glow, as the league pages do. */
function focusNationalMatch(id){
 setNationalTab('matches');
 const row=document.getElementById('nmatch-'+id);
 if(!row)return;
 requestAnimationFrame(()=>{
  row.scrollIntoView({behavior:'smooth',block:'center'});
  row.classList.add('is-target');
  setTimeout(()=>row.classList.remove('is-target'),4200);
 });
}

/* Wire the national tournament tabs and start the event archive after the page markup exists. */
document.querySelectorAll('#nationalTabs .tab').forEach(tab=>{
 tab.addEventListener('click',()=>{
  const name=tab.dataset.tab;
  document.querySelectorAll('#nationalTabs .tab').forEach(item=>{
   const active=item===tab;
   item.classList.toggle('active',active);
   item.setAttribute('aria-selected',String(active));
  });
  ['standings','matches','teams','drafts','heroes','bracket'].forEach(key=>{
   const panel=$n(key+'Panel');
   if(panel)panel.hidden=key!==name;
  });
 });
});
loadNationalEvent();
