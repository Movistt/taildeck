#!/usr/bin/env node
'use strict'
// Nachgestelltes Tailscale: als Modul für Daten und Schnittstelle, direkt gestartet als Programm «tailscale».
const fs = require('node:fs')
const http = require('node:http')

function status(on, tick, exit) {
  const wave = (n, k) => Math.round(n * (tick * 1.4 + Math.sin(tick / k) * k * 0.9 + 60))
  const peer = (id, name, ip, user, os, online, rx, tx, extra) => ({
    ID: id, HostName: name, DNSName: `${name}.tail1.ts.net.`, OS: os, UserID: user, TailscaleIPs: [ip, `fd7a:115c:a1e0::${id.slice(1)}`],
    Online: on && online, Active: on && online && rx > 0, CurAddr: rx > 1000 ? '192.0.2.1:41641' : '', Relay: 'fra',
    LastSeen: online ? '0001-01-01T00:00:00Z' : new Date(Date.now() - 3 * 3600000).toISOString(),
    RxBytes: wave(rx, 7), TxBytes: wave(tx, 5), ExitNodeOption: name === 'nas', ExitNode: exit === ip,
  })
  const list = [
    peer('n1', 'nas', '100.101.10.1', 1, 'linux', true, 2400000, 700000), peer('n3', 'handy', '100.101.10.3', 1, 'android', true, 300000, 420000),
    peer('n4', 'laptop-anna', '100.127.210.113', 2, 'windows', true, 160000, 90000), peer('n5', 'tablet', '100.88.4.20', 2, 'iOS', false, 0, 0),
    peer('n6', 'drucker-pi', '100.70.3.9', 1, 'linux', true, 40000, 60000), peer('n7', 'alter-pc', '100.70.3.10', 1, 'windows', false, 0, 0),
  ]
  return {
    BackendState: on ? 'Running' : 'Stopped', Self: peer('n2', 'mein-pc', '100.101.10.2', 1, 'windows', true, 0, 0),
    User: { 1: { LoginName: 'alex@example.com', DisplayName: 'Alex Muster' }, 2: { LoginName: 'anna@example.com', DisplayName: 'Anna Beispiel' } },
    Peer: Object.fromEntries(list.map((p) => ['key:' + p.ID, p])),
  }
}

function server() {
  const calls = []
  let invites = [{ id: 'i1', role: 'member', inviteUrl: 'https://login.tailscale.com/uinv/offen123' }], suspended = true, never = false
  const s = http.createServer((req, res) => {
    let body = ''
    req.on('data', (c) => { body += c })
    req.on('end', () => {
      const path = req.url.split('?')[0]
      calls.push({ method: req.method, path, body: body && JSON.parse(body) })
      const send = (code, v) => { res.writeHead(code, { 'content-type': 'application/json' }); res.end(JSON.stringify(v)) }
      if (req.headers.authorization !== 'Bearer tskey-api-kTEST-geheim') return send(401, { message: 'API token invalid' })
      if (path.endsWith('/devices')) {
        const st = status(true, 1)
        return send(200, { devices: [st.Self, ...Object.values(st.Peer)].map((p) => ({ nodeId: p.ID, name: p.DNSName.slice(0, -1), addresses: p.TailscaleIPs, os: p.OS, user: st.User[p.UserID].LoginName, connectedToControl: p.Online, lastSeen: p.LastSeen, authorized: true, keyExpiryDisabled: p.HostName === 'nas' && never, expires: new Date(Date.now() + (p.HostName === 'nas' ? 9.5 : 100) * 86400000).toISOString(), enabledRoutes: p.HostName === 'nas' ? ['0.0.0.0/0', '::/0'] : [] })) })
      }
      if (path.endsWith('/users')) return send(200, { users: [
        { id: 'u1', displayName: 'Alex Muster', loginName: 'alex@example.com', role: 'owner', type: 'member', status: 'active' },
        { id: 'u2', displayName: 'Anna Beispiel', loginName: 'anna@example.com', role: 'member', type: 'member', status: 'active' },
        { id: 'u3', displayName: 'Ben Test', loginName: 'ben@example.com', role: 'admin', type: 'member', status: suspended ? 'suspended' : 'active' }] })
      if (/\/device\/[^/]+\/key$/.test(path)) { never = JSON.parse(body).keyExpiryDisabled; return send(200, {}) }
      if (path.endsWith('/restore')) { suspended = false; return send(200, {}) }
      if (path.endsWith('/user-invites')) {
        if (req.method === 'GET') return send(200, invites.length ? invites : null)
        const inv = { id: 'i2', role: JSON.parse(body)[0].role, inviteUrl: 'https://login.tailscale.com/uinv/neu456' }
        invites = [...invites, inv]; return send(200, [inv])
      }
      if (path.includes('/user-invites/')) { invites = invites.filter((i) => !path.endsWith(i.id)); return send(200, {}) }
      if (path.includes('/keys/')) return send(200, { id: 'kTEST', expires: new Date(Date.now() + 5.5 * 86400000).toISOString() })
      send(200, {})
    })
  })
  return new Promise((ok) => s.listen(0, '127.0.0.1', () => ok({ calls, url: `http://127.0.0.1:${s.address().port}`, close: () => s.close() })))
}

/** Nachgestelltes DSM. Antworten im Format echter Geräte, zweistufige Anmeldung mit Code 123456. */
function dsm() {
  const calls = [], st = { otp: true, expire: false, stopped: false, hot: false, cpu: 9, admin: true, disk: 'normal' }
  const apis = Object.fromEntries([['SYNO.API.Auth', 7], ['SYNO.Core.System.Utilization', 1], ['SYNO.DSM.Info', 2], ['SYNO.Storage.CGI.Storage', 1], ['SYNO.Docker.Container', 1], ['SYNO.Docker.Container.Resource', 1], ['SYNO.Core.System', 3]].map(([k, v]) => [k, { path: 'entry.cgi', minVersion: 1, maxVersion: v }]))
  let n = 0
  const s = http.createServer((req, res) => {
    let body = ''
    req.on('data', (c) => { body += c })
    req.on('end', () => {
      const url = new URL(req.url, 'http://x'), q = Object.fromEntries([...url.searchParams, ...new URLSearchParams(body)])
      if (!url.pathname.startsWith('/webapi/')) {
        if (url.pathname === '/') { res.setHeader('content-type', 'text/html'); return res.end('<html><head><link rel="icon" sizes="16x16" href="klein.png"><link rel="apple-touch-icon" href="/bilder/logo.svg?v=1"></head></html>') }
        if (url.pathname === '/bilder/logo.svg') return res.end('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><circle cx="12" cy="12" r="10" fill="#41BDF5"/></svg>')
        res.statusCode = 404; return res.end()
      }
      calls.push({ method: req.method, url: req.url, q })
      const ok = (data) => res.end(JSON.stringify({ success: true, data })), bad = (code) => res.end(JSON.stringify({ success: false, error: { code } }))
      if (q.api === 'SYNO.API.Info') return ok(apis)
      if (q.api === 'SYNO.API.Auth') {
        if (q.account !== 'admin' || q.passwd !== 'geh&eim ') return bad(400)
        if (st.otp && q.device_id !== 'gerät1' && !q.otp_code) return bad(403)
        if (st.otp && q.device_id !== 'gerät1' && q.otp_code !== '123456') return bad(404)
        st.sid = 'sid' + ++n; return ok({ sid: st.sid, ...(q.otp_code && { device_id: 'gerät1' }), is_portal_port: false })
      }
      if (q._sid !== st.sid || st.expire) { st.expire = false; return bad(119) }
      if (q.api === 'SYNO.Core.System.Utilization') {
        if (!st.admin) return bad(105)
        const w = Math.sin(Date.now() / 9000)
        return ok({ cpu: { user_load: st.cpu - 5, system_load: 2, other_load: 3 }, memory: { memory_size: 4194304, real_usage: 24, total_real: 3867268 }, network: [{ device: 'total', rx: Math.round(2.1e6 + 9e5 * w), tx: Math.round(8e5 + 5e5 * w) }, { device: 'eth0', rx: 1, tx: 1 }] })
      }
      if (q.api === 'SYNO.DSM.Info') return ok({ model: 'DS918+', ram: 4096, temperature: 40, temperature_warn: st.hot, uptime: 155084 })
      if (q.api === 'SYNO.Storage.CGI.Storage') return ok({ volumes: [{ id: 'volume_1', vol_path: '/volume1', status: 'normal', size: { total: '38378964738048', used: '26724878606336' } }], disks: [
        { id: 'sda', name: 'Drive 1', longName: 'Laufwerk 1', model: 'WD80EFAX-68KNBN0        ', diskType: 'SATA', isSsd: false, temp: 36, status: 'normal', overview_status: 'normal', smart_status: 'normal', remain_life: -1, exceed_bad_sector_thr: false, below_remain_life_thr: false },
        { id: 'sdb', name: 'Drive 2', longName: 'Laufwerk 2', model: 'WD80EFAX-68KNBN0        ', diskType: 'SATA', isSsd: false, temp: 38, status: st.disk, overview_status: st.disk, smart_status: 'normal', remain_life: -1, exceed_bad_sector_thr: false, below_remain_life_thr: false }] })
      if (q.api === 'SYNO.Core.System' && ['reboot', 'shutdown'].includes(q.method)) { if (q.version !== '1') return bad(104); st.power = q.method; return ok({}) }
      if (q.api === 'SYNO.Docker.Container' && q.method !== 'list') { if (q.name !== 'pihole') return bad(114); st.stopped = q.method === 'stop'; return ok({}) }
      if (q.api === 'SYNO.Docker.Container') return ok({ containers: [{ name: 'homeassistant', status: 'running' }, { name: 'pihole', status: st.stopped ? 'stopped' : 'running' }, { name: 'alt', status: 'stopped' }] })
      if (q.api === 'SYNO.Docker.Container.Resource') return ok({ resources: [{ name: 'homeassistant', cpu: 1.2345, memory: 412106688, memoryPercent: 10.1 }, { name: 'pihole', cpu: 0, memory: 21106688, memoryPercent: 0.5 }] })
      bad(102)
    })
  })
  return new Promise((ok) => s.listen(0, '127.0.0.1', () => ok({ calls, st, port: s.address().port, url: `http://127.0.0.1:${s.address().port}`, close: () => s.close() })))
}

module.exports = { status, server, dsm }

if (require.main === module) {
  const file = process.env.TAILDECK_FAKE
  const st = JSON.parse(fs.readFileSync(file, 'utf8')), args = process.argv.slice(2)
  const write = () => fs.writeFileSync(file, JSON.stringify(st))
  if (args[0] === 'status') process.stdout.write(JSON.stringify(status(st.on, (Date.now() - st.start) / 1000, st.exit)))
  if (args[0] === 'up') { st.on = true; write() }
  if (args[0] === 'down') { st.on = false; write() }
  if (args[0] === 'set') { st.exit = args[1].split('=')[1]; st.args = args; write() }
}
