import { api, watchTask } from '../api.js';
import { badge, clear, fmtBytes, fmtMs, h, icon, isActive, modeLabel, pageHead, toast } from '../util.js';

export async function tasksView(root) {
  const body = h('tbody', { id: 'task-rows' });
  const empty = h('div', { class: 'empty', id: 'empty', hidden: true },
    h('div', { class: 'empty-icon' }, icon('tray', 30)),
    h('h2', {}, 'No tasks yet.'),
    h('p', { class: 'muted' }, 'Upscaled images will appear here, with live status.'),
    h('a', { class: 'btn', href: '#/upload' }, 'Upscale your first image'));
  const stops = new Map();
  const pageInfo = h('span', { class: 'muted small', id: 'page-info' });
  const prev = h('button', { class: 'btn secondary sm', id: 'page-prev', onclick: () => go(page - 1) }, '← Newer');
  const next = h('button', { class: 'btn secondary sm', id: 'page-next', onclick: () => go(page + 1) }, 'Older →');
  const pager = h('div', { class: 'row pager', id: 'pager', hidden: true }, prev, pageInfo, next);
  const table = h('table', { class: 'tasks' },
    h('thead', {}, h('tr', {}, ['Created', 'Scale', 'Mode', 'Model', 'Status', 'Time', 'Size', ''].map((c) => h('th', {}, c)))),
    body);
  const tableWrap = h('div', { class: 'table-wrap' }, table);
  const PAGE_SIZE = 20;
  let tasks = [];
  let page = 0;
  let totalPages = 1;
  let totalElements = 0;
  let timer = null;
  let alive = true;

  root.append(
    pageHead('My tasks', 'Every image you have upscaled. Active tasks update live.',
      h('a', { class: 'btn', href: '#/upload' }, icon('plus', 16), 'New upscale')),
    h('div', { class: 'card flush' }, tableWrap, empty),
    pager);

  function row(t) {
    const when = t.createdAt ? new Date(t.createdAt).toLocaleString() : '';
    const done = t.status === 'COMPLETED';
    const retrySel = h('select', { class: 'retry-mode', title: 'Re-run the same image with a mode', 'aria-label': 'retry mode' },
      h('option', { value: '' }, 'Retry…'),
      ['FAST', 'BALANCED', 'QUALITY', 'AUTO'].map((m) => h('option', { value: m }, m.toLowerCase())));
    retrySel.addEventListener('change', async () => {
      const v = retrySel.value; retrySel.value = '';
      if (!v) return;
      try { await api.retry(t.id, v === 'AUTO' ? '' : v); toast('Re-run started'); refresh(); }
      catch (e) { toast(e.message); }
    });
    return h('tr', { dataset: { id: t.id, status: t.status } },
      h('td', {}, when),
      h('td', {}, '×' + t.scaleFactor),
      h('td', {}, modeLabel(t)),
      h('td', { title: t.routingReason || '' }, t.processedModelId || t.modelId || '–'),
      h('td', {}, badge(t.status)),
      h('td', {}, t.processingMs != null ? fmtMs(t.processingMs) : (isActive(t) && t.etaMs != null ? (t.etaMs <= 500 ? '< 1 s' : '~' + fmtMs(t.etaMs)) : '–')),
      h('td', {}, t.resultSizeBytes != null ? fmtBytes(t.resultSizeBytes) : '–'),
      h('td', { class: 'actions' }, h('div', { class: 'row' },
        done ? h('a', { class: 'btn secondary sm', href: '#/compare/' + t.id }, 'Compare') : null,
        done ? h('button', { class: 'btn secondary sm dl', onclick: () => download(t) }, 'Download') : null,
        !isActive(t) ? retrySel : null,
        !isActive(t) ? h('button', { class: 'btn danger sm del', onclick: () => remove(t) }, 'Delete') : null)));
  }

  async function download(t) {
    try {
      const blob = await api.result(t.id);
      const a = h('a', { href: URL.createObjectURL(blob), download: resultName(t, blob) });
      document.body.append(a); a.click(); a.remove();
    } catch (e) { toast(e.message); }
  }

  function resultName(t, blob) {
    const ext = (blob?.type === 'image/jpeg' || (t.resultFileKey && t.resultFileKey.endsWith('.jpg'))) ? '.jpg' : '.png';
    const base = (t.originalFilename || '').replace(/\.[^.]*$/, '');
    return (base || `result_${t.id}`) + `_x${t.scaleFactor}${ext}`;
  }

  function go(p) { page = Math.max(0, p); refresh(); }

  async function remove(t) {
    if (!confirm('Delete this task and its files?')) return;
    try { await api.deleteTask(t.id); toast('Deleted'); refresh(); } catch (e) { toast(e.message); }
  }

  function render() {
    clear(body);
    tasks.forEach((t) => body.append(row(t)));
    empty.hidden = tasks.length > 0 || totalElements > 0;
    tableWrap.hidden = !empty.hidden;
    pager.hidden = totalPages <= 1;
    prev.disabled = page <= 0;
    next.disabled = page >= totalPages - 1;
    pageInfo.textContent = `Page ${page + 1} of ${totalPages} · ${totalElements} tasks`;
  }

  function watchActive() {
    for (const t of tasks) {
      if (isActive(t) && !stops.has(t.id)) {
        stops.set(t.id, watchTask(t.id, (u) => {
          const i = tasks.findIndex((x) => x.id === u.id);
          if (i >= 0) { tasks[i] = u; if (alive) render(); }
          if (!isActive(u)) stops.delete(u.id);
        }));
      }
    }
  }

  async function refresh() {
    let res;
    try { res = await api.listTasks({ page, size: PAGE_SIZE }); } catch (e) { toast(e.message); return; }
    if (!alive) return;
    if (res.items.length === 0 && res.page > 0 && res.totalPages > 0) { page = res.totalPages - 1; return refresh(); } 
    tasks = res.items; page = res.page; totalPages = Math.max(1, res.totalPages); totalElements = res.totalElements;
    render(); watchActive();
  }

  await refresh();
  timer = setInterval(refresh, 10000);
  return () => { alive = false; clearInterval(timer); stops.forEach((s) => s()); };
}
