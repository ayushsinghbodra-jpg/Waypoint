import { api } from '../api.js';
import { icon, logoMark } from '../icons.js';
import { mandala } from '../ornaments.js';
import { setUser } from '../state.js';
import { h } from '../util.js';
import { setLoading, toast } from '../ui.js';

let counter = 0;

/** A password input with a show/hide button. */
function passwordField({ label, autocomplete, onInput }) {
  const id = `pw${++counter}`;
  const input = h('input', { class: 'input', id, type: 'password', autocomplete, required: true, 'aria-describedby': `${id}-hint`, oninput: onInput });
  const toggle = h('button', { class: 'btn-icon adorn', type: 'button', 'aria-label': 'Show password', 'aria-pressed': 'false', onclick: () => {
    const show = input.type === 'password';
    input.type = show ? 'text' : 'password';
    toggle.setAttribute('aria-pressed', String(show));
    toggle.setAttribute('aria-label', show ? 'Hide password' : 'Show password');
    toggle.replaceChildren(icon(show ? 'eyeOff' : 'eye'));
  } }, icon('eye'));
  const hint = h('div', { id: `${id}-hint` });
  return { input, hint, el: h('div', { class: 'field' }, h('label', { class: 'label', for: id }, label), h('div', { class: 'input-wrap' }, input, toggle), hint) };
}

/**
 * 0 (empty) to 4 (strong). Length does most of the work, as it should: a long passphrase beats a short
 * "complex" password. Mixing character types adds a level. A hint for the user, not a rule: the server only
 * requires 8 to 72 bytes.
 */
export function passwordLevel(pw) {
  if (!pw) return 0;
  let level = pw.length >= 20 ? 4 : pw.length >= 16 ? 3 : pw.length >= 12 ? 2 : 1;
  const classes = [/[a-z]/, /[A-Z]/, /\d/, /[^A-Za-z0-9]/].filter((re) => re.test(pw)).length;
  if (classes >= 3 && pw.length >= 8) level += 1;
  if (/^(.)\1+$/.test(pw) || /^(password|12345678|qwertyui|letmein)/i.test(pw)) level = 1;
  return Math.max(1, Math.min(4, level));
}

/** Only internal hash routes are allowed as a post-login target, so a crafted link cannot send you to another site. */
function safeNext(params) {
  const next = params.get('next') || '';
  return /^#\/[a-z]*(\?.*)?$/i.test(next) && !next.startsWith('#/login') && !next.startsWith('#/register') ? next : '#/dashboard';
}

function shell(title, hindi, subtitle, ...content) {
  return h('div', { class: 'container auth-wrap' }, h('div', { class: 'auth-art', 'aria-hidden': 'true' }, h('div', { class: 'm' }, mandala())),
    h('div', { class: 'card auth-card' },
    h('div', { class: 'center' }, h('div', { class: 'brand' }, logoMark())),
    h('h1', { class: 'center' }, title), h('p', { class: 'hi-sub center', lang: 'hi' }, hindi), h('p', { class: 'muted center' }, subtitle), content));
}

export function renderLogin({ params, navigate }) {
  const error = h('div', { class: 'form-error', role: 'alert', hidden: true });
  const email = h('input', { class: 'input', id: 'login-email', type: 'email', autocomplete: 'username', required: true, autofocus: true, placeholder: 'you@example.com' });
  const password = passwordField({ label: 'Password', autocomplete: 'current-password' });
  const submit = h('button', { class: 'btn btn-primary btn-block btn-lg', type: 'submit' }, 'Log in');

  const form = h('form', { novalidate: true, onsubmit: async (e) => {
    e.preventDefault();
    error.hidden = true;
    if (!email.value.trim() || !password.input.value) { error.textContent = 'Enter your email and password.'; error.hidden = false; return; }
    setLoading(submit, true);
    try {
      const user = await api.login({ email: email.value.trim(), password: password.input.value });
      setUser(user);
      toast(`Welcome back, ${user.name.split(' ')[0]}!`, 'success');
      navigate(safeNext(params));
    } catch (err) {
      error.textContent = err.message; error.hidden = false; password.input.select(); setLoading(submit, false);
    }
  } },
    error,
    h('div', { class: 'field' }, h('label', { class: 'label', for: 'login-email' }, 'Email'), email),
    password.el,
    h('div', { class: 'form-actions' }, submit));

  return { focus: () => email.focus(), el: shell('Welcome back', 'वापसी पर स्वागत है', 'Log in to manage your links.', form,
    h('p', { class: 'muted center switch-text' }, 'New here? ', h('a', { href: '#/register' }, 'Create a free account'))) };
}

export function renderRegister({ params, navigate }) {
  const error = h('div', { class: 'form-error', role: 'alert', hidden: true });
  const name = h('input', { class: 'input', id: 'reg-name', type: 'text', autocomplete: 'name', required: true, autofocus: true, maxlength: '100', placeholder: 'Ada Lovelace' });
  const email = h('input', { class: 'input', id: 'reg-email', type: 'email', autocomplete: 'email', required: true, maxlength: '254', placeholder: 'you@example.com' });
  const emailError = h('div', { class: 'error-text', hidden: true });
  const meter = h('div', { class: 'strength', 'data-level': '0', 'aria-hidden': 'true' }, [1, 2, 3, 4].map(() => h('span')));
  const meterText = h('div', { class: 'hint' }, 'At least 8 characters. A longer phrase is stronger.');
  const password = passwordField({ label: 'Password', autocomplete: 'new-password', onInput: () => {
    const level = passwordLevel(password.input.value);
    meter.dataset.level = String(level);
    meterText.textContent = ['At least 8 characters. A longer phrase is stronger.', 'Weak: try a longer password.', 'Fair: add length or mix cases.', 'Good.', 'Strong.'][level];
  } });
  password.hint.append(meter, meterText);
  const submit = h('button', { class: 'btn btn-primary btn-block btn-lg', type: 'submit' }, 'Create account');

  const form = h('form', { novalidate: true, onsubmit: async (e) => {
    e.preventDefault();
    error.hidden = emailError.hidden = true;
    const pw = password.input.value;
    if (!name.value.trim()) { error.textContent = 'Tell us your name.'; error.hidden = false; name.focus(); return; }
    if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email.value.trim())) { emailError.textContent = 'Enter a valid email address.'; emailError.hidden = false; email.focus(); return; }
    if (pw.length < 8) { error.textContent = 'The password must be at least 8 characters.'; error.hidden = false; password.input.focus(); return; }
    if (new TextEncoder().encode(pw).length > 72) { error.textContent = 'The password is too long (72 bytes at most).'; error.hidden = false; return; }
    setLoading(submit, true);
    try {
      const user = await api.register({ name: name.value.trim(), email: email.value.trim(), password: pw });
      setUser(user);
      toast('Account created. Welcome to Waypoint!', 'success');
      navigate(safeNext(params));
    } catch (err) {
      if (err.status === 409) { emailError.replaceChildren(err.message, ' ', h('a', { href: '#/login' }, 'Log in instead')); emailError.hidden = false; email.focus(); }
      else { error.textContent = err.message; error.hidden = false; }
      setLoading(submit, false);
    }
  } },
    error,
    h('div', { class: 'field' }, h('label', { class: 'label', for: 'reg-name' }, 'Name'), name),
    h('div', { class: 'field' }, h('label', { class: 'label', for: 'reg-email' }, 'Email'), email, emailError),
    password.el,
    h('div', { class: 'form-actions' }, submit));

  return { focus: () => name.focus(), el: shell('Create your account', 'खाता बनाएँ', 'Free. Keep, edit and track all your links in one place.', form,
    h('p', { class: 'muted center switch-text' }, 'Already have an account? ', h('a', { href: '#/login' }, 'Log in'))) };
}
