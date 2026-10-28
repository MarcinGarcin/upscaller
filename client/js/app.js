import { api, currentUser, setToken, setUnauthorizedHandler } from './api.js';
import { clear, toast } from './util.js';
import { loginView } from './views/login.js';
import { uploadView } from './views/upload.js';
import { tasksView } from './views/tasks.js';
import { compareView } from './views/compare.js';
import { dashboardView } from './views/dashboard.js';

const view = document.getElementById('view');
let cleanup = null;

const routes = {
  login: loginView, upload: uploadView, tasks: tasksView, compare: compareView, dashboard: dashboardView,
};

export function navigate(hash) { location.hash = hash; }

function updateChrome(name, user) {
  document.getElementById('nav').hidden = !user;
  document.getElementById('user').hidden = !user;
  document.getElementById('username').textContent = user ? user.name + (user.admin ? ' (admin)' : '') : '';
  document.getElementById('avatar').textContent = user?.name ? user.name.charAt(0).toUpperCase() : '';
  document.querySelectorAll('#nav a').forEach((a) => a.classList.toggle('active', a.dataset.nav === name));
}

async function render() {
  if (cleanup) { try { cleanup(); } catch { } cleanup = null; }
  const [name, ...args] = (location.hash.replace(/^#\//, '') || 'upload').split('/');
  const user = currentUser();
  const target = routes[name] ? name : 'upload';
  if (!user && target !== 'login') { navigate('#/login'); return; }
  if (user && target === 'login') { navigate('#/upload'); return; }
  updateChrome(target, user);
  clear(view);
  const result = await routes[target](view, { args, navigate, user });
  if (typeof result === 'function') cleanup = result;
}

setUnauthorizedHandler(() => { setToken(null); toast('Session expired – please log in again'); navigate('#/login'); });
document.getElementById('logout').addEventListener('click', () => { setToken(null); navigate('#/login'); });
window.addEventListener('hashchange', render);
render();
export { api };
