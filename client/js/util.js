export function h(tag, attrs = {}, ...children) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v === false || v == null) continue;
    if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2).toLowerCase(), v);
    else if (k === 'class') el.className = v;
    else if (k === 'dataset') Object.assign(el.dataset, v);
    else el.setAttribute(k, v === true ? '' : v);
  }
  for (const c of children.flat(Infinity)) {
    if (c == null || c === false) continue;
    el.append(c.nodeType ? c : document.createTextNode(String(c)));
  }
  return el;
}

export function clear(el) {
  while (el.firstChild) el.removeChild(el.firstChild);
  el.append = (...c) => Element.prototype.append.call(el, ...c.flat(Infinity)
    .filter((x) => x != null && x !== false).map((x) => (x.nodeType ? x : String(x))));
  return el;
}

const SVG_NS = 'http://www.w3.org/2000/svg';
const ICONS = {
  logo: ['M14 4h6v6', 'M20 4l-6 6', 'M10 20H4v-6', 'M4 20l6-6'],
  upload: ['M12 15V4', 'M7.5 8.5L12 4l4.5 4.5', 'M4 15v3.5A1.5 1.5 0 0 0 5.5 20h13a1.5 1.5 0 0 0 1.5-1.5V15'],
  tray: ['M3 13.5h5l1.5 2.5h5l1.5-2.5h5', 'M5.5 5h13l2.5 8.5v5A1.5 1.5 0 0 1 19.5 20h-15A1.5 1.5 0 0 1 3 18.5v-5z'],
  sparkles: ['M11 3l1.9 5.1L18 10l-5.1 1.9L11 17l-1.9-5.1L4 10l5.1-1.9z', 'M18.5 14.5l.8 2.2 2.2.8-2.2.8-.8 2.2-.8-2.2-2.2-.8 2.2-.8z'],
  back: ['M15 5l-7 7 7 7'],
  plus: ['M12 5v14', 'M5 12h14'],
};

export function icon(name, size = 20) {
  const svg = document.createElementNS(SVG_NS, 'svg');
  const attrs = { viewBox: '0 0 24 24', width: size, height: size, fill: 'none', stroke: 'currentColor',
    'stroke-width': '1.75', 'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true', class: 'icon' };
  for (const [k, v] of Object.entries(attrs)) svg.setAttribute(k, String(v));
  for (const d of ICONS[name] || []) {
    const p = document.createElementNS(SVG_NS, 'path');
    p.setAttribute('d', d);
    svg.append(p);
  }
  return svg;
}

export function pageHead(title, subtitle, ...actions) {
  return h('header', { class: 'page-head' },
    h('div', {}, h('h1', {}, title), subtitle ? h('p', { class: 'lede' }, subtitle) : null),
    actions.length ? h('div', { class: 'row page-actions' }, actions) : null);
}

export function fmtBytes(n) {
  if (n == null) return '–';
  if (n < 1024) return n + ' B';
  if (n < 1048576) return (n / 1024).toFixed(1) + ' KB';
  return (n / 1048576).toFixed(2) + ' MB';
}

export function fmtMs(ms) {
  if (ms == null) return '–';
  if (ms < 1000) return Math.round(ms) + ' ms';
  if (ms < 60000) return (ms / 1000).toFixed(1) + ' s';
  return Math.floor(ms / 60000) + ' min ' + Math.round((ms % 60000) / 1000) + ' s';
}

export function fmtNum(n, d = 2) { return n == null ? '–' : Number(n).toFixed(d); }

export function toast(msg, ms = 3500) {
  const t = document.getElementById('toast');
  t.textContent = msg; t.style.display = 'block';
  clearTimeout(toast._t);
  toast._t = setTimeout(() => { t.style.display = 'none'; }, ms);
}

export function badge(status) { return h('span', { class: 'badge ' + status }, status); }

export const isActive = (t) => t.status === 'PENDING' || t.status === 'PROCESSING';

export function modeLabel(t) {
  if (t.routingStrategy === 'user-selected') return 'manual';
  return t.requestedProfile ? t.requestedProfile.toLowerCase() : 'auto';
}

export function describeFeatures(f) {
  if (!f) return [];
  const pct = (x) => (x * 100).toFixed(1) + ' %';
  return [
    { label: 'Size', value: `${f.width} × ${f.height} px (${fmtNum(f.megapixels)} MP)`, hint: 'Larger images are processed in tiles and cost more.' },
    { label: 'Format', value: `${f.format}${f.hasAlpha ? ' + alpha' : ''}, ${fmtBytes(f.fileSizeBytes)}`, hint: `${fmtNum(f.bytesPerPixel, 3)} bytes/pixel (compression level)` },
    { label: 'Edge density', value: pct(f.edgeDensity), hint: 'Share of strong edges; high = detailed content.' },
    { label: 'Sharpness', value: fmtNum(f.laplacianVariance, 0), hint: 'Laplacian variance; low = blurry source.' },
    { label: 'Noise', value: fmtNum(f.noiseEstimate, 1), hint: 'Estimated noise σ in luma levels.' },
    { label: 'Flat areas', value: pct(f.flatRegionRatio), hint: 'High with a small palette suggests an illustration or screenshot.' },
    { label: 'Colours', value: String(f.uniqueColors), hint: 'Distinct colours (5 bit/channel).' },
    { label: 'Entropy', value: fmtNum(f.entropy) + ' bit', hint: 'Information content of the luma histogram.' },
    { label: 'JPEG blockiness', value: fmtNum(f.jpegBlockiness), hint: 'Visible 8×8 block artefacts.' },
  ];
}

export function contentGuess(f) {
  if (!f) return 'unknown';
  if (f.flatRegionRatio >= 0.5 && f.uniqueColors <= 2000) return 'illustration / graphics';
  if (f.edgeDensity >= 0.08 || f.noiseEstimate >= 4) return 'detailed photo';
  return 'general photo';
}
