// Tiny global state: who is logged in, and the colour theme.
import { safeStorage } from './util.js';

const storage = safeStorage();
const listeners = new Set();

export const state = { user: null, ready: false };

export function subscribe(fn) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

export function setUser(user) {
  state.user = user;
  state.ready = true;
  listeners.forEach((fn) => fn(state));
}

// ---- theme: 'light' | 'dark' | 'system' ----
const media = matchMedia('(prefers-color-scheme: dark)');

export function getThemePreference() {
  return storage.getItem('wp-theme') || 'light';
}

export function effectiveTheme() {
  const pref = getThemePreference();
  return pref === 'system' ? (media.matches ? 'dark' : 'light') : pref;
}

export function applyTheme() {
  document.documentElement.setAttribute('data-theme', effectiveTheme());
}

export function setThemePreference(pref) {
  storage.setItem('wp-theme', pref);
  applyTheme();
  listeners.forEach((fn) => fn(state));
}

export function toggleTheme() {
  setThemePreference(effectiveTheme() === 'dark' ? 'light' : 'dark');
}

media.addEventListener?.('change', () => {
  if (getThemePreference() === 'system') applyTheme();
});

// ---- guest history: links this browser created while logged out ----
const HISTORY_KEY = 'wp-recent';

export const history = {
  list() {
    try { return JSON.parse(storage.getItem(HISTORY_KEY) || '[]'); } catch { return []; }
  },
  add(item) {
    const items = [item, ...history.list().filter((i) => i.code !== item.code)].slice(0, 8);
    storage.setItem(HISTORY_KEY, JSON.stringify(items));
  },
  remove(code) {
    storage.setItem(HISTORY_KEY, JSON.stringify(history.list().filter((i) => i.code !== code)));
  },
  clear() {
    storage.removeItem(HISTORY_KEY);
  },
};
