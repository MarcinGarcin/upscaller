import { api, watchTask } from '../api.js';
import { badge, clear, fmtBytes, fmtMs, fmtNum, h, icon, modeLabel, pageHead, toast } from '../util.js';


export async function compareView(root, { args }) {
  const id = args[0];
  if (!id) { root.append(h('div', { class: 'error' }, 'No task selected')); return; }

  const urls = [];
  const stops = [];
  const mkUrl = (blob) => { const u = URL.createObjectURL(blob); urls.push(u); return u; };

  let task;
  try { task = await api.getTask(id); } catch (e) { root.append(h('div', { class: 'error' }, e.message)); return; }
  if (task.status !== 'COMPLETED') {
    root.append(h('div', { class: 'card' }, 'This task is not completed yet. ', badge(task.status), ' ', h('a', { href: '#/tasks' }, 'Back to tasks')));
    return;
  }

  const state = { scale: 1, tx: 0, ty: 0, W: 0, H: 0, split: 50, mode: 'slider', pixelated: false, magnifier: false };
  const sources = { original: null, result: null, other: null, otherTask: null, reference: null };
  const viewerBox = h('div', { id: 'viewer-box' }, h('div', { class: 'muted' }, 'Loading images…'));
  const metricsBox = h('div', { id: 'metrics' });
  const otherSel = h('select', { id: 'other-run' }, h('option', { value: '' }, '— none —'));
  const modeBtns = {};
  let viewports = []; 

  async function load() {
    const promises = [api.original(id), api.result(id)];
    if (task.groundTruth || task.referenceFileKey) {
      promises.push(api.reference(id).catch(() => null));
    }
    const [orig, res, ref] = await Promise.all(promises);
    sources.original = mkUrl(orig);
    sources.result = mkUrl(res);
    if (ref) sources.reference = mkUrl(ref);
    const probe = await decode(sources.result);
    state.W = probe.naturalWidth; state.H = probe.naturalHeight;
  }

  function decode(url) {
    return new Promise((resolve, reject) => {
      const img = new Image(); img.decoding = 'async';
      img.onload = () => resolve(img); img.onerror = () => reject(new Error('Image could not be decoded'));
      img.src = url;
    });
  }

  async function refreshRuns() {
    const all = (await api.listTasks({ size: 100, status: 'COMPLETED' })).items;
    const same = all.filter((t) => t.id !== id && t.status === 'COMPLETED' && t.scaleFactor === task.scaleFactor
      && t.features && task.features && t.features.width === task.features.width
      && t.features.height === task.features.height && t.features.fileSizeBytes === task.features.fileSizeBytes);
    const current = otherSel.value;
    clear(otherSel).append(h('option', { value: '' }, same.length ? '— none —' : '— no other runs of this image —'),
      same.map((t) => h('option', { value: t.id }, `${t.processedModelId || t.modelId} · ${modeLabel(t)} · ${fmtMs(t.processingMs)}`)));
    otherSel.value = same.some((t) => t.id === current) ? current : '';
    otherSel.dataset.tasks = JSON.stringify(same.map((t) => t.id));
    sources._runs = same;
  }

  otherSel.addEventListener('change', async () => {
    if (!otherSel.value) { sources.other = null; sources.otherTask = null; if (state.mode === 'runs') setMode('slider'); renderMetrics(); return; }
    try {
      sources.otherTask = sources._runs.find((t) => t.id === otherSel.value);
      sources.other = mkUrl(await api.result(otherSel.value));
      setMode('runs');
    } catch (e) { toast(e.message); }
  });


  function sizeOfViewport() {
    const r = (viewports[0]?.el || viewerBox).getBoundingClientRect();
    return { w: r.width, h: r.height };
  }

  function fit() {
    const { w, h: vh } = sizeOfViewport();
    state.scale = Math.min(w / state.W, vh / state.H);
    state.tx = (w - state.W * state.scale) / 2;
    state.ty = (vh - state.H * state.scale) / 2;
    apply();
  }

  function zoomTo(ns, px, py) {
    ns = Math.min(Math.max(ns, 0.02), 32);
    state.tx = px - (px - state.tx) * (ns / state.scale);
    state.ty = py - (py - state.ty) * (ns / state.scale);
    state.scale = ns;
    apply();
  }

  function apply() {
    const t = `translate(${state.tx}px, ${state.ty}px) scale(${state.scale})`;
    for (const v of viewports) v.contents.forEach((c) => { c.style.transform = t; });
    const z = document.getElementById('zoom-label');
    if (z) z.textContent = Math.round(state.scale * 100) + ' %';
  }

  function layer(url, label) {
    const img = h('img', { src: url, alt: label, decoding: 'async', draggable: 'false' });
    const content = h('div', { class: 'content', style: `width:${state.W}px;height:${state.H}px` }, img);
    return { el: h('div', { class: 'layer' }, content), content, img };
  }

  function leftSource() {
    if (state.mode === 'reference' && sources.reference) {
      return { url: sources.reference, label: 'High-Res Reference (Ground Truth)' };
    }
    return state.mode === 'runs' ? { url: sources.other, label: 'Other run: ' + (sources.otherTask?.processedModelId || '') }
      : { url: sources.original, label: 'Original (browser-scaled)' };
  }

  function attachInteractions(vp, onMoveExtra) {
    const el = vp.el;
    el.addEventListener('wheel', (e) => {
      e.preventDefault();
      const r = el.getBoundingClientRect();
      zoomTo(state.scale * (e.deltaY < 0 ? 1.15 : 1 / 1.15), e.clientX - r.left, e.clientY - r.top);
    }, { passive: false });
    let drag = null;
    el.addEventListener('pointerdown', (e) => {
      if (e.target.closest('.divider')) return;
      drag = { x: e.clientX, y: e.clientY, tx: state.tx, ty: state.ty };
      el.setPointerCapture(e.pointerId); el.classList.add('dragging');
    });
    el.addEventListener('pointermove', (e) => {
      if (drag) { state.tx = drag.tx + e.clientX - drag.x; state.ty = drag.ty + e.clientY - drag.y; apply(); }
      onMoveExtra?.(e);
    });
    const end = () => { drag = null; el.classList.remove('dragging'); };
    el.addEventListener('pointerup', end); el.addEventListener('pointercancel', end);
    el.addEventListener('dblclick', fit);
    el.addEventListener('pointerleave', () => { vp.mag.style.display = 'none'; });
  }

  function magnify(vp, e, pickImg) {
    if (!state.magnifier) { vp.mag.style.display = 'none'; return; }
    const r = vp.el.getBoundingClientRect();
    const px = e.clientX - r.left, py = e.clientY - r.top;
    const u = (px - state.tx) / state.scale, v = (py - state.ty) / state.scale;
    const img = pickImg(px, r.width);
    if (!img || !img.naturalWidth || u < 0 || v < 0 || u >= state.W || v >= state.H) { vp.mag.style.display = 'none'; return; }
    const ratio = img.naturalWidth / state.W;
    const span = 20; 
    const ctx = vp.mag.getContext('2d');
    ctx.imageSmoothingEnabled = false;
    ctx.clearRect(0, 0, 160, 160);
    ctx.drawImage(img, (u - span / 2) * ratio, (v - span / 2) * ratio, span * ratio, span * ratio, 0, 0, 160, 160);
    ctx.strokeStyle = 'rgba(255,255,255,.6)'; ctx.strokeRect(76, 76, 8, 8);
    vp.mag.style.left = Math.min(px + 20, r.width - 160) + 'px';
    vp.mag.style.top = Math.max(py - 180, 0) + 'px';
    vp.mag.style.display = 'block';
  }

  function buildViewer() {
    clear(viewerBox);
    viewports = [];
    const left = leftSource();
    const wrap = (cls) => h('div', { class: 'viewer ' + (state.pixelated ? 'pixelated ' : '') + (cls || '') });

    if (state.mode === 'side') {
      const grid = h('div', { class: 'sidebyside' });
      for (const [url, label] of [[left.url, left.label], [sources.result, 'Result']]) {
        const l = layer(url, label);
        const el = wrap();
        const mag = h('canvas', { class: 'mag', width: 160, height: 160 });
        el.append(l.el, h('div', { class: 'tag', style: 'left:12px' }, label), mag);
        const vp = { el, contents: [l.content], mag };
        attachInteractions(vp, (e) => magnify(vp, e, () => l.img));
        viewports.push(vp); grid.append(el);
      }
      viewerBox.append(grid);
    } else {
      const bottom = layer(sources.result, 'Result');
      const top = layer(left.url, left.label);
      const el = wrap('slider');
      const divider = h('div', { class: 'divider', id: 'divider' });
      const mag = h('canvas', { class: 'mag', width: 160, height: 160 });
      const tagL = h('div', { class: 'tag', style: 'left:12px' }, left.label);
      const tagR = h('div', { class: 'tag', style: 'right:12px' }, state.mode === 'runs' ? 'This run' : 'Result');
      el.append(bottom.el, top.el, divider, tagL, tagR, mag);
      const place = () => { top.el.style.clipPath = `inset(0 ${100 - state.split}% 0 0)`; divider.style.left = `calc(${state.split}% - 1px)`; };
      place();
      divider.addEventListener('pointerdown', (e) => {
        e.preventDefault(); divider.setPointerCapture(e.pointerId);
        const move = (ev) => { const r = el.getBoundingClientRect(); state.split = Math.min(100, Math.max(0, ((ev.clientX - r.left) / r.width) * 100)); place(); };
        const up = () => { divider.removeEventListener('pointermove', move); divider.removeEventListener('pointerup', up); };
        divider.addEventListener('pointermove', move); divider.addEventListener('pointerup', up);
      });
      const vp = { el, contents: [bottom.content, top.content], mag };
      attachInteractions(vp, (e) => magnify(vp, e, (px, w) => (px / w * 100 < state.split ? top.img : bottom.img)));
      viewports.push(vp); viewerBox.append(el);
    }
    requestAnimationFrame(fit);
  }

  function setMode(m) {
    if (m === 'runs' && !sources.other) { toast('Pick another run under “Compare with” first'); m = 'slider'; }
    state.mode = m;
    Object.entries(modeBtns).forEach(([k, b]) => { b.classList.toggle('secondary', k !== m); b.setAttribute('aria-pressed', String(k === m)); });
    buildViewer(); renderMetrics();
  }

  function metricRows(t, sizeOfResultPx) {
    const q = t.quality;
    const rows = [
      ['Model', t.processedModelId || t.modelId || '–'],
      ['Mode', modeLabel(t)],
      ['Pool / strategy', `${t.routedPool || '–'} / ${t.routingStrategy || '–'}`],
      ['Worker node', t.workerId || '–'],
      ['Processing time', fmtMs(t.processingMs)],
      ['Original file', fmtBytes(t.features?.fileSizeBytes)],
      ['Result file', fmtBytes(t.resultSizeBytes)],
      ['Result size', sizeOfResultPx || `${(t.features?.width ?? 0) * t.scaleFactor} × ${(t.features?.height ?? 0) * t.scaleFactor}`],
    ];
    if (t.groundTruth || (q && q.psnrVsReference != null)) {
      rows.push(['PSNR vs Reference (HR)', q && q.psnrVsReference != null ? fmtNum(q.psnrVsReference) + ' dB' : 'n/a']);
      rows.push(['SSIM vs Reference (HR)', q && q.ssimVsReference != null ? fmtNum(q.ssimVsReference, 3) : 'n/a']);
    }
    rows.push(
      ['PSNR vs bicubic', q ? fmtNum(q.psnrVsBicubic) + ' dB' : 'n/a'],
      ['SSIM vs bicubic', q ? fmtNum(q.ssimVsBicubic, 3) : 'n/a'],
      ['PSNR round-trip', q ? fmtNum(q.psnrRoundTrip) + ' dB' : 'n/a'],
      ['SSIM round-trip', q ? fmtNum(q.ssimRoundTrip, 3) : 'n/a'],
    );
    if (q && q.outputLaplacianVariance != null) {
      rows.push(['Sharpness (Laplacian var)', fmtNum(q.outputLaplacianVariance, 1) + (t.features?.laplacianVariance != null ? ' (input: ' + fmtNum(t.features.laplacianVariance, 1) + ')' : '')]);
    }
    if (q && q.outputEdgeDensity != null) {
      rows.push(['Edge density', fmtNum(q.outputEdgeDensity, 3) + (t.features?.edgeDensity != null ? ' (input: ' + fmtNum(t.features.edgeDensity, 3) + ')' : '')]);
    }
    if (q && q.outputNoiseEstimate != null) {
      rows.push(['Noise estimate', fmtNum(q.outputNoiseEstimate, 2) + (t.features?.noiseEstimate != null ? ' (input: ' + fmtNum(t.features.noiseEstimate, 2) + ')' : '')]);
    }
    return rows;
  }

  function renderMetrics() {
    const a = metricRows(task, `${state.W} × ${state.H}`);
    const b = sources.otherTask ? metricRows(sources.otherTask) : null;
    clear(metricsBox).append(
      h('h2', {}, 'Metrics'),
      h('table', {},
        h('thead', {}, h('tr', {}, h('th', {}, ''), h('th', {}, 'This run'), b ? h('th', {}, 'Other run') : null)),
        h('tbody', {}, a.map((r, i) => h('tr', {}, h('td', { class: 'muted' }, r[0]), h('td', {}, r[1]), b ? h('td', {}, b[i][1]) : null)))),
      task.routingReason ? h('div', { class: 'reason small' }, h('strong', {}, 'Routing: '), task.routingReason) : null,
      h('div', { class: 'muted small', style: 'margin-top:8px' },
        'PSNR/SSIM vs bicubic show how far the result is from plain interpolation; round-trip compares the result shrunk back to the original (higher = more faithful).'));
  }

  const mk = (key, text) => { const b = h('button', { class: 'btn secondary', id: 'mode-' + key, onclick: () => setMode(key) }, text); modeBtns[key] = b; return b; };
  const zoomLabel = h('span', { id: 'zoom-label', class: 'zoom-label' }, '100 %');
  const nearest = h('input', { type: 'checkbox', id: 'pixelated', class: 'switch', role: 'switch' });
  nearest.addEventListener('change', () => { state.pixelated = nearest.checked; buildViewer(); });
  const mag = h('input', { type: 'checkbox', id: 'magnifier', class: 'switch', role: 'switch' });
  mag.addEventListener('change', () => { state.magnifier = mag.checked; });

  const rerun = h('div', { class: 'row' },
    ['FAST', 'BALANCED', 'QUALITY'].map((p) => h('button', { class: 'btn secondary rerun', dataset: { profile: p }, onclick: async () => {
      try {
        const r = await api.retry(id, p);
        toast(`Started ${p.toLowerCase()} run – it will appear under “Compare with” when finished`);
        stops.push(watchTask(r.taskId, async (t) => { if (t.status === 'COMPLETED') { await refreshRuns(); toast('Run finished: ' + (t.processedModelId || t.modelId)); } }));
      } catch (e) { toast(e.message); }
    } }, p.charAt(0) + p.slice(1).toLowerCase())));

  try {
    await load();
    await refreshRuns();
  } catch (e) {
    root.append(h('div', { class: 'error' }, e.message));
    return;
  }

  const modeButtons = [mk('slider', 'Slider'), mk('side', 'Side by side'), mk('runs', 'Compare runs')];
  if (sources.reference) {
    modeButtons.push(mk('reference', 'Reference (HR)'));
  }

  root.append(
    pageHead('Compare', `${task.processedModelId || task.modelId || 'Result'} · ×${task.scaleFactor} · ${modeLabel(task)}`,
      h('a', { class: 'btn secondary', href: '#/tasks' }, icon('back', 16), 'My tasks')),
    h('div', { class: 'card viewer-card' },
      h('div', { class: 'toolbar' },
        h('div', { class: 'segmented', role: 'group', 'aria-label': 'view mode' }, ...modeButtons),
        h('label', { class: 'inline-field' }, h('span', {}, 'Compare with'), otherSel),
        h('div', { class: 'spacer' }),
        h('div', { class: 'segmented', role: 'group', 'aria-label': 'zoom' },
          h('button', { class: 'btn secondary', id: 'fit', onclick: fit }, 'Fit'),
          h('button', { class: 'btn secondary', id: 'z100', onclick: () => { const { w, h: vh } = sizeOfViewport(); zoomTo(1, w / 2, vh / 2); } }, '100 %')),
        zoomLabel,
        h('label', { class: 'switch-label' }, nearest, 'Pixelated'),
        h('label', { class: 'switch-label' }, mag, 'Magnifier')),
      viewerBox,
      h('div', { class: 'hint' }, 'Scroll to zoom · drag to pan (both images stay in sync) · double-click to fit · drag the handle to move the split')),
    h('div', { class: 'grid2' }, h('div', { class: 'card' }, metricsBox), h('div', { class: 'card' }, h('h2', {}, 'Try another mode'), rerun,
      h('div', { class: 'muted small', style: 'margin-top:12px' }, 'Creates a new task from the same original so the results can be compared side by side.'))));

  modeBtns.runs.disabled = false;
  setMode('slider');
  const onResize = () => fit();
  window.addEventListener('resize', onResize);
  return () => { window.removeEventListener('resize', onResize); stops.forEach((s) => s()); urls.forEach((u) => URL.revokeObjectURL(u)); };
}
