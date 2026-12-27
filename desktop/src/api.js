'use strict'
// Zugriff auf die offizielle Tailscale-Schnittstelle.
const BASE = 'https://api.tailscale.com/api/v2'

class ApiError extends Error {
  constructor(code, message) { super(message); this.code = code }
}

function describe(code, detail) {
  const text = {
    401: 'Zugangsschlüssel ungültig oder abgelaufen',
    403: 'Keine Berechtigung für diese Aktion',
    404: 'Nicht gefunden',
    429: 'Zu viele Anfragen, bitte kurz warten',
  }[code] || `Tailscale meldet Fehler ${code}`
  return detail ? `${text}: ${detail}` : text
}

class Api {
  constructor(token, base = BASE) { this.token = token; this.base = base }

  async call(method, path, body) {
    let res
    try {
      res = await fetch(this.base + path, {
        method, redirect: 'error', signal: AbortSignal.timeout(20000),
        headers: { Authorization: `Bearer ${this.token}`, Accept: 'application/json', ...(method === 'POST' && { 'Content-Type': 'application/json' }) },
        body: method === 'POST' ? JSON.stringify(body ?? {}) : undefined,
      })
    } catch { throw new Error('Keine Verbindung zu Tailscale') }
    const text = await res.text()
    let json = null
    try { json = JSON.parse(text) } catch { /* leere Antwort */ }
    if (!res.ok) throw new ApiError(res.status, describe(res.status, json?.message))
    return json
  }

  async devices() { return (await this.call('GET', '/tailnet/-/devices?fields=all'))?.devices ?? [] }
  async users() { return (await this.call('GET', '/tailnet/-/users'))?.users ?? [] }
  async invites() { return (await this.call('GET', '/tailnet/-/user-invites')) ?? [] }
  async invite(role) { return (await this.call('POST', '/tailnet/-/user-invites', [{ role }]))?.[0] }
  revoke(id) { return this.call('DELETE', `/user-invites/${encodeURIComponent(id)}`) }
  user(id, action, body) { return this.call('POST', `/users/${encodeURIComponent(id)}/${action}`, body) }
  rename(id, name) { return this.call('POST', `/device/${encodeURIComponent(id)}/name`, { name }) }
  authorize(id) { return this.call('POST', `/device/${encodeURIComponent(id)}/authorized`, { authorized: true }) }
  expiry(id, off) { return this.call('POST', `/device/${encodeURIComponent(id)}/key`, { keyExpiryDisabled: off }) }
  removeDevice(id) { return this.call('DELETE', `/device/${encodeURIComponent(id)}`) }
  key(id) { return this.call('GET', `/tailnet/-/keys/${encodeURIComponent(id)}`) }
}

/** tskey-api-<ID>-<Geheimnis> */
const keyId = (token) => /^tskey-api-([^-]+)-.+/.exec(token)?.[1] ?? null

/** Holt den Schlüssel aus eingefügtem Text und erklärt, wenn es die falsche Schlüsselart ist. */
function readToken(raw) {
  const text = String(raw || '').replace(/[\u200B-\u200D\u2060\uFEFF\r\n\t]/g, '')
  const hit = /^tskey-api-([a-z0-9-]+)/i.exec(text.slice(text.toLowerCase().lastIndexOf('tskey-api-')))
  if (hit) return { token: 'tskey-api-' + hit[1] }
  if (/tskey-auth-/i.test(text)) return { error: 'Das ist ein «Auth key» zum Anmelden von Geräten. Erstelle weiter unten auf der Seite einen «API access token».' }
  if (/tskey-client-/i.test(text)) return { error: 'Das ist ein OAuth-Schlüssel. Nötig ist ein «API access token».' }
  return { error: 'Das ist nicht der ganze Schlüssel. Er beginnt mit tskey-api- und wird nur einmal direkt nach dem Erstellen angezeigt.' }
}

module.exports = { Api, ApiError, keyId, readToken }
