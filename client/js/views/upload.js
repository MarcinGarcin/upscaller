import { api, watchTask } from '../api.js';
import { badge, clear, contentGuess, describeFeatures, fmtBytes, fmtMs, h, icon, modeLabel, pageHead, toast } from '../util.js';

const MAX_BYTES = 25 * 1024 * 1024;
const TYPES = ['image/png', 'image/jpeg', 'image/webp'];

export function uploadView(root) {
  let file = null;
  let stop = null;

  const input = h('input', { type: 'file', id: 'file-input', accept: TYPES.join(','), hidden: true });
  const dropPrompt = () => [
    h('div', { class: 'drop-icon' }, icon('upload', 28)),
    h('div', { class: 'drop-title' }, 'Drop an image here'),
    h('div', { class: 'drop-sub' }, 'or click to choose · PNG, JPEG, WebP up to 25 MB')];
  const drop = h('div', { id: 'drop', tabindex: '0', role: 'button', 'aria-label': 'Choose an image' }, dropPrompt());
  const info = h('div', { class: 'muted small', id: 'file-info' });
  const err = h('div', { class: 'error', id: 'upload-error', role: 'alert' });
  const scale = h('select', { id: 'scale' }, h('option', { value: '2' }, '×2'), h('option', { value: '4' }, '×4'));
  const mode = h('select', { id: 'mode' },
    h('option', { value: '' }, 'Auto – router decides'),
    h('option', { value: 'FAST' }, 'Fast (bicubic)'),
    h('option', { value: 'BALANCED' }, 'Balanced (neural, general)'),
    h('option', { value: 'QUALITY' }, 'Quality (heavy model)'));
  const format = h('select', { id: 'format', 'aria-label': 'output format' },
    h('option', { value: 'png' }, 'PNG (lossless, keeps transparency)'),
    h('option', { value: 'jpeg' }, 'JPEG (smaller, no transparency)'));
  const method = h('select', { id: 'method', 'aria-label': 'method' },
    h('option', { value: '' }, 'Automatic (use the mode)'));
  const groundTruth = h('input', { type: 'checkbox', id: 'ground-truth', class: 'switch', role: 'switch' });
  const methodInfo = h('div', { class: 'muted small', id: 'method-info' });
  let models = [];
  const submit = h('button', { class: 'btn block large', id: 'submit', disabled: true }, icon('sparkles', 18), 'Upscale');
  const result = h('div', { id: 'task-panel' });

  function setFile(f) {
    err.textContent = '';
    file = null; submit.disabled = true;
    if (!f) return;
    if (!TYPES.includes(f.type)) { err.textContent = 'Unsupported type. Use PNG, JPEG or WebP.'; return; }
    if (f.size > MAX_BYTES) { err.textContent = `File too large (${fmtBytes(f.size)}). Limit is 25 MB.`; return; }
    if (f.size === 0) { err.textContent = 'File is empty.'; return; }
    file = f; submit.disabled = false;
    const url = URL.createObjectURL(f);
    const img = h('img', { src: url, alt: 'preview' });
    img.onload = () => { info.textContent = `${f.name} – ${img.naturalWidth} × ${img.naturalHeight} px, ${fmtBytes(f.size)}`; };
    clear(drop).append(img, h('div', { class: 'drop-sub' }, 'Click or drop to replace'));
    drop.classList.add('has-file');
  }

  drop.addEventListener('click', () => input.click());
  drop.addEventListener('keydown', (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); input.click(); } });
  input.addEventListener('change', () => setFile(input.files[0]));
  ['dragenter', 'dragover'].forEach((ev) => drop.addEventListener(ev, (e) => { e.preventDefault(); drop.classList.add('over'); }));
  ['dragleave', 'drop'].forEach((ev) => drop.addEventListener(ev, (e) => { e.preventDefault(); drop.classList.remove('over'); }));
  drop.addEventListener('drop', (e) => setFile(e.dataTransfer.files[0]));

  async function loadMethods() {
    const previous = method.value;
    try { models = await api.models(scale.value); } catch { models = []; }
    const fp32 = models.filter((m) => !m.precision || m.precision === 'fp32' || m.id === previous);
    const group = (label, items) => (items.length
      ? h('optgroup', { label }, items.map((m) => h('option', { value: m.id, title: m.description || '' }, m.name)))
      : null);
    clear(method).append(h('option', { value: '' }, 'Automatic (use the mode)'),
      group('Classical algorithms', fp32.filter((m) => m.type === 'classical')),
      group('Neural networks', fp32.filter((m) => m.type !== 'classical')));
    method.value = fp32.some((m) => m.id === previous) ? previous : '';
    onMethodChange();
  }

  function onMethodChange() {
    const m = models.find((x) => x.id === method.value);
    mode.disabled = !!m;
    clear(methodInfo);
    if (m) {
      methodInfo.append(h('div', {}, m.description || ''),
        h('div', {}, [m.type, m.license ? 'licence ' + m.license : null, m.paper, m.conversion].filter(Boolean).join(' · ')));
    }
  }
  method.addEventListener('change', onMethodChange);
  scale.addEventListener('change', loadMethods);

  submit.addEventListener('click', async () => {
    if (!file) return;
    submit.disabled = true; err.textContent = '';
    try {
      const created = await api.upload(file, scale.value, mode.value, method.value, format.value, groundTruth.checked);
      toast('Task created');
      track(created.taskId);
    } catch (e) {
      err.textContent = e.message;
    } finally { submit.disabled = !file; }
  });

  function track(id) {
    if (stop) stop();
    clear(result).append(h('div', { class: 'card loading' }, h('span', { class: 'spinner', 'aria-hidden': 'true' }), 'Analysing…'));
    stop = watchTask(id, (t) => renderTask(t));
  }

  function renderTask(t) {
    const feats = describeFeatures(t.features);
    const active = t.status === 'PENDING' || t.status === 'PROCESSING';
    const eta = t.etaMs != null && active ? (t.etaMs <= 500 ? '< 1 s' : fmtMs(t.etaMs)) : null;
    clear(result).append(
      h('div', { class: 'grid2' },
        h('div', { class: 'card', id: 'routing-card' },
          h('div', { class: 'card-head' }, h('h2', {}, 'Routing decision'), badge(t.status)),
          active ? h('div', { class: 'progress', role: 'progressbar', 'aria-label': 'processing' }, h('div')) : null,
          h('dl', { class: 'kv' },
            h('dt', {}, 'Model'), h('dd', { id: 'r-model' }, t.modelId || '–'),
            h('dt', {}, 'Pool'), h('dd', { id: 'r-pool' }, t.routedPool || '–'),
            h('dt', {}, 'Strategy'), h('dd', {}, t.routingStrategy || '–'),
            h('dt', {}, 'Mode'), h('dd', {}, modeLabel(t)),
            h('dt', {}, 'Estimated cost'), h('dd', {}, fmtMs(t.estimatedCostMs)),
            eta ? [h('dt', {}, 'ETA'), h('dd', { id: 'r-eta' }, eta)] : null,
            t.processingMs != null ? [h('dt', {}, 'Processed in'), h('dd', {}, fmtMs(t.processingMs))] : null),
          t.routingReason ? h('div', { class: 'reason', id: 'r-reason' }, h('strong', {}, 'Why: '), t.routingReason) : null,
          t.status === 'FAILED' ? h('div', { class: 'error' }, t.errorMessage || 'Processing failed') : null,
          t.status === 'COMPLETED'
            ? h('div', { class: 'row card-actions' },
              h('a', { class: 'btn', id: 'open-compare', href: '#/compare/' + t.id }, 'Compare before / after'),
              h('a', { class: 'btn secondary', href: '#/tasks' }, 'All tasks'))
            : null),
        h('div', { class: 'card', id: 'features-card' },
          h('div', { class: 'card-head' }, h('h2', {}, 'Image analysis'),
            t.features ? h('span', { class: 'chip' }, 'looks like: ' + contentGuess(t.features)) : null),
          feats.length ? h('dl', { class: 'kv' }, feats.map((f) => [h('dt', { title: f.hint }, f.label), h('dd', { title: f.hint }, f.value)]))
            : h('div', { class: 'muted' }, 'No analysis available for this image.'))));
  }

  const field = (text, control) => h('div', { class: 'field' }, h('label', { for: control.id }, text), control);

  loadMethods();
  root.append(
    pageHead('Upscale.', 'Drop in an image. Upscaller analyses it and routes it to the best model, or you can pick one yourself.'),
    h('div', { class: 'card upload-card' },
      h('div', { class: 'upload-grid' },
        h('div', { class: 'upload-source' }, input, drop, info, err),
        h('div', { class: 'settings' },
          h('div', { class: 'group-title' }, 'Options'),
          h('div', { class: 'group' },
            field('Scale', scale),
            field('Mode', mode),
            field('Method', method),
            field('Output', format)),
          h('div', { class: 'row', style: 'margin: 8px 0;' },
            h('label', { class: 'switch-label small' }, groundTruth, ' Ground truth benchmark mode (upload HR original)')),
          methodInfo,
          submit))),
    result);
  return () => { if (stop) stop(); };
}
