'use strict'
// Steuert Tailscale auf diesem PC über das mitgelieferte Programm «tailscale».
const { execFile } = require('node:child_process')
const fs = require('node:fs')
const path = require('node:path')

const PLACES = {
  win32: [path.join(process.env.ProgramFiles || 'C:\\Program Files', 'Tailscale', 'tailscale.exe')],
  darwin: ['/Applications/Tailscale.app/Contents/MacOS/Tailscale', '/usr/local/bin/tailscale', '/opt/homebrew/bin/tailscale'],
  linux: ['/usr/bin/tailscale', '/usr/local/bin/tailscale', '/snap/bin/tailscale'],
}

function findCli(override) {
  if (override) return override
  return (PLACES[process.platform] || []).find((p) => fs.existsSync(p)) || null
}

function run(cli, args, timeout = 15000) {
  const [cmd, ...before] = [].concat(cli) // Tests geben ein Programm mit Argumenten an.
  return new Promise((resolve, reject) => {
    execFile(cmd, [...before, ...args], { timeout, windowsHide: true, maxBuffer: 32 * 1024 * 1024 }, (err, stdout, stderr) => {
      if (!err) return resolve(stdout)
      const text = String(stderr || '').trim()
      if (/access denied|permission denied|operator/i.test(text)) {
        return reject(new Error('Tailscale erlaubt diesem Benutzer keine Änderungen'))
      }
      reject(new Error(err.killed ? 'Tailscale antwortet nicht' : text.split('\n')[0] || 'Tailscale meldet einen Fehler'))
    })
  })
}

const first = (list, test) => (list || []).find(test) || null
const v4 = (list) => first(list, (a) => !a.includes(':'))
const v6 = (list) => first(list, (a) => a.includes(':'))

function parsePeer(p, users) {
  const dns = (p.DNSName || '').replace(/\.$/, '')
  return {
    key: p.ID || p.PublicKey,
    name: dns.split('.')[0] || p.HostName || '',
    dns,
    ipv4: v4(p.TailscaleIPs),
    ipv6: v6(p.TailscaleIPs),
    os: p.OS || '',
    user: p.Tags?.length ? '' : users[p.UserID]?.LoginName || '',
    tags: p.Tags || [],
    online: !!p.Online,
    lastSeen: p.LastSeen && !p.LastSeen.startsWith('0001') ? p.LastSeen : null,
    exitOption: !!p.ExitNodeOption,
    exitActive: !!p.ExitNode,
    rx: p.RxBytes || 0,
    tx: p.TxBytes || 0,
    link: !p.Active ? null : p.CurAddr ? 'direkt' : p.PeerRelay ? 'über ein eigenes Gerät' : p.Relay ? 'über Relay' : null,
  }
}

function parseStatus(json) {
  const s = JSON.parse(json)
  const users = s.User || {}
  const on = s.BackendState === 'Running'
  const self = s.Self ? { ...parsePeer(s.Self, users), online: on, self: true } : null
  const me = s.Self ? users[s.Self.UserID] : null
  return {
    on,
    needsLogin: s.BackendState === 'NeedsLogin' || s.BackendState === 'NoState',
    starting: s.BackendState === 'Starting',
    self,
    me: me ? { login: me.LoginName, name: me.DisplayName || me.LoginName } : null,
    peers: Object.values(s.Peer || {}).filter((p) => !p.ShareeNode).map((p) => parsePeer(p, users)),
  }
}

const status = async (cli) => parseStatus(await run(cli, ['status', '--json']))
const up = (cli) => run(cli, ['up', '--timeout=20s'], 25000)
const down = (cli) => run(cli, ['down'])
const exitNode = (cli, ip, lan) =>
  run(cli, ['set', `--exit-node=${ip || ''}`, `--exit-node-allow-lan-access=${!!(ip && lan)}`])

module.exports = { findCli, parseStatus, status, up, down, exitNode }
