// Small helpers. Everything that puts text on the page goes through h(), which uses textContent,
// so user-provided values (URLs, names, aliases) can never become markup.

/**
 * Build a DOM element. h('button', {class: 'btn', onclick: fn, 'aria-label': 'x'}, 'text', childNode, [more])
 * Props: class, dataset, on<event> handlers; null/undefined/false props are skipped; true sets an empty attribute.
 */
export function h(tag, props, ...children) {
  const el = document.createElement(tag);
  for (const [key, value] of Object.entries(props || {})) {
    if (value === null || value === undefined || value === false) continue;
    if (key === 'class') el.className = value;
    else if (key === 'dataset') Object.assign(el.dataset, value);
    else if (key.startsWith('on') && typeof value === 'function') el.addEventListener(key.slice(2).toLowerCase(), value);
    else if (key === 'value') el.value = value;
    else if (key === 'checked') el.checked = Boolean(value);
    else if (value === true) el.setAttribute(key, '');
    else el.setAttribute(key, String(value));
  }
  append(el, children);
  return el;
}

export function append(parent, children) {
  for (const child of children.flat(Infinity)) {
    if (child === null || child === undefined || child === false) continue;
    parent.append(child instanceof Node ? child : document.createTextNode(String(child)));
  }
  return parent;
}

export function clear(el) {
  while (el.firstChild) el.removeChild(el.firstChild);
  return el;
}

export const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

export function debounce(fn, ms) {
  let timer;
  const wrapped = (...args) => {
    clearTimeout(timer);
    timer = setTimeout(() => fn(...args), ms);
  };
  wrapped.cancel = () => clearTimeout(timer);
  return wrapped;
}

/** Indian conventions: 12,34,567 (lakh/crore grouping), 4 Dec 2026, and so on. */
export const LOCALE = 'en-IN';

export function fmtNumber(n) {
  return new Intl.NumberFormat(LOCALE).format(n ?? 0);
}

export function compactNumber(n) {
  return new Intl.NumberFormat(LOCALE, { notation: 'compact', maximumFractionDigits: 1 }).format(n ?? 0);
}

const rtf = new Intl.RelativeTimeFormat(LOCALE, { numeric: 'auto' });
/** "3 hours ago", "in 2 days". */
export function relTime(iso, now = Date.now()) {
  if (!iso) return '';
  const diff = (new Date(iso).getTime() - now) / 1000;
  const units = [['year', 31536000], ['month', 2592000], ['day', 86400], ['hour', 3600], ['minute', 60]];
  for (const [unit, secs] of units) {
    if (Math.abs(diff) >= secs) return rtf.format(Math.round(diff / secs), unit);
  }
  return Math.abs(diff) < 10 ? 'just now' : rtf.format(Math.round(diff), 'second');
}

export function fmtDateTime(iso) {
  return iso ? new Date(iso).toLocaleString(LOCALE, { dateStyle: 'medium', timeStyle: 'short' }) : '';
}

/** "2026-12-04" -> "Dec 4" (the day is a calendar date, not an instant, so no timezone shift). */
export function fmtDay(day) {
  const [y, m, d] = day.split('-').map(Number);
  return new Date(Date.UTC(y, m - 1, d)).toLocaleDateString(LOCALE, { month: 'short', day: 'numeric', timeZone: 'UTC' });
}

export function fmtDuration(seconds) {
  const d = Math.floor(seconds / 86400), hh = Math.floor((seconds % 86400) / 3600), m = Math.floor((seconds % 3600) / 60);
  if (d) return `${d}d ${hh}h`;
  if (hh) return `${hh}h ${m}m`;
  return m ? `${m}m ${Math.floor(seconds % 60)}s` : `${Math.floor(seconds)}s`;
}

export function initials(name) {
  const parts = (name || '?').trim().split(/\s+/);
  return ((parts[0]?.[0] || '?') + (parts.length > 1 ? parts[parts.length - 1][0] : '')).toUpperCase();
}

export async function copyText(text) {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch {
    const area = h('textarea', { 'aria-hidden': 'true', readonly: true }, text);
    area.className = 'sr-only';
    document.body.append(area);
    area.select();
    let ok = false;
    try { ok = document.execCommand('copy'); } catch { ok = false; }
    area.remove();
    return ok;
  }
}

/** Animate a number from its current value to `to`. */
export function countUp(el, to, ms = 600) {
  if (matchMedia('(prefers-reduced-motion: reduce)').matches || to === 0) {
    el.textContent = fmtNumber(to);
    return;
  }
  const from = Number(el.dataset.value || 0);
  el.dataset.value = to;
  const start = performance.now();
  const tick = (now) => {
    const t = Math.min(1, (now - start) / ms);
    const eased = 1 - Math.pow(1 - t, 3);
    el.textContent = fmtNumber(Math.round(from + (to - from) * eased));
    if (t < 1) requestAnimationFrame(tick);
  };
  requestAnimationFrame(tick);
}

/** Make a user-typed address usable: add https:// when no scheme was typed. Returns null if it is not a web URL. */
export function normalizeUrl(input) {
  const text = input.trim();
  if (!text) return null;
  const candidate = /^[a-z][a-z0-9+.-]*:/i.test(text) ? text : `https://${text}`;
  try {
    const url = new URL(candidate);
    return url.protocol === 'http:' || url.protocol === 'https:' ? candidate : null;
  } catch {
    return null;
  }
}

export function shortHost(url) {
  try { return new URL(url).host; } catch { return url; }
}

/** The code at the end of a short URL, or the text itself if it already is a code. */
export function codeFrom(input) {
  const text = input.trim();
  const match = text.match(/\/r\/([A-Za-z0-9_-]{1,32})\/?(?:[?#].*)?$/);
  return match ? match[1] : /^[A-Za-z0-9_-]{1,32}$/.test(text) ? text : null;
}

export function safeStorage() {
  try {
    const key = '__wp_test__';
    localStorage.setItem(key, '1');
    localStorage.removeItem(key);
    return localStorage;
  } catch {
    const memory = new Map();
    return { getItem: (k) => (memory.has(k) ? memory.get(k) : null), setItem: (k, v) => memory.set(k, String(v)), removeItem: (k) => memory.delete(k) };
  }
}
