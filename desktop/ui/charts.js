// Diagramme als SVG, ohne fremde Bibliothek.
const NS = 'http://www.w3.org/2000/svg'
export const svg = (tag, attrs = {}, ...kids) => {
  const e = document.createElementNS(NS, tag)
  for (const [k, v] of Object.entries(attrs)) e.setAttribute(k, v)
  e.append(...kids.filter((k) => k != null))
  return e
}

export function rate(v) {
  const units = ['B/s', 'KB/s', 'MB/s', 'GB/s']
  let i = 0
  while (v >= 1000 && i < 3) { v /= 1000; i++ }
  return `${v.toLocaleString('de-CH', { maximumFractionDigits: v < 10 && i ? 1 : 0 })} ${units[i]}`
}
export const bytes = (v) => rate(v).replace('/s', '')

function niceMax(v, max) {
  if (max) return max
  const p = 10 ** Math.floor(Math.log10(Math.max(v, 1000)))
  return [1, 2, 4, 5, 10].map((m) => m * p).find((m) => m >= Math.max(v, 1000))
}

/** Unterbricht die Linie, wenn die App nicht gemessen hat. */
function segments(points, gap) {
  const out = []
  for (const p of points) {
    const last = out.at(-1)?.at(-1)
    if (last && p.t - last.t <= gap) out.at(-1).push(p); else out.push([p])
  }
  return out
}

export function spark(points, key, color, top) {
  const root = svg('svg', { class: 'spark', viewBox: '0 0 200 38', preserveAspectRatio: 'none', 'aria-hidden': 'true' })
  if (points.length < 2) return root
  const t0 = points[0].t, t1 = points.at(-1).t, max = top || Math.max(...points.map((p) => p[key]), 1)
  const xy = points.map((p) => `${((p.t - t0) / (t1 - t0) * 200).toFixed(1)},${(34 - p[key] / max * 28).toFixed(1)}`)
  root.append(
    svg('polygon', { points: `0,38 ${xy.join(' ')} 200,38`, fill: color, opacity: .1 }),
    svg('polyline', { points: xy.join(' '), fill: 'none', stroke: color, 'stroke-width': 2, 'stroke-linejoin': 'round', 'vector-effect': 'non-scaling-stroke' }),
  )
  return root
}

export const SERIES = [['rx', 'Empfangen', 'var(--s1)'], ['tx', 'Gesendet', 'var(--s2)']]
const SPAN = { '5m': [5 * 60000, 15000], '1h': [3600000, 130000], '24h': [86400000, 21 * 60000] }
const pointers = {}

export function lineChart(points, range, now, width, height, { series = SERIES, format = rate, max: fixed, id = 'traffic', label: what = 'Verkehr', empty = 'Noch keine Messwerte. Sobald Tailscale verbunden ist, erscheint hier der Verkehr dieses PCs.' } = {}) {
  const [span, gap] = SPAN[range]
  const box = document.createElement('div')
  box.className = 'plot'
  if (points.length < 2) {
    box.innerHTML = '<div class="empty"></div>'
    box.firstChild.textContent = empty
    return box
  }
  const L = 70, R = 12, T = 10, B = 28, w = Math.max(width, 260), h = height
  const max = niceMax(Math.max(...points.flatMap((p) => series.map(([k]) => p[k]))), fixed)
  const x = (t) => L + (t - (now - span)) / span * (w - L - R)
  const y = (v) => h - B - v / max * (h - T - B)
  const time = (t) => new Date(t).toLocaleTimeString('de-CH', { hour: '2-digit', minute: '2-digit', ...(range === '5m' && { second: '2-digit' }) })
  const root = svg('svg', { viewBox: `0 0 ${w} ${h}`, role: 'img', 'aria-label': `${what}, zuletzt ${series.map(([k, n]) => `${n} ${format(points.at(-1)[k])}`).join(', ')}` })
  for (let i = 0; i <= 4; i++) {
    const v = max / 4 * i
    const label = svg('text', { x: L - 12, y: y(v) + 4, 'text-anchor': 'end' }); label.textContent = format(v)
    root.append(svg('line', { x1: L, x2: w - R, y1: y(v), y2: y(v), stroke: 'var(--line)' }), label)
  }
  for (let i = 0; i <= 4; i++) {
    const t = now - span + span / 4 * i
    const label = svg('text', { x: x(t), y: h - 6, 'text-anchor': i === 0 ? 'start' : i === 4 ? 'end' : 'middle' }); label.textContent = time(t)
    root.append(label)
  }
  for (const [key, , color] of series) {
    for (const part of segments(points, gap)) {
      const xy = part.map((p) => `${x(p.t).toFixed(1)},${y(p[key]).toFixed(1)}`).join(' ')
      root.append(
        svg('polygon', { points: `${x(part[0].t)},${h - B} ${xy} ${x(part.at(-1).t)},${h - B}`, fill: color, opacity: .1 }),
        svg('polyline', { points: xy, fill: 'none', stroke: color, 'stroke-width': 2, 'stroke-linejoin': 'round', 'stroke-linecap': 'round' }),
      )
    }
  }
  const hair = svg('g', { visibility: 'hidden' })
  root.append(hair)
  const tip = document.createElement('div'); tip.className = 'tip'; tip.hidden = true
  const show = (px) => {
    pointers[id] = px
    if (px == null) { hair.setAttribute('visibility', 'hidden'); tip.hidden = true; return }
    const t = now - span + (px / box.clientWidth * w - L) / (w - L - R) * span
    const p = points.reduce((a, b) => (Math.abs(b.t - t) < Math.abs(a.t - t) ? b : a))
    hair.replaceChildren(
      svg('line', { x1: x(p.t), x2: x(p.t), y1: T, y2: h - B, stroke: 'var(--faint)' }),
      ...series.map(([k, , c]) => svg('circle', { cx: x(p.t), cy: y(p[k]), r: 5, fill: c, stroke: 'var(--card)', 'stroke-width': 2 })),
    )
    hair.setAttribute('visibility', 'visible')
    tip.replaceChildren(...[[time(p.t)], ...series.map(([k, n, c]) => [`${format(p[k])} ${n === n.toUpperCase() ? n : n.toLowerCase()}`, c])].map(([text, c]) => {
      const d = document.createElement('div')
      if (c) { const k = document.createElement('span'); k.className = 'key'; k.style.background = c; d.append(k) } else d.className = 'dim'
      d.append(text); return d
    }))
    tip.hidden = false
    const left = x(p.t) / w * box.clientWidth
    tip.style.left = left > box.clientWidth / 2 ? 'auto' : `${left + 12}px`
    tip.style.right = left > box.clientWidth / 2 ? `${box.clientWidth - left + 12}px` : 'auto'
  }
  box.addEventListener('pointermove', (e) => show(e.clientX - box.getBoundingClientRect().left))
  box.addEventListener('pointerleave', () => show(null))
  box.append(root, tip)
  if (pointers[id] != null) requestAnimationFrame(() => box.isConnected && pointers[id] != null && show(pointers[id]))
  return box
}

export function donut(slices, center) {
  const total = slices.reduce((a, s) => a + s.value, 0), r = 48, C = 2 * Math.PI * r
  const root = svg('svg', { viewBox: '0 0 118 118', role: 'img', 'aria-label': `Insgesamt ${center}` })
  let at = 0
  for (const s of slices) {
    const len = s.value / total * C, gap = slices.length > 1 ? 2 : 0
    const arc = svg('circle', {
      cx: 59, cy: 59, r, fill: 'none', stroke: s.color, 'stroke-width': 15, transform: 'rotate(-90 59 59)',
      'stroke-dasharray': `${Math.max(len - gap, .5)} ${C}`, 'stroke-dashoffset': -at,
    })
    const t = svg('title'); t.textContent = `${s.label}: ${bytes(s.value)}`; arc.append(t)
    root.append(arc); at += len
  }
  const text = svg('text', { x: 59, y: 64, 'text-anchor': 'middle', fill: 'var(--ink)', 'font-size': 15, 'font-weight': 600 }); text.textContent = center
  root.append(text)
  return root
}
