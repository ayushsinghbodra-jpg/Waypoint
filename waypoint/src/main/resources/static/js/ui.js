// Reusable interface pieces: toasts, modals, drawers, confirm dialogs, badges, the chart.
import { h, clear, copyText, fmtDay, fmtNumber } from './util.js';
import { icon } from './icons.js';

// ---------------------------------------------------------------- toasts
let toastRegion;
function region() {
  if (!toastRegion) {
    toastRegion = h('div', { class: 'toast-region', role: 'status', 'aria-live': 'polite' });
    document.body.append(toastRegion);
  }
  return toastRegion;
}

/** type: 'info' | 'success' | 'error'. Errors stay a little longer. */
export function toast(message, type = 'info') {
  const el = h('div', { class: `toast ${type}` }, icon(type === 'success' ? 'check' : type === 'error' ? 'alert' : 'info'), h('span', null, message));
  region().append(el);
  const ttl = type === 'error' ? 6500 : 3200;
  setTimeout(() => {
    el.classList.add('leaving');
    setTimeout(() => el.remove(), 220);
  }, ttl);
  return el;
}

// ---------------------------------------------------------------- overlays (modal + drawer)
const FOCUSABLE = 'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';
const openOverlays = [];

function mountOverlay(panel, { side = false, label, onClose }) {
  const previouslyFocused = document.activeElement;
  const backdrop = h('div', { class: `overlay${side ? ' right' : ''}` }, panel);
  panel.setAttribute('role', 'dialog');
  panel.setAttribute('aria-modal', 'true');
  panel.setAttribute('aria-label', label);

  // Keyboard handling lives on the document, not the overlay: when the focused element disappears
  // (a button that was disabled while loading, say) focus falls back to <body>, and keys would
  // otherwise never reach a handler attached to the dialog.
  const onKey = (e) => {
    if (openOverlays[openOverlays.length - 1] !== handle) return;     // only the top-most dialog reacts
    if (e.key === 'Escape') { e.preventDefault(); handle.close(); return; }
    if (e.key !== 'Tab') return;
    const items = [...panel.querySelectorAll(FOCUSABLE)].filter((n) => n.offsetParent !== null);
    if (!items.length) { e.preventDefault(); panel.focus(); return; }
    const first = items[0], last = items[items.length - 1];
    if (!panel.contains(document.activeElement)) { e.preventDefault(); first.focus(); }           // focus escaped: pull it back in
    else if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
  };

  const handle = {
    el: panel,
    close() {
      const i = openOverlays.indexOf(handle);
      if (i === -1) return;
      openOverlays.splice(i, 1);
      document.removeEventListener('keydown', onKey);
      backdrop.remove();
      if (!openOverlays.length) document.body.classList.remove('no-scroll');
      previouslyFocused?.focus?.();
      onClose?.();
    },
  };

  backdrop.addEventListener('mousedown', (e) => { if (e.target === backdrop) handle.close(); });
  document.addEventListener('keydown', onKey);

  openOverlays.push(handle);
  document.body.classList.add('no-scroll');
  document.body.append(backdrop);
  const target = panel.querySelector('[autofocus]') || panel.querySelector(FOCUSABLE);
  (target || panel).focus?.();
  return handle;
}

/** A centred dialog. `actions` is an array of buttons shown at the bottom. */
export function openModal({ title, subtitle, body, actions = [], wide = false, onClose }) {
  const panel = h('div', { class: `modal${wide ? ' wide' : ''}`, tabindex: '-1' },
    h('div', { class: 'row between' }, h('h2', null, title), closeButton(() => handle.close())),
    subtitle ? h('p', { class: 'muted' }, subtitle) : null,
    body,
    actions.length ? h('div', { class: 'modal-actions' }, actions) : null);
  const handle = mountOverlay(panel, { label: title, onClose });
  return handle;
}

/** A panel that slides in from the right. */
export function openDrawer({ title, body, onClose }) {
  const panel = h('aside', { class: 'drawer', tabindex: '-1' }, body);
  const handle = mountOverlay(panel, { side: true, label: title, onClose });
  return handle;
}

export function closeButton(onclick, label = 'Close') {
  return h('button', { class: 'btn-icon', type: 'button', 'aria-label': label, onclick }, icon('x'));
}

/** Resolves true if the user confirms. */
export function confirmDialog({ title, message, confirmLabel = 'Confirm', danger = false }) {
  return new Promise((resolve) => {
    let answered = false;
    const answer = (value) => { answered = true; handle.close(); resolve(value); };
    const confirm = h('button', { class: `btn ${danger ? 'btn-danger' : 'btn-primary'}`, type: 'button', autofocus: true, onclick: () => answer(true) }, confirmLabel);
    const cancel = h('button', { class: 'btn btn-ghost', type: 'button', onclick: () => answer(false) }, 'Cancel');
    const handle = openModal({ title, body: h('p', { class: 'muted' }, message), actions: [cancel, confirm], onClose: () => { if (!answered) resolve(false); } });
  });
}

// ---------------------------------------------------------------- small components
export function badge(status) {
  const label = { active: 'Active', expired: 'Expired', used: 'Used', up: 'Operational', degraded: 'Degraded', down: 'Down' }[status] || status;
  return h('span', { class: `badge badge-${status}` }, label);
}

/** A button that copies `text` and confirms with a check mark and a toast. */
export function copyButton(text, { label = 'Copy', iconOnly = false, className = 'btn btn-soft btn-sm', message = 'Copied to clipboard' } = {}) {
  const idle = () => { clear(button); button.append(icon('copy'), ...(iconOnly ? [] : [label])); };
  const button = h('button', {
    class: iconOnly ? 'btn-icon' : className, type: 'button', 'aria-label': iconOnly ? `${label} ${text}` : null, title: label,
    onclick: async () => {
      const ok = await copyText(text);
      toast(ok ? message : 'Could not copy. Select the text and copy it manually.', ok ? 'success' : 'error');
      if (ok) {
        clear(button);
        button.append(icon('check'), ...(iconOnly ? [] : ['Copied']));
        setTimeout(idle, 1600);
      }
    },
  });
  idle();
  return button;
}

export function skeletonRows(count = 4) {
  return h('div', null, Array.from({ length: count }, () => h('div', { class: 'skeleton skel-row' })));
}

export function emptyState({ iconName = 'inbox', title, text, action }) {
  return h('div', { class: 'empty' },
    h('div', { class: 'art' }, icon(iconName)),
    h('h3', null, title),
    text ? h('p', { class: 'muted' }, text) : null,
    action || null);
}

export function errorState(message, retry) {
  return h('div', { class: 'empty' },
    h('div', { class: 'art' }, icon('alert')),
    h('h3', null, 'Something went wrong'),
    h('p', { class: 'muted' }, message),
    retry ? h('button', { class: 'btn btn-soft', type: 'button', onclick: retry }, icon('refresh'), 'Try again') : null);
}

/** Set a button into / out of its loading state. */
export function setLoading(button, loading) {
  button.classList.toggle('is-loading', loading);
  button.disabled = loading;
}

// ---------------------------------------------------------------- chart
function niceMax(value) {
  if (value <= 4) return 4;
  const pow = Math.pow(10, Math.floor(Math.log10(value)));
  const n = value / pow;
  return (n <= 1 ? 1 : n <= 2 ? 2 : n <= 5 ? 5 : 10) * pow;
}

const SVG = 'http://www.w3.org/2000/svg';
const svgEl = (name, attrs = {}) => {
  const el = document.createElementNS(SVG, name);
  for (const [k, v] of Object.entries(attrs)) el.setAttribute(k, v);
  return el;
};

/** A bar chart of {day: 'YYYY-MM-DD', clicks: n} points, with a hover tooltip. */
export function barChart(points, { height = 210, noun = 'click' } = {}) {
  const total = points.reduce((s, p) => s + p.clicks, 0);
  if (!points.length || total === 0) {
    return h('div', { class: 'chart-empty' }, icon('chart'), h('p', null, 'No clicks in this period yet.'));
  }
  const W = 640, H = height, padL = 36, padR = 8, padT = 10, padB = 24;
  const innerW = W - padL - padR, innerH = H - padT - padB;
  const max = niceMax(Math.max(...points.map((p) => p.clicks)));
  const slot = innerW / points.length;
  const barW = Math.max(2, slot * 0.68);

  const svg = svgEl('svg', { viewBox: `0 0 ${W} ${H}`, role: 'img', 'aria-label': `${fmtNumber(total)} ${noun}s over ${points.length} days` });
  const gradId = `bar-grad-${Math.random().toString(36).slice(2, 8)}`;
  const defs = svgEl('defs');
  const grad = svgEl('linearGradient', { id: gradId, x1: '0', y1: '0', x2: '0', y2: '1' });
  grad.append(svgEl('stop', { offset: '0', class: 'stop-a' }), svgEl('stop', { offset: '1', class: 'stop-b' }));
  defs.append(grad);
  svg.append(defs);
  for (const frac of [0, 0.5, 1]) {
    const y = padT + innerH * (1 - frac);
    svg.append(svgEl('line', { x1: padL, x2: W - padR, y1: y, y2: y, class: frac === 0 ? 'axis' : 'grid-line' }));
    const label = svgEl('text', { x: padL - 8, y: y + 4, 'text-anchor': 'end' });
    label.textContent = fmtNumber(Math.round(max * frac));
    svg.append(label);
  }

  const wrap = h('div', { class: 'chart' });
  const tip = h('div', { class: 'chart-tip', hidden: true });
  const bars = [];
  points.forEach((p, i) => {
    const x = padL + i * slot + (slot - barW) / 2;
    const barH = p.clicks === 0 ? 2 : Math.max(3, (p.clicks / max) * innerH);
    const bar = svgEl('rect', { x, y: padT + innerH - barH, width: barW, height: barH, rx: Math.min(4, barW / 2), class: `bar${p.clicks === 0 ? ' zero' : ''}`, ...(p.clicks === 0 ? {} : { fill: `url(#${gradId})` }) });
    const hit = svgEl('rect', { x: padL + i * slot, y: padT, width: slot, height: innerH, class: 'hit' });
    hit.addEventListener('mouseenter', () => {
      bars.forEach((b) => b.classList.remove('hot'));
      bar.classList.add('hot');
      tip.hidden = false;
      tip.textContent = `${fmtDay(p.day)}: ${fmtNumber(p.clicks)} ${noun}${p.clicks === 1 ? '' : 's'}`;
      tip.style.left = `${((padL + i * slot + slot / 2) / W) * 100}%`;
      tip.style.top = `${((padT + innerH - barH) / H) * 100}%`;
    });
    bars.push(bar);
    svg.append(bar, hit);
  });
  wrap.addEventListener('mouseleave', () => { tip.hidden = true; bars.forEach((b) => b.classList.remove('hot')); });

  const labelAt = (i, anchor) => {
    const t = svgEl('text', { x: padL + i * slot + slot / 2, y: H - 6, 'text-anchor': anchor });
    t.textContent = fmtDay(points[i].day);
    svg.append(t);
  };
  labelAt(0, 'start');
  if (points.length > 6) labelAt(Math.floor(points.length / 2), 'middle');
  labelAt(points.length - 1, 'end');

  wrap.append(svg, tip);
  return wrap;
}

/** A row of range tabs. onChange(value). */
export function rangeTabs(options, current, onChange) {
  const buttons = options.map(({ value, label }) => h('button', {
    type: 'button', role: 'tab', 'aria-selected': String(value === current),
    onclick: () => { buttons.forEach((b, i) => b.setAttribute('aria-selected', String(options[i].value === value))); onChange(value); },
  }, label));
  return h('div', { class: 'tabs', role: 'tablist' }, buttons);
}
