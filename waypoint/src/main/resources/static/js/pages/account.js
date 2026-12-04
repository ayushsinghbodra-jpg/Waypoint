import { api } from '../api.js';
import { icon } from '../icons.js';
import { logout } from '../session.js';
import { setUser, state } from '../state.js';
import { fmtDateTime, h, initials } from '../util.js';
import { confirmDialog, copyButton, setLoading, toast } from '../ui.js';

export function render() {
  const user = state.user;
  const keyHost = h('div');

  async function generate() {
    if (user.hasApiKey) {
      const yes = await confirmDialog({ title: 'Replace your API key?', message: 'The current key stops working immediately. Anything using it must be updated with the new key.', confirmLabel: 'Generate new key', danger: true });
      if (!yes) return;
    }
    setLoading(button, true);
    try {
      const { apiKey } = await api.newApiKey();
      setUser({ ...state.user, hasApiKey: true });
      keyBadge.className = 'badge badge-active';
      keyBadge.textContent = 'Key active';
      showKey(apiKey);
      toast('New API key created. Copy it now: it is shown only once.', 'success');
    } catch (e) { toast(e.message, 'error'); }
    finally { setLoading(button, false); button.replaceChildren(icon('key'), 'Generate a new key'); }
  }

  function showKey(apiKey) {
    const curl = `curl -X POST ${location.origin}/api/shorturl \\\n  -H "X-API-Key: ${apiKey}" \\\n  -H "Content-Type: application/json" \\\n  -d '{"url":"https://example.com/a/long/address","alias":"from-the-api"}'`;
    keyHost.replaceChildren(h('div', { class: 'stack' },
      h('div', { class: 'notice-warn', role: 'alert' }, icon('alert'), 'Copy this key now. For your security it is shown only once and cannot be recovered later, only replaced.'),
      h('div', { class: 'code-block' }, h('div', { class: 'copy' }, copyButton(apiKey, { label: 'Copy key', iconOnly: true, message: 'API key copied' })), h('pre', null, apiKey)),
      h('p', { class: 'muted' }, 'Try it:'),
      h('div', { class: 'code-block' }, h('div', { class: 'copy' }, copyButton(curl, { label: 'Copy command', iconOnly: true })), h('pre', null, curl))));
  }

  const keyBadge = h('span', { class: `badge ${user.hasApiKey ? 'badge-active' : 'badge-used'}` }, user.hasApiKey ? 'Key active' : 'No key yet');
  const button = h('button', { class: 'btn btn-primary', type: 'button', onclick: generate }, icon('key'), user.hasApiKey ? 'Generate a new key' : 'Generate an API key');

  const el = h('div', { class: 'container narrow' },
    h('div', { class: 'page-head' }, h('div', null, h('h1', null, 'Account'), h('p', { class: 'muted' }, 'Your profile, sessions and API access.'))),
    h('div', { class: 'stack' },
      h('div', { class: 'card' },
        h('div', { class: 'row' }, h('div', { class: 'avatar' }, initials(user.name)),
          h('div', null, h('h2', null, user.name), h('div', { class: 'muted' }, user.email || 'API account'),
            user.createdAt ? h('div', { class: 'faint' }, `Member since ${fmtDateTime(user.createdAt)}`) : null))),
      h('div', { class: 'card' },
        h('div', { class: 'card-title' }, h('h2', null, 'API access'), keyBadge),
        h('p', { class: 'muted' }, 'Use an API key to create and manage links from scripts and other programs. Send it in the ', h('code', null, 'X-API-Key'), ' header. Links made with your key appear in your dashboard.'),
        button, h('div', { class: 'stack' }, keyHost),
        h('p', { class: 'hint' }, 'See the ', h('a', { href: '#/api' }, 'API reference'), ' for every endpoint.')),
      h('div', { class: 'card' },
        h('h2', null, 'Sessions'),
        h('p', { class: 'muted' }, 'You stay logged in on this browser for 14 days. If you used a shared computer, end every session.'),
        h('div', { class: 'row wrap' },
          h('button', { class: 'btn btn-ghost', type: 'button', onclick: logout }, icon('logout'), 'Log out'),
          h('button', { class: 'btn btn-ghost', type: 'button', onclick: async () => {
            const yes = await confirmDialog({ title: 'Log out everywhere?', message: 'Every browser and device logged in to this account will be logged out, including this one.', confirmLabel: 'Log out everywhere', danger: true });
            if (!yes) return;
            try { await api.logoutAll(); } catch (e) { toast(e.message, 'error'); return; }
            setUser(null); toast('Logged out of every session.', 'success'); location.hash = '#/';
          } }, icon('shield'), 'Log out everywhere')))));
  return { el };
}
