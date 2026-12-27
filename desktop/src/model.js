'use strict'
// Führt die Angaben dieses PCs und der Tailscale-Schnittstelle zusammen.
const FIVE_MIN = 5 * 60 * 1000

function fromApi(d, now) {
  const name = (d.name || '').replace(/\.$/, '')
  const a = d.addresses || []
  return {
    key: d.nodeId || d.id,
    apiId: d.nodeId || d.id,
    name: name.split('.')[0] || d.hostname || '',
    dns: name,
    ipv4: a.find((x) => !x.includes(':')) || null,
    ipv6: a.find((x) => x.includes(':')) || null,
    os: d.os || '',
    user: d.tags?.length ? '' : d.user || '',
    tags: d.tags || [],
    online: d.connectedToControl ?? (d.lastSeen ? now - Date.parse(d.lastSeen) < FIVE_MIN : false),
    lastSeen: d.lastSeen || null,
    exitOption: (d.enabledRoutes || []).includes('0.0.0.0/0'),
    exitActive: false,
    authorized: d.authorized !== false,
    external: !!d.isExternal,
    update: !!d.updateAvailable,
    // Danach meldet Tailscale das Gerät ab. null = nie
    expires: d.keyExpiryDisabled || !(Date.parse(d.expires) > 1e12) ? null : Date.parse(d.expires),
    neverExpires: !!d.keyExpiryDisabled,
    rx: 0, tx: 0, link: null, self: false,
  }
}

function merge(apiDevices, local, now = Date.now()) {
  const cli = local ? [local.self, ...local.peers].filter(Boolean) : []
  const byIp = new Map(cli.filter((p) => p.ipv4).map((p) => [p.ipv4, p]))
  let out
  if (apiDevices) {
    out = apiDevices.map((d) => {
      const x = fromApi(d, now)
      const p = byIp.get(x.ipv4)
      return p ? { ...x, rx: p.rx, tx: p.tx, link: p.link, exitActive: p.exitActive, self: !!p.self } : x
    })
    const known = new Set(out.map((d) => d.ipv4))
    out.push(...cli.filter((p) => !known.has(p.ipv4)).map((p) => ({ authorized: true, external: true, ...p })))
  } else {
    out = cli.map((p) => ({ authorized: true, external: false, update: false, ...p }))
  }
  return out.sort((a, b) =>
    b.online - a.online ||
    (a.online ? 0 : (Date.parse(b.lastSeen) || 0) - (Date.parse(a.lastSeen) || 0)) ||
    a.name.localeCompare(b.name))
}

module.exports = { merge }
