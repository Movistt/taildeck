'use strict'
// Misst den Verkehr dieses PCs: Tailscale liefert Zählerstände, gespeichert werden Raten.
const RAW_MS = 6 * 60 * 1000
const DAY_MS = 24 * 60 * 60 * 1000

class Traffic {
  constructor(minutes = []) {
    this.raw = []
    this.minutes = minutes.filter((m) => m && Date.now() - m.t < DAY_MS)
    this.last = null
    this.totals = {}
  }

  /** peers = null heisst getrennt: keine Messung, aber auch keine erfundene Null. */
  add(peers, online, now = Date.now()) {
    if (!peers) { this.last = null; return }
    const counters = new Map(peers.map((p) => [p.key, p]))
    if (this.last && now > this.last.t) {
      const sec = (now - this.last.t) / 1000
      let rx = 0, tx = 0
      for (const [key, p] of counters) {
        const old = this.last.counters.get(key)
        if (!old) continue
        // Nach einem Neustart von Tailscale beginnen die Zähler bei null.
        const dr = p.rx >= old.rx ? p.rx - old.rx : p.rx
        const dt = p.tx >= old.tx ? p.tx - old.tx : p.tx
        rx += dr; tx += dt
        if (dr + dt > 0) this.totals[key] = (this.totals[key] || 0) + dr + dt
      }
      // Nach Standby wäre der Mittelwert über die Pause irreführend.
      if (sec < 120) this.push({ t: now, rx: rx / sec, tx: tx / sec, online })
    }
    this.last = { t: now, counters }
  }

  push(s) {
    this.raw.push(s)
    this.raw = this.raw.filter((x) => s.t - x.t < RAW_MS)
    const t = Math.floor(s.t / 60000) * 60000
    const m = this.minutes.at(-1)
    if (m?.t === t) {
      m.rx = (m.rx * m.n + s.rx) / (m.n + 1); m.tx = (m.tx * m.n + s.tx) / (m.n + 1); m.online = s.online; m.n++
    } else {
      this.minutes.push({ ...s, t, n: 1 })
      this.minutes = this.minutes.filter((x) => s.t - x.t < DAY_MS)
    }
  }

  series(range, now = Date.now()) {
    if (range === '5m') return this.raw.filter((x) => now - x.t < 5 * 60000)
    if (range === '1h') return this.minutes.filter((x) => now - x.t < 3600000)
    const size = 10 * 60000, out = new Map()
    for (const m of this.minutes) {
      const t = Math.floor(m.t / size) * size
      const b = out.get(t) || { t, rx: 0, tx: 0, online: 0, k: 0 }
      b.rx += m.rx; b.tx += m.tx; b.online = Math.max(b.online, m.online); b.k++
      out.set(t, b)
    }
    return [...out.values()].map((b) => ({ t: b.t, rx: b.rx / b.k, tx: b.tx / b.k, online: b.online }))
  }
}

module.exports = { Traffic }
