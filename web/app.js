/* Project Jongrai - helpers shared by every page. Loaded before each page's own script. */
const $ = s => document.querySelector(s);

/** Escapes text for HTML, including attribute values. Every interpolated piece of data goes through this. */
const esc = s => String(s ?? '').replace(/[&<>"']/g,
  c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c]));

/** Renders a country flag from the locally bundled ISO 3166-1 alpha-2 SVG assets. */
function flagSvg(code, label = '', className = 'country-flag-svg') {
  const iso = String(code || '').trim().toLowerCase();
  const classes = String(className || 'country-flag-svg').split(/\s+/).filter(Boolean).map(esc).join(' ');
  if (!/^[a-z]{2}$/.test(iso)) {
    const fallback = iso.toUpperCase() || '—';
    return `<span class="${classes} country-flag-fallback" aria-label="${esc(label || 'Unknown country')}">${esc(fallback)}</span>`;
  }
  return `<img class="${classes}" src="/flags/${iso}.svg" alt="${esc(label || iso.toUpperCase() + ' flag')}" loading="lazy" decoding="async">`;
}

const TIER_COLORS = {S: '#f5c518', A: '#22c55e', B: '#3b82f6', C: '#8b91a3', D: '#ef4444'};

const LANE_ICONS = {
  exp: 'Mobile_Legends_EXP_Lane.png', exp_lane: 'Mobile_Legends_EXP_Lane.png',
  gold: 'Mobile_Legends_Gold_Lane.png', gold_lane: 'Mobile_Legends_Gold_Lane.png',
  mid: 'Mobile_Legends_Mid_Lane.png', mid_lane: 'Mobile_Legends_Mid_Lane.png',
  jungle: 'Mobile_Legends_Jungle.png', roamer: 'Mobile_Legends_Roamer.png', roam: 'Mobile_Legends_Roamer.png'
};
/** File name of a lane's icon in /icons, or '' when there is none. */
const laneIcon = name => name ? LANE_ICONS[name.toLowerCase().replace(/[\s-]+/g, '_')] || '' : '';

/**
 * Fetches JSON and never throws. Failures come back as {error}; a reply that carries its own
 * error (a 400 or 409 body) is returned as it is, so callers can read its other fields.
 * Mutations pass {post:true} and, optionally, {body:{key:value}} (sent as a form body).
 */
async function call(path, {post = false, body} = {}) {
  let r;
  try {
    r = await fetch(path, post ? {method: 'POST', body: body ? new URLSearchParams(body) : undefined} : {});
  } catch (e) {
    return {error: 'Cannot reach the server.'};
  }
  try {
    const j = await r.json();
    return r.ok || (j && j.error) ? j : {error: 'The server answered ' + r.status + '.'};
  } catch (e) {
    return {error: 'The server sent an unreadable reply (' + r.status + ').'};
  }
}

/** localStorage that survives being blocked: reads give null, writes do nothing. */
const store = {
  get(k) { try { return localStorage.getItem(k); } catch (e) { return null; } },
  set(k, v) { try { localStorage.setItem(k, v); } catch (e) { /* storage blocked: the setting just won't persist */ } }
};

/* ---------- languages: English (built in) and Khmer (web/lang/km.json) ----------
   English text stays in the HTML and the scripts. Khmer replaces it by key:
   - static text: <span data-i18n="home.cta.draft">Open the draft board</span> (data-i18n-html when the text holds tags)
   - script text: t('home.board.title', 'Live board') or t('key', '{n} of {total} steps in', {n, total})
   A missing Khmer key just shows the English, so pages never break while translation is in progress. */
const LANG = store.get('jongrai-lang') === 'km' ? 'km' : 'en';
let KM = {};
if (LANG === 'km') {
  document.documentElement.classList.add('lang-km', 'i18n-wait');
  setTimeout(() => document.documentElement.classList.remove('i18n-wait'), 2500);  // never leave the page hidden
}
/** 12 -> "១២" (Khmer digits), used for numbering like វគ្គទី១ when the site is in Khmer. */
const kmDigits = v => String(v).replace(/\d/g, d => '០១២៣៤៥៦៧៨៩'[d]);
const t = (key, en, vars) => {
  const km = LANG === 'km' && KM[key];
  let s = km || en;
  if (!vars) return s;
  // numbering (a number right after ទី, e.g. វគ្គទី១, សប្ដាហ៍ទី ៣) is written in Khmer digits; counts, scores and percentages keep 0-9
  if (km) s = s.replace(/(ទី\s*)\{(\w+)\}/g, (m, pre, k) => /^\d+$/.test(String(vars[k] ?? '')) ? pre + kmDigits(vars[k]) : m);
  return s.replace(/\{(\w+)\}/g, (m, k) => vars[k] ?? m);
};
let i18nLoad = null;
/** Loads the Khmer strings (once) and swaps every marked element. Pages await it before drawing script text. */
function i18nReady() {
  if (LANG !== 'km') return Promise.resolve();
  return i18nLoad ??= (async () => {
    try { const r = await fetch('/lang/km.json'); if (r.ok) KM = await r.json(); } catch (e) { /* stay in English */ }
    // An older server build has no /lang route: say so instead of silently staying in English.
    if (!Object.keys(KM).length) setTimeout(() => typeof toast === 'function'
      && toast('Khmer text could not load. Rebuild and restart the server (.\\build.ps1).', 'var(--ember)'), 600);
    document.documentElement.lang = 'km';
    applyI18n(document);
    document.documentElement.classList.remove('i18n-wait');
  })();
}
function applyI18n(root) {
  root.querySelectorAll('[data-i18n]').forEach(el => { const v = KM[el.dataset.i18n]; if (v) el.textContent = v; });
  root.querySelectorAll('[data-i18n-html]').forEach(el => { const v = KM[el.dataset.i18nHtml]; if (v) el.innerHTML = v; });
  root.querySelectorAll('[data-i18n-title]').forEach(el => { const v = KM[el.dataset.i18nTitle]; if (v) el.title = v; });
  root.querySelectorAll('[data-i18n-label]').forEach(el => { const v = KM[el.dataset.i18nLabel]; if (v) el.setAttribute('aria-label', v); });
  root.querySelectorAll('[data-i18n-ph]').forEach(el => { const v = KM[el.dataset.i18nPh]; if (v) el.placeholder = v; });
}
/** In Khmer, swaps each hero's tip for its Khmer version from web/lang/hero-tips-km.json (heroes without one keep English). */
async function localizeTips(heroes) {
  if (LANG !== 'km' || !Array.isArray(heroes)) return heroes;
  try {
    const r = await fetch('/lang/hero-tips-km.json');
    if (r.ok) { const km = await r.json(); heroes.forEach(h => { if (km[h.name]) h.tip = km[h.name]; }); }
  } catch (e) { /* keep the English tips */ }
  return heroes;
}
function setLang(l) { store.set('jongrai-lang', l); location.reload(); }

let META = null;
/** "2026-11-06" -> "November 6, 2026", or "6 វិច្ឆិកា 2026" in Khmer (fixed format, independent of the visitor's locale). */
function fmtDate(iso) {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso || '');
  if (!m) return iso || '';
  if (LANG === 'km') {
    const km = ['មករា','កុម្ភៈ','មីនា','មេសា','ឧសភា','មិថុនា','កក្កដា','សីហា','កញ្ញា','តុលា','វិច្ឆិកា','ធ្នូ'];
    return `${+m[3]} ${km[+m[2] - 1]} ${m[1]}`;
  }
  const months = ['January','February','March','April','May','June','July','August','September','October','November','December'];
  return `${months[+m[2] - 1]} ${+m[3]}, ${m[1]}`;
}
/** Fills every [data-patch], [data-hero-count] and [data-item-count] element from the loaded meta. */
function fillMeta() {
  if (!META) return;
  document.querySelectorAll('[data-patch]').forEach(e => e.textContent = META.patch);
  document.querySelectorAll('[data-updated]').forEach(e => e.textContent = fmtDate(META.updated));
  document.querySelectorAll('[data-hero-count]').forEach(e => e.textContent = META.heroes);
  document.querySelectorAll('[data-item-count]').forEach(e => e.textContent = META.items);
}
/** Loads /api/meta once and fills the page. Call again after rendering new data-* elements. */
async function meta() {
  if (!META) {
    const m = await call('/api/meta');
    if (m.error) return m;
    META = m;
  }
  fillMeta();
  return META;
}

/**
 * Header sign-in: a "Sign in with Google" button, or the signed-in visitor's name with a Sign out button.
 * Does nothing when the server has no sign-in set up, so the site looks the same without it.
 */
async function initAuth() {
  const me = await call('/api/me');
  if (me.error || !me.configured) return;
  // only ever the top bar: pages also have <header class="page-hero"> title blocks, and the bar is built
  // by shell() a moment after the page loads, so wait for it rather than take the first <header> there is
  const header = document.querySelector('header.bar') || await new Promise(done => {
    const seen = new MutationObserver(() => { const bar = document.querySelector('header.bar'); if (bar) { seen.disconnect(); done(bar); } });
    seen.observe(document.body, {childList: true, subtree: true});
    setTimeout(() => { seen.disconnect(); done(null); }, 15000);
  });
  if (!header || header.querySelector('.auth')) return;
  const box = document.createElement('div');
  box.className = 'auth';
  if (me.loggedIn) {
    const label = String(me.name || me.email || '?');
    const pic = me.picture
      ? `<img class="auth-pic" src="${esc(me.picture)}" alt="" referrerpolicy="no-referrer">`
      : `<span class="auth-pic">${esc(label.trim().charAt(0).toUpperCase())}</span>`;
    box.innerHTML = `${pic}<span class="auth-name" title="${esc(me.email)}">${esc(label)}</span>`
      + `${me.admin ? '<span class="auth-admin">Admin</span>' : ''}<button type="button" class="auth-out">Sign out</button>`;
    box.querySelector('.auth-out').onclick = async () => { await call('/auth/logout', {post: true}); location.reload(); };
  } else {
    box.innerHTML = `<a class="auth-in" href="/auth/login?next=${encodeURIComponent(location.pathname + location.search)}">Sign in with Google</a>`;
  }
  // on a phone the sign-in box sits inside the menu dropdown; on a wide screen it stays at the end of the bar
  const phone = matchMedia('(max-width:750px)'), panel = header.querySelector('.nav-panel');
  const place = () => (panel && phone.matches ? panel : header).appendChild(box);
  place();
  phone.addEventListener('change', place);
}
if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', initAuth); else initAuth();

/**
 * A Jongrai tip as a list of sections. In heroes.csv a tip can hold several sections separated by " | ",
 * each optionally starting with a short label: "Laning Phase: ... | Items: ...".
 */
function tipSections(tip) {
  return String(tip || '').split('|').map(s => s.trim()).filter(Boolean).map(s => {
    const m = /^([^:]{2,24}):\s+(.+)$/s.exec(s);
    return m ? {label: m[1].trim(), text: m[2].trim()} : {label: '', text: s};
  });
}
/* ---------- match countdowns ----------
   Match times in the data look like "2026-12-13 - 13:10 ICT". Each label maps to a real time zone,
   so a countdown is right for every visitor wherever they are. US Central (CT) follows daylight saving. */
const MATCH_ZONES = {
  ICT: 'Asia/Phnom_Penh', PHT: 'Asia/Manila', WIB: 'Asia/Jakarta', MYT: 'Asia/Kuala_Lumpur', SGT: 'Asia/Singapore',
  MMT: 'Asia/Yangon', JST: 'Asia/Tokyo', ULAT: 'Asia/Ulaanbaatar', MSK: 'Europe/Moscow', TRT: 'Europe/Istanbul',
  AST: 'Asia/Riyadh',          // Arabia time (MPL MENA)
  CST: 'Asia/Shanghai',        // China Standard Time
  CT: 'America/Chicago'        // US Central time
};
/** Minutes a zone is ahead of UTC at a given moment (handles daylight saving). */
function zoneOffsetMin(zone, utcMs) {
  const p = Object.fromEntries(new Intl.DateTimeFormat('en-US', {timeZone: zone, hourCycle: 'h23',
    year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit'})
    .formatToParts(new Date(utcMs)).map(x => [x.type, x.value]));
  return (Date.UTC(+p.year, p.month - 1, +p.day, +p.hour % 24, +p.minute, +p.second) - utcMs) / 60000;
}
/** "2026-12-13 - 13:10 ICT" -> milliseconds since 1970, or NaN when the text has no usable time. */
function matchEpoch(text) {
  const m = /^(\d{4})-(\d{2})-(\d{2})\s*-?\s*(\d{1,2}):(\d{2})\s*([A-Za-z]+)?/.exec(String(text || '').trim());
  if (!m) return NaN;
  const zone = MATCH_ZONES[(m[6] || 'ICT').toUpperCase()];
  if (!zone) return NaN;
  const wall = Date.UTC(+m[1], m[2] - 1, +m[3], +m[4], +m[5]);
  let utc = wall - zoneOffsetMin(zone, wall) * 60000;
  utc = wall - zoneOffsetMin(zone, utc) * 60000;   // second pass settles daylight-saving edges
  return utc;
}
const pad2 = n => String(n).padStart(2, '0');
/** Short text for a list row: "in 3 days", "in 2h 14m", "in 14:52", then "Starting now" / "Should be underway". */
function countdownShort(ms) {
  const s = Math.round(ms / 1000);
  if (s <= 0) return s > -15 * 60 ? t('cd.now', 'Starting now') : t('cd.late', 'Should be underway');
  const d = Math.floor(s / 86400), h = Math.floor(s % 86400 / 3600), m = Math.floor(s % 3600 / 60);
  if (d >= 2) return t('cd.days', 'in {n} days', {n: d});
  if (s >= 3600) return t('cd.hm', 'in {h}h {m}m', {h: d * 24 + h, m});
  return t('cd.ms', 'in {t}', {t: m + ':' + pad2(s % 60)});
}
/** Clock text for the big home countdown: "2d 03:14:37" or "03:14:37". */
function countdownClock(ms) {
  const s = Math.max(0, Math.round(ms / 1000));
  const d = Math.floor(s / 86400), clock = pad2(Math.floor(s % 86400 / 3600)) + ':' + pad2(Math.floor(s % 3600 / 60)) + ':' + pad2(s % 60);
  return d ? t('cd.dClock', '{d}d {c}', {d, c: clock}) : clock;
}
/** Every element with data-start="<ms>" keeps its countdown fresh; data-cd="clock" uses the big clock form. */
function tickCountdowns() {
  const now = Date.now();
  document.querySelectorAll('[data-start]').forEach(el => {
    const left = +el.dataset.start - now;
    const text = el.dataset.cd === 'clock' && left > 0 ? countdownClock(left) : countdownShort(left);
    if (el.textContent !== text) el.textContent = text;
    el.classList.toggle('cd-soon', left > 0 && left < 3600000);
    el.classList.toggle('cd-due', left <= 0);
  });
}
setInterval(tickCountdowns, 1000);

/* ---------- ELO rating-history chart: hover (or drag a finger) to read the exact rating at that point ---------- */
/** The scale the chart draws on: the lowest and highest rating, with 1500 always inside the range. */
function eloScale(h) {
  return {max: Math.max(1, ...h.map(x => x.ratingAfter)), min: Math.min(1500, ...h.map(x => x.ratingAfter))};
}
/** The chart's markup for a team's or country's history (oldest first), or '' when there is only one match. */
function eloChart(h) {
  if (h.length < 2) return '';
  const {max, min} = eloScale(h);
  const pts = h.map((x, i) => (i / (h.length - 1) * 100) + ',' + (100 - (x.ratingAfter - min) / (max - min || 1) * 100)).join(' ');
  return `<div class="elo-chart"><svg viewBox="0 0 100 100" preserveAspectRatio="none"><polyline points="${pts}" fill="none" stroke="var(--gold)" stroke-width="1.7" vector-effect="non-scaling-stroke"/></svg>`
    + '<i class="ec-line"></i><i class="ec-dot"></i><div class="ec-tip"></div></div>';
}
/** Makes the chart inside `root` answer to the pointer. `where(x)` names the competition of one history entry. */
function eloChartBind(root, h, where) {
  const box = root.querySelector('.elo-chart');
  if (!box) return;
  const {max, min} = eloScale(h), line = box.querySelector('.ec-line'), dot = box.querySelector('.ec-dot'), tip = box.querySelector('.ec-tip');
  const fmt = n => Number(n || 0).toLocaleString(undefined, {maximumFractionDigits: 1});
  const show = ev => {
    const r = box.getBoundingClientRect();
    if (!r.width) return;
    const i = Math.max(0, Math.min(h.length - 1, Math.round((ev.clientX - r.left) / r.width * (h.length - 1))));
    const x = h[i], px = i / (h.length - 1) * 100, py = 100 - (x.ratingAfter - min) / (max - min || 1) * 100;
    line.style.left = dot.style.left = px + '%';
    dot.style.top = py + '%';
    tip.className = 'ec-tip show' + (px < 22 ? ' l' : px > 78 ? ' r' : '');
    tip.style.left = px + '%';
    tip.innerHTML = `<time>${esc(fmtDate(String(x.date).slice(0, 10)))}</time><strong>${fmt(x.ratingAfter)}</strong>`
      + `<b class="elo-change ${x.change >= 0 ? 'up' : 'down'}">${x.change >= 0 ? '+' : ''}${fmt(x.change)}</b>`
      + `<span>${esc(where(x))} · ${esc(t('elo.vs', 'vs'))} ${esc(x.opponent)} · ${esc(x.score)}</span>`;
    box.classList.add('on');
  };
  box.addEventListener('pointerdown', show);
  box.addEventListener('pointermove', show);
  box.addEventListener('pointerleave', () => { box.classList.remove('on'); tip.classList.remove('show'); });
}

/* ---------- ELO tables: the top 10 first, more on request ---------- */
const ELO_STEP = 10;
/** Draws "Showing 10 of 48 · Show 10 more · Show all 48" (or "Show top 10") under an ELO table.
    state.limit is how many rows the table shows; redraw() renders the table again. */
function eloMoreBar(host, state, total, redraw) {
  if (!host) return;
  if (total <= ELO_STEP) { host.innerHTML = ''; return; }
  const shown = Math.min(state.limit, total);
  const buttons = shown < total
    ? `<button type="button" data-more="${Math.min(total, shown + ELO_STEP)}">${esc(t('elo.more', 'Show {n} more', {n: Math.min(ELO_STEP, total - shown)}))}</button>`
      + (total - shown > ELO_STEP ? `<button type="button" class="all" data-more="${total}">${esc(t('elo.showAll', 'Show all {n}', {n: total}))}</button>` : '')
    : `<button type="button" data-more="${ELO_STEP}">${esc(t('elo.less', 'Show top 10 only'))}</button>`;
  host.innerHTML = `<span class="elo-count">${esc(t('elo.showing', 'Showing {a} of {b}', {a: shown, b: total}))}</span>` + buttons;
  host.querySelectorAll('[data-more]').forEach(b => b.onclick = () => {
    const next = +b.dataset.more, collapsing = next < state.limit;
    state.limit = next;
    redraw();
    // back to the top of the table after collapsing, so the reader is not left far below it
    if (collapsing) host.parentElement.querySelector('.elo-table-wrap')?.scrollIntoView({behavior: 'smooth', block: 'start'});
  });
}
