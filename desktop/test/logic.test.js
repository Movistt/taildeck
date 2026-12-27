'use strict'
const test = require('node:test')
const assert = require('node:assert/strict')
const { parseStatus } = require('../src/tailscale')
const { merge } = require('../src/model')
const { Traffic } = require('../src/traffic')
const { keyId, readToken } = require('../src/api')
const { status } = require('./fakes')

test('Status von Tailscale wird gelesen', () => {
  const s = parseStatus(JSON.stringify(status(true, 5)))
  assert.equal(s.on, true)
  assert.equal(s.self.ipv4, '100.101.10.2')
  assert.equal(s.me.name, 'Alex Muster')
  const nas = s.peers.find((p) => p.name === 'nas')
  assert.deepEqual([nas.ipv4, nas.exitOption, nas.link], ['100.101.10.1', true, 'direkt'])
  assert.equal(parseStatus(JSON.stringify({ BackendState: 'NeedsLogin' })).needsLogin, true)
  assert.equal(parseStatus(JSON.stringify({ BackendState: 'Stopped', Peer: null })).on, false)
})

test('Geräte beider Quellen werden zusammengeführt', () => {
  const now = Date.now()
  const local = parseStatus(JSON.stringify(status(true, 5)))
  const list = merge([
    { nodeId: 'a', name: 'nas.x.ts.net.', addresses: ['100.101.10.1'], connectedToControl: true, enabledRoutes: ['0.0.0.0/0'] },
    { nodeId: 'b', name: 'alt.x.ts.net', addresses: ['100.9.9.9'], lastSeen: new Date(now - 3600000).toISOString() },
  ], local, now)
  const nas = list.find((d) => d.key === 'a')
  assert.ok(nas.rx > 0 && nas.online && nas.exitOption && nas.name === 'nas')
  assert.equal(list.at(-1).online, false)
  assert.equal(new Set(list.map((d) => d.ipv4)).size, list.length)
  assert.ok(merge(null, local).some((d) => d.self))
  assert.deepEqual(merge(null, null), [])
})

test('Verkehr: Raten, Neustart der Zähler und Pausen', () => {
  const t = new Traffic(), t0 = Date.now() - 60000
  t.add([{ key: 'n', rx: 1000, tx: 0 }], 1, t0)
  t.add([{ key: 'n', rx: 5000, tx: 2000 }], 1, t0 + 4000)
  assert.deepEqual([t.raw[0].rx, t.raw[0].tx], [1000, 500])
  t.add([{ key: 'n', rx: 400, tx: 0 }], 1, t0 + 8000)
  assert.equal(t.raw[1].rx, 100)
  t.add(null, 0, t0 + 12000)
  t.add([{ key: 'n', rx: 999999, tx: 0 }], 1, t0 + 16000)
  assert.equal(t.raw.length, 2)
  assert.equal(t.totals.n, 6400)
  assert.ok(t.series('24h').length >= 1)
})

test('Schlüssel-ID', () => {
  assert.equal(keyId('tskey-api-kABC-geheim'), 'kABC')
  assert.equal(keyId('tskey-client-x-y'), null)
  assert.equal(readToken(' "tskey-api-kA-b"\n').token, 'tskey-api-kA-b')
  assert.equal(readToken('resttskey-api-kA-btskey-api-kC-d').token, 'tskey-api-kC-d')
  assert.match(readToken('tskey-auth-kA-b').error, /Auth key/)
  assert.match(readToken('kA').error, /nicht der ganze/)
})

test('NAS: Werte, Anmeldung und Meldungen', async () => {
  const { Nas, probe, problems } = require('../src/nas')
  const { dsm } = require('./fakes')
  const box = await dsm()
  try {
    assert.equal((await probe('127.0.0.1', box.port)).base, box.url)
    await assert.rejects(new Nas({ base: box.url, user: 'admin', password: 'falsch' }).login(), { auth: true, otp: false })
    const n = new Nas({ base: box.url, user: 'admin', password: 'geh&eim ' })
    await assert.rejects(n.login(), { otp: true })
    await n.login('123456')
    const s = await n.read()
    assert.deepEqual([s.model, s.temperature, s.cpu, s.ram, s.ramTotal, s.space[0].percent], ['DS918+', 40, 9, 24, 4294967296, 70])
    assert.deepEqual(s.containers.map((c) => [c.name, c.running]), [['homeassistant', true], ['pihole', true], ['alt', false]])
    // Abgelaufene Sitzung: neue Anmeldung ohne Code, weil das Gerät bekannt ist
    box.st.expire = true; assert.equal((await n.read()).cpu, 9)
    assert.equal(problems(s, 90, ['homeassistant', 'pihole']).size, 0)
    box.st.stopped = true; box.st.hot = true; box.st.cpu = 95
    box.st.disk = 'crashed'; n.storageAt = 0
    assert.deepEqual([...problems(await n.read(), 70, ['homeassistant', 'pihole']).keys()], ['cpu', 'space:volume1', 'disk:Laufwerk 2', 'hot', 'c:pihole'])
    // Befehle
    assert.deepEqual(s.disks.map((d) => [d.name, d.model, d.temp, d.trouble]), [['Laufwerk 1', 'WD80EFAX-68KNBN0', 36, null], ['Laufwerk 2', 'WD80EFAX-68KNBN0', 38, null]])
    await n.container('pihole', 'start'); assert.equal(box.st.stopped, false)
    await assert.rejects(n.container('pihole', 'delete')); await assert.rejects(n.container('fremd', 'stop'))
    await n.container('123', 'stop').catch(() => {}); assert.equal(box.calls.at(-1).q.name, '"123"')
    await n.power('reboot'); assert.equal(box.st.power, 'reboot')
  } finally { box.close() }
})

test('Dienste: Symbole und Erreichbarkeit', async () => {
  const { Services, iconLinks } = require('../src/services')
  assert.deepEqual(iconLinks('<LINK rel="shortcut icon" href=/a.ico><link href=\'/b.png?x=1&amp;y=2\' rel="icon" sizes="192x192"><link rel="mask-icon" href="c.svg"><link rel="stylesheet" href="d.css">'), ['/b.png?x=1&y=2', '/a.ico'])
  const box = await require('./fakes').dsm()
  const s = new Services()
  await s.check([box.url, 'mailto:x', 'http://127.0.0.1:1'], true)
  assert.deepEqual(s.up, { [box.url]: true, 'mailto:x': null, 'http://127.0.0.1:1': false })
  assert.match(s.icons[box.url], /^data:image\/svg\+xml;base64,/)
  await s.check([box.url], false); assert.deepEqual(s.up, {})
  box.close()
})
