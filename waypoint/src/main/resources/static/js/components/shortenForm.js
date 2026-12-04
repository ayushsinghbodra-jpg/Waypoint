// The "shorten a link" form with its options (alias with live availability, expiry, one-time) and result card.
import { api } from '../api.js';
import { icon } from '../icons.js';
import { history, state } from '../state.js';
import { debounce, fmtDateTime, h, normalizeUrl, relTime } from '../util.js';
import { corner, lotus, petalBurst } from '../ornaments.js';
import { copyButton, setLoading, toast } from '../ui.js';
import { expiryPicker, openQrModal, openStatsDrawer } from './linkViews.js';

const ALIAS_SHAPE = /^[A-Za-z0-9_-]{3,32}$/;
let counter = 0;

export function shortenForm({ onCreated, autofocus = false } = {}) {
  const id = `sf${++counter}`;
  const urlInput = h('input', {
    class: 'input', id: `${id}-url`, type: 'text', inputmode: 'url', autocomplete: 'off', spellcheck: 'false', autofocus: autofocus || null,
    placeholder: 'Paste a long link, like https://example.com/some/very/long/address', 'aria-label': 'Long URL to shorten',
    oninput: () => clearErrors(),
  });
  const urlError = h('div', { class: 'error-text', role: 'alert', hidden: true });
  const formError = h('div', { class: 'form-error', role: 'alert', hidden: true });
  const submit = h('button', { class: 'btn btn-primary btn-lg', type: 'submit' }, icon('zap'), 'Shorten');

  // --- options
  const aliasInput = h('input', { class: 'input', id: `${id}-alias`, type: 'text', autocomplete: 'off', spellcheck: 'false', maxlength: '32', placeholder: 'my-launch', 'aria-describedby': `${id}-alias-status` });
  const aliasStatus = h('div', { class: 'alias-status', id: `${id}-alias-status`, 'aria-live': 'polite' });
  let aliasOk = true;
  const setAliasStatus = (kind, text) => {
    aliasStatus.className = `alias-status ${kind || ''}`;
    aliasStatus.replaceChildren(...(kind ? [icon(kind === 'ok' ? 'check' : kind === 'bad' ? 'x' : 'clock'), text] : []));
  };
  const checkAlias = debounce(async (value) => {
    try {
      const res = await api.aliasCheck(value);
      if (aliasInput.value.trim() !== value) return;           // the user kept typing
      aliasOk = res.available;
      setAliasStatus(res.available ? 'ok' : 'bad', res.available ? 'Available' : res.reason);
    } catch (e) {
      if (aliasInput.value.trim() === value) { aliasOk = true; setAliasStatus('wait', 'Could not check right now. We will verify when you shorten.'); }
    }
  }, 350);
  aliasInput.addEventListener('input', () => {
    const value = aliasInput.value.trim();
    checkAlias.cancel();
    if (!value) { aliasOk = true; setAliasStatus(null); return; }
    if (!ALIAS_SHAPE.test(value)) { aliasOk = false; setAliasStatus('bad', '3 to 32 characters: letters, digits, - or _'); return; }
    aliasOk = true;
    setAliasStatus('wait', 'Checking…');
    checkAlias(value);
  });

  const expiry = expiryPicker();
  const oneTime = h('input', { type: 'checkbox', id: `${id}-once` });
  const options = h('div', { class: 'options', id: `${id}-options`, hidden: true },
    h('div', { class: 'field' }, h('label', { class: 'label', for: `${id}-alias` }, 'Custom alias'),
      h('div', { class: 'input-prefix' }, h('span', { class: 'prefix' }, `${location.host}/r/`), aliasInput), aliasStatus),
    h('div', { class: 'field' }, h('span', { class: 'label' }, 'One-time link'),
      h('label', { class: 'switch' }, oneTime, h('span', { class: 'track' }), h('span', null, 'Works exactly once')),
      h('p', { class: 'hint' }, 'After the first visit the link answers "gone". Good for secrets and invitations.')),
    h('div', { class: 'field span2' }, h('span', { class: 'label' }, 'Expires'), expiry.el));

  const toggle = h('button', { class: 'options-toggle', type: 'button', 'aria-expanded': 'false', 'aria-controls': `${id}-options`,
    onclick: () => { const open = options.hidden; options.hidden = !open; toggle.setAttribute('aria-expanded', String(open)); } },
    icon('chevronDown'), 'Options: custom alias, expiry, one-time');

  const resultHost = h('div');

  function clearErrors() { urlError.hidden = true; formError.hidden = true; urlInput.classList.remove('invalid'); }
  function showUrlError(message) { urlError.textContent = message; urlError.hidden = false; urlInput.classList.add('invalid'); urlInput.focus(); }
  function reset() {
    urlInput.value = ''; aliasInput.value = ''; oneTime.checked = false; aliasOk = true; setAliasStatus(null); expiry.reset(); clearErrors();
    resultHost.replaceChildren(); urlInput.focus();
  }

  const form = h('form', { class: 'shorten-card card', novalidate: true, onsubmit: async (e) => {
    e.preventDefault();
    clearErrors();
    const url = normalizeUrl(urlInput.value);
    if (!url) return showUrlError('Enter a valid web address (it must start with http:// or https://).');
    urlInput.value = url;
    const alias = aliasInput.value.trim();
    if (alias && !aliasOk) { options.hidden = false; toggle.setAttribute('aria-expanded', 'true'); aliasInput.focus(); return; }
    let expiresAt;
    try { expiresAt = expiry.value(); } catch (err) { options.hidden = false; toggle.setAttribute('aria-expanded', 'true'); formError.textContent = err.message; formError.hidden = false; return; }

    const payload = { url, oneTime: oneTime.checked };
    if (alias) payload.alias = alias;
    if (expiresAt) payload.expiresAt = expiresAt;

    setLoading(submit, true);
    try {
      const res = await api.shorten(payload);
      const entry = { code: res.code, shortUrl: res.url, url, createdAt: new Date().toISOString(), expiresAt: res.expiresAt, oneTime: res.oneTime };
      if (!state.user) history.add(entry);
      resultHost.replaceChildren(resultCard(entry, { onAnother: reset }));
      resultHost.firstChild.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
      petalBurst(resultHost.firstChild);
      onCreated?.(entry);
    } catch (err) {
      if (/alias/i.test(err.message)) { options.hidden = false; toggle.setAttribute('aria-expanded', 'true'); aliasOk = false; setAliasStatus('bad', err.message); aliasInput.focus(); }
      else if (err.status === 400) showUrlError(err.message);
      else { formError.textContent = err.message; formError.hidden = false; }
    } finally { setLoading(submit, false); }
  } },
    corner('corner tl'), corner('corner tr'), corner('corner bl'), corner('corner br'),
    formError,
    h('div', { class: 'shorten-row' }, h('div', { class: 'grow' }, urlInput), submit),
    urlError, toggle, options, resultHost);

  return { el: form, reset, focus: () => urlInput.focus() };
}

/** The card shown after a link is created. */
export function resultCard(entry, { onAnother } = {}) {
  const { code, shortUrl } = entry;
  const owned = Boolean(state.user);
  return h('div', { class: 'result', 'aria-live': 'polite' },
    lotus('lotus lotus-mark'),
    h('div', { class: 'result-main' },
      h('div', { class: 'grow' },
        h('div', { class: 'muted' }, h('span', { class: 'result-hi', lang: 'hi' }, 'आपका लिंक तैयार है'), ' · Your short link is ready'),
        h('a', { class: 'result-link', href: shortUrl, target: '_blank', rel: 'noopener noreferrer' }, shortUrl),
        h('div', { class: 'result-meta' },
          entry.oneTime ? h('span', { class: 'badge badge-used' }, 'One-time') : null,
          entry.expiresAt ? h('span', { class: 'badge badge-info plain' }, `Expires ${relTime(entry.expiresAt)} (${fmtDateTime(entry.expiresAt)})`) : h('span', { class: 'badge badge-info plain' }, 'Never expires')),
        h('div', { class: 'result-actions' },
          copyButton(shortUrl, { label: 'Copy', className: 'btn btn-primary btn-sm' }),
          h('a', { class: 'btn btn-soft btn-sm', href: shortUrl, target: '_blank', rel: 'noopener noreferrer' }, icon('external'), 'Open'),
          h('button', { class: 'btn btn-soft btn-sm', type: 'button', onclick: () => openQrModal({ code, shortUrl }) }, icon('qr'), 'QR code'),
          h('button', { class: 'btn btn-soft btn-sm', type: 'button', onclick: () => openStatsDrawer({ code, shortUrl, item: entry, owned: false }) }, icon('chart'), 'Statistics'),
          h('button', { class: 'btn btn-ghost btn-sm', type: 'button', onclick: onAnother }, icon('plus'), 'Shorten another'))),
      h('div', { class: 'result-qr' }, h('img', { src: api.qrUrl(code, 224), alt: `QR code for ${shortUrl}`, loading: 'lazy' }))),
    owned ? h('p', { class: 'guest-note' }, icon('check'), 'Saved to your account. ', h('a', { href: '#/dashboard' }, 'Manage it in your dashboard'))
          : h('p', { class: 'guest-note' }, icon('info'), 'You are not logged in, so you cannot edit or delete this link later. ',
              h('a', { href: '#/register' }, 'Create a free account'), ' to manage your links.'));
}
