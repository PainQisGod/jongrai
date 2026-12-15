// Jongrai admin: edit match status, scores, teams, time and MVP. Saves go to /api/admin/match one match at a time.

const admin = {data: null, comp: null, show: 'open', query: ''};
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
}

function card(c, m) {
  const where = [m.stage || m.type, m.group, m.week ? 'W' + m.week + ' D' + m.day : ''].filter(Boolean).join(' · ');
  return `<form class="admin-match st-${esc(m.status)}" data-id="${esc(m.id)}">
    <div class="am-head"><b>${esc(m.id)}</b><span>${esc(where)}${m.bestOf ? ' · BO' + m.bestOf : ''}</span><span class="am-pill">${esc(m.status)}</span></div>
    <div class="am-score">
      <select name="team1_id" aria-label="Team 1">${teamOptions(c, m.team1)}</select>
      <span class="am-num"><button type="button" data-step="team1_score:-1" aria-label="Team 1 minus one">−</button><input name="team1_score" type="number" min="0" max="9" value="${m.score1}" aria-label="Team 1 score"><button type="button" data-step="team1_score:1" aria-label="Team 1 plus one">+</button></span>
      <i>:</i>
      <span class="am-num"><button type="button" data-step="team2_score:-1" aria-label="Team 2 minus one">−</button><input name="team2_score" type="number" min="0" max="9" value="${m.score2}" aria-label="Team 2 score"><button type="button" data-step="team2_score:1" aria-label="Team 2 plus one">+</button></span>
      <select name="team2_id" aria-label="Team 2">${teamOptions(c, m.team2)}</select>
    </div>
    <div class="am-more">
      <label>Status <select name="status">${admin.data.statuses.map(s => `<option${s === m.status ? ' selected' : ''}>${s}</option>`).join('')}</select></label>
      <label>Time <input name="scheduled_time" value="${esc(m.time)}" placeholder="2026-12-20 - 17:00 ICT"></label>
      <label>MVP <input name="mvp" value="${esc(m.mvp)}" placeholder="optional"></label>
      <button class="btn am-save" type="submit">Save</button>
      <span class="am-msg" role="status"></span>
    </div>
  </form>`;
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

$a('adminList').addEventListener('submit', e => { e.preventDefault(); save(e.target); });
$a('adminList').addEventListener('click', e => {
  const b = e.target.closest('[data-step]');
  if (!b) return;
  const [name, step] = b.dataset.step.split(':'), input = b.closest('form').elements[name];
  input.value = Math.max(0, Math.min(9, (+input.value || 0) + +step));
});
$a('adminComp').addEventListener('change', e => { admin.comp = +e.target.value; const c = admin.data.competitions[admin.comp]; store.set('jongrai-admin-comp', c.id + '|' + c.season); render(); });
$a('adminShow').addEventListener('change', e => { admin.show = e.target.value; render(); });
$a('adminSearch').addEventListener('input', e => { admin.query = e.target.value; render(); });

i18nReady().then(() => { shell('/admin'); adminLoad(); });
