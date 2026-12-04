// Start-up: theme, who is logged in, header and footer, routes.
import { api } from './api.js';
import { icon, logoMark } from './icons.js';
import { diya } from './ornaments.js';
import { navigate, rerender, route, startRouter } from './router.js';
import { applyTheme, effectiveTheme, setUser, state, subscribe, toggleTheme } from './state.js';
import { h, initials } from './util.js';
import { logout } from './session.js';

applyTheme();

// ---- routes (pages load lazily)
route('/', { title: 'Short links that go the distance', load: () => import('./pages/home.js') });
route('/features', { title: 'Features', load: () => import('./pages/features.js') });
route('/api', { title: 'API', load: () => import('./pages/apiDocs.js') });
route('/status', { title: 'Status', load: () => import('./pages/status.js') });
route('/login', { title: 'Log in', guestOnly: true, load: () => import('./pages/auth.js').then((m) => ({ render: m.renderLogin })) });
route('/register', { title: 'Create account', guestOnly: true, load: () => import('./pages/auth.js').then((m) => ({ render: m.renderRegister })) });
route('/dashboard', { title: 'Dashboard', auth: true, load: () => import('./pages/dashboard.js') });
route('/account', { title: 'Account', auth: true, load: () => import('./pages/account.js') });
route('*', { title: 'Page not found', load: () => import('./pages/notfound.js') });

// ---- header
const NAV = [['#/', 'Home'], ['#/features', 'Features'], ['#/api', 'API'], ['#/status', 'Status']];

function renderHeader() {
  const header = document.getElementById('site-header');
  const nav = h('nav', { class: 'nav', id: 'primary-nav', 'aria-label': 'Main' }, NAV.map(([href, label]) => h('a', { href }, label)),
    state.user ? h('a', { href: '#/dashboard' }, 'Dashboard') : null);
  const menuToggle = h('button', { class: 'btn-icon menu-toggle', type: 'button', 'aria-label': 'Menu', 'aria-controls': 'primary-nav', 'aria-expanded': 'false',
    onclick: () => { const open = nav.classList.toggle('open'); menuToggle.setAttribute('aria-expanded', String(open)); } }, icon('menu'));
  nav.addEventListener('click', (e) => { if (e.target.closest('a')) { nav.classList.remove('open'); menuToggle.setAttribute('aria-expanded', 'false'); } });

  const dark = effectiveTheme() === 'dark';
  const themeButton = h('button', { class: 'btn-icon', type: 'button', title: dark ? 'Switch to light theme' : 'Switch to dark theme',
    'aria-label': dark ? 'Switch to light theme' : 'Switch to dark theme', onclick: toggleTheme }, icon(dark ? 'sun' : 'moon'));

  const actions = h('div', { class: 'header-actions' }, themeButton,
    state.user ? userMenu() : [
      h('a', { class: 'btn btn-ghost btn-sm hide-sm', href: '#/login' }, 'Log in'),
      h('a', { class: 'btn btn-primary btn-sm', href: '#/register' }, 'Sign up free')],
    menuToggle);

  header.replaceChildren(h('div', { class: 'container' }, h('a', { class: 'brand', href: '#/', 'aria-label': 'Waypoint home' }, logoMark(), 'Waypoint'), nav, actions),
    h('div', { class: 'toran', 'aria-hidden': 'true' }));
}

function userMenu() {
  const user = state.user;
  const panel = h('div', { class: 'menu-panel', hidden: true, role: 'menu' },
    h('div', { class: 'who' }, h('strong', null, user.name), h('div', { class: 'muted truncate' }, user.email || 'API account')),
    h('a', { href: '#/dashboard', role: 'menuitem' }, icon('chart'), 'Dashboard'),
    h('a', { href: '#/account', role: 'menuitem' }, icon('user'), 'Account & API key'),
    h('button', { type: 'button', role: 'menuitem', onclick: logout }, icon('logout'), 'Log out'));
  const button = h('button', { class: 'avatar', type: 'button', 'aria-haspopup': 'menu', 'aria-expanded': 'false', 'aria-label': `Account menu for ${user.name}`,
    onclick: (e) => { e.stopPropagation(); const open = panel.hidden; panel.hidden = !open; button.setAttribute('aria-expanded', String(open)); } }, initials(user.name));
  const close = () => { panel.hidden = true; button.setAttribute('aria-expanded', 'false'); };
  document.addEventListener('click', (e) => { if (!panel.contains(e.target)) close(); });
  document.addEventListener('keydown', (e) => { if (e.key === 'Escape') close(); });
  panel.addEventListener('click', (e) => { if (e.target.closest('a')) close(); });
  return h('div', { class: 'menu' }, button, panel);
}

// ---- footer with a live status dot
const dot = h('span', { class: 'status-dot', 'aria-hidden': 'true' });
const dotLabel = h('span', null, 'Checking status…');
function renderFooter() {
  document.getElementById('site-footer').replaceChildren(h('div', { class: 'container' },
    h('div', { class: 'footer-brand' }, diya(), h('div', null, h('div', null, 'Waypoint · short links that go the distance'), h('div', { class: 'footer-tag', lang: 'hi' }, 'सरल · सुरक्षित · तेज़'))),
    h('a', { href: '#/status', class: 'row' }, dot, dotLabel),
    h('nav', { 'aria-label': 'Footer' }, h('a', { href: '#/features' }, 'Features'), h('a', { href: '#/api' }, 'API'),
      h('a', { href: '/swagger-ui.html', target: '_blank', rel: 'noopener' }, 'OpenAPI docs'))));
}
async function refreshFooterStatus() {
  try {
    const s = await api.status();
    dot.className = `status-dot ${s.status.toLowerCase()}`;
    dotLabel.textContent = { UP: 'All systems operational', DEGRADED: 'Degraded performance', DOWN: 'Service disruption' }[s.status] || s.status;
  } catch { dot.className = 'status-dot down'; dotLabel.textContent = 'Cannot reach the server'; }
}

// ---- boot
async function boot() {
  try { setUser(await api.session()); } catch { setUser(null); }
  renderHeader();
  renderFooter();
  refreshFooterStatus();
  setInterval(refreshFooterStatus, 60000);
  let loggedIn = Boolean(state.user);
  subscribe((s) => {
    renderHeader();
    if (Boolean(s.user) !== loggedIn) { loggedIn = Boolean(s.user); rerender(); }
  });
  startRouter();
}
boot();
