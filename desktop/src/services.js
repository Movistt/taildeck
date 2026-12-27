'use strict'
// Prüft, ob die eigenen Dienste antworten, und holt einmal ihr Symbol.
const http = require('node:http')
const https = require('node:https')
const net = require('node:net')

const PORTS = { 'http:': 80, 'https:': 443, 'ssh:': 22, 'sftp:': 22, 'ftp:': 21, 'smb:': 445, 'rdp:': 3389, 'vnc:': 5900 }
const tunnel = (host) => /^100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\./.test(host) || host.endsWith('.ts.net')

/** true oder false, null wenn sich die Adresse nicht prüfen lässt */
function reachable(address) {
  let u
  try { u = new URL(address) } catch { return Promise.resolve(null) }
  const port = Number(u.port) || PORTS[u.protocol]
  if (!port || !u.hostname) return Promise.resolve(null)
  return new Promise((done) => {
    const s = net.connect({ host: u.hostname.replace(/^\[|\]$/g, ''), port, timeout: 3000 })
    const end = (v) => { s.destroy(); done(v) }
    s.on('connect', () => end(true)); s.on('timeout', () => end(false)); s.on('error', () => end(false))
  })
}

function load(start, url = start, left = 4) {
  return new Promise((done) => {
    // Im Tunnel bestätigt Tailscale das Gegenüber, sonst gilt die normale Prüfung.
    const req = (url.protocol === 'https:' ? https : http).get(url, { timeout: 5000, rejectUnauthorized: !tunnel(url.hostname) }, (res) => {
      if (res.statusCode >= 300 && res.statusCode < 400 && res.headers.location && left) {
        res.resume()
        let next
        try { next = new URL(res.headers.location, url) } catch { return done(null) }
        return done(next.hostname === start.hostname && /^https?:$/.test(next.protocol) ? load(start, next, left - 1) : null)
      }
      const parts = []
      let size = 0
      res.on('data', (c) => { parts.push(c); size += c.length; if (size > 1e6) { req.destroy(); done(null) } })
      res.on('end', () => done(res.statusCode === 200 ? { body: Buffer.concat(parts), url } : null))
    })
    req.on('timeout', () => req.destroy()); req.on('error', () => done(null))
  })
}

/** Adressen der Symbole aus einer Webseite, die besten zuerst. */
function iconLinks(html) {
  const attr = (tag, name) => { const m = new RegExp(`\\b${name}\\s*=\\s*("([^"]*)"|'([^']*)'|([^\\s>]+))`, 'i').exec(tag); return m && (m[2] ?? m[3] ?? m[4]) }
  return [...html.matchAll(/<link\b[^>]*>/gi)].flatMap(([t]) => {
    const rel = (attr(t, 'rel') || '').toLowerCase(), href = (attr(t, 'href') || '').replace(/&amp;/g, '&')
    if (!rel.includes('icon') || rel.includes('mask') || !href || href.startsWith('data:')) return []
    return [{ href, size: /\.svg(\?|$)/i.test(href) ? 512 : parseInt(attr(t, 'sizes'), 10) || (rel.includes('apple') ? 180 : 32) }]
  }).sort((a, b) => b.size - a.size).map((x) => x.href)
}

function mime(b) {
  if (b.length < 16) return null
  if (b.readUInt32BE(0) === 0x89504e47) return 'image/png'
  if (b.readUInt32BE(0) === 0x00000100) return 'image/x-icon'
  if (b.readUInt16BE(0) === 0xffd8) return 'image/jpeg'
  if (b.toString('latin1', 0, 4) === 'GIF8') return 'image/gif'
  if (b.toString('latin1', 8, 12) === 'WEBP') return 'image/webp'
  return /^\s*(<\?xml[^>]*>\s*)?(<!--[\s\S]*?-->\s*)?(<!DOCTYPE svg[^>]*>\s*)?<svg\b/i.test(b.toString('utf8', 0, 2000)) ? 'image/svg+xml' : null
}

async function icon(address) {
  if (!/^https?:/i.test(address)) return null
  const base = new URL(address), page = await load(base)
  const urls = (page ? iconLinks(page.body.toString('utf8')) : []).flatMap((x) => { try { return [new URL(x, page.url)] } catch { return [] } })
  for (const u of [...urls, new URL('/favicon.ico', base)]) {
    // Symbole kommen nur vom Dienst selbst, nicht von fremden Servern.
    if (u.hostname !== base.hostname || !/^https?:$/.test(u.protocol)) continue
    const r = await load(u), type = r && r.body.length < 3e5 && mime(r.body)
    if (type) return `data:${type};base64,${r.body.toString('base64')}`
  }
  return null
}

class Services {
  constructor() { this.up = {}; this.icons = {}; this.tried = new Set() }

  async check(urls, connected) {
    // Ohne Tailscale gehören die Adressen im Netz jemand anderem.
    if (!connected) { this.up = {}; return }
    const list = [...new Set(urls)], now = await Promise.all(list.map(reachable))
    this.up = Object.fromEntries(list.map((u, i) => [u, now[i]]))
    await Promise.all(list.filter((u) => this.up[u] && !this.tried.has(u)).map(async (u) => { this.tried.add(u); const i = await icon(u); if (i) this.icons[u] = i }))
  }
}

module.exports = { Services, iconLinks, reachable }
