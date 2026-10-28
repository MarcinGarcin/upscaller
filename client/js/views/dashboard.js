import { api } from '../api.js';
import { clear, fmtMs, fmtNum, h, pageHead } from '../util.js';

const MAX_SAMPLES = 150;

export function dashboardView(root) {
  const history = []; 
  const events = [];
  let last = null;
  let timer = null;

  const cards = h('div', { class: 'grid3', id: 'pool-cards' });
  const stats = h('div', { class: 'stat-grid', id: 'stats' });
  const logBox = h('div', { class: 'log', id: 'scale-log' });
  const sparkDepth = h('canvas', { class: 'spark', id: 'spark-depth', width: 600, height: 60 });
  const sparkWorkers = h('canvas', { class: 'spark', id: 'spark-workers', width: 600, height: 60 });
  const err = h('div', { class: 'error' });

  root.append(
    pageHead('System', 'Queues, workers and autoscaling across all pools.', h('span', { class: 'live' }, 'Live')),
    err, stats,
    h('div', { class: 'section-title' }, 'Pools'), cards,
    h('div', { class: 'grid2' },
      h('div', { class: 'card' }, h('div', { class: 'card-head' }, h('h2', {}, 'Queue depth'), h('span', { class: 'muted small' }, 'all pools · last 5 min')), sparkDepth),
      h('div', { class: 'card' }, h('div', { class: 'card-head' }, h('h2', {}, 'Workers'), h('span', { class: 'muted small' }, 'all pools · last 5 min')), sparkWorkers)),
    h('div', { class: 'card' }, h('h2', {}, 'Scaling events'), logBox));

  function spark(canvas, values, rgb) {
    const dpr = window.devicePixelRatio || 1;
    const w = Math.round(canvas.clientWidth * dpr) || 600;
    const ht = Math.round(canvas.clientHeight * dpr) || 60;
    if (canvas.width !== w) canvas.width = w;
    if (canvas.height !== ht) canvas.height = ht;
    const ctx = canvas.getContext('2d');
    ctx.clearRect(0, 0, w, ht);
    if (values.length < 2) return;
    const max = Math.max(1, ...values);
    const pad = 6 * dpr;
    const pts = values.map((v, i) => [(i / (MAX_SAMPLES - 1)) * w, ht - pad - (v / max) * (ht - 2 * pad)]);
    const grad = ctx.createLinearGradient(0, 0, 0, ht);
    grad.addColorStop(0, `rgba(${rgb}, 0.32)`);
    grad.addColorStop(1, `rgba(${rgb}, 0)`);
    ctx.beginPath();
    pts.forEach(([x, y], i) => (i ? ctx.lineTo(x, y) : ctx.moveTo(x, y)));
    ctx.lineTo(pts[pts.length - 1][0], ht); ctx.lineTo(pts[0][0], ht); ctx.closePath();
    ctx.fillStyle = grad; ctx.fill();
    ctx.beginPath();
    pts.forEach(([x, y], i) => (i ? ctx.lineTo(x, y) : ctx.moveTo(x, y)));
    ctx.strokeStyle = `rgb(${rgb})`; ctx.lineWidth = 2 * dpr; ctx.lineJoin = 'round'; ctx.stroke();
    ctx.fillStyle = '#86868b';
    ctx.font = `500 ${11 * dpr}px -apple-system, BlinkMacSystemFont, "SF Pro Text", system-ui, sans-serif`;
    ctx.fillText('max ' + max, 8 * dpr, 16 * dpr);
  }

  function detectEvents(s) {
    if (last) {
      for (const p of s.pools) {
        const prev = last.pools.find((x) => x.pool === p.pool);
        if (prev && prev.workers !== p.workers) {
          events.unshift(`${new Date().toLocaleTimeString()}  ${p.pool}: workers ${prev.workers} → ${p.workers}`);
        }
      }
    }
    last = s;
    events.splice(50);
  }

  const poolState = (p) => (p.workers > 0 ? 'ok' : p.queueDepth > 0 ? 'warn' : 'idle');

  function render(s) {
    detectEvents(s);
    const sample = { depth: s.pools.reduce((a, p) => a + p.queueDepth, 0), workers: s.pools.reduce((a, p) => a + p.workers, 0) };
    history.push(sample); if (history.length > MAX_SAMPLES) history.shift();
    const maxDepth = Math.max(10, ...s.pools.map((p) => p.queueDepth));

    clear(stats).append(
      tile('Tasks / min', fmtNum(s.tasksPerMinute, 1), 'stat-tpm'),
      tile('Completed (last minute)', String(s.completedLastMinute), 'stat-last'),
      tile('Avg latency (15 min)', s.avgLatencyMs == null ? '–' : fmtMs(s.avgLatencyMs), 'stat-latency'),
      tile('Pending', String(s.tasksByStatus.PENDING ?? 0), 'stat-pending'),
      tile('Processing', String(s.tasksByStatus.PROCESSING ?? 0), 'stat-processing'),
      tile('Strategy', s.strategy, 'stat-strategy'));

    clear(cards);
    for (const p of s.pools) {
      cards.append(h('div', { class: 'card pool', dataset: { pool: p.pool } },
        h('div', { class: 'card-head' },
          h('h2', {}, h('span', { class: 'dot ' + poolState(p), 'aria-hidden': 'true' }), p.pool + ' pool'),
          h('span', { class: 'muted small mono' }, p.queue)),
        h('div', { class: 'pool-stats' },
          stat('Queue', String(p.queueDepth), 'depth-' + p.pool),
          stat('Workers', String(p.workers), 'workers-' + p.pool),
          stat('Est. wait', p.estimatedWaitMs == null ? (p.queueDepth ? '∞ (no worker)' : '0') : fmtMs(p.estimatedWaitMs), 'wait-' + p.pool)),
        h('div', { class: 'bars' },
          h('div', { class: 'bar' }, h('div', { style: `width:${Math.min(100, (p.queueDepth / maxDepth) * 100)}%` })))));
    }
    spark(sparkDepth, history.map((x) => x.depth), '41, 151, 255');
    spark(sparkWorkers, history.map((x) => x.workers), '48, 209, 88');
    clear(logBox).append(events.length ? events.map((e) => h('div', {}, e)) : h('div', { class: 'muted' }, 'No changes observed yet.'));
  }

  const stat = (label, value, id) => h('div', {}, h('div', { class: 'muted small' }, label), h('div', { class: 'stat', id }, value));
  const tile = (label, value, id) => h('div', { class: 'tile' }, h('div', { class: 'muted small' }, label), h('div', { class: 'stat', id }, value));

  async function tick() {
    try { render(await api.systemStatus()); err.textContent = ''; }
    catch (e) { err.textContent = 'Status unavailable: ' + e.message; }
  }
  tick();
  timer = setInterval(tick, 2000);
  return () => clearInterval(timer);
}
