// Views of a single link: the stats drawer, the edit dialog, the QR dialog.
import { api } from '../api.js';
import { icon } from '../icons.js';
import { h, clear, countUp, fmtDateTime, fmtNumber, relTime, shortHost } from '../util.js';
import { badge, barChart, confirmDialog, copyButton, errorState, openDrawer, openModal, rangeTabs, setLoading, skeletonRows, toast, closeButton } from '../ui.js';

export function statusOf(expiresAt, consumed) {
  if (consumed) return 'used';
  if (expiresAt && new Date(expiresAt) <= new Date()) return 'expired';
  return 'active';
}

// ------------------------------------------------------------------ expiry picker (shared by create and edit)
export const EXPIRY_PRESETS = [
  { id: 'never', label: 'Never', hours: null },
  { id: '1h', label: '1 hour', hours: 1 },
  { id: '1d', label: '1 day', hours: 24 },
  { id: '7d', label: '7 days', hours: 168 },
  { id: '30d', label: '30 days', hours: 720 },
  { id: 'custom', label: 'Pick a date…', hours: null },
];

/**
 * A row of expiry choices. Returns { el, value() } where value() is an ISO string, null (no expiry),
 * or undefined (keep as is, only when `keepLabel` is given) and throws Error(message) if a custom date is not in the future.
 */
export function expiryPicker({ keepLabel = null, onChange } = {}) {
  let selected = keepLabel ? 'keep' : 'never';
  const custom = h('input', { class: 'input', type: 'datetime-local', 'aria-label': 'Expiry date and time', hidden: true, onchange: () => onChange?.() });
  const chips = [];
  const options = [...(keepLabel ? [{ id: 'keep', label: keepLabel }] : []), ...EXPIRY_PRESETS];
  const select = (id) => {
    selected = id;
    chips.forEach((chip, i) => chip.setAttribute('aria-pressed', String(options[i].id === id)));
    custom.hidden = id !== 'custom';
    if (id === 'custom') {
      const soon = new Date(Date.now() + 3600_000 - new Date().getTimezoneOffset() * 60000);
      if (!custom.value) custom.value = soon.toISOString().slice(0, 16);
      custom.focus();
    }
    onChange?.();
  };
  options.forEach((o) => chips.push(h('button', { class: 'chip', type: 'button', 'aria-pressed': String(o.id === selected), onclick: () => select(o.id) }, o.label)));
  const el = h('div', null, h('div', { class: 'chips' }, chips), h('div', { class: 'stack' }, custom));
  return {
    el,
    reset() { select(keepLabel ? 'keep' : 'never'); },
    value() {
      if (selected === 'keep') return undefined;
      if (selected === 'never') return null;
      if (selected === 'custom') {
        const when = new Date(custom.value);
        if (!custom.value || Number.isNaN(when.getTime())) throw new Error('Choose a date and time.');
        if (when.getTime() <= Date.now()) throw new Error('The expiry must be in the future.');
        return when.toISOString();
      }
      return new Date(Date.now() + options.find((o) => o.id === selected).hours * 3600_000).toISOString();
    },
  };
}

// ------------------------------------------------------------------ QR dialog
export function openQrModal({ code, shortUrl }) {
  const sizes = [{ value: 256, label: 'Small' }, { value: 512, label: 'Medium' }, { value: 1024, label: 'Large' }];
  let size = 512;
  const img = h('img', { alt: `QR code for ${shortUrl}`, width: '240', height: '240' });
  const download = h('a', { class: 'btn btn-primary', download: `waypoint-${code}.png` }, icon('download'), 'Download PNG');
  const refresh = () => { img.src = api.qrUrl(code, size); download.href = api.qrUrl(code, size); };
  const chips = sizes.map((s) => h('button', { class: 'chip', type: 'button', 'aria-pressed': String(s.value === size), onclick: () => {
    size = s.value; chips.forEach((c, i) => c.setAttribute('aria-pressed', String(sizes[i].value === size))); refresh(); } }, `${s.label} (${s.value}px)`));
  refresh();
  const body = h('div', { class: 'stack' },
    h('div', { class: 'qr-large' }, img),
    h('p', { class: 'center mono' }, shortUrl),
    h('div', { class: 'chips' }, chips),
    h('div', { class: 'row wrap' }, download, copyButton(shortUrl, { label: 'Copy link', className: 'btn btn-ghost' })));
  return openModal({ title: 'QR code', subtitle: 'Scan to open the short link. Print it, put it on a poster, or share it.', body });
}

// ------------------------------------------------------------------ edit dialog
export function openEditModal(item, onSaved) {
  const urlInput = h('input', { class: 'input', type: 'text', value: item.url, 'aria-label': 'Destination URL', autofocus: true });
  const urlError = h('div', { class: 'error-text', hidden: true });
  const expiry = expiryPicker({ keepLabel: 'Keep current' });
  const formError = h('div', { class: 'form-error', hidden: true });
  const current = item.expiresAt ? `${fmtDateTime(item.expiresAt)} (${relTime(item.expiresAt)})` : 'never';
  const save = h('button', { class: 'btn btn-primary', type: 'submit' }, 'Save changes');
  const cancel = h('button', { class: 'btn btn-ghost', type: 'button', onclick: () => handle.close() }, 'Cancel');

  const form = h('form', { class: 'stack', novalidate: true, onsubmit: async (e) => {
    e.preventDefault();
    urlError.hidden = formError.hidden = true;
    const body = {};
    const newUrl = urlInput.value.trim();
    if (newUrl && newUrl !== item.url) body.url = /^[a-z][a-z0-9+.-]*:/i.test(newUrl) ? newUrl : `https://${newUrl}`;
    try {
      const exp = expiry.value();
      if (exp === null) body.clearExpiry = true;
      else if (exp !== undefined) body.expiresAt = exp;
    } catch (err) { formError.textContent = err.message; formError.hidden = false; return; }
    if (!Object.keys(body).length) { handle.close(); return; }
    setLoading(save, true);
    try {
      const updated = await api.updateLink(item.code, body);
      toast('Link updated. The change is live now.', 'success');
      handle.close();
      onSaved?.(updated);
    } catch (err) {
      if (/url|address|allowed|scheme|private/i.test(err.message) && err.status === 400) { urlError.textContent = err.message; urlError.hidden = false; }
      else { formError.textContent = err.message; formError.hidden = false; }
      setLoading(save, false);
    }
  } },
    formError,
    h('label', { class: 'field' }, h('span', { class: 'label' }, 'Destination'), urlInput, urlError,
      h('p', { class: 'hint' }, 'Anyone using the short link will be sent here. The short link itself does not change.')),
    h('div', { class: 'field' }, h('span', { class: 'label' }, 'Expires'), expiry.el, h('p', { class: 'hint' }, `Currently: ${current}. Setting a future date brings an expired link back to life.`)),
    h('div', { class: 'modal-actions' }, cancel, save));

  const handle = openModal({ title: `Edit ${item.code}`, body: form });
  return handle;
}

// ------------------------------------------------------------------ stats drawer
/**
 * @param code      the short code
 * @param shortUrl  full short URL
 * @param item      optional known details (destination, created, ...). Without them only public stats are shown.
 * @param owned     true if the viewer owns the link (shows Edit and Delete)
 * @param onChanged called after an edit or delete so the caller can refresh
 */
export function openStatsDrawer({ code, shortUrl, item = null, owned = false, onChanged }) {
  const content = h('div', null, skeletonRows(5));
  let range = 30;
  let current = item;

  const drawer = openDrawer({ title: `Statistics for ${code}`, body: content });

  const chartHost = h('div');
  async function loadChart() {
    clear(chartHost).append(skeletonRows(3));
    try {
      const points = await api.clicks(code, range);
      clear(chartHost).append(barChart(points));
    } catch (e) { clear(chartHost).append(errorState(e.message, loadChart)); }
  }

  async function render() {
    try {
      const stats = await api.stats(code);
      const status = statusOf(stats.expiresAt, stats.consumed);
      const bigNumber = h('div', { class: 'big-number', 'aria-label': `${stats.count} clicks` }, '0');
      const actions = h('div', { class: 'row wrap' },
        h('a', { class: 'btn btn-primary btn-sm', href: shortUrl, target: '_blank', rel: 'noopener noreferrer' }, icon('external'), 'Open'),
        copyButton(shortUrl, { label: 'Copy link' }),
        h('button', { class: 'btn btn-soft btn-sm', type: 'button', onclick: () => openQrModal({ code, shortUrl }) }, icon('qr'), 'QR code'),
        owned ? h('button', { class: 'btn btn-soft btn-sm', type: 'button', onclick: () => openEditModal(current || { code, url: '', expiresAt: stats.expiresAt }, async (updated) => {
          current = updated; await render(); onChanged?.(); }) }, icon('edit'), 'Edit') : null,
        owned ? h('button', { class: 'btn btn-ghost btn-sm', type: 'button', onclick: async () => {
          const yes = await confirmDialog({ title: 'Delete this link?', message: `${shortUrl} will stop working immediately and its statistics will be removed. This cannot be undone.`, confirmLabel: 'Delete link', danger: true });
          if (!yes) return;
          try { await api.deleteLink(code); toast('Link deleted.', 'success'); drawer.close(); onChanged?.(); }
          catch (e) { toast(e.message, 'error'); }
        } }, icon('trash'), 'Delete') : null);

      const rows = [
        ['Short URL', h('a', { href: shortUrl, target: '_blank', rel: 'noopener noreferrer', class: 'mono' }, shortUrl)],
        current?.url ? ['Destination', h('a', { href: current.url, target: '_blank', rel: 'noopener noreferrer' }, current.url)] : null,
        current?.createdAt ? ['Created', `${fmtDateTime(current.createdAt)} (${relTime(current.createdAt)})`] : null,
        ['Expires', stats.expiresAt ? `${fmtDateTime(stats.expiresAt)} (${relTime(stats.expiresAt)})` : 'Never'],
        ['Type', stats.oneTime ? (stats.consumed ? 'One-time link (already used)' : 'One-time link (works once)') : 'Standard link'],
      ].filter(Boolean);

      clear(content).append(
        h('div', { class: 'drawer-head' },
          h('div', null, h('h2', { class: 'mono' }, code), h('div', { class: 'row' }, badge(status), current?.url ? h('span', { class: 'muted' }, shortHost(current.url)) : null)),
          closeButton(() => drawer.close())),
        h('div', { class: 'row between' },
          h('div', null, bigNumber, h('div', { class: 'muted' }, stats.count === 1 ? 'click in total' : 'clicks in total')),
          rangeTabs([{ value: 7, label: '7d' }, { value: 30, label: '30d' }, { value: 90, label: '90d' }], range, (v) => { range = v; loadChart(); })),
        h('div', { class: 'stack' }, chartHost),
        h('dl', { class: 'kv' }, rows.flatMap(([k, v]) => [h('dt', null, k), h('dd', null, v)])),
        actions);
      countUp(bigNumber, stats.count);
      loadChart();
    } catch (e) {
      clear(content).append(h('div', { class: 'drawer-head' }, h('h2', { class: 'mono' }, code), closeButton(() => drawer.close())),
        errorState(e.status === 404 ? 'This link does not exist (or was deleted).' : e.message, e.status === 404 ? null : render));
    }
  }
  render();
  return drawer;
}
