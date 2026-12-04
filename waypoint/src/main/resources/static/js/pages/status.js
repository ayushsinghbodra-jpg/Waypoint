import { api } from '../api.js';
import { icon } from '../icons.js';
import { countUp, fmtDuration, h } from '../util.js';
import { setLoading } from '../ui.js';

const COMPONENTS = {
  application: ['Application', 'The Waypoint server: answers redirects and the website.', { up: 'Operational' }],
  database: ['Database', 'PostgreSQL stores links and accounts. If it is down, new links and links that are not cached cannot be served.', { up: 'Operational', down: 'Unreachable' }],
  redis: ['Cache and click buffer', 'Redis makes redirects fast and buffers click counts. If it fails, links keep working from the database, clicks are written directly, and rate limits apply per server instead of globally.', { up: 'Operational', degraded: 'Unavailable, using the database instead' }],
};
const SUMMARY = {
  UP: ['up', 'All systems operational'],
  DEGRADED: ['degraded', 'Partially degraded: links still work, a little slower'],
  DOWN: ['down', 'Major outage: some links cannot be served'],
};

export function render() {
  const banner = h('div', { class: 'status-banner', 'aria-live': 'polite' }, h('span', { class: 'status-dot' }), h('span', null, 'Checking…'));
  const componentsHost = h('div');
  const stats = { redirects: h('div', { class: 'value' }, '–'), links: h('div', { class: 'value' }, '–'), uptime: h('div', { class: 'value' }, '–'), version: h('div', { class: 'value small mono' }, '–') };
  const meta = h('p', { class: 'faint' }, '');
  const refresh = h('button', { class: 'btn btn-ghost btn-sm', type: 'button', onclick: () => load(true) }, icon('refresh'), 'Refresh');
  let timer, disposed = false;

  async function load(manual) {
    if (manual) setLoading(refresh, true);
    try {
      const s = await api.status();
      if (disposed) return;
      const [kind, text] = SUMMARY[s.status] || ['down', s.status];
      banner.className = `status-banner ${kind}`;
      banner.replaceChildren(h('span', { class: `status-dot ${kind}` }), h('span', null, text));
      componentsHost.replaceChildren(...Object.entries(s.checks).map(([key, state]) => {
        const [name, description, labels] = COMPONENTS[key] || [key, '', {}];
        return h('div', { class: 'component' }, h('div', null, h('strong', null, name), h('div', { class: 'muted' }, description)),
          h('span', { class: `badge badge-${state}` }, labels[state] || state));
      }));
      countUp(stats.redirects, s.redirectsServed); countUp(stats.links, s.linksCreated);
      stats.uptime.textContent = fmtDuration(s.uptimeSeconds); stats.version.textContent = s.version;
      meta.textContent = `Last checked ${new Date().toLocaleTimeString()}. Updates every 10 seconds.`;
    } catch {
      banner.className = 'status-banner down';
      banner.replaceChildren(h('span', { class: 'status-dot down' }), h('span', null, 'Cannot reach the server'));
      componentsHost.replaceChildren();
      meta.textContent = 'The status page could not reach the server. It will keep trying.';
    } finally { if (manual) { setLoading(refresh, false); refresh.replaceChildren(icon('refresh'), 'Refresh'); } }
  }
  load(false);
  timer = setInterval(() => load(false), 10000);

  const card = (label, valueEl) => h('div', { class: 'card stat-card' }, h('div', { class: 'label-sm' }, label), valueEl);
  const el = h('div', { class: 'container narrow' },
    h('div', { class: 'page-head' }, h('div', null, h('h1', null, 'System status'), h('p', { class: 'muted' }, h('span', { class: 'hi-sub', lang: 'hi' }, 'स्थिति'), ' · Live from the server. Not a cached page.')), refresh),
    h('div', { class: 'stack' }, banner,
      h('div', { class: 'card' }, h('h2', null, 'Components'), componentsHost),
      h('div', { class: 'stat-grid' }, card('Redirects served', stats.redirects), card('Links created', stats.links), card('Uptime', stats.uptime), card('Version', stats.version)),
      meta));
  return { el, cleanup: () => { disposed = true; clearInterval(timer); } };
}
