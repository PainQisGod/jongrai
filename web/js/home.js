// Jongrai - production homepage. Keeps live draft, meta, news and hero-tip features.
let heroes=[],byName={};
const cap=s=>String(s||'').charAt(0).toUpperCase()+String(s||'').slice(1).toLowerCase();

async function drawBoard(){
 const [s,a]=await Promise.all([call('/api/state'),call('/api/analysis')]);
 const el=$('#board');
 if(s.error){el.innerHTML=`<h3>${t('home.board.title','Live board')}</h3><p style="color:var(--ember)">${esc(s.error)}</p>`;return}
 const bansOn=store.get('jongrai-bans')!=='off',total=bansOn?20:10;
 const n=s.blue.picks.length+s.red.picks.length+(bansOn?s.blue.bans.length+s.red.bans.length:0);
 const five=(side,list)=>`<div class="five ${side}">${Array.from({length:5},(_,i)=>{const p=list[i],h=p&&byName[p.name];return h?`<span class="f" title="${esc(h.name)}"><img src="${icon(h.icon)}" alt="${esc(h.name)}"></span>`:'<span></span>'}).join('')}</div>`;
 el.innerHTML=`<h3>${t('home.board.title','Live board')} <small><span class="live on"><i></i></span>${n?t('home.board.steps','{n} of {total} steps in',{n,total}):bansOn?t('home.board.waitBan','waiting for the first ban'):t('home.board.waitPick','waiting for the first pick')}</small></h3>
  <div class="vs">${five('blue',s.blue.picks)}<div class="edge"><span class="b">${a.blueEdge??50}</span><i>:</i><span class="r">${a.redEdge??50}</span><small>${t('home.board.edge','EDGE')}</small></div>${five('red',s.red.picks)}</div>
  <div class="meter"><i style="width:${a.blueEdge??50}%"></i></div>
  <p>${n?esc(a.headline||''):(bansOn?t('home.board.clearBan','The board is clear. Blue bans first, then the snake order takes over.'):t('home.board.clearPick','The board is clear. Blue picks first, then the snake order takes over.'))} ${n?`<span style="color:var(--ink-3)">· ${t('home.board.bans','{n} bans placed',{n:s.blue.bans.length+s.red.bans.length})}</span>`:''}</p>
  <a class="go" href="/draft">${n?t('home.board.continue','Continue this draft →'):t('home.board.start','Start drafting →')}</a>`;
}

function drawPulse(){
 const tops=[...heroes].sort((x,y)=>y.winRate-x.winRate).slice(0,5);
 $('#tops').innerHTML=tops.map((h,i)=>`<a class="top" href="/heroes/${esc(h.slug)}"><span class="rk num">0${i+1}</span>
  <img class="face" src="${icon(h.icon)}" alt=""><span><b>${esc(h.name)}</b><small>${esc(h.roles.map(cap).join(' / '))} · ${t('home.top.tier','tier')} ${esc(h.tier)} · ${esc(h.lanes.map(cap).join(' / '))}</small></span>
  <div class="wrn">${h.winRate.toFixed(2)}%<span>${t('home.top.win','WIN')}</span></div></a>`).join('');
 const banned=heroes.filter(h=>h.metaBan).sort((x,y)=>y.banRate-x.banRate).slice(0,7),max=banned[0]?banned[0].banRate:1;
 $('#bans').innerHTML=`<h3>${t('home.bans.title','Most banned')}</h3>`+banned.map((h,i)=>`<div class="brow"><img src="${icon(h.icon)}" alt=""><div class="bar"><i style="width:${h.banRate/max*100}%;animation-delay:${i*.07}s"></i><span>${esc(h.name)}</span></div><span class="num">${h.banRate.toFixed(1)}%</span></div>`).join('');
}

/** Rotating tip uses the real hero tips from heroes.csv and preserves the Khmer translation. */
function tips(){
 const pool=heroes.filter(h=>h.tip).map(h=>{const s=tipSections(h.tip);return{...h,tipPart:s[Math.floor(Math.random()*s.length)]}}).sort(()=>Math.random()-.5).slice(0,6);
 if(!pool.length){$('#tip').innerHTML='<p class="leader-empty">'+t('home.tips.none','Hero tips are not available right now.')+'</p>';return}
 let i=0,paused=false,t0=Date.now();const el=$('#tip');
 el.onmouseenter=()=>paused=true;el.onmouseleave=()=>{paused=false;t0=Date.now()};
 const show=()=>{const h=pool[i];el.classList.add('out');setTimeout(()=>{
  el.innerHTML=`<img class="face swap" src="${icon(h.icon)}" alt=""><div class="swap"><q>${esc(h.tipPart.text)}</q><cite>${esc(h.name)} · ${t('home.tip.by','Jongrai tip')}${h.tipPart.label?' · '+esc(h.tipPart.label):''}</cite><div class="dots">${pool.map((_,j)=>`<i class="${j===i?'on':''}"></i>`).join('')}</div></div>`;
  el.classList.remove('out')},el.innerHTML?300:0)};
 show();
 setInterval(()=>{if(paused||document.hidden||Date.now()-t0<7000)return;t0=Date.now();i=(i+1)%pool.length;show()},250);
}

/** The three newest real articles from /api/news; hidden when the newsroom has no articles. */
async function drawNews(){
 const list=await call('/api/news');
 if(!Array.isArray(list)||!list.length)return;
 const TY={patch:'Patch',skin:'Skin',event:'Event',esports:'Esports',news:'News'};
 const km=(a,en,k)=>LANG==='km'&&a[k]?a[k]:a[en];
 const left=a=>{if(!a.ends)return'';const end=new Date(a.ends+'T23:59:59'),d=Math.ceil((end-new Date())/864e5);
  return end<new Date()?'<span class="cd over">'+t('news.ended','Ended')+'</span>':`<span class="cd">${d<=1?t('news.endsToday','Ends today'):t('news.endsIn','Ends in {n} days',{n:d})}</span>`};
 $('#nws').innerHTML=list.slice(0,3).map(a=>`<a class="nw" href="/news/${encodeURIComponent(a.slug)}">
   <div class="cv">${a.image?`<img src="/news-media/${encodeURIComponent(a.image)}" alt="" loading="lazy">`:''}</div>
   <div class="tx"><div class="mt"><span class="ty ${esc(a.type)}">${esc(t('news.type.'+a.type,TY[a.type]||a.type))}</span><time>${esc(fmtDate(a.date))}</time>${left(a)}</div>
   <h3>${esc(km(a,'title','titleKm'))}</h3>${a.summary?`<p>${esc(km(a,'summary','summaryKm'))}</p>`:''}</div></a>`).join('');
 $('#news').hidden=false;
}

let homeLeague=null,homeTeams={},homeLeagueNames={},homeAllMatches=[],homeElo=[];
// Which page shows each competition: domestic leagues live on /league, international events on /international,
// national-team events on /nation (linked by event id instead of league and season).
const homeRoute={},homeSeason={},homeNational={};   // national event id -> {group, edition}
const matchLink=m=>homeNational[m.leagueId]
 ?'/nation?league='+encodeURIComponent(homeNational[m.leagueId].group)+'&season='+encodeURIComponent(homeNational[m.leagueId].edition)+'&match='+encodeURIComponent(m.id||'')
 :(homeRoute[m.leagueId]||'/league')+'?league='+encodeURIComponent(m.leagueId||'')+'&season='+encodeURIComponent(m.season||homeSeason[m.leagueId]||'')+'&match='+encodeURIComponent(m.id||'');
// a match's competition name; a competition with two seasons running names the season too (M8 Wildcard)
const compName=m=>homeLeagueNames[m.leagueId+'|'+m.season]||homeLeagueNames[m.leagueId]||m.leagueId||'';
function teamData(id,leagueId){return homeTeams[String(leagueId||'')+'|'+String(id)]||{id,name:id,shortName:id,logo:''}}
function teamMark(team){if(team.countryCode)return flagSvg(team.countryCode,team.name,'home-flag');return team.logo?'<img src="/teams/'+encodeURIComponent(team.logo)+'" alt="" loading="lazy" onerror="this.remove()">':'<span class="home-team-mark">'+esc((team.shortName||team.name||'?').slice(0,2))+'</span>'}
function dateTimeLabel(value){
 const m=/^(\d{4})-(\d{2})-(\d{2})\s*-?\s*(\d{1,2}:\d{2})\s*(\w+)?/.exec(value||'');
 if(!m)return value||'Time TBC';
 return `${fmtDate(`${m[1]}-${m[2]}-${m[3]}`)} · ${m[4]}${m[5]?' '+m[5]:''}`;
}
function stageLabel(match){
 // a named standings stage (for example "Last Chance" or "Second Round") names the match, with its stage group if any
 if(String(match.stage||'').trim())return match.stage.trim()+(match.stageGroup?` · ${t('nt.group','Group')} ${match.stageGroup}`:'');
 const type=String(match.matchType||'').trim();
 if(!type||type.toLowerCase()==='regular')return `Regular Season · Week ${match.week||'—'}`;
 return type.replace(/\b\w/g,c=>c.toUpperCase());
}
function renderMatches(){
 const host=$('#home-matches');
 const liveMatches=homeAllMatches.filter(m=>String(m.status).toLowerCase()==='live')
  .sort((a,b)=>String(a.scheduledTime||'').localeCompare(String(b.scheduledTime||'')));
 // Upcoming = scheduled and not yet more than a few hours past its start, in real time order across time zones.
 const now=Date.now();
 const upcoming=homeAllMatches.filter(m=>['scheduled','schedule'].includes(String(m.status).toLowerCase()))
  .map(m=>({m,at:matchEpoch(m.scheduledTime)})).filter(x=>isNaN(x.at)||x.at>now-6*3600e3)
  .sort((a,b)=>(isNaN(a.at)?Infinity:a.at)-(isNaN(b.at)?Infinity:b.at)).map(x=>x.m);
 // Newest first in real time, so results in different time zones (ICT, CT, WIB...) still line up correctly.
 const when=m=>{const at=matchEpoch(m.scheduledTime);return isNaN(at)?-Infinity:at};
 const results=homeAllMatches.filter(m=>['completed','finished','forfeit'].includes(String(m.status).toLowerCase()))
  .sort((a,b)=>when(b)-when(a));
 const showingLive=liveMatches.length>0;
 const showingUpcoming=upcoming.length>0;
 // Keep live fixtures first, but never hide the scheduled matches behind them.
 // Live first, then upcoming; recent results fill the rest so the list never looks empty next to the ELO table.
 const ahead=[...liveMatches,...upcoming].slice(0,5);
 const list=[...ahead,...results.slice(0,Math.max(0,5-ahead.length))];
 const mixed=ahead.length>0&&list.length>ahead.length;
 $('#home-matches-title').textContent=mixed?t('home.competition.upcomingRecent','Upcoming & Recent'):showingLive&&showingUpcoming?t('home.competition.liveUpcoming','Live & Upcoming Matches'):
  showingLive?t('home.competition.liveMatches','Live Matches'):
  showingUpcoming?t('home.competition.matches','Upcoming Matches'):t('home.competition.latest','Latest Results');
 if(!list.length){host.innerHTML='<p class="leader-empty">'+t('home.competition.none','There are no upcoming fixtures recorded for this season yet.')+' <a href="/league">'+t('home.competition.schedule','View the full schedule ↗')+'</a></p>';return}
 // Spotlight: every live match first (big score, pulsing LIVE); with nothing live, the next match and its countdown.
 const spotOf=(m,isLive)=>{
  const at=matchEpoch(m.scheduledTime),a=teamData(m.team1Id,m.leagueId),b=teamData(m.team2Id,m.leagueId);
  const head=`<span class="nm-eyebrow">${isLive?`<b class="nm-live">${esc(t('home.competition.live','LIVE'))}</b>`:esc(t('home.next.title','Next match'))} · ${esc(compName(m))} · ${esc(stageLabel(m))}</span>`;
  const teams=`<span class="nm-teams"><span class="nm-team">${teamMark(a)}<b>${esc(a.name||a.shortName||m.team1Id)}</b></span><i>${esc(t('pl.vs','vs'))}</i><span class="nm-team r"><b>${esc(b.name||b.shortName||m.team2Id)}</b>${teamMark(b)}</span></span>`;
  let mid,foot;
  if(isLive){
   const s1=Number(m.team1Score),s2=Number(m.team2Score),scored=s1>=0&&s2>=0;
   mid=`<span class="nm-score num">${scored?`<span class="${s1>s2?'w':''}">${s1}</span><i>:</i><span class="${s2>s1?'w':''}">${s2}</span>`:esc(t('home.competition.live','LIVE'))}</span>`;
   const started=!isNaN(at)&&at<Date.now()?Math.round((Date.now()-at)/60000):null;
   foot=`<span class="nm-when">${started!==null?esc(t('home.next.started','Started {n} min ago',{n:started}))+' · ':''}${m.bestOf?'Bo'+esc(m.bestOf)+' · ':''}${esc(t('home.next.follow','Follow the match →'))}</span>`;
  }else{
   const local=new Date(at).toLocaleString(LANG==='km'?'km-KH':undefined,{weekday:'short',day:'numeric',month:'short',hour:'2-digit',minute:'2-digit'});
   mid=`<span class="nm-clock num" data-start="${at}" data-cd="clock">${esc(countdownClock(at-Date.now()))}</span>`;
   foot=`<span class="nm-when">${esc(t('home.next.yourTime','Your time'))}: ${esc(local)}${m.bestOf?' · Bo'+esc(m.bestOf):''}</span>`;
  }
  return `<a class="next-match${isLive?' is-live':''}" href="${esc(matchLink(m))}">${head}${teams}${mid}${foot}</a>`;
 };
 const spot=liveMatches.length?liveMatches:upcoming.filter(m=>!isNaN(matchEpoch(m.scheduledTime))).slice(0,1);
 const nextHtml=spot.map(m=>spotOf(m,liveMatches.length>0)).join('');
 host.innerHTML=nextHtml+list.filter(m=>!spot.includes(m)).map(m=>{
  const a=teamData(m.team1Id,m.leagueId),b=teamData(m.team2Id,m.leagueId);
  const status=String(m.status).toLowerCase(),live=status==='live',done=['completed','finished','forfeit'].includes(status);
  const hasScore=Number(m.team1Score)>=0&&Number(m.team2Score)>=0;
  // Live fixtures without a real score yet (the feed sends -1 : -1) show LIVE instead of the placeholder.
  const score=live&&!hasScore?t('home.competition.live','LIVE'):done||live?esc(m.team1Score+' : '+m.team2Score):'VS';
  return `<a class="home-match" href="${esc(matchLink(m))}">
   <span class="home-match-meta"><span class="home-match-date">${esc(dateTimeLabel(m.scheduledTime))} · ${esc(compName(m))}</span><span class="home-match-stage">${esc(stageLabel(m))}</span>${!live&&!done&&!isNaN(matchEpoch(m.scheduledTime))?`<span class="home-match-state cd" data-start="${matchEpoch(m.scheduledTime)}">${esc(countdownShort(matchEpoch(m.scheduledTime)-Date.now()))}</span>`:`<span class="home-match-state ${live?'is-live':''}">${live?t('home.competition.live','LIVE'):done?t('home.competition.final','FINAL'):esc(m.bestOf?'BO'+m.bestOf:t('home.competition.upcoming','UPCOMING'))}</span>`}</span>
   <span class="home-match-team home-match-left">${teamMark(a)}<b>${esc(a.name||a.shortName||m.team1Id)}</b></span>
   <strong class="home-match-vs">${score}</strong>
   <span class="home-match-team home-match-right"><b>${esc(b.name||b.shortName||m.team2Id)}</b>${teamMark(b)}</span>
  </a>`;
 }).join('');
}
function renderElo(){
 const body=$('#home-leader-rows'),link=$('#leader-link');
 const rows=homeElo.filter(t=>t.qualified).sort((a,b)=>a.rank-b.rank).slice(0,6);
 body.innerHTML=rows.length?rows.map(team=>`<div class="leader-row">
  <span class="leader-team"><b>${String(team.rank).padStart(2,'0')}</b>${team.logo?'<img src="/teams/'+encodeURIComponent(team.logo)+'" alt="" loading="lazy" onerror="this.remove()">':''}<span>${esc(team.name)}</span></span>
  <span>${team.mapWins}</span><span>${team.mapLosses}</span><strong>${Math.round(team.rating).toLocaleString()}</strong>
 </div>`).join(''):`<p class="leader-empty">${esc(t('home.leader.noneElo','No qualified teams in the global ELO ranking yet.'))}</p>`;
 link.href='/elo';link.textContent=t('home.leader.eloLink','Full ELO ranking ↗');
}
async function homeData(path, timeoutMs=10000){
 const controller=new AbortController(),timer=setTimeout(()=>controller.abort(),timeoutMs);
 try{
  const response=await fetch(path,{signal:controller.signal});
  let data;try{data=await response.json()}catch(_){return{error:'Unreadable server response ('+response.status+').'}}
  return response.ok||data?.error?data:{error:'Server answered '+response.status+'.'};
 }catch(error){return{error:error.name==='AbortError'?'Request timed out.':'Cannot reach the server.'};}
 finally{clearTimeout(timer)}
}
async function drawCompetition(){
 const host=$('#home-matches');
 host.innerHTML='<div class="skel" style="height:170px"></div>';
 $('#home-leader-rows').innerHTML='<p class="leader-empty">'+t('home.leader.loading','Loading standings…')+'</p>';
 // Load ELO independently so a slow league/match request cannot hold the whole panel hostage.
 homeData('/api/elo').then(elo=>{
  homeElo=elo&&!elo.error&&Array.isArray(elo.teams)?elo.teams:[];
  renderElo();
 }).catch(()=>{ $('#home-leader-rows').innerHTML='<p class="leader-empty">'+t('home.leader.unavailable','ELO ranking is not available.')+'</p>'; });
 const [leagues,tournaments,development,thirdParty,cambodia,national]=await Promise.all([
  homeData('/api/leagues'),homeData('/api/international-tournaments'),
  homeData('/api/development-leagues'),homeData('/api/third-party-events'),homeData('/api/cambodia-events'),
  homeData('/api/national-feed')
 ]);
 // National-team events: every event's matches arrive in one request; teams show their country flag.
 const nationalMatches=national&&!national.error&&Array.isArray(national.matches)?national.matches:[];
 if(nationalMatches.length){
  (national.events||[]).forEach(e=>{homeNational[e.id]={group:e.group,edition:e.edition};homeLeagueNames[e.id]=[e.name,e.edition].filter(Boolean).join(' ')});
  (national.teams||[]).forEach(tm=>homeTeams[tm.eventId+'|'+tm.id]={id:tm.id,name:tm.name,shortName:tm.teamName||tm.countryCode,countryCode:tm.countryCode,logo:''});
 }
 const arr=x=>Array.isArray(x)?x:[];
 // The homepage competition feed includes domestic leagues and international events.
 // Keep the same latest-season-per-competition behavior for both registries.
 const competitions=[...arr(leagues),...arr(tournaments),...arr(development),...arr(thirdParty),...arr(cambodia)];
 arr(tournaments).forEach(l=>{if(l&&l.id)homeRoute[l.id]='/international'});
 arr(development).forEach(l=>{if(l&&l.id)homeRoute[l.id]='/league/development'});
 arr(thirdParty).forEach(l=>{if(l&&l.id)homeRoute[l.id]='/league/third-party'});
 arr(cambodia).forEach(l=>{if(l&&l.id)homeRoute[l.id]='/league/cambodia'});
 if(!competitions.length&&!nationalMatches.length){
  host.innerHTML='<p class="leader-empty">'+t('home.competition.unavailable','Competition data is not available yet.')+' <a href="/league">'+t('home.competition.open','Open Pro League ↗')+'</a></p>';
  return;
 }
 // Per competition: every season that is ongoing or upcoming (a competition can run two at once, such as M8 and
 // the M8 Wildcard), or else just its newest season.
 const byLeague=new Map();
 competitions.forEach(l=>{if(l&&l.id){if(!byLeague.has(l.id))byLeague.set(l.id,[]);byLeague.get(l.id).push(l)}});
 const latestLeagues=[...byLeague.values()].flatMap(seasons=>{
  const open=seasons.filter(l=>l.status==='active'||l.status==='upcoming');
  return open.length?open:seasons.slice(0,1);
 });
 if(!latestLeagues.length&&!nationalMatches.length){host.innerHTML='<p class="leader-empty">'+t('home.competition.unavailable','Pro League data is not available yet.')+'</p>';return;}
 homeLeague=latestLeagues.find(l=>l.status==='active')||latestLeagues[0]||{};
 $('#match-season').textContent='CLUBS & NATIONS · LATEST';
 $('#leader-season').textContent='GLOBAL · ALL LEAGUES';
 // #home-league-title / #home-league-meta no longer exist in home.html; setting them threw a TypeError
 // that aborted drawCompetition before any match was fetched. Guarded so a missing node can never do that again.
 const setText=(sel,val)=>{const el=$(sel);if(el)el.textContent=val};
 setText('#home-league-title',homeLeague.name||'Pro League');
 setText('#home-league-meta',[homeLeague.region,homeLeague.country,homeLeague.season].filter(Boolean).join(' · ')||'Professional MLBB competition');
 // Limit concurrency: the homepage used to fire two requests for every league at once.
 const packs=new Array(latestLeagues.length);let cursor=0;
 async function worker(){
  while(cursor<latestLeagues.length){
   const index=cursor++,league=latestLeagues[index];
   const qs='league='+encodeURIComponent(league.id)+'&season='+encodeURIComponent(league.season);
   const [teams,matches]=await Promise.all([homeData('/api/teams?'+qs),homeData('/api/matches?'+qs)]);
   packs[index]={league,teams:Array.isArray(teams)?teams:[],matches:Array.isArray(matches)?matches:[],error:!Array.isArray(matches)};
  }
 }
 await Promise.all(Array.from({length:Math.min(3,latestLeagues.length)},worker));
 const seasonsOf={};
 packs.filter(Boolean).forEach(p=>{seasonsOf[p.league.id]=(seasonsOf[p.league.id]||0)+1});
 packs.filter(Boolean).forEach(p=>{
  homeLeagueNames[p.league.id]=p.league.name;
  if(seasonsOf[p.league.id]>1)homeLeagueNames[p.league.id+'|'+p.league.season]=p.league.name+' '+p.league.season;
  homeSeason[p.league.id]=p.league.season;
  p.teams.forEach(tm=>homeTeams[p.league.id+'|'+tm.id]=tm);
 });
 homeAllMatches=[...packs.filter(Boolean).flatMap(p=>p.matches),...nationalMatches];
 renderMatches();
 if(!homeAllMatches.length&&packs.some(p=>p.error)){
  host.innerHTML='<p class="leader-empty">Could not load match data. <a href="/league">Open the league page ↗</a></p>';
 }
}
/** Page boot: shared shell retains live patch/as-of, language switch, auth and mobile navigation. */
(async()=>{
 const m=await shell(location.pathname);
 drawNews();
 drawCompetition();
 const hs=await call('/api/heroes');if(hs.error){toast(hs.error,'var(--ember)');return}
 heroes=await localizeTips(hs);heroes.forEach(h=>byName[h.name]=h);
 const vals={hero:m.heroes||heroes.length,item:m.items||0,banned:heroes.filter(h=>h.metaBan).length};
 const strip=document.querySelector('.strip');
 new IntersectionObserver((es,o)=>{if(!es[0].isIntersecting)return;o.disconnect();
  strip.querySelectorAll('[data-to]').forEach(b=>countTo(b,vals[b.dataset.to]??+b.dataset.to,1100))}).observe(strip);
 drawPulse();tips();drawBoard();
 addEventListener('focus',drawBoard);
})();
