import { icon } from '../icons.js';
import { h } from '../util.js';
import { copyButton } from '../ui.js';

const ORIGIN = location.origin;

const ENDPOINTS = [
  ['POST', '/api/shorturl', 'Create a short link. Send X-API-Key (or be logged in) to own it.',
    `curl -X POST ${ORIGIN}/api/shorturl \\\n  -H "Content-Type: application/json" \\\n  -d '{"url":"https://example.com/a/long/address","alias":"my-link","expiresAt":"2031-01-01T00:00:00Z","oneTime":false}'`],
  ['GET', '/r/{code}', 'Follow a short link: 307 to the destination, 404 if unknown, 410 if expired or already used.', `curl -i ${ORIGIN}/r/my-link`],
  ['GET', '/api/shorturl/{code}/stats', 'Total clicks and link state. Public.', `curl ${ORIGIN}/api/shorturl/my-link/stats`],
  ['GET', '/api/shorturl/{code}/clicks?days=30', 'Clicks per day (UTC), 1 to 90 days, zeros included. Public.', `curl "${ORIGIN}/api/shorturl/my-link/clicks?days=7"`],
  ['GET', '/api/shorturl/{code}/qr.png?size=256', 'A QR code PNG (size 64 to 1024). Public.', `curl -o qr.png "${ORIGIN}/api/shorturl/my-link/qr.png?size=512"`],
  ['PATCH', '/api/shorturl/{code}', 'Change the destination and/or expiry (owner only). Send {"clearExpiry":true} to remove the expiry.',
    `curl -X PATCH ${ORIGIN}/api/shorturl/my-link \\\n  -H "X-API-Key: $KEY" -H "Content-Type: application/json" \\\n  -d '{"url":"https://example.com/new/address"}'`],
  ['DELETE', '/api/shorturl/{code}', 'Delete a link (owner only).', `curl -X DELETE ${ORIGIN}/api/shorturl/my-link -H "X-API-Key: $KEY"`],
  ['GET', '/api/aliases/{alias}', 'Is this alias free? Returns available and a reason if not.', `curl ${ORIGIN}/api/aliases/my-link`],
  ['GET', '/api/me/links?q=&page=0&size=20', 'Your links, newest first. Needs a key or login.', `curl -H "X-API-Key: $KEY" "${ORIGIN}/api/me/links?size=5"`],
  ['GET', '/api/me/summary', 'Your totals: links, clicks, active, expired.', `curl -H "X-API-Key: $KEY" ${ORIGIN}/api/me/summary`],
  ['GET', '/api/me/clicks?days=30', 'Your clicks per day across all links.', `curl -H "X-API-Key: $KEY" "${ORIGIN}/api/me/clicks?days=30"`],
  ['POST', '/api/owners', 'Create an API-only owner and get a key (shown once). Accounts made on the website get a key from the Account page instead.', `curl -X POST ${ORIGIN}/api/owners -H "Content-Type: application/json" -d '{"name":"my script"}'`],
  ['GET', '/api/status', 'Service health: UP, DEGRADED or DOWN, with component checks. Public.', `curl ${ORIGIN}/api/status`],
];

const LIMITS = [
  ['Following short links (/r/…)', '120 per minute', 'per client address'],
  ['Reading through the API (stats, dashboard, QR, status)', '300 per minute', 'per client address'],
  ['Changing things (create, edit, delete)', '30 per minute', 'per client address'],
  ['Logging in or registering', '10 per minute', 'per client address'],
];

export function render() {
  const playground = buildPlayground();
  const el = h('div', null,
    h('section', { class: 'hero' }, h('div', { class: 'container' },
      h('span', { class: 'eyebrow' }, icon('code'), 'API'),
      h('h1', null, 'Build on Waypoint'),
      h('p', { class: 'lead' }, 'Everything the website does is a plain JSON API. Reading is open; changing things needs an API key or a login.'),
      h('div', { class: 'row wrap' },
        h('a', { class: 'btn btn-primary', href: '/swagger-ui.html', target: '_blank', rel: 'noopener' }, icon('external'), 'Interactive OpenAPI docs'),
        h('a', { class: 'btn btn-ghost', href: '/v3/api-docs', target: '_blank', rel: 'noopener' }, 'OpenAPI JSON')))),

    h('section', { class: 'section alt' }, h('div', { class: 'container narrow' },
      h('h2', null, 'Authentication'),
      h('div', { class: 'grid cols-2' },
        h('div', { class: 'card' }, h('h3', null, icon('key'), ' API key'), h('p', { class: 'muted' }, 'For programs. Create a key on your ', h('a', { href: '#/account' }, 'account page'), ' and send it in the ', h('code', null, 'X-API-Key'), ' header.')),
        h('div', { class: 'card' }, h('h3', null, icon('lock'), ' Login cookie'), h('p', { class: 'muted' }, 'For the website. Browsers get an HttpOnly session cookie, and changing requests must also send ', h('code', null, 'X-Requested-With: waypoint'), '.'))),
      h('p', { class: 'hint' }, 'Responses are JSON shaped like ', h('code', null, '{"success": true, "response": …, "error": null}'), '.'))),

    h('section', { class: 'section' }, h('div', { class: 'container narrow' },
      h('h2', null, 'Try it live'), h('p', { class: 'muted' }, 'These run against this server, right now.'), playground)),

    h('section', { class: 'section alt' }, h('div', { class: 'container narrow' },
      h('h2', null, 'Endpoints'),
      ENDPOINTS.map(([method, path, text, example]) => h('details', { class: 'endpoint' },
        h('summary', null, h('span', { class: `method m-${method.toLowerCase()}` }, method), h('span', { class: 'path' }, path)),
        h('div', { class: 'body stack' }, h('p', { class: 'muted' }, text),
          h('div', { class: 'code-block' }, h('div', { class: 'copy' }, copyButton(example, { label: 'Copy command', iconOnly: true })), h('pre', null, example))))))),

    h('section', { class: 'section' }, h('div', { class: 'container narrow' },
      h('h2', null, 'Rate limits'),
      h('p', { class: 'muted' }, 'Default limits. When you go over, the server answers 429 with a Retry-After header.'),
      h('div', { class: 'card' }, LIMITS.map(([what, limit, per]) => h('div', { class: 'component' },
        h('div', null, h('strong', null, what), h('div', { class: 'muted' }, per)), h('span', { class: 'badge badge-info plain' }, limit)))))));
  return { el };
}

function buildPlayground() {
  const presets = [
    { id: 'status', label: 'Service status', path: () => '/api/status', input: null },
    { id: 'alias', label: 'Check an alias', path: (v) => `/api/aliases/${encodeURIComponent(v || 'my-link')}`, input: { placeholder: 'alias, e.g. summer-sale', value: 'summer-sale' } },
    { id: 'stats', label: 'Link statistics', path: (v) => `/api/shorturl/${encodeURIComponent(v)}/stats`, input: { placeholder: 'a short code, e.g. hello', value: '' } },
  ];
  let current = presets[0];
  const input = h('input', { class: 'input', type: 'text', 'aria-label': 'Value', autocomplete: 'off', hidden: true });
  const output = h('div', { class: 'code-block playground-out' }, h('pre', null, 'Press “Send request”.'));
  const request = h('code', { class: 'mono' }, `GET ${current.path('')}`);
  const send = h('button', { class: 'btn btn-primary', type: 'button', onclick: run }, icon('zap'), 'Send request');
  const chips = presets.map((p) => h('button', { class: 'chip', type: 'button', 'aria-pressed': String(p === current), onclick: () => select(p) }, p.label));

  function select(p) {
    current = p;
    chips.forEach((c, i) => c.setAttribute('aria-pressed', String(presets[i] === p)));
    input.hidden = !p.input;
    if (p.input) { input.placeholder = p.input.placeholder; input.value = p.input.value; }
    request.textContent = `GET ${p.path(input.value)}`;
  }
  input.addEventListener('input', () => { request.textContent = `GET ${current.path(input.value.trim())}`; });

  async function run() {
    const path = current.path(input.value.trim());
    const started = performance.now();
    output.firstChild.textContent = 'Waiting…';
    try {
      const res = await fetch(path, { headers: { Accept: 'application/json' } });
      const text = await res.text();
      let pretty = text;
      try { pretty = JSON.stringify(JSON.parse(text), null, 2); } catch { /* not JSON */ }
      output.firstChild.textContent = `HTTP ${res.status}   ${Math.round(performance.now() - started)} ms\n\n${pretty}`;
    } catch (e) { output.firstChild.textContent = `Request failed: ${e.message}`; }
  }

  return h('div', { class: 'card stack' }, h('div', { class: 'chips' }, chips), input, h('div', { class: 'row wrap' }, send, request), output);
}
