import { api } from '../api.js';
import { h, icon } from '../util.js';

export function loginView(root, { navigate }) {
  let mode = 'login';
  const err = h('div', { class: 'error', id: 'auth-error', role: 'alert' });
  const user = h('input', { type: 'text', id: 'username-input', autocomplete: 'username', required: true, placeholder: 'Username' });
  const email = h('input', { type: 'email', id: 'email-input', autocomplete: 'email', placeholder: 'name@example.com' });
  const pass = h('input', { type: 'password', id: 'password-input', autocomplete: 'current-password', required: true, placeholder: 'Password' });
  const emailRow = h('div', { hidden: true }, h('label', { for: 'email-input' }, 'E-mail'), email);
  const submit = h('button', { class: 'btn block large', type: 'submit', id: 'auth-submit' }, 'Log in');
  const toggle = h('button', { class: 'link', type: 'button', id: 'auth-toggle' }, 'Need an account? Register');
  const title = h('h1', {}, 'Sign in to Upscaller');
  const lede = h('p', { class: 'lede' }, 'Sharper images, routed to the right model.');

  toggle.addEventListener('click', () => {
    mode = mode === 'login' ? 'register' : 'login';
    emailRow.hidden = mode === 'login';
    email.required = mode === 'register';
    pass.autocomplete = mode === 'login' ? 'current-password' : 'new-password';
    submit.textContent = mode === 'login' ? 'Log in' : 'Register';
    toggle.textContent = mode === 'login' ? 'Need an account? Register' : 'Have an account? Log in';
    title.textContent = mode === 'login' ? 'Sign in to Upscaller' : 'Create your account';
    err.textContent = '';
  });

  const form = h('form', { class: 'card auth' },
    h('div', { class: 'auth-mark' }, icon('logo', 28)),
    title, lede,
    h('label', { for: 'username-input' }, 'Username'), user,
    emailRow,
    h('label', { for: 'password-input' }, 'Password'), pass,
    h('div', { class: 'auth-actions' }, submit),
    err,
    h('div', { class: 'auth-foot' }, toggle));

  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    err.textContent = '';
    submit.disabled = true;
    try {
      if (mode === 'register') await api.register(user.value.trim(), email.value.trim(), pass.value);
      await api.login(user.value.trim(), pass.value);
      navigate('#/upload');
    } catch (ex) {
      err.textContent = ex.message;
    } finally { submit.disabled = false; }
  });
  root.append(form);
}
