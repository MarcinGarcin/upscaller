const TOKEN_KEY = 'upscaller.token';

export class ApiError extends Error {
  constructor(status, message) { super(message); this.status = status; }
}

const base = () => (window.APP_CONFIG?.apiUrl || '').replace(/\/$/, '');
export const getToken = () => localStorage.getItem(TOKEN_KEY);
export const setToken = (t) => (t ? localStorage.setItem(TOKEN_KEY, t) : localStorage.removeItem(TOKEN_KEY));

export function currentUser() {
  const t = getToken();
  if (!t) return null;
  try {
    const p = JSON.parse(atob(t.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')));
    if (p.exp && p.exp * 1000 < Date.now()) return null;
    const admin = String(p.scope || '').split(' ').includes('ROLE_ADMIN') ||
      (Array.isArray(p.roles) && p.roles.includes('ROLE_ADMIN'));
    return { name: p.username || p.sub, admin };
  } catch { return null; }
}

let onUnauthorized = () => {};
export const setUnauthorizedHandler = (fn) => { onUnauthorized = fn; };

async function request(path, { method = 'GET', body, json, auth = true, as = 'json' } = {}) {
  const headers = {};
  if (auth && getToken()) headers.Authorization = 'Bearer ' + getToken();
  let payload = body;
  if (json !== undefined) { headers['Content-Type'] = 'application/json'; payload = JSON.stringify(json); }
  let res;
  try {
    res = await fetch(base() + path, { method, headers, body: payload });
  } catch (e) {
    throw new ApiError(0, 'Cannot reach the server');
  }
  if (!res.ok) {
    let msg = res.statusText;
    try { const j = await res.json(); msg = j.message || j.error_description || j.error || msg; } catch {  }
    if (res.status === 401 && auth) onUnauthorized();
    if (res.status === 429) msg = 'Too many requests – please wait a moment. ' + msg;
    throw new ApiError(res.status, msg);
  }
  if (as === 'blob') return res.blob();
  if (res.status === 204) return null;
  return res.json();
}

export const api = {
  async login(username, password) {
    const r = await request('/api/v1/auth/login', { method: 'POST', json: { username, password }, auth: false });
    setToken(r.access_token);
  },
  register: (username, email, password) =>
    request('/api/v1/auth/register', { method: 'POST', json: { username, email, password }, auth: false }),
  upload(file, scale, profile, modelId, outputFormat, groundTruth) {
    const fd = new FormData();
    fd.append('file', file);
    fd.append('scaleFactor', String(scale));
    if (outputFormat && outputFormat !== 'png') fd.append('outputFormat', outputFormat);
    if (groundTruth) fd.append('groundTruth', 'true');
    if (modelId) fd.append('modelId', modelId);
    else if (profile) fd.append('profile', profile);
    return request('/api/v1/tasks', { method: 'POST', body: fd });
  },
  models: (scale) => request('/api/v1/models' + (scale ? '?scale=' + scale : '')),
  getTask: (id) => request('/api/v1/tasks/' + id),
  listTasks({ page = 0, size = 20, status } = {}) {
    const q = new URLSearchParams({ page: String(page), size: String(size) });
    if (status) q.set('status', status);
    return request('/api/v1/tasks?' + q);
  },
  deleteTask: (id) => request('/api/v1/tasks/' + id, { method: 'DELETE' }),
  retry: (id, profile) => request('/api/v1/tasks/' + id + '/retry' + (profile ? '?profile=' + profile : ''), { method: 'POST' }),
  result: (id) => request('/api/v1/tasks/' + id + '/download', { as: 'blob' }),
  original: (id) => request('/api/v1/tasks/' + id + '/original', { as: 'blob' }),
  reference: (id) => request('/api/v1/tasks/' + id + '/reference', { as: 'blob' }),
  systemStatus: () => request('/api/v1/system/status'),
};


export function watchTask(id, onTask) {
  let stopped = false;
  const ctrl = new AbortController();
  const finished = (t) => t.status === 'COMPLETED' || t.status === 'FAILED';

  async function poll() {
    while (!stopped) {
      try {
        const t = await api.getTask(id);
        onTask(t);
        if (finished(t)) return;
      } catch (e) { if (e.status === 404 || e.status === 401) return; }
      await new Promise((r) => setTimeout(r, 2000));
    }
  }

  async function stream() {
    try {
      const res = await fetch(`${base()}/api/v1/tasks/${id}/events`, {
        headers: { Authorization: 'Bearer ' + getToken(), Accept: 'text/event-stream' }, signal: ctrl.signal });
      if (!res.ok || !res.body) throw new Error('no stream');
      const reader = res.body.getReader();
      const dec = new TextDecoder();
      let buf = '', last = null;
      while (!stopped) {
        const { done, value } = await reader.read();
        if (done) break;
        buf += dec.decode(value, { stream: true });
        let i;
        while ((i = buf.indexOf('\n\n')) >= 0) {
          const block = buf.slice(0, i); buf = buf.slice(i + 2);
          const data = block.split('\n').filter((l) => l.startsWith('data:')).map((l) => l.slice(5).trim()).join('');
          if (data) { last = JSON.parse(data); onTask(last); }
        }
      }
      if (!stopped && !(last && finished(last))) await poll(); 
    } catch (e) {
      if (!stopped) await poll();
    }
  }
  stream();
  return () => { stopped = true; ctrl.abort(); };
}
