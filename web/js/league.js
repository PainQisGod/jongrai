const COMPETITION_CONFIG=window.JONGRAI_COMPETITION_CONFIG||{};
const cap=s=>String(s||'').replace(/\b\w/g,c=>c.toUpperCase());
// MCT SEA short names may include an origin in parentheses, e.g. "VGR (MPL Cambodia)".
const teamOrigin=t=>{const m=/\(([^()]*)\)\s*$/.exec(t?.shortName||'');return m?m[1].trim():''};
const teamShort=t=>String(t?.shortName||'').replace(/\s*\([^()]*\)\s*$/,'').trim();
const tr=(...a)=>t(...a);   // t() under another name, for functions where a team is called t
// "Season 18" -> "រដូវកាលទី 18" in Khmer
const seasonName=s=>{const m=/^Season\s+(\d+)$/i.exec(s||'');return m?t('pl.seasonN','Season {n}',{n:m[1]}):s};
// Jongrai - script for /pro-league.html. Runs after /app.js and /kit.js.
const $$=s=>document.querySelectorAll(s);
const STATUS_CLS={finished:'completed',completed:'completed',forfeit:'completed',scheduled:'scheduled',live:'live',postponed:'postponed',cancelled:'cancelled'};
// Arena icons live in web/icons as the map name with underscores (Flying Cloud -> Flying_Cloud.png); "Default Map" has none.
const mapIcon=m=>m&&!/^default/i.test(m)?`<img class="map-ic" src="/icons/${encodeURIComponent(m.trim().replace(/ /g,'_'))}.png" alt="" onerror="this.remove()">`:'';
let leagues=[], currentLeague=null, currentSeason=null, teamsById={}, heroIcons={};
// A team's picture: its country flag when it has a country code (national teams), else its logo from web/teams.
const teamMark=(team,cls,attrs='')=>team?.countryCode
 ?flagSvg(team.countryCode,team.name||team.countryCode,cls+' is-flag')
 :team?.logo?`<img class="${cls}" src="/teams/${esc(team.logo)}" alt="" ${attrs} onerror="this.remove()">`:'';

// League bar: one button per league_id. Season bar below it: the seasons of the chosen
// league, in file order (newest first). The last season picked in each league is remembered.
const STATUS_TAG={active:'Ongoing',completed:'Completed',upcoming:'Upcoming'};
const seasonTag=s=>STATUS_TAG[s]?t('pl.season.'+s,STATUS_TAG[s]):'';
// match status and round names shown in Khmer when the site is in Khmer; the CSV keeps the English values
const statusTxt=s=>t('pl.status.'+s,s);
// full round names: "upper semifinal" in the CSV shows as "Upper Bracket Semifinals"
const ROUND_EN={'upper quarterfinal':'Upper Bracket Quarterfinals','upper semifinal':'Upper Bracket Semifinals','upper final':'Upper Bracket Final',
 'lower quarterfinal':'Lower Bracket Quarterfinals','lower semifinal':'Lower Bracket Semifinals','lower final':'Lower Bracket Final',
 'play-in semifinal':'Play-in Semifinals','play-in final':'Play-in Final','play-in':'Play-in','last chance':'Last Chance','grand final':'Grand Final'};
const roundTxt=r=>t('pl.round.'+String(r).replace(/\s+/g,'-'),ROUND_EN[String(r).toLowerCase()]||cap(r));
let leagueOrder=[], lastSeason={};
async function loadLeagues(){
 try{
  leagues=await call(COMPETITION_CONFIG.endpoint||'/api/leagues');
  if(leagues.error)throw new Error(leagues.error);
  leagueOrder=[...new Set(leagues.map(l=>l.id))];
  // A link like /league?league=mpl-kh&season=2026-split-2&match=M123 (used by the home page) opens that exact match.
  const want=new URLSearchParams(location.search);
  let wantLeague=want.get('league'),wantSeason=want.get('season');const wantMatch=want.get('match');
  // national event links may name the event id instead (/nation?event=iesf_2025_men&match=...)
  const byEvent=want.get('event')&&leagues.find(l=>l.eventId===want.get('event'));
  if(byEvent){wantLeague=byEvent.id;wantSeason=byEvent.season}
  if(wantLeague&&leagues.some(l=>l.id===wantLeague)){
   if(wantSeason&&leagues.some(l=>l.id===wantLeague&&l.season===wantSeason))lastSeason[wantLeague]=wantSeason;
   await selectLeague(wantLeague);
   if(wantMatch)focusMatch(wantMatch);
  }
  else if(leagues.length) selectLeague(leagues[0].id);
  else if(COMPETITION_CONFIG.emptyText){
   $('#leagueBar').innerHTML=`<span class="empty">${esc(COMPETITION_CONFIG.emptyText)}</span>`;
   $('#seasonBar').innerHTML=''; $('#tabs').hidden=true;
   $('#standingsEmpty').textContent=COMPETITION_CONFIG.emptyText; $('#standingsEmpty').hidden=false;
  }
 }catch(e){$('#leagueBar').innerHTML=`<span style="color:var(--mut)">${t('pl.failLeagues','Failed to load leagues')}</span>`;}
}
function renderLeagueBar(){
 const bar=$('#leagueBar');
 bar.innerHTML=leagueOrder.map(id=>{const l=leagues.find(x=>x.id===id);
  return `<button type="button" class="league-btn${id===currentLeague?' active':''}" data-id="${esc(id)}" title="${esc(l.region)} - ${esc(l.country)}">${l.logo?`<img src="/leagues/${esc(l.logo)}" alt="" onerror="this.remove()">`:''}${esc(l.name)}</button>`;}).join('');
 bar.querySelectorAll('.league-btn').forEach(btn=>btn.onclick=()=>selectLeague(btn.dataset.id));
}
function renderSeasonBar(){
 const bar=$('#seasonBar');
 const seasons=leagues.filter(l=>l.id===currentLeague);
 bar.innerHTML=`<span class="season-lbl">${COMPETITION_CONFIG.seasonLabel||t('pl.season','Season')}</span>`+seasons.map(l=>`<button type="button" class="season-btn${l.season===currentSeason?' active':''}" data-season="${esc(l.season)}">${esc(seasonName(l.season))}${STATUS_TAG[l.status]?`<span class="season-st st-${esc(l.status)}">${seasonTag(l.status)}</span>`:''}</button>`).join('');
 bar.querySelectorAll('.season-btn').forEach(btn=>btn.onclick=()=>selectSeason(btn.dataset.season));
}
async function selectLeague(id){
 currentLeague=id;
 standingsWeek=0;
 const seasons=leagues.filter(l=>l.id===id);
 currentSeason=(seasons.find(l=>l.season===lastSeason[id])||seasons[0])?.season||'';
 renderLeagueBar(); renderSeasonBar();
 await loadData();
}
async function selectSeason(season){
 if(season===currentSeason) return;
 currentSeason=season; lastSeason[currentLeague]=season; standingsWeek=0;
 renderSeasonBar();
 await loadData();
}
function setTab(tab){
 $$('#tabs .tab').forEach(t=>t.classList.toggle('active',t.dataset.tab===tab));
 $$('#standingsPanel,#matchesPanel,#teamsPanel,#draftsPanel,#heroesPanel,#bracketPanel').forEach(p=>p.hidden=true);
 $('#'+tab+'Panel').hidden=false;
}
$$('#tabs .tab').forEach(t=>t.onclick=()=>setTab(t.dataset.tab));

async function loadBracket(matches,standings=[]){
 const tab=$('#bracketTab'),panel=$('#bracketPanel');
 const bracketRoot=COMPETITION_CONFIG.bracketRoot||'pro-brackets';
 const url='/bracket-data/'+bracketRoot+'/'+encodeURIComponent(currentLeague)+'/'+encodeURIComponent(currentSeason)+'.json';
 try{
  const response=await fetch(url,{cache:'no-cache'});
  if(!response.ok)throw new Error('No bracket configuration');
  const config=await response.json();
  if(!config.image&&(!Array.isArray(config.brackets)||!config.brackets.length))throw new Error('Empty bracket configuration');
  tab.hidden=false;
  const rankings={};
  // group finishing order seeds the playoffs; only the main table counts, never an extra stage's table
  (standings||[]).filter(row=>!row.stage).forEach(row=>{const group=teamsById[row.teamId]?.group||'';if(group)(rankings[group]??=[]).push(row.teamId)});
  window.JongraiBracket.render($('#bracketContent'),config,matches,
   id=>teamsById[id]?.name||id,
   id=>teamMark(teamsById[id],'bracket-team-logo','loading="lazy"'),rankings);
 }catch(e){
  tab.hidden=true;panel.hidden=true;
  if(tab.classList.contains('active'))setTab('standings');
  $('#bracketContent').innerHTML='';
 }
}


async function loadData(){
 if(!currentLeague) return;
 try{
  const ls='league='+encodeURIComponent(currentLeague), season=ls+'&season='+encodeURIComponent(currentSeason);
  const [standings,matches,teams,drafts,heroes]=await Promise.all([
   call('/api/standings?'+season),call('/api/matches?'+season),call('/api/teams?'+season),call('/api/drafts?'+season),call('/api/heroes').catch(()=>[])]);
  const failed=[standings,matches,teams,drafts].find(r=>r.error);
  if(failed)throw new Error(failed.error);

  teamsById={};
  teams.forEach(t=>teamsById[t.id]=t);
  heroIcons={};
  if(Array.isArray(heroes))heroes.forEach(h=>{heroIcons[String(h.name).toLowerCase()]={icon:h.icon||'',slug:h.slug||''}});
  standingsAll=standings;
  standingsWeeks=standingsWeeksFor(matches);
  if(!standingsWeeks.includes(standingsWeek))standingsWeek=standingsWeeks.at(-1)||0;
  let shownStandings=standings;
  if(standingsWeek){
   shownStandings=await call('/api/standings?'+season+'&week='+encodeURIComponent(standingsWeek));
   if(shownStandings.error)throw new Error(shownStandings.error);
  }
  renderStandings(shownStandings);
  renderMatches(matches,drafts);
  renderTeams(teams);
  renderDrafts(drafts,matches);
  await loadBracket(matches,standings);
  hsSeason=drafts;
  refreshHeroes();
 }catch(e){
  console.error(e);
  $('#standingsEmpty').hidden=false;
  $('#matchesEmpty').hidden=false;
  $('#teamsEmpty').hidden=false;
  $('#draftsEmpty').hidden=false;
  $('#heroesEmpty').hidden=false;
 }
}
// Heroes tab: how often each hero was picked, banned and won with in the chosen season, counted from its drafts.
// Pick %, ban % and presence are shares of all games; win % is wins divided by picks (only shown once a hero has enough picks).
let hsSeason=[], hsAll=null, hsScope='season', hsShown=[], hsSort={key:'presence',dir:-1};
const hsPct=v=>(v*100).toFixed(1)+'%';
function heroStats(drafts){
 const m=new Map();
 const row=n=>{let r=m.get(n);if(!r){r={name:n,picks:0,bans:0,wins:0,decided:0};m.set(n,r)}return r};
 drafts.forEach(d=>{
  [[d.bluePicks,d.blueTeamId],[d.redPicks,d.redTeamId]].forEach(([picks,team])=>(picks||[]).forEach(n=>{
   const r=row(n); r.picks++;
   if(d.winnerTeamId){r.decided++; if(d.winnerTeamId===team)r.wins++}   // a game with no recorded winner counts as a pick only
  }));
  [...(d.blueBans||[]),...(d.redBans||[])].forEach(n=>row(n).bans++);
 });
 const games=drafts.length, share=(n,of)=>of?n/of:0;
 return {games,rows:[...m.values()].map(r=>({...r,pickRate:share(r.picks,games),banRate:share(r.bans,games),
  presence:share(r.picks+r.bans,games),winRate:share(r.wins,r.decided)}))};
}
// a hero that is in the roster links to its page (/heroes/<slug>), same as its icon
function heroName(name){
 const h=heroIcons[String(name).toLowerCase()];
 return h&&h.slug?`<a class="hs-name" href="/heroes/${esc(h.slug)}">${esc(name)}</a>`:esc(name);
}
// the Heroes tab counts this season's games, or (scope "all") every recorded game of every league, fetched once on first use
async function refreshHeroes(){
 let list=hsSeason;
 if(hsScope==='all'){
  if(!hsAll){const allKey=COMPETITION_CONFIG.allDraftsKey||'all';const r=await call('/api/drafts?league='+encodeURIComponent(allKey)).catch(()=>[]);hsAll=Array.isArray(r)?r:[]}
  list=hsAll;
 }
 renderHeroes(list);
}
function renderHeroes(drafts){
 hsShown=drafts||[];
 const body=$('#heroesBody'), empty=$('#heroesEmpty'), sel=$('#hsMin');
 const keep=sel.value||'5';
 sel.innerHTML=[1,3,5,10].map(n=>`<option value="${n}"${String(n)===keep?' selected':''}>${esc(t('pl.hs.picksN','{n}+ picks',{n}))}</option>`).join('');
 const {games,rows}=heroStats(hsShown);
 const leagues=new Set(hsShown.map(d=>d.leagueId)).size;
 $('#hsGames').textContent=!games?'':hsScope==='all'?t('pl.hs.gamesLeagues','{n} games from {l} leagues',{n:games,l:leagues}):t('pl.hs.games','{n} games',{n:games});
 if(!rows.length){body.innerHTML='';empty.hidden=false;return}
 empty.hidden=true;
 const min=+sel.value, {key,dir}=hsSort;
 // a win rate from too few picks is hidden, and sinks to the bottom when sorting by win %
 rows.forEach(r=>{if(r.decided<min)r.winRate=-1});
 rows.sort((a,b)=>dir*(key==='name'?a.name.localeCompare(b.name):a[key]-b[key])||b.presence-a.presence||a.name.localeCompare(b.name));
 $$('#heroesPanel th[data-sort]').forEach(th=>{const on=th.dataset.sort===key;th.classList.toggle('sorted',on);th.dataset.dir=on?(dir<0?'\u25BC':'\u25B2'):''});
 body.innerHTML=rows.map((r,i)=>{
  const known=r.winRate>=0, wcls=known?(r.winRate>.5?'win':r.winRate<.5?'loss':''):'dim';
  return `<tr>
   <td class="c-pos">${i+1}</td>
   <td class="c-team"><div class="hs-hero">${heroHtml(r.name,'')}<span class="team-name">${heroName(r.name)}</span></div></td>
   <td>${r.picks}</td><td>${hsPct(r.pickRate)}</td>
   <td>${r.bans}</td><td>${hsPct(r.banRate)}</td>
   <td><span class="pts">${hsPct(r.presence)}</span></td>
   <td>${r.wins}</td><td class="${wcls}">${known?hsPct(r.winRate):'\u2013'}</td>
  </tr>`}).join('');
}
$$('#heroesPanel th[data-sort]').forEach(th=>th.onclick=()=>{
 const k=th.dataset.sort;
 hsSort=hsSort.key===k?{key:k,dir:-hsSort.dir}:{key:k,dir:k==='name'?1:-1};
 renderHeroes(hsShown);
});
$('#hsMin').onchange=()=>renderHeroes(hsShown);
$('#hsScope').onchange=e=>{hsScope=e.target.value;refreshHeroes()};
/* One standings table (a group, or a whole extra stage such as "Last Chance"). */
const standTable=rows=>`<div class="stand-wrap"><table class="stand group-table"><thead><tr>
     <th class="c-pos">#</th><th class="c-team">${esc(t('pl.col.team','Team'))}</th>
     <th title="Matches played">${esc(t('pl.col.p','P'))}</th>
     <th title="Wins">${esc(t('pl.col.w','W'))}</th>
     <th title="Draws">${esc(t('pl.col.d','D'))}</th>
     <th title="Losses">${esc(t('pl.col.l','L'))}</th>
     <th title="Games won">GF</th><th title="Games lost">GA</th>
     <th title="Game difference">GD</th><th title="Points">${esc(t('pl.col.pts','Pts'))}</th>
    </tr></thead><tbody>${rows.map(s=>{
     const team=teamsById[s.teamId]||{name:s.teamId,logo:'',shortName:''};
     const dim=v=>v===0?' dim':'';
     return `<tr>
      <td class="c-pos"><span class="rank${s.position<=3?' r'+s.position:''}">${s.position}</span></td>
      <td class="c-team"><div class="team-cell">${teamMark(team,'team-logo')}<div><div class="team-name">${esc(team.name||s.teamId)}</div><div class="team-short">${esc(teamShort(team))}</div>${teamOrigin(team)?`<div class="team-origin">From ${esc(teamOrigin(team))}</div>`:''}</div></div></td>
      <td>${s.played}</td><td class="win${dim(s.won)}">${s.won}</td>
      <td class="draw${dim(s.draw)}">${s.draw}</td><td class="loss${dim(s.lost)}">${s.lost}</td>
      <td>${s.gf}</td><td>${s.ga}</td>
      <td class="${s.gd>0?'win':s.gd<0?'loss':'dim'}">${s.gd>0?'+':''}${s.gd}</td>
      <td><span class="pts">${s.points}</span></td>
     </tr>`;
    }).join('')}</tbody></table></div>`;

/* Standings: the main table (split into groups when teams have one), plus any extra stage of the season.
   Extra stages come from the matches' stage column; pills switch between them. */
let standingsStage='', standingsWeek=0, standingsWeeks=[], standingsAll=[], standingsWeekRequest=0;
const standingsWeeksFor=matches=>[...new Set(matches.filter(m=>{
 const type=String(m.matchType||'').trim().toLowerCase();
 return !(m.stage||'').trim()&&['regular','group','group stage'].includes(type)&&Number(m.week)>0;
}).map(m=>Number(m.week)))].sort((a,b)=>a-b);
async function selectStandingsWeek(week){
 standingsWeek=week;
 const league=currentLeague, season=currentSeason, request=++standingsWeekRequest;
 const data=week?await call('/api/standings?league='+encodeURIComponent(league)+'&season='+encodeURIComponent(season)+'&week='+encodeURIComponent(week)):standingsAll;
 if(data.error)throw new Error(data.error);
 if(request===standingsWeekRequest&&league===currentLeague&&season===currentSeason)renderStandings(data);
}
function renderStandings(data){
 const main=data.filter(s=>!s.stage), stages=[...new Set(data.filter(s=>s.stage).map(s=>s.stage))];
 let bar=$('#standingsStageBar'), extra=$('#standingsStages');
 if(!bar){
  bar=document.createElement('div');bar.id='standingsStageBar';bar.className='stage-bar';
  $('#standingsPanel').prepend(bar);
  extra=document.createElement('div');extra.id='standingsStages';extra.className='standings-groups';
  $('#standingsPanel').append(extra);
 }
 let weekBar=$('#standingsWeekBar');
 if(!weekBar){
  weekBar=document.createElement('div');weekBar.id='standingsWeekBar';weekBar.className='standings-week';
  bar.after(weekBar);
 }
 if(standingsWeeks.length){
  weekBar.hidden=false;
  weekBar.innerHTML=`<label for="standingsWeekSelect">${esc(t('pl.standingsWeek','Standings after'))}</label><select id="standingsWeekSelect" aria-label="${esc(t('pl.standingsWeek','Standings after'))}">${standingsWeeks.map(week=>`<option value="${week}"${week===standingsWeek?' selected':''}>${esc(t('pl.week','Week {n}',{n:week}))}</option>`).join('')}</select>`;
  $('#standingsWeekSelect').onchange=e=>selectStandingsWeek(Number(e.target.value)).catch(console.error);
 }else{weekBar.hidden=true;weekBar.innerHTML=''}
 if(!stages.includes(standingsStage))standingsStage='';
 if(stages.length){
  const mainName=main.some(s=>(teamsById[s.teamId]?.group||'').trim())?t('pl.groupStage','Group Stage'):t('pl.regularStage','Regular Season');
  bar.hidden=false;
  bar.innerHTML=[['',mainName],...stages.map(x=>[x,x])].map(([k,n])=>`<button type="button" class="season-btn${k===standingsStage?' active':''}" data-stage="${esc(k)}" aria-pressed="${k===standingsStage}">${esc(n)}</button>`).join('');
  bar.querySelectorAll('button').forEach(btn=>btn.onclick=()=>{standingsStage=btn.dataset.stage;renderStandings(data)});
 }else{bar.hidden=true;bar.innerHTML=''}
 if(standingsStage){
  $('#standingsPanel .stand-wrap').hidden=true;$('#standingsGroups').hidden=true;$('#standingsEmpty').hidden=true;
  extra.hidden=false;
  const stageRows=data.filter(s=>s.stage===standingsStage);
  const stageGroups=[...new Set(stageRows.map(s=>(s.group||'').trim()).filter(Boolean))].sort();
  extra.innerHTML=stageGroups.length
   ? stageGroups.map(g=>`<section class="group-standing"><h3>${esc(standingsStage)} · ${esc(t('nt.group','Group'))} ${esc(g)}</h3>${standTable(stageRows.filter(s=>(s.group||'').trim()===g))}</section>`).join('')
   : `<section class="group-standing"><h3>${esc(standingsStage)}</h3>${standTable(stageRows)}</section>`;
  return;
 }
 extra.hidden=true;extra.innerHTML='';
 renderMainStandings(main);
}

function renderMainStandings(data){
 const body=$('#standingsBody'), empty=$('#standingsEmpty');
 const normalWrap=$('#standingsPanel .stand-wrap'), groupsWrap=$('#standingsGroups');
 const grouped=data.some(s=>(teamsById[s.teamId]?.group||'').trim());
 if(!data.length){body.innerHTML='';groupsWrap.innerHTML='';groupsWrap.hidden=true;normalWrap.hidden=false;empty.hidden=false;return}
 empty.hidden=true;
 if(grouped){
  normalWrap.hidden=true;groupsWrap.hidden=false;
  const groups=[...new Set(data.map(s=>(teamsById[s.teamId]?.group||'').trim()).filter(Boolean))].sort();
  groupsWrap.innerHTML=groups.map(group=>{
   const rows=data.filter(s=>(teamsById[s.teamId]?.group||'').trim()===group);
   return `<section class="group-standing">
    <h3>Group ${esc(group)}</h3>
    ${standTable(rows)}
   </section>`;
  }).join('');
  body.innerHTML='';
  return;
 }
 groupsWrap.hidden=true;groupsWrap.innerHTML='';normalWrap.hidden=false;
 const dim=v=>v===0?' dim':'';
 body.innerHTML=data.map(s=>{
  const team=teamsById[s.teamId]||{name:s.teamId,logo:'',shortName:''};
  return `<tr>
   <td class="c-pos"><span class="rank${s.position<=3?' r'+s.position:''}">${s.position}</span></td>
   <td class="c-team"><div class="team-cell">${teamMark(team,'team-logo')}<div><div class="team-name">${esc(team.name||s.teamId)}</div><div class="team-short">${esc(teamShort(team))}</div>${teamOrigin(team)?`<div class="team-origin">From ${esc(teamOrigin(team))}</div>`:''}</div></div></td>
   <td>${s.played}</td><td class="win${dim(s.won)}">${s.won}</td><td class="draw${dim(s.draw)}">${s.draw}</td>
   <td class="loss${dim(s.lost)}">${s.lost}</td><td>${s.gf}</td><td>${s.ga}</td>
   <td class="${s.gd>0?'win':s.gd<0?'loss':'dim'}">${s.gd>0?'+':''}${s.gd}</td><td><span class="pts">${s.points}</span></td>
  </tr>`;
 }).join('');
}
function matchTeam(id,state){
 const t=teamsById[id]||{name:id,logo:'',shortName:id};
 const logo=t.countryCode?teamMark(t,'match-flag'):t.logo?`<img src="/teams/${esc(t.logo)}" alt="" loading="lazy" onerror="this.parentElement.classList.add('nologo');this.remove()">`:'';
 return `<div class="match-team ${state}"><div class="match-logo${t.logo||t.countryCode?'':' nologo'}" data-s="${esc(teamShort(t)||t.name||id)}">${logo}</div><span class="match-team-tx"><span class="match-team-name">${esc(t.name||id)}</span>${teamOrigin(t)?`<span class="match-team-origin">From ${esc(teamOrigin(t))}</span>`:''}</span></div>`;
}
/* Matches and drafts are listed by day: the date is written once, each match is one quiet row. */
function whenParts(v){
 const m=/^(\d{4})-(\d{2})-(\d{2})\s*-?\s*(\d{1,2}:\d{2})\s*(\w+)?/.exec(v||'');
 return m?{day:`${m[1]}-${m[2]}-${m[3]}`,time:m[4],tz:m[5]?t('tz.'+m[5],m[5]):''}:{day:'',time:'',tz:''};
}
function byDay(items,timeOf){
 const days=new Map();
 items.forEach(x=>{const d=whenParts(timeOf(x)).day||'tbd';if(!days.has(d))days.set(d,[]);days.get(d).push(x)});
 return [...days];
}
const dayHead=(day,sub)=>`<div class="mday"><h4>${day==='tbd'?esc(t('pl.dateTbc','Date to be confirmed')):esc(fmtDate(day))}</h4>${sub?`<span>${esc(sub)}</span>`:''}</div>`;
const rowWhen=v=>{const w=whenParts(v);return `<div class="mrow-when"><b>${esc(w.time||'—')}</b>${w.tz?`<small>${esc(w.tz)}</small>`:''}</div>`};
let draftMatchIds=new Set();
function renderMatches(data,drafts){
 const list=$('#matchesList'), empty=$('#matchesEmpty');
 if(!data.length){list.innerHTML='';empty.hidden=false;return}
 empty.hidden=true;
 draftMatchIds=new Set((drafts||[]).map(d=>d.matchId));
 const stageOf=m=>String(m.matchType||'').trim().toLowerCase();
 const isGroupStage=m=>['group','group stage'].includes(stageOf(m));
 const isRegular=m=>stageOf(m)==='regular';
 const byTime=(a,b)=>String(a.scheduledTime||'').localeCompare(String(b.scheduledTime||''));
 const staged=m=>!!(m.stage||'').trim();
 const regular=data.filter(m=>isRegular(m)&&!staged(m)).sort(byTime);
 const groupStage=data.filter(m=>isGroupStage(m)&&!staged(m)).sort(byTime);
 const extraStages=[...new Set(data.filter(staged).map(m=>m.stage.trim()))];
 const playoffs=data.filter(m=>!isRegular(m)&&!isGroupStage(m)&&!staged(m)).sort(byTime);
 const row=m=>{
  const done=m.status==='completed'||m.status==='finished'||m.status==='forfeit', live=m.status==='live';
  const ls=m.team1Score, rs=m.team2Score, bo=boOf(m,ls,rs,done);
  const scored=done||(live&&ls>=0&&rs>=0);
  const s1=done&&ls<rs?'is-lose':'', s2=done&&rs<ls?'is-lose':'';
  const score=scored?`<span class="${ls>rs?'w':''}">${ls}</span><i>:</i><span class="${rs>ls?'w':''}">${rs}</span>`:`<em>${esc(t('pl.vs','vs'))}</em>`;
  const round=isRegular(m)||isGroupStage(m)?'':roundTxt(m.matchType);
  const at=m.status==='scheduled'?matchEpoch(m.scheduledTime):NaN;
  const tag=done?'':!isNaN(at)&&at>Date.now()-6*3600e3?`<span class="mrow-cd" data-start="${at}">${esc(countdownShort(at-Date.now()))}</span>`:`<span class="mrow-status ${STATUS_CLS[m.status]||''}">${esc(statusTxt(m.status))}</span>`;
  const open=draftMatchIds.has(m.id);
  return `<div class="mrow${open?' has-draft':''}${m.prediction?' has-odds':''}" id="match-${esc(m.id)}"${open?` data-match="${esc(m.id)}" role="button" tabindex="0" title="${esc(t('pl.openDraft','Open the draft'))}"`:''}>
   ${rowWhen(m.scheduledTime)}${matchTeam(m.team1Id,'l '+s1)}<div class="mrow-score">${score}</div>${matchTeam(m.team2Id,'r '+s2)}
   <div class="mrow-meta">${round?`<span class="mrow-round">${esc(round)}</span>`:''}${bo?`<span class="mrow-bo">${bo}</span>`:''}${done&&COMPETITION_CONFIG.unrated?`<span class="mrow-unrated" title="${esc(t('pl.unratedT','Cambodian events do not change Club ELO'))}">${esc(t('pl.unrated','Unrated'))}</span>`:''}${tag}${open?'<span class="mrow-go" aria-hidden="true">›</span>':''}</div>${oddsBlock(m.prediction)}
  </div>`;
 };
 const days=(items,sub)=>byDay(items,m=>m.scheduledTime).map(([day,ms])=>`<div class="mday-group">${dayHead(day,sub(ms[0]))}<div class="mrows">${ms.map(row).join('')}</div></div>`).join('');
 const section=(title,items,sub)=>items.length?`<section class="match-stage-section"><h3>${esc(title)}</h3><div class="mday-grid">${days(items,sub)}</div></section>`:'';
 list.innerHTML=section(t('pl.regularStage','Regular Season'),regular,m=>t('pl.weekDayShort','Week {w} · Day {d}',{w:m.week,d:m.day}))
  +section(t('pl.groupStage','Group Stage'),groupStage,()=>'')
  +extraStages.map(st=>section(st,data.filter(m=>(m.stage||'').trim()===st).sort(byTime),()=>'')).join('')
  +section(t('pl.playoffs','Playoffs'),playoffs,()=>'');
}
// Win chance of an upcoming match, worked out by the server: a split bar, then what it rests on.
function oddsBlock(p){
 if(!p)return '';
 let a=Math.round(p.team1*100), d=Math.round(p.draw*100), b=100-a-d;
 const form=f=>f?[...f].map(c=>`<i class="f${c}">${c}</i>`).join(''):'–';
 const h=p.h2h, met=h[0]+h[1]+h[2];
 const part=(label,x,y)=>`<span class="od-x">${x}</span><span class="od-k">${esc(label)}</span><span class="od-y">${y}</span>`;
 return `<details class="mrow-odds"><summary title="${esc(t('pl.odds.why','What this is based on'))}">
   <b class="${a>=b?'fav':''}">${a}%</b><span class="od-bar"><i style="width:${a}%"></i><i class="od-d" style="width:${d}%"></i><i style="width:${b}%"></i></span><b class="${b>a?'fav':''}">${b}%</b>
   <small>${esc(t('pl.odds.title','Win chance'))}${d?` · ${esc(t('pl.odds.draw','Draw {p}%',{p:d}))}`:''}</small></summary>
  <div class="od-grid">${part(t('pl.odds.elo','Elo rating'),Math.round(p.rating1).toLocaleString(),Math.round(p.rating2).toLocaleString())
   +part(t('pl.odds.form','Last 5 series'),form(p.form1),form(p.form2))
   +(met?part(t('pl.odds.h2h','Head to head'),h[0],h[1]):'')
   +(p.league?part(t('pl.odds.league','League Reputation'),p.league[0].toFixed(1),p.league[1].toFixed(1)):'')}</div>
  <p>${esc(p.limited?t('pl.odds.limited','One of these teams has very few rated games, so treat this as a rough guess.'):t('pl.odds.note','An estimate from past results. It does not know about roster changes or the draft.'))}</p></details>`;
}
// Show one match from a link: open the Matches tab, scroll to its row and let it glow for a moment.
function focusMatch(id){
 setTab('matches');
 const row=document.getElementById('match-'+id);
 if(!row)return;
 requestAnimationFrame(()=>{
  row.scrollIntoView({behavior:'smooth',block:'center'});
  row.classList.add('is-target');
  setTimeout(()=>row.classList.remove('is-target'),4200);
 });
}
// A match row with a recorded draft opens that draft in the Drafts tab.
function openDraft(id){
 setTab('drafts');
 const el=document.getElementById('mc-'+id);
 if(!el)return;
 el.open=true;
 requestAnimationFrame(()=>el.scrollIntoView({behavior:'smooth',block:'start'}));
}
$('#matchesList')?.addEventListener('click',e=>{const r=e.target.closest('.mrow[data-match]');if(r&&!e.target.closest('a'))openDraft(r.dataset.match)});
$('#matchesList')?.addEventListener('keydown',e=>{const r=e.target.closest('.mrow[data-match]');if(r&&(e.key==='Enter'||e.key===' ')){e.preventDefault();openDraft(r.dataset.match)}});
function renderTeams(data){
 const grid=$('#teamsGrid'), empty=$('#teamsEmpty');
 if(!data.length){grid.innerHTML='';empty.hidden=false;return}
 empty.hidden=true;
 grid.innerHTML=data.map(t=>`<div class="card" style="text-align:center">
  ${t.countryCode?teamMark(t,'team-card-flag'):`<img src="/teams/${esc(t.logo||'')}" alt="" style="display:block;width:64px;height:64px;margin:0 auto 8px;border-radius:8px;object-fit:contain" onerror="this.remove()">`}
  <div style="font-weight:600">${esc(t.name)}</div>
  <div style="color:var(--mut);font-size:12px">${[teamShort(t),t.city].filter(Boolean).map(esc).join(' · ')}${teamOrigin(t)?`<div class="team-origin">From ${esc(teamOrigin(t))}</div>`:''}</div>
  ${t.coach?`<div style="color:var(--mut);font-size:11px;margin-top:4px">${tr('pl.coach','Coach: {c}',{c:esc(t.coach)})}</div>`:''}
  ${t.group?`<div style="color:var(--mut);font-size:11px;margin-top:4px">${esc(tr('nt.group','Group'))} ${esc(t.group)}</div>`:''}
  <div style="margin-top:8px"><span class="badge" style="background:${t.status==='active'?'var(--blue)':'var(--mut)'}">${esc(tr('pl.team.'+t.status,t.status))}</span></div>
 </div>`).join('');
}
function fmtWhen(s){const m=/^(\d{4})-(\d{2})-(\d{2})\s*-?\s*(\d{1,2}:\d{2})\s*(\w+)?/.exec(s||'');
 // English keeps the zone code (ICT, PHT, ...); Khmer says whose local time it is (tz.<code> in km.json)
 return m?`${fmtDate(`${m[1]}-${m[2]}-${m[3]}`)} - ${m[4]}${m[5]?' '+t('tz.'+m[5],m[5]):''}`:(s||'')}
const fmtDur=s=>s>0?`${String(Math.floor(s/60)).padStart(2,'0')}:${String(s%60).padStart(2,'0')}`:'';
function heroFallback(img){const s=document.createElement('span');s.className=img.className+' hero-ic-miss';s.textContent=img.alt.slice(0,2);img.replaceWith(s)}
function heroHtml(name,side){
 const h=heroIcons[String(name).toLowerCase()]||{icon:'',slug:''};
 const pic=h.icon
  ?`<img class="hero-ic ${side}" src="/icons/${esc(h.icon)}" alt="${esc(name)}" loading="lazy" onerror="heroFallback(this)">`
  :`<span class="hero-ic hero-ic-miss ${side}">${esc(String(name).slice(0,2))}</span>`;
 // a hero that is in the roster links to its page: /heroes/<slug>
 return h.slug?`<a class="hero-link" href="/heroes/${esc(h.slug)}" title="${esc(name)}">${pic}</a>`
              :`<span class="hero-link" title="${esc(name)}">${pic}</span>`;
}
function teamBox(id,right,state=''){
 const t=teamsById[id]||{name:id,logo:''};
 const full=t.name||id, short=teamShort(t)||full;
 const logo=teamMark(t,'mc-logo');
 // collapsed card shows the short name, an opened card shows the full name (switched in CSS)
 const name=`<span class="nm nm-short" title="${esc(full)}">${esc(short)}</span><span class="nm nm-full">${esc(full)}</span>`;
 return `<div class="mc-team${right?' right':''}${state?' '+state:''}">${right?logo+name:name+logo}</div>`;
}
function gameBlock(d,leftId,matchMvp){
 const leftBlue=d.blueTeamId===leftId;
 const lSide=leftBlue?'blue':'red', rSide=leftBlue?'red':'blue';
 const lPicks=leftBlue?d.bluePicks:d.redPicks, rPicks=leftBlue?d.redPicks:d.bluePicks;
 const lBans=leftBlue?d.blueBans:d.redBans, rBans=leftBlue?d.redBans:d.blueBans;
 const lWon=d.winnerTeamId===leftId;
 const dur=fmtDur(d.duration);
 // a play-button arrow beside the game time points at the side that won the game
 const winner=d.winnerTeamId?(teamsById[d.winnerTeamId]||{}).name||d.winnerTeamId:'';
 const arrow=winner?`<i class="mc-win ${lWon?'to-left':'to-right'}" role="img" aria-label="${esc(t('pl.gameWon','{team} won',{team:winner}))}" title="${esc(t('pl.gameWon','{team} won',{team:winner}))}"><svg viewBox="0 0 12 14" aria-hidden="true"><path d="M10.5 1.6v10.8a1 1 0 0 1-1.5.86L1.7 7.86a1 1 0 0 1 0-1.72L9 .74a1 1 0 0 1 1.5.86z"/></svg></i>`:'';
 return `<div class="mc-game">
  <div class="mc-row"><span></span>
   <div class="mc-picks${d.winnerTeamId?(lWon?' won':' lost'):''}">${lPicks.map(h=>heroHtml(h,lSide)).join('')}</div>
   <div class="mc-center">${arrow}<b>${dur||'-'}</b><small>${t('pl.game','Game {n}',{n:d.gameNumber})}</small></div>
   <div class="mc-picks right${d.winnerTeamId?(lWon?' lost':' won'):''}">${rPicks.map(h=>heroHtml(h,rSide)).join('')}</div>
   <span></span></div>
  <div class="mc-row mc-bans"><span></span>
   <div class="mc-picks">${lBans.map(h=>heroHtml(h,lSide)).join('')}</div>
   <div class="mc-center">${t('pl.bans','Bans')}</div>
   <div class="mc-picks right">${rBans.map(h=>heroHtml(h,rSide)).join('')}</div><span></span></div>
  ${rateBlock(d,leftBlue,lSide,rSide,leftId)}
  <div class="mc-foot">${d.map?`<div class="mc-map"><span><i>${t('pl.map','Map')}</i> ${mapIcon(d.map)}${esc(d.map)}</span></div>`:''}
  ${d.mvp?`<div class="mc-mvp">MVP: <b>${esc(d.mvp)}</b></div>`:matchMvp?'':`<div class="mc-mvp none">${t('pl.mvpNone','MVP: not recorded')}</div>`}</div>
 </div>`;
}
// The Draft Analysis engine's rating of a recorded game (rating.blue = Blue's edge, rating.cats = [Blue share, Blue, Red]).
const RATE_CATS=[['counters','Counters'],['meta','Meta power'],['synergy','Synergy'],['lockdown','Lockdown'],['coord','Team coordination']];
const EVEN_EDGE=2;                     // 52-48 or closer is an even draft, 53-47 and wider favours a side
/** 'left' or 'right' for the side the engine favours, '' when the draft is even. */
function rateFavours(d,leftBlue){
 const r=d.rating;if(!r)return null;
 if(Math.abs(Math.round(r.blue)-50)<=EVEN_EDGE)return '';
 return (r.blue>50)===leftBlue?'left':'right';
}
function rateBlock(d,leftBlue,lSide,rSide,leftId){
 const r=d.rating;if(!r)return '';
 const l=leftBlue?r.blue:100-r.blue, fav=rateFavours(d,leftBlue);
 let verdict='';
 if(fav&&d.winnerTeamId){const hit=(fav==='left')===(d.winnerTeamId===leftId);
  verdict=hit?`<em class="hit">✓ ${esc(t('pl.rate.hit','Favoured side won'))}</em>`:`<em class="miss">✕ ${esc(t('pl.rate.miss','Upset'))}</em>`}
 else if(fav==='')verdict=`<em>${esc(t('pl.rate.even','Even draft'))}</em>`;
 const val=(v,i)=>i===1?Number(v).toFixed(1)+'%':String(v);
 const cats=r.cats.map((c,i)=>{const share=leftBlue?c[0]:100-c[0], lv=leftBlue?c[1]:c[2], rv=leftBlue?c[2]:c[1];
  const[k,en]=RATE_CATS[i];
  return `<div class="rc-row"><b class="${lSide}">${esc(val(lv,i))}</b><div><span>${esc(t('dr.cat.'+k,en))}</span><div class="rc-bar ${lSide}-${rSide}"><i style="width:${share}%"></i></div></div><b class="${rSide}">${esc(val(rv,i))}</b></div>`}).join('');
 const lotus=r.lotus?lotusBlock(r.lotus,leftBlue,lSide,rSide):'';
 return `<details class="mc-rate">
  <summary><b class="${lSide}">${l}</b><div class="rc-bar ${lSide}-${rSide}" role="img" aria-label="${esc(t('pl.rate.label','Draft rating {l} to {r}',{l,r:100-l}))}"><i style="width:${l}%"></i></div><b class="${rSide}">${100-l}</b>
   <small>${esc(t('pl.rate.title','Draft rating'))}${verdict}</small></summary>
  <div class="rc-cats">${cats}</div>${lotus}
 </details>`;
}
// The Lotus profile from the Draft Analysis page: nine axes, 0-10, both teams as petals (same drawing as draft.js).
const LOTUS_AXES=['Control','Damage','Durability','Burst','Engage','Sustain','Push','Early','Late'];
const SIDE_HEX={blue:'#4d8dff',red:'#ff5062'};
function lotusPetal(i,n,v,shift){
 const a=(-90+i*360/n+shift)*Math.PI/180,r=14+v/10*70,w=.2,c=100;
 const P=(ang,rad)=>[(c+Math.cos(ang)*rad).toFixed(1),(c+Math.sin(ang)*rad).toFixed(1)].join(' ');
 return`M${c} ${c} Q${P(a-w,r*.8)} ${P(a,r)} Q${P(a+w,r*.8)} ${c} ${c}Z`;
}
function lotusBlock(vals,leftBlue,lSide,rSide){
 const n=LOTUS_AXES.length,axis=k=>t('dr.axis.'+k.toLowerCase(),k);
 const L=LOTUS_AXES.map((k,i)=>leftBlue?vals[i*2]:vals[i*2+1]),R=LOTUS_AXES.map((k,i)=>leftBlue?vals[i*2+1]:vals[i*2]);
 const rings=[25,50,75].map(p=>`<circle cx="100" cy="100" r="${14+p*.7}" fill="none" stroke="rgba(241,222,186,.09)" stroke-dasharray="2 3"/>`).join('');
 const petals=(v,side,shift)=>v.map((x,i)=>`<path d="${lotusPetal(i,n,x,shift)}" fill="${SIDE_HEX[side]}" fill-opacity=".28" stroke="${SIDE_HEX[side]}" stroke-width="1.2"><title>${esc(axis(LOTUS_AXES[i]))} ${x}</title></path>`).join('');
 const labels=LOTUS_AXES.map((k,i)=>{const g=(-90+i*360/n)*Math.PI/180;
  const anc=LANG==='km'&&Math.abs(Math.cos(g))>.2?(Math.cos(g)>0?'start':'end'):'middle';
  return`<text x="${(100+Math.cos(g)*96).toFixed(1)}" y="${(103+Math.sin(g)*96).toFixed(1)}" text-anchor="${anc}">${esc(axis(k))}</text>`}).join('');
 const rows=LOTUS_AXES.map((k,i)=>`<div class="rl-row"><b class="${lSide}">${L[i]}</b><span>${esc(axis(k))}</span><b class="${rSide}">${R[i]}</b></div>`).join('');
 return `<div class="rc-lotus"><h4>${esc(t('dr.lotus','Lotus profile'))} <small>${esc(t('dr.lotus.sub','nine axes, 0–10'))}</small></h4>
  <div class="rl-body"><svg viewBox="${LANG==='km'?'-122 -8 386 216':'-38 -8 276 216'}" role="img" aria-label="${esc(t('dr.lotus','Lotus profile'))}">${rings}${petals(L,lSide,-7)}${petals(R,rSide,7)}<circle cx="100" cy="100" r="5" fill="#e4b553"/>${labels}</svg>
  <div class="rl-rows">${rows}</div></div></div>`;
}
/** How often the engine's favoured side won, over the games in the list. */
function rateSummary(data){
 let n=0,hit=0,even=0;
 data.forEach(d=>{if(!d.rating||!d.winnerTeamId)return;
  const fav=rateFavours(d,true);if(fav===''){even++;return}
  n++;if((fav==='left')===(d.winnerTeamId===d.blueTeamId))hit++});
 if(!n&&!even)return '';
 const pct=n?Math.round(hit*100/n):0;
 return `<div class="rate-sum"><p><b>${esc(t('pl.rate.sum','The draft rating favoured the winner in {hit} of {n} games ({pct}%).',{hit,n,pct}))}</b>${even?' '+esc(even===1?t('pl.rate.sumEven1','1 more game was an even draft, with no favourite, so it is left out.'):t('pl.rate.sumEven','{e} more games were even drafts, with no favourite, so they are left out.',{e:even})):''}</p>
  <small>${t('pl.rate.note','Rated by the Draft Analysis engine with today\'s hero stats (patch {p}), not the patch each game was played on.',{p:'<span data-patch></span>'})}</small></div>`;
}
function boOf(m,ls,rs,done){
 if(m&&m.bestOf>0)return 'Bo'+m.bestOf;                 // set best_of in pro-matches.csv
 if(!done)return '';
 const hi=Math.max(ls,rs), lo=Math.min(ls,rs);
 if(hi===1&&lo===1)return 'Bo2';
 return lo>0&&hi>lo?'Bo'+(2*hi-1):'';                   // a sweep is Bo2 or Bo3, so it needs best_of
}
function matchCard(m,games){
 const leftId=m?m.team1Id:games[0].blueTeamId;
 const rightId=m?m.team2Id:games[0].redTeamId;
 const done=!!m&&(m.status==='completed'||m.status==='finished');
 let ls,rs;
 if(done){ls=m.team1Score;rs=m.team2Score}
 else{ls=games.filter(g=>g.winnerTeamId===leftId).length;rs=games.filter(g=>g.winnerTeamId===rightId).length}
 const bo=boOf(m,ls,rs,done);
 const patches=[...new Set(games.map(g=>g.patch).filter(Boolean))];   // normally one patch per match; a match that spans two shows both
 const id=m?m.id:games[0].matchId;
 const lanes=['EXP','Jungle','Mid','Roam','Gold'].map(l=>`<span>${esc(t('lane.'+l.toLowerCase(),l))}</span>`).join('');
 return `<details class="mc" id="mc-${esc(id)}">
  <summary class="mrow">
   ${rowWhen(m&&m.scheduledTime)}
   ${teamBox(leftId,false,ls<rs?'is-lose':'')}
   <div class="mrow-score"><span class="${ls>rs?'w':''}">${ls}</span><i>:</i><span class="${rs>ls?'w':''}">${rs}</span></div>
   ${teamBox(rightId,true,rs<ls?'is-lose':'')}
   <div class="mrow-meta">${bo?`<span class="mrow-bo">${bo}</span>`:''}${patches.length?`<span class="mrow-patch">${esc(t('pl.patch','Patch'))} ${patches.map(esc).join(' · ')}</span>`:''}<span class="mc-more" data-show="${esc(t('pl.showDraft','Show draft'))}" data-hide="${esc(t('pl.hideDraft','Hide draft'))}"></span></div>
  </summary>
  <div class="mc-body"><div class="mc-row mc-lanes"><span></span><div class="mc-picks">${lanes}</div><div class="mc-center"></div><div class="mc-picks right">${lanes}</div><span></span></div>
   ${games.map(g=>gameBlock(g,leftId,m&&m.mvp)).join('')}
   ${m&&m.mvp?`<div class="mc-mvp match">${t('pl.matchMvp','Match MVP')}: <b>${esc(m.mvp)}</b></div>`:''}</div>
 </details>`;
}
function renderDrafts(data,matches){
 const list=$('#draftsList'), empty=$('#draftsEmpty');
 if(!data.length){list.innerHTML='';empty.hidden=false;return}
 empty.hidden=true;
 const byId={}; (matches||[]).forEach(m=>byId[m.id]=m);
 const groups=new Map();
 data.forEach(d=>{if(!groups.has(d.matchId))groups.set(d.matchId,[]);groups.get(d.matchId).push(d)});
 const cards=[...groups].map(([id,g])=>({m:byId[id],g:g.sort((a,b)=>a.gameNumber-b.gameNumber)}))
  .sort((a,b)=>String(a.m&&a.m.scheduledTime||'').localeCompare(String(b.m&&b.m.scheduledTime||'')));
 list.innerHTML=rateSummary(data)+byDay(cards,c=>c.m&&c.m.scheduledTime).map(([day,cs])=>`<div class="mday-group">${dayHead(day,'')}<div class="mrows">${cs.map(c=>matchCard(c.m,c.g)).join('')}</div></div>`).join('');
 meta();
}
// load the Khmer strings first so the league and season bars are drawn in the chosen language
i18nReady().then(()=>{shell(COMPETITION_CONFIG.route||'/league');loadLeagues()});
