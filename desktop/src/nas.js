'use strict'
// Liest Auslastung, Platten und Container eines Synology-NAS über die Schnittstelle von DSM und steuert es.
// Die Verbindung läuft durch den Tunnel von Tailscale. Er verschlüsselt und bestätigt das Gegenüber,
// darum darf das Zertifikat von DSM selbst ausgestellt sein.
const http = require('node:http')
const https = require('node:https')

const NEED = ['SYNO.API.Auth', 'SYNO.Core.System.Utilization', 'SYNO.DSM.Info', 'SYNO.Storage.CGI.Storage', 'SYNO.Docker.Container', 'SYNO.Docker.Container.Resource', 'SYNO.Core.System']
const LOGIN = {
  400: 'Benutzer oder Passwort stimmt nicht', 401: 'Dieses Konto ist deaktiviert', 402: 'Dieses Konto darf sich nicht anmelden',
  403: 'Gib den Code für die Anmeldung in zwei Schritten ein', 404: 'Der Code stimmt nicht oder ist abgelaufen', 406: 'DSM verlangt für dieses Konto zuerst die Anmeldung in zwei Schritten',
  407: 'DSM hat diese Adresse wegen zu vieler Versuche gesperrt', 408: 'Das Passwort ist abgelaufen', 409: 'Das Passwort ist abgelaufen', 410: 'Das Passwort muss zuerst in DSM geändert werden', 411: 'Das Konto ist vorübergehend gesperrt',
}

class NasError extends Error {
  /** auth: nicht von selbst nochmals versuchen, sonst sperrt DSM die Adresse. */
  constructor(message, { code = 0, auth = false, otp = false } = {}) { super(message); this.code = code; this.auth = auth; this.otp = otp }
}

function request(base, path, params, post, timeout = 8000) {
  return new Promise((resolve, reject) => {
    const body = new URLSearchParams(params).toString(), url = new URL(base + path + (post ? '' : '?' + body))
    const req = (url.protocol === 'https:' ? https : http).request(url, {
      method: post ? 'POST' : 'GET', timeout, rejectUnauthorized: false,
      headers: post ? { 'Content-Type': 'application/x-www-form-urlencoded', 'Content-Length': Buffer.byteLength(body) } : {},
    }, (res) => {
      let text = ''
      res.setEncoding('utf8')
      res.on('data', (c) => { text += c; if (text.length > 8e6) req.destroy() })
      res.on('end', () => {
        let json = null
        try { json = JSON.parse(text) } catch { /* keine Antwort von DSM */ }
        resolve({ status: res.statusCode, location: res.headers.location, json })
      })
    })
    req.on('timeout', () => req.destroy())
    req.on('error', () => reject(new NasError('Das NAS antwortet nicht')))
    req.end(post ? body : undefined)
  })
}

/** Findet heraus, ob DSM unter diesem Anschluss mit oder ohne HTTPS antwortet. Sendet noch keine Anmeldung. */
async function probe(host, port) {
  const tls = port === 5001 || port === 443
  let list = tls ? [`https://${host}:${port}`, `http://${host}:${port}`] : [`http://${host}:${port}`, `https://${host}:${port}`]
  if (port === 5000) list.push(`https://${host}:5001`)
  for (let i = 0; i < list.length && i < 5; i++) {
    const r = await info(list[i]).catch(() => null)
    if (r?.apis) return { base: list[i], apis: r.apis }
    const m = /^https:\/\/[^/:]+(?::(\d+))?/.exec(r?.location || '')
    const to = m && `https://${host}:${m[1] || 443}`
    // Zuerst der Umleitung folgen: HTTPS an einem HTTP-Anschluss antwortet erst nach Ablauf der Wartezeit.
    if (to && !list.slice(0, i + 1).includes(to)) list = [...list.slice(0, i + 1), to, ...list.slice(i + 1).filter((x) => x !== to)]
  }
  throw new NasError('Unter dieser Adresse antwortet kein DSM. Stimmt der Port?')
}
async function info(base) {
  const r = await request(base, '/webapi/query.cgi', { api: 'SYNO.API.Info', version: 1, method: 'query', query: NEED.join(',') })
  return { location: r.location, apis: r.json?.success && r.json.data?.['SYNO.API.Auth'] ? r.json.data : null }
}

class Nas {
  /** cfg: base, user, password, device (Merkmal für die Anmeldung in zwei Schritten) */
  constructor(cfg) { this.cfg = cfg; this.apis = null; this.sid = null; this.storage = null; this.storageAt = 0 }

  async call(api, method, params = {}, version = 9, post = false, timeout) {
    const a = this.apis?.[api]
    if (!a) return null
    const r = await request(this.cfg.base, '/webapi/' + a.path, { api, version: Math.min(version, a.maxVersion), method, ...params, ...(this.sid && { _sid: this.sid }) }, post, timeout)
    if (!r.json) throw new NasError('Das NAS antwortet nicht')
    if (!r.json.success) throw new NasError(`DSM meldet Fehler ${r.json.error?.code}`, { code: r.json.error?.code })
    return r.json.data ?? {}
  }

  async login(otp) {
    this.sid = null
    if (!this.apis) this.apis = (await info(this.cfg.base)).apis
    if (!this.apis) throw new NasError('Das NAS antwortet nicht')
    try {
      const d = await this.call('SYNO.API.Auth', 'login', {
        account: this.cfg.user, passwd: this.cfg.password, format: 'sid', enable_device_token: 'yes', device_name: 'TailDeck',
        ...(otp && { otp_code: otp }), ...(this.cfg.device && { device_id: this.cfg.device }),
      }, 7, true)
      this.sid = d.sid
      this.cfg.device = d.device_id || d.did || this.cfg.device
    } catch (e) {
      if (e.code) throw new NasError(LOGIN[e.code] || `Anmeldung nicht möglich (${e.code})`, { code: e.code, auth: true, otp: e.code === 403 || e.code === 404 })
      throw e
    }
  }

  /** Meldet sich neu an, wenn die Sitzung abgelaufen ist. */
  async get(...args) {
    if (!this.sid) await this.login()
    try { return await this.call(...args) } catch (e) {
      if (![106, 107, 119].includes(e.code)) throw e
      await this.login()
      return this.call(...args)
    }
  }

  async read() {
    let load
    try { load = await this.get('SYNO.Core.System.Utilization', 'get') } catch (e) {
      if (e.code === 105) throw new NasError('Dieses Konto darf die Auslastung nicht sehen. Nimm eines aus der Gruppe «administrators».', { code: 105, auth: true })
      throw e
    }
    const opt = (...a) => this.get(...a).catch((e) => { if (e.auth) throw e; return null })
    const sys = await opt('SYNO.DSM.Info', 'getinfo')
    // Platten und Belegung ändern sich langsam und sind für das NAS die aufwendigste Abfrage.
    if (Date.now() - this.storageAt > 60000) { this.storage = await opt('SYNO.Storage.CGI.Storage', 'load_info'); this.storageAt = Date.now() }
    const disk = this.storage
    const list = await opt('SYNO.Docker.Container', 'list', { limit: -1, offset: 0, type: 'all' }), use = await opt('SYNO.Docker.Container.Resource', 'get')
    return parse(load, sys, disk, list, use)
  }

  /** what: start, stop oder restart. Ein Container darf sich beim Beenden Zeit lassen. */
  async container(name, what) {
    if (!['start', 'stop', 'restart'].includes(what)) throw new NasError('Unbekannter Befehl')
    // DSM liest Angaben als JSON, ein Name wie «123» wäre sonst eine Zahl.
    const plain = !/^(-?\d+(\.\d+)?|true|false|null)$/.test(name)
    await this.command('SYNO.Docker.Container', what, { name: plain ? name : JSON.stringify(name) }, 9)
  }

  /** what: reboot oder shutdown. Beides gibt es nur in Version 1. */
  async power(what) {
    if (!['reboot', 'shutdown'].includes(what)) throw new NasError('Unbekannter Befehl')
    await this.command('SYNO.Core.System', what, {}, 1)
  }

  async command(api, method, params, version) {
    try {
      if (!(await this.get(api, method, params, version, true, 40000))) throw new NasError('Dieses NAS kennt den Befehl nicht')
    } catch (e) {
      if (e.code === 105) throw new NasError('Dieses Konto darf das nicht')
      throw e
    }
  }
}

const num = (v) => (v == null || v === '' || !Number.isFinite(Number(v)) ? null : Number(v))
const pct = (v) => Math.max(0, Math.min(100, Math.round(v)))

// DSM kennt viele Zustände. Gemeldet wird nur, was eindeutig schlecht ist.
const BAD = /fail|crash|crit|warn|abnormal|danger|degrad|error/i
const isBad = (...v) => v.find((x) => typeof x === 'string' && BAD.test(x))

function parseDisk(d) {
  const temp = num(d.temp), life = num(d.remain_life), ssd = d.isSsd === true || /nvme/i.test(d.diskType || '')
  const state = isBad(d.status, d.overview_status, d.smart_status)
  return {
    name: d.longName || d.name || d.id || '', model: String(d.model || '').trim(), temp: temp > 0 ? temp : null, life: life >= 0 ? life : null,
    hot: temp >= (ssd ? 70 : 60),
    trouble: state ? `DSM meldet «${state}»` : d.exceed_bad_sector_thr === true ? 'Zu viele defekte Sektoren' : d.below_remain_life_thr === true ? 'Lebensdauer fast aufgebraucht' : null,
  }
}

function parse(load, sys, disk, list, use, now = Date.now()) {
  const c = load?.cpu || {}, m = load?.memory || {}, n = (load?.network || []).find((x) => x.device === 'total') || {}
  const space = (disk?.volumes || []).map((v) => ({ name: (v.vol_path || v.id || '').replace(/^\//, ''), used: num(v.size?.used), total: num(v.size?.total), trouble: isBad(v.status) ? `DSM meldet «${v.status}»` : null })).filter((v) => v.total > 0 && v.used != null)
    .map((v) => ({ ...v, percent: pct(v.used / v.total * 100) }))
  const res = new Map((use?.resources || []).map((r) => [r.name, r]))
  return {
    t: now, model: sys?.model || '', temperature: num(sys?.temperature), hot: sys?.temperature_warn === true,
    cpu: pct((num(c.user_load) || 0) + (num(c.system_load) || 0) + (num(c.other_load) || 0)), ram: pct(num(m.real_usage) || 0), ramTotal: (num(m.memory_size) || num(m.total_real) || 0) * 1024,
    rx: num(n.rx) || 0, tx: num(n.tx) || 0, space, disks: (disk?.disks || []).map(parseDisk),
    // null = Container Manager ist nicht installiert
    containers: list ? (list.containers || []).map((x) => {
      const name = String(x.name || '').replace(/^\//, ''), r = res.get(x.name) || res.get(name)
      return { name, running: String(x.status || x.State?.Status || '').toLowerCase() === 'running', cpu: num(r?.cpu), memory: num(r?.memory) }
    }).sort((a, b) => b.running - a.running || a.name.localeCompare(b.name)) : null,
  }
}

/** Was eine Meldung wert ist. ran: Container, die vorher liefen. */
function problems(s, limit, ran = []) {
  const out = new Map()
  if (s.cpu >= limit) out.set('cpu', `Die CPU ist zu ${s.cpu}% ausgelastet`)
  if (s.ram >= limit) out.set('ram', `Der RAM ist zu ${s.ram}% belegt`)
  for (const v of s.space) if (v.percent >= limit) out.set('space:' + v.name, `${v.name} ist zu ${v.percent}% voll`)
  for (const v of s.space) if (v.trouble) out.set('vol:' + v.name, `Problem mit ${v.name}: ${v.trouble}`)
  for (const d of s.disks || []) {
    if (d.trouble) out.set('disk:' + d.name, `Problem mit ${d.name}: ${d.trouble}`)
    if (d.hot) out.set('heat:' + d.name, `${d.name} ist zu heiss (${d.temp} °C)`)
  }
  if (s.hot) out.set('hot', `Das NAS ist zu heiss${s.temperature == null ? '' : ` (${s.temperature} °C)`}`)
  for (const c of s.containers || []) if (!c.running && ran.includes(c.name)) out.set('c:' + c.name, `Der Container ${c.name} läuft nicht mehr`)
  return out
}

module.exports = { Nas, NasError, probe, parse, problems }
