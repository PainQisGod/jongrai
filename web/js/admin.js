// Jongrai admin: edit match status, scores, teams, time and MVP. Saves go to /api/admin/match one match at a time.

const admin = {data: null, comp: null, show: 'open', query: '', open: new Set()};   // open: match ids whose drafts panel is open
const $a = id => document.getElementById(id);
const DONE = new Set(['finished', 'forfeit', 'completed', 'cancelled']);

async function adminLoad() {
  const d = await call('/api/admin/matches');
  if (d.error) {
    $a('adminWho').innerHTML = esc(d.error) + (d.signIn ? ` <a href="/auth/login?next=/admin">Sign in with Google</a>` : '');
    return;
  }
  admin.data = d;
  $a('adminWho').textContent = `Signed in as ${d.user}. ` + (d.saveTo === 'github'
    ? `Every save is committed to GitHub (${d.repo}), so it stays after the server restarts.`
    : /^(localhost|127\.0\.0\.1|\[::1\])$/.test(location.hostname)
      ? 'Saves go to the data files on this computer. Push them to GitHub to publish.'
      : '⚠ Not connected to GitHub (no JONGRAI_GITHUB_TOKEN): saves only last until this server restarts or sleeps.');
  const tierName = {pro: 'Pro leagues', international: 'International', national: 'National', development: 'Development', third_party: 'Third-party', cambodia: 'Cambodia'};
  const groups = {};
  d.competitions.forEach((c, i) => (groups[c.tier] ||= []).push(`<option value="${i}">${esc(c.name)} · ${esc(c.season)}${liveCount(c) ? ' ● live' : ''}</option>`));
  $a('adminComp').innerHTML = Object.entries(groups).map(([t, o]) => `<optgroup label="${esc(tierName[t] || t)}">${o.join('')}</optgroup>`).join('');
  const saved = store.get('jongrai-admin-comp');
  const pick = d.competitions.findIndex(c => c.id + '|' + c.season === saved);
  const live = d.competitions.findIndex(c => liveCount(c));
  const next = d.competitions.findIndex(c => c.matches.some(m => m.status === 'scheduled'));
  admin.comp = pick >= 0 ? pick : live >= 0 ? live : next >= 0 ? next : 0;
  $a('adminComp').value = admin.comp;
  $a('adminTools').hidden = false;
  render();
}

function liveCount(c) { return c.matches.filter(m => m.status === 'live').length; }

function visible(c) {
  const q = admin.query.trim().toLowerCase();
  let ms = c.matches;
  if (admin.show === 'open') {
    const lastDone = ms.map((m, i) => DONE.has(m.status) ? i : -1).filter(i => i >= 0).slice(-6);
    ms = ms.filter((m, i) => !DONE.has(m.status) || lastDone.includes(i));
  }
  if (q) {
    const names = Object.fromEntries(c.teams.map(t => [t.id, t.name.toLowerCase()]));
    ms = ms.filter(m => [m.id, m.team1, m.team2, names[m.team1], names[m.team2]].some(v => String(v || '').toLowerCase().includes(q)));
  }
  return ms;
}

function teamOptions(c, chosen) {
  const known = c.teams.some(t => t.id === chosen);
  const opts = [['TBD', 'TBD'], ...c.teams.map(t => [t.id, t.name])];
  if (!known && chosen && chosen !== 'TBD') opts.push([chosen, chosen]);
  return opts.map(([id, name]) => `<option value="${esc(id)}"${id === chosen || (id === 'TBD' && /^tb[ad]$/i.test(chosen)) ? ' selected' : ''}>${esc(name)}</option>`).join('');
}

function render() {
  const c = admin.data.competitions[admin.comp];
  if (!c) { $a('adminList').innerHTML = '<p class="admin-empty">No competitions with matches.</p>'; return; }
  const ms = visible(c);
  const hidden = c.matches.length - ms.length;
  $a('adminList').innerHTML = (ms.length ? ms.map(m => card(c, m)).join('') : '<p class="admin-empty">No matches to show.</p>')
    + (hidden && admin.show === 'open' ? `<p class="admin-empty">${hidden} older finished matches hidden. Choose "All matches" to see them.</p>` : '');
  // panels that were open stay open when the list is redrawn (switching competition, filter or search)
  document.querySelectorAll('#adminList .am-wrap').forEach(w => { if (admin.open.has(w.dataset.match)) openDrafts(w, true); });
}

function card(c, m) {
  const where = [m.stage || m.type, m.group, m.week ? 'W' + m.week + ' D' + m.day : ''].filter(Boolean).join(' · ');
  return `<div class="am-wrap" data-match="${esc(m.id)}"><form autocomplete="off" class="admin-match st-${esc(m.status)}" data-id="${esc(m.id)}">
    <div class="am-head"><b>${esc(m.id)}</b><span>${esc(where)}${m.bestOf ? ' · BO' + m.bestOf : ''}</span><span class="am-pill">${esc(m.status)}</span></div>
    <div class="am-score">
      <select name="team1_id" aria-label="Team 1">${teamOptions(c, m.team1)}</select>
      <span class="am-num"><button type="button" data-step="team1_score:-1" aria-label="Team 1 minus one">−</button><input name="team1_score" type="number" min="0" max="9" value="${m.score1}" aria-label="Team 1 score" autocomplete="off"><button type="button" data-step="team1_score:1" aria-label="Team 1 plus one">+</button></span>
      <i>:</i>
      <span class="am-num"><button type="button" data-step="team2_score:-1" aria-label="Team 2 minus one">−</button><input name="team2_score" type="number" min="0" max="9" value="${m.score2}" aria-label="Team 2 score" autocomplete="off"><button type="button" data-step="team2_score:1" aria-label="Team 2 plus one">+</button></span>
      <select name="team2_id" aria-label="Team 2">${teamOptions(c, m.team2)}</select>
    </div>
    <div class="am-more">
      <label>Status <select name="status">${admin.data.statuses.map(s => `<option${s === m.status ? ' selected' : ''}>${s}</option>`).join('')}</select></label>
      <label>Time <input name="scheduled_time" value="${esc(m.time)}" placeholder="2026-12-20 - 17:00 ICT" autocomplete="off"></label>
      <label>MVP <input name="mvp" value="${esc(m.mvp)}" placeholder="optional" autocomplete="off"></label>
      <button class="btn am-save" type="submit">Save</button>
      <button class="am-drafts-btn" type="button" data-drafts aria-expanded="false">Drafts${m.drafts ? ` (${m.drafts})` : ''}</button>
      <span class="am-msg" role="status"></span>
    </div>
  </form><div class="gd-panel" hidden></div></div>`;
}

async function save(form) {
  const btn = form.querySelector('.am-save'), msg = form.querySelector('.am-msg');
  const body = {id: form.dataset.id};
  new FormData(form).forEach((v, k) => { body[k] = v; });
  btn.disabled = true;
  msg.className = 'am-msg';
  msg.textContent = admin.data.saveTo === 'github' ? 'Saving to GitHub…' : 'Saving…';
  const r = await call('/api/admin/match', {post: true, body});
  btn.disabled = false;
  if (r.error) {
    msg.className = 'am-msg bad';
    msg.innerHTML = esc(r.error) + (r.signIn ? ' <a href="/auth/login?next=/admin">Sign in again</a>' : '');
    return;
  }
  const c = admin.data.competitions[admin.comp], m = c.matches.find(x => x.id === body.id), row = r.match || {};
  if (m) Object.assign(m, {team1: row.team1_id, team2: row.team2_id, score1: +row.team1_score || 0, score2: +row.team2_score || 0,
    status: row.status, time: row.scheduled_time, mvp: row.mvp || ''});
  form.className = 'admin-match st-' + (row.status || '');
  form.querySelector('.am-pill').textContent = row.status || '';
  msg.className = 'am-msg ok';
  msg.textContent = !r.changed.length ? 'Nothing changed.' : 'Saved' + (r.commit ? ' · commit ' + r.commit.slice(0, 7) : '') + '.';
}

$a('adminList').addEventListener('submit', e => {
  e.preventDefault();
  if (e.target.classList.contains('gd-form')) saveDraft(e.target); else save(e.target);
});
$a('adminList').addEventListener('click', e => {
  if (draftClick(e)) return;
  const b = e.target.closest('[data-step]');
  if (!b) return;
  const [name, step] = b.dataset.step.split(':'), input = b.closest('form').elements[name];
  input.value = Math.max(0, Math.min(9, (+input.value || 0) + +step));
});
$a('adminComp').addEventListener('change', e => { admin.comp = +e.target.value; const c = admin.data.competitions[admin.comp]; store.set('jongrai-admin-comp', c.id + '|' + c.season); render(); });
$a('adminShow').addEventListener('change', e => { admin.show = e.target.value; render(); });
$a('adminSearch').addEventListener('input', e => { admin.query = e.target.value; render(); });

i18nReady().then(() => { shell('/admin'); adminLoad(); });

// ---- drafts -------------------------------------------------------------------------------------------------
// Each match card has a Drafts button that opens its games: a list of the stored drafts, and an editor for adding
// or changing one. The heroes and their icons come from /api/heroes; everything is checked again on the server.

const drafts = {heroes: null, byName: {}};

async function draftHeroes() {
  if (drafts.heroes) return drafts.heroes;
  const list = await call('/api/heroes');
  drafts.heroes = Array.isArray(list) ? list : [];
  drafts.heroes.forEach(h => { drafts.byName[h.name.toLowerCase()] = h; });
  if (!$a('adminHeroes')) {
    const dl = document.createElement('datalist');
    dl.id = 'adminHeroes';
    dl.innerHTML = drafts.heroes.map(h => `<option value="${esc(h.name)}">`).join('');
    document.body.appendChild(dl);
  }
  return drafts.heroes;
}

function teamName(id) {
  const c = admin.data.competitions[admin.comp];
  return (c.teams.find(t => t.id === id) || {}).name || id;
}

async function openDrafts(wrap, force) {
  const panel = wrap.querySelector('.gd-panel'), btn = wrap.querySelector('[data-drafts]');
  if (!panel.hidden && !force) { panel.hidden = true; btn.setAttribute('aria-expanded', 'false'); admin.open.delete(wrap.dataset.match); return; }
  admin.open.add(wrap.dataset.match);
  panel.hidden = false;
  btn.setAttribute('aria-expanded', 'true');
  panel.innerHTML = '<p class="gd-note">Loading drafts…</p>';
  const [d] = await Promise.all([call('/api/admin/drafts?match=' + encodeURIComponent(wrap.dataset.match)), draftHeroes()]);
  if (d.error) { panel.innerHTML = `<p class="gd-note bad">${esc(d.error)}</p>`; return; }
  wrap._drafts = d;
  btn.textContent = 'Drafts' + (d.drafts.length ? ` (${d.drafts.length})` : '');
  const m = admin.data.competitions[admin.comp].matches.find(x => x.id === wrap.dataset.match);
  if (m) m.drafts = d.drafts.length;          // keeps the count right when the list is redrawn
  renderDrafts(wrap);
}

function renderDrafts(wrap, editing) {
  const d = wrap._drafts, panel = wrap.querySelector('.gd-panel');
  const open = /^tb[ad]$/i.test(d.match.team1) || /^tb[ad]$/i.test(d.match.team2);
  const games = d.drafts.slice().sort((a, b) => (+a.game_number) - (+b.game_number));
  const next = (games.length ? Math.max(...games.map(g => +g.game_number)) : 0) + 1;
  const room = !d.match.bestOf || next <= d.match.bestOf;
  panel.innerHTML = `
    <div class="gd-list">${games.length ? games.map(g => `
      <div class="gd-game" data-id="${esc(g.draft_id)}">
        <b>Game ${esc(g.game_number)}</b>
        <span class="gd-sides"><i class="b">${esc(teamName(g.blue_team_id))}</i> vs <i class="r">${esc(teamName(g.red_team_id))}</i></span>
        <span class="gd-meta">${g.winner_team_id ? esc(teamName(g.winner_team_id)) + ' won' : '<em class="gd-live">In progress</em>'}${g.map ? ' · ' + esc(g.map) : ''}${g.duration ? ' · ' + esc(g.duration) : ''}${g.patch ? ' · ' + esc(g.patch) : ''}</span>
        <span class="gd-acts"><button type="button" data-draft-edit="${esc(g.draft_id)}">Edit</button><button type="button" class="danger" data-draft-del="${esc(g.draft_id)}">Delete</button></span>
      </div>`).join('') : '<p class="gd-note">No drafts for this match yet.</p>'}</div>
    ${open ? '<p class="gd-note">Set both teams of the match before adding drafts.</p>'
      : editing ? draftForm(wrap, editing)
      : room ? `<button type="button" class="btn gd-add" data-draft-new>Add game ${next}</button>` : ''}
    <p class="gd-note">Saved to <code>${esc(d.file)}</code>.</p>`;
  panel.querySelectorAll('.gd-hero input').forEach(showIcon);
}

function draftForm(wrap, g) {
  const d = wrap._drafts, m = d.match;
  const blue = g.blue_team_id || m.team1, red = g.red_team_id || (blue === m.team1 ? m.team2 : m.team1);
  const list = v => (v || '').split(';').map(x => x.trim()).filter(Boolean);
  const heroInputs = (side, kind, values, labels) => labels.map((label, i) => `
      <label class="gd-hero"><span>${esc(label)}</span><input name="${side}_${kind}_${i}" value="${esc(values[i] || '')}" list="adminHeroes" autocomplete="off" spellcheck="false" aria-label="${side} ${kind === 'picks' ? label : 'ban ' + (i + 1)}"></label>`).join('');
  const team = (side, id) => `<div class="gd-side ${side}">
      <div class="gd-side-head"><b>${side === 'blue' ? 'Blue' : 'Red'}</b> ${esc(teamName(id))}</div>
      <div class="gd-row"><em>Bans</em>${heroInputs(side, 'bans', list(g[side + '_bans']), ['1', '2', '3', '4', '5'])}</div>
      <div class="gd-row"><em>Picks</em>${heroInputs(side, 'picks', list(g[side + '_picks']), d.lanes)}</div>
    </div>`;
  const maps = ['', 'Default Map', ...d.maps];
  return `<form autocomplete="off" class="gd-form" data-original="${esc(g.draft_id || '')}">
    <input type="hidden" name="blue_team_id" value="${esc(blue)}"><input type="hidden" name="red_team_id" value="${esc(red)}">
    <div class="gd-top">
      <label>Game <input name="game_number" type="number" min="1" max="${m.bestOf || 9}" value="${esc(g.game_number || '')}" required autocomplete="off"></label>
      <button type="button" class="gd-swap" data-draft-swap>Swap sides</button>
      <label class="gd-paste">Paste a row from the draft bot <input data-draft-paste placeholder="…,game,blue team,red team,blue bans,red bans,blue picks,red picks,…" autocomplete="off"></label>
    </div>
    <div class="gd-sidesgrid">${team('blue', blue)}${team('red', red)}</div>
    <div class="gd-bottom">
      <label>Winner <select name="winner_team_id"><option value="">Not decided yet</option>${[blue, red].map(id => `<option value="${esc(id)}"${id === g.winner_team_id ? ' selected' : ''}>${esc(teamName(id))}</option>`).join('')}</select></label>
      <label>Map <select name="map">${maps.map(x => `<option value="${esc(x)}"${x === (g.map || '') ? ' selected' : ''}>${x ? esc(x) : '—'}</option>`).join('')}</select></label>
      <label>Duration <input name="duration" value="${esc(g.duration || '')}" placeholder="16:31" inputmode="numeric" autocomplete="off"></label>
      <label>MVP <input name="mvp" value="${esc(g.mvp || '')}" placeholder="optional" autocomplete="off"></label>
      <label>Patch <input name="patch" value="${esc(g.patch || d.patch)}" autocomplete="off"></label>
    </div>
    <div class="gd-actions">
      <button class="btn am-save" type="submit">Save draft</button>
      <button type="button" data-draft-cancel>Cancel</button>
      <span class="am-msg" role="status"></span>
    </div>
  </form>`;
}

function showIcon(input) {
  const h = drafts.byName[input.value.trim().toLowerCase()];
  const label = input.closest('.gd-hero');
  label.style.setProperty('--hero', h && h.icon ? `url("/icons/${encodeURIComponent(h.icon)}")` : 'none');
  label.classList.toggle('known', !!h);
  label.classList.toggle('unknown', !!input.value.trim() && !h);
}

function draftClick(e) {
  const t = e.target.closest('[data-drafts],[data-draft-new],[data-draft-edit],[data-draft-del],[data-draft-cancel],[data-draft-swap]');
  if (!t) return false;
  const wrap = t.closest('.am-wrap');
  if (t.hasAttribute('data-drafts')) openDrafts(wrap);
  else if (t.hasAttribute('data-draft-new')) {
    const d = wrap._drafts, n = (d.drafts.length ? Math.max(...d.drafts.map(g => +g.game_number)) : 0) + 1;
    renderDrafts(wrap, {game_number: n});
  } else if (t.hasAttribute('data-draft-edit')) renderDrafts(wrap, wrap._drafts.drafts.find(g => g.draft_id === t.dataset.draftEdit));
  else if (t.hasAttribute('data-draft-cancel')) renderDrafts(wrap);
  else if (t.hasAttribute('data-draft-swap')) swapSides(t.closest('.gd-form'));
  else if (t.hasAttribute('data-draft-del')) deleteDraft(wrap, t);
  return true;
}

// swap which team is blue: the heroes typed so far move with their team
function swapSides(form) {
  const wrap = form.closest('.am-wrap'), g = readDraft(form);
  [g.blue_team_id, g.red_team_id] = [g.red_team_id, g.blue_team_id];
  [g.blue_bans, g.red_bans] = [g.red_bans, g.blue_bans];
  [g.blue_picks, g.red_picks] = [g.red_picks, g.blue_picks];
  g.draft_id = form.dataset.original;
  const msg = form.querySelector('.am-msg').textContent;
  renderDrafts(wrap, g);
  wrap.querySelector('.gd-form').querySelector('.am-msg').textContent = msg;
}

function readDraft(form) {
  const f = form.elements, g = {};
  ['game_number', 'blue_team_id', 'red_team_id', 'winner_team_id', 'map', 'duration', 'mvp', 'patch'].forEach(k => { g[k] = f[k].value.trim(); });
  for (const side of ['blue', 'red']) for (const kind of ['bans', 'picks']) {
    g[side + '_' + kind] = [0, 1, 2, 3, 4].map(i => f[`${side}_${kind}_${i}`].value.trim()).filter(Boolean).join(';');
  }
  return g;
}

// a row exported by the draft bot (pro-drafts.csv columns) fills the form; teams may be ids or full names
function pasteDraft(input) {
  const form = input.closest('.gd-form'), wrap = form.closest('.am-wrap');
  const line = input.value.trim().split(/\r?\n/)[0];
  if ((line.match(/[,\t]/g) || []).length < 15) return;     // wait until a whole row is there
  const cells = [];
  let cur = '', q = false;
  for (let i = 0; i < line.length; i++) {
    const ch = line[i];
    if (q) { if (ch === '"' && line[i + 1] === '"') { cur += '"'; i++; } else if (ch === '"') q = false; else cur += ch; }
    else if (ch === '"') q = true; else if (ch === ',' || ch === '\t') { cells.push(cur); cur = ''; } else cur += ch;
  }
  cells.push(cur);
  const msg = form.querySelector('.am-msg');
  if (cells.length < 16) { msg.className = 'am-msg bad'; msg.textContent = 'That does not look like a drafts row (it needs the 17 pro-drafts.csv columns).'; return; }
  const m = wrap._drafts.match, c = admin.data.competitions[admin.comp];
  const team = v => { const x = v.trim().toLowerCase(); const t = c.teams.find(t => t.id.toLowerCase() === x || t.name.toLowerCase() === x); return t ? t.id : ''; };
  const g = {draft_id: form.dataset.original, game_number: cells[4], blue_team_id: team(cells[5]), red_team_id: team(cells[6]),
    blue_bans: cells[7], red_bans: cells[8], blue_picks: cells[9], red_picks: cells[10], winner_team_id: team(cells[12]),
    patch: cells[13] || wrap._drafts.patch, map: cells[14], duration: cells[15], mvp: cells[16] || ''};
  const ok = [g.blue_team_id, g.red_team_id].sort().join() === [m.team1, m.team2].sort().join();
  if (!ok) { msg.className = 'am-msg bad'; msg.textContent = `The row's teams (${cells[5]} vs ${cells[6]}) are not this match's teams.`; return; }
  renderDrafts(wrap, g);
  const f = wrap.querySelector('.gd-form .am-msg');
  f.className = 'am-msg ok'; f.textContent = 'Filled from the pasted row. Check it, then save.';
}

async function saveDraft(form) {
  const wrap = form.closest('.am-wrap'), btn = form.querySelector('.am-save'), msg = form.querySelector('.am-msg');
  const bad = [...form.querySelectorAll('.gd-hero.unknown input')].map(i => i.value);
  if (bad.length) { msg.className = 'am-msg bad'; msg.textContent = 'Not a hero: ' + bad.join(', '); return; }
  const body = {match: wrap.dataset.match, original: form.dataset.original, ...readDraft(form)};
  btn.disabled = true;
  msg.className = 'am-msg';
  msg.textContent = admin.data.saveTo === 'github' ? 'Saving to GitHub…' : 'Saving…';
  const r = await call('/api/admin/draft', {post: true, body});
  btn.disabled = false;
  if (r.error) {
    msg.className = 'am-msg bad';
    msg.innerHTML = esc(r.error) + (r.signIn ? ' <a href="/auth/login?next=/admin">Sign in again</a>' : '');
    return;
  }
  await openDrafts(wrap, true);
  const note = document.createElement('p');
  note.className = 'gd-note ok';
  note.textContent = 'Saved game ' + r.draft.game_number + (r.commit ? ' · commit ' + r.commit.slice(0, 7) : '') + '.';
  wrap.querySelector('.gd-list').after(note);
}

async function deleteDraft(wrap, btn) {
  if (btn.dataset.sure !== '1') {          // a second click confirms, so one stray click cannot delete a draft
    btn.dataset.sure = '1';
    btn.textContent = 'Really delete?';
    setTimeout(() => { if (btn.isConnected) { btn.dataset.sure = ''; btn.textContent = 'Delete'; } }, 4000);
    return;
  }
  btn.disabled = true;
  const r = await call('/api/admin/draft-delete', {post: true, body: {match: wrap.dataset.match, id: btn.dataset.draftDel}});
  if (r.error) { btn.disabled = false; btn.textContent = 'Delete'; btn.closest('.gd-game').insertAdjacentHTML('afterend', `<p class="gd-note bad">${esc(r.error)}</p>`); return; }
  await openDrafts(wrap, true);
}

$a('adminList').addEventListener('input', e => {
  if (e.target.matches('.gd-hero input')) showIcon(e.target);
  if (e.target.matches('[data-draft-paste]')) pasteDraft(e.target);
});
