// Hash router: #/path?query. Each route renders a page into #app and may return a cleanup function.
import { state } from './state.js';
import { clear } from './util.js';

const routes = new Map();
let cleanup = null;
let renderToken = 0;

export function route(path, { load, title, auth = false, guestOnly = false }) {
  routes.set(path, { load, title, auth, guestOnly });
}

export function parseHash() {
  const raw = location.hash.replace(/^#/, '') || '/';
  const [path, query = ''] = raw.split('?');
  return { path: path || '/', params: new URLSearchParams(query) };
}

export function navigate(hash) {
  if (location.hash === hash) render(); else location.hash = hash;
}

async function render() {
  const token = ++renderToken;
  const { path, params } = parseHash();
  const target = routes.get(path) || routes.get('*');
  const host = document.getElementById('app');

  if (target.auth && !state.user) { navigate(`#/login?next=${encodeURIComponent(location.hash)}`); return; }
  if (target.guestOnly && state.user) { navigate('#/dashboard'); return; }

  if (cleanup) { try { cleanup(); } catch { /* ignore */ } cleanup = null; }
  const module = await target.load();
  if (token !== renderToken) return;                       // a newer navigation started meanwhile
  const result = await module.render({ params, navigate });
  if (token !== renderToken) return;
  clear(host).append(result.el);
  host.classList.remove('view-enter'); void host.offsetWidth; host.classList.add('view-enter');
  cleanup = result.cleanup || null;
  document.title = `${target.title} · Waypoint`;
  document.querySelectorAll('.nav a, .menu-panel a').forEach((a) => {
    const match = a.getAttribute('href') === `#${path}`;
    if (match) a.setAttribute('aria-current', 'page'); else a.removeAttribute('aria-current');
  });
  if (result.focus) result.focus(); else document.getElementById('main').focus({ preventScroll: true });
  window.scrollTo({ top: 0 });
}

export function startRouter() {
  addEventListener('hashchange', render);
  return render();
}

export function rerender() {
  return render();
}
