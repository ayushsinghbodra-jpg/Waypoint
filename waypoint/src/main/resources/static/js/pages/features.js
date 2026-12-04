import { icon } from '../icons.js';
import { divider, mandala, paisley, parallax, reveal, tilt } from '../ornaments.js';
import { state } from '../state.js';
import { h } from '../util.js';

const DETAILS = [
  ['tag', 'Custom aliases', 'Choose the code yourself (3 to 32 letters, digits, - or _). The form checks availability as you type, and refuses reserved words so your links never clash with the site itself.', 'Try it on the homepage', '#/'],
  ['clock', 'Expiry', 'Give a link a date and it retires itself: visitors then see a clear "link expired" page (HTTP 410). Edit it later to bring it back.', 'Set an expiry', '#/'],
  ['flame', 'One-time links', 'The first visitor gets through, everyone after gets "gone". The server decides who is first in a single atomic step, so two people clicking at the same instant cannot both get in.', 'Make one', '#/'],
  ['qr', 'QR codes', 'Each link has a QR code, sized 64 to 1024 pixels, as a PNG you can download for print or slides.', 'Make one', '#/'],
  ['chart', 'Click statistics', 'Total clicks and a day-by-day chart for 7, 30 or 90 days. Anyone can look up a link’s statistics; only the owner sees the destination.', 'Look up a link', '#/'],
  ['edit', 'Edit without breaking links', 'Change where a link points, or when it expires, without changing the short URL you already shared.', 'Open the dashboard', '#/dashboard'],
  ['layers', 'A dashboard for your links', 'Search by code or destination, page through your links, see status at a glance, and open statistics, QR code, edit or delete from the same row.', 'Open the dashboard', '#/dashboard'],
  ['code', 'API and API keys', 'Everything the website does is available over a documented REST API. Generate a key on your account page and send it as X-API-Key.', 'Read the API reference', '#/api'],
  ['shield', 'Safe by default', 'Links to private or local addresses (like 192.168.x.x or localhost) and non-web schemes are refused. Passwords are stored as BCrypt hashes, sessions are HttpOnly cookies, and the pages are served with a strict Content-Security-Policy.', null, null],
  ['gauge', 'Fair use limits', 'Per-client rate limits keep one visitor from slowing everyone else down: generous for reading, moderate for creating links, strict for logging in.', 'See the limits', '#/api'],
  ['zap', 'Fast redirects', 'Redirects are answered from an in-memory cache, and click counting happens off the critical path, so following a link does not wait on a database write.', null, null],
  ['activity', 'Keeps working when parts fail', 'If the cache (Redis) goes down, links keep redirecting straight from the database, and the status page says so. This was tested by killing and freezing Redis under load.', 'Open the status page', '#/status'],
];

export function render() {
  const cards = DETAILS.map(([ic, title, text, cta, href]) => {
    const card = h('div', { class: 'card feature reveal' },
      h('div', { class: 'icon-bubble' }, icon(ic)), h('h3', null, title), h('p', null, text),
      cta ? h('p', null, h('a', { href }, cta, ' →')) : null);
    tilt(card);
    return card;
  });
  const hero = h('section', { class: 'hero' },
    h('div', { class: 'hero-art', 'aria-hidden': 'true' }, h('div', { class: 'big' }, mandala()), h('div', { class: 'p1' }, paisley('paisley gold')), h('div', { class: 'p2' }, paisley('paisley teal'))),
    h('div', { class: 'container hero-enter' },
      h('div', null, h('span', { class: 'eyebrow' }, icon('sparkles'), h('span', { lang: 'hi' }, 'खूबियाँ'), h('span', null, '· Features'))),
      h('h1', null, 'Everything a short link should do'),
      h('p', { class: 'lead' }, 'Waypoint is a small, focused tool. Here is exactly what it does, and how.')));
  const stopParallax = parallax(hero);
  const el = h('div', null, hero,
    h('section', { class: 'section alt' }, h('div', { class: 'container' }, h('div', { class: 'grid cols-3' }, cards))),
    h('section', { class: 'section' }, h('div', { class: 'container' },
      h('div', { class: 'cta-band reveal' },
        h('div', { class: 'm l', 'aria-hidden': 'true' }, mandala()), h('div', { class: 'm r', 'aria-hidden': 'true' }, mandala()),
        h('h2', null, state.user ? 'Back to your links' : 'Ready to try it?'),
        h('p', null, state.user ? 'Everything above is waiting in your dashboard.' : 'You can shorten a link right now without an account.'),
        h('a', { class: 'btn btn-lg', href: state.user ? '#/dashboard' : '#/' }, state.user ? 'Open dashboard' : 'Shorten a link')))));
  const stopReveal = reveal(el);
  return { el, cleanup: () => { stopParallax(); stopReveal(); } };
}
