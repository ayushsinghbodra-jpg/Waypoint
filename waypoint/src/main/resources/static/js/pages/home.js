import { api } from '../api.js';
import { icon } from '../icons.js';
import { shortenForm } from '../components/shortenForm.js';
import { openStatsDrawer } from '../components/linkViews.js';
import { DEVANAGARI, divider, mandala, paisley, parallax, reveal, tilt } from '../ornaments.js';
import { history, state } from '../state.js';
import { codeFrom, countUp, fmtDuration, h, relTime, shortHost } from '../util.js';
import { copyButton, toast } from '../ui.js';

const FEATURES = [
  ['tag', 'Custom aliases', 'Pick a memorable code instead of a random one, with live availability while you type.'],
  ['clock', 'Expiry & one-time links', 'Links that retire themselves on a date, or after a single visit.'],
  ['qr', 'QR codes', 'Every link gets a scannable QR code, ready to download in three sizes.'],
  ['chart', 'Click statistics', 'Totals and a day-by-day chart for any link, for 7, 30 or 90 days.'],
  ['edit', 'Edit without breaking links', 'Change where a link points, or when it expires, and the short URL stays the same.'],
  ['code', 'A real API', 'Create and manage links from code with an API key. Full OpenAPI documentation included.'],
];

export function render() {
  const recentHost = h('div');
  const form = shortenForm({ autofocus: true, onCreated: () => renderRecent() });

  function renderRecent() {
    const items = state.user ? [] : history.list();
    recentHost.replaceChildren();
    if (!items.length) return;
    recentHost.append(h('div', { class: 'recent' },
      h('div', { class: 'row between' }, h('h3', null, 'Links you made in this browser'),
        h('button', { class: 'btn btn-ghost btn-sm', type: 'button', onclick: () => { history.clear(); renderRecent(); } }, 'Clear list')),
      items.map((item) => h('div', { class: 'recent-item' },
        h('span', { class: 'code' }, item.code),
        h('span', { class: 'muted truncate grow', title: item.url }, shortHost(item.url)),
        h('span', { class: 'faint hide-sm' }, relTime(item.createdAt)),
        copyButton(item.shortUrl, { label: 'Copy link', iconOnly: true }),
        h('button', { class: 'btn-icon', type: 'button', 'aria-label': `Statistics for ${item.code}`, title: 'Statistics', onclick: () => openStatsDrawer({ code: item.code, shortUrl: item.shortUrl, item }) }, icon('chart')),
        h('button', { class: 'btn-icon', type: 'button', 'aria-label': `Remove ${item.code} from this list`, title: 'Remove from list', onclick: () => { history.remove(item.code); renderRecent(); } }, icon('x'))))));
  }
  renderRecent();

  // --- look up any link's statistics
  const lookupInput = h('input', { class: 'input', type: 'text', placeholder: 'Paste a short link or just its code', 'aria-label': 'Short link or code', autocomplete: 'off' });
  const lookup = h('form', { class: 'row', onsubmit: (e) => {
    e.preventDefault();
    const code = codeFrom(lookupInput.value);
    if (!code) return toast('That does not look like a Waypoint short link or code.', 'error');
    openStatsDrawer({ code, shortUrl: `${location.origin}/r/${code}` });
  } }, h('div', { class: 'grow' }, lookupInput), h('button', { class: 'btn btn-soft', type: 'submit' }, icon('chart'), 'Show statistics'));

  // --- live numbers
  const live = { redirects: h('div', { class: 'big' }, '–'), links: h('div', { class: 'big' }, '–'), uptime: h('div', { class: 'big' }, '–'), status: h('div', { class: 'big' }, '–') };
  api.status().then((s) => {
    countUp(live.redirects, s.redirectsServed); countUp(live.links, s.linksCreated);
    live.uptime.textContent = fmtDuration(s.uptimeSeconds);
    live.status.textContent = { UP: 'Operational', DEGRADED: 'Degraded', DOWN: 'Down' }[s.status];
  }).catch(() => {});

  const featureCards = FEATURES.map(([ic, title, text]) => {
    const card = h('div', { class: 'card feature reveal' }, h('div', { class: 'icon-bubble' }, icon(ic)), h('h3', null, title), h('p', null, text));
    tilt(card);
    return card;
  });

  const hero = h('section', { class: 'hero' },
    h('div', { class: 'hero-art', 'aria-hidden': 'true' },
      h('div', { class: 'big' }, mandala()), h('div', { class: 'small' }, mandala()),
      h('div', { class: 'p1' }, paisley('paisley')), h('div', { class: 'p2' }, paisley('paisley teal')), h('div', { class: 'p3' }, paisley('paisley gold'))),
    h('div', { class: 'container hero-enter' },
      h('div', null, h('span', { class: 'eyebrow' }, h('span', { lang: 'hi' }, 'नमस्ते'), h('span', null, '· Free to use, no sign-up needed'))),
      h('h1', null, 'Short links that ', h('span', { class: 'accent' }, 'go the distance')),
      h('p', { class: 'lead' }, 'Shorten a link in a second. Add a custom alias, set it to expire, make it one-time, get a QR code, and watch the clicks come in.'),
      form.el, recentHost));
  const stopParallax = parallax(hero);

  const el = h('div', null, hero,
    h('section', { class: 'section alt' }, h('div', { class: 'container' },
      h('div', { class: 'section-head center reveal' }, h('span', { class: 'hi-sub', lang: 'hi' }, 'यह कैसे काम करता है'), h('h2', null, 'How it works'),
        h('p', { class: 'muted' }, 'Three steps, and the third one is optional.'), divider()),
      h('div', { class: 'grid cols-3' },
        step(1, 'Paste your link', 'Any web address. We add https:// if you leave it off.'),
        step(2, 'Make it yours', 'Choose an alias, an expiry, or one-time use. Or keep the defaults.'),
        step(3, 'Share and track', 'Copy the link or the QR code, then check the statistics any time.')))),

    h('section', { class: 'section' }, h('div', { class: 'container' },
      h('div', { class: 'section-head center reveal' }, h('span', { class: 'hi-sub', lang: 'hi' }, 'खूबियाँ'), h('h2', null, 'Everything you need from a link'),
        h('p', { class: 'muted' }, 'Small tools that are easy to use and hard to break.'), divider()),
      h('div', { class: 'grid cols-3' }, featureCards),
      h('p', { class: 'center reveal' }, h('a', { class: 'btn btn-ghost', href: '#/features' }, 'See all features', icon('chevronRight'))))),

    h('section', { class: 'section alt' }, h('div', { class: 'container narrow' },
      h('div', { class: 'section-head reveal' }, h('span', { class: 'hi-sub', lang: 'hi' }, 'लिंक जाँचें'), h('h2', null, 'Check any link'),
        h('p', { class: 'muted' }, 'Anyone can look up the click statistics of a Waypoint link.')),
      h('div', { class: 'card reveal' }, lookup))),

    h('section', { class: 'section' }, h('div', { class: 'container' },
      h('div', { class: 'live-strip reveal' },
        liveStat('Redirects served', live.redirects, 'since the last restart'), liveStat('Links created', live.links, 'in total'),
        liveStat('Uptime', live.uptime, 'since the last restart'), liveStat('Service status', live.status, 'live from the server')),
      h('p', { class: 'center' }, h('a', { href: '#/status' }, 'See the full status page')))),

    state.user ? null : h('section', { class: 'section' }, h('div', { class: 'container' },
      h('div', { class: 'cta-band reveal' },
        h('div', { class: 'm l', 'aria-hidden': 'true' }, mandala()), h('div', { class: 'm r', 'aria-hidden': 'true' }, mandala()),
        h('p', { class: 'hi-sub', lang: 'hi' }, 'शुरू करें'),
        h('h2', null, 'Keep all your links in one place'),
        h('p', null, 'A free account lets you see every link you made, edit where it points, delete it, and track clicks over time.'),
        h('a', { class: 'btn btn-lg', href: '#/register' }, 'Create a free account')))));

  const stopReveal = reveal(el);
  const onKey = (e) => { if (e.key === '/' && !/INPUT|TEXTAREA|SELECT/.test(document.activeElement.tagName)) { e.preventDefault(); form.focus(); } };
  document.addEventListener('keydown', onKey);
  return { el, focus: () => form.focus(), cleanup: () => { document.removeEventListener('keydown', onKey); stopParallax(); stopReveal(); } };
}

function step(n, title, text) {
  return h('div', { class: 'step reveal' }, h('div', { class: 'num', lang: 'hi', 'aria-label': `Step ${n}` }, DEVANAGARI[n]), h('h3', null, title), h('p', { class: 'muted' }, text));
}

function liveStat(label, valueEl, note) {
  return h('div', null, valueEl, h('div', { class: 'muted' }, label), h('div', { class: 'faint' }, note));
}
