'use strict'
const { app, BrowserWindow, Menu, Notification, Tray, clipboard, ipcMain, nativeTheme, safeStorage, session, shell } = require('electron')
const fs = require('node:fs')
const path = require('node:path')
const ts = require('./tailscale')
const { Api, keyId, readToken } = require('./api')
const { merge } = require('./model')
const { Traffic } = require('./traffic')
const { Nas, NasError, probe, problems } = require('./nas')
const { Services } = require('./services')
const updates = require('./updates')

// Nur in der Entwicklung: Tests ersetzen Tailscale und die Schnittstelle durch Attrappen.
const dev = app.isPackaged ? {} : { cli: process.env.TAILDECK_CLI && JSON.parse(process.env.TAILDECK_CLI), api: process.env.TAILDECK_API, nas: process.env.TAILDECK_NAS, data: process.env.TAILDECK_DATA }
if (dev.data) app.setPath('userData', dev.data)
if (!app.requestSingleInstanceLock()) app.exit(0)
app.setAppUserModelId('app.taildeck.desktop')

const file = path.join(app.getPath('userData'), 'taildeck.json')
let cfg = { theme: 'dark', links: {}, watched: [], tray: true, expires: 0 }
try { cfg = { ...cfg, ...JSON.parse(fs.readFileSync(file, 'utf8')) } } catch { /* erster Start */ }
const traffic = new Traffic(cfg.minutes)

function save() {
  cfg.minutes = traffic.minutes
  fs.mkdirSync(path.dirname(file), { recursive: true })
  fs.writeFileSync(file + '.tmp', JSON.stringify(cfg), { mode: 0o600 })
  fs.renameSync(file + '.tmp', file)
}

function token() {
  try { return cfg.token ? safeStorage.decryptString(Buffer.from(cfg.token, 'base64')) : null } catch { return null }
}
const api = (t = token()) => {
  if (!t) throw new Error('Hinterlege zuerst einen Zugangsschlüssel in den Einstellungen')
  return new Api(t, dev.api || undefined)
}

const cli = () => ts.findCli(dev.cli)
let win, tray, quitting = false
let local = null, localError = null, remote = null, apiError = null, pending = null
const offline = new Map(), services = new Services()

const devices = () => merge(remote?.devices, local)

// ---------- NAS
const nas = { client: null, status: null, error: null, blocked: false, history: [], high: 0, ran: null, told: new Map(), run: 0, power: null }

/** Anmeldung nur durch den Tunnel: Adressen 100.64.0.0/10 gehören ohne Tailscale jemand anderem. */
const inTunnel = (ip) => !!local?.on && /^100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\./.test(ip || '')

function nasClient() {
  if (nas.client || !cfg.nas) return nas.client
  try {
    const secret = JSON.parse(safeStorage.decryptString(Buffer.from(cfg.nas.secret, 'base64')))
    nas.client = new Nas({ base: cfg.nas.base, ...secret })
  } catch { nas.error = 'Verbinde das NAS neu'; nas.blocked = true }
  return nas.client
}

function resetNas() { nas.run++; Object.assign(nas, { client: null, status: null, error: null, blocked: false, history: [], high: 0, ran: null, told: new Map(), power: null }) }

function nasReady() {
  const ip = devices().find((d) => d.key === cfg.nas?.key)?.ipv4
  if (!cfg.nas || nas.blocked || !nasClient()) throw new Error('Verbinde zuerst das NAS')
  if (!dev.nas && !inTunnel(ip || cfg.nas.ip)) throw new Error('Schalte Tailscale zuerst ein')
  return nas.client
}

async function pollNas() {
  if (!cfg.nas || nas.blocked) return
  const ip = devices().find((d) => d.key === cfg.nas.key)?.ipv4
  if (!dev.nas && !inTunnel(ip || cfg.nas.ip)) { nas.status = null; nas.error = local ? 'Schalte Tailscale ein, um das NAS zu sehen' : null; return }
  const client = nasClient(), run = nas.run
  if (!client) return
  try {
    const s = await client.read()
    if (run !== nas.run) return
    nas.status = s; nas.error = null
    // Kurz nach dem Befehl antwortet das NAS noch.
    if (nas.power && s.t - nas.power.t > 90000) nas.power = null
    nas.history = nas.history.filter((x) => s.t - x.t < 3600000).concat({ t: s.t, cpu: s.cpu, ram: s.ram, rx: s.rx, tx: s.tx })
    // Beim Herunterfahren stoppt das NAS seine Container, das ist kein Problem.
    if (!nas.power) warnNas(s)
  } catch (e) {
    if (run !== nas.run) return
    if (e.auth) nas.power = null
    nas.error = nas.power ? null : e.message; nas.blocked = !!e.auth
    if (nas.power && Date.now() - nas.power.t > 600000) nas.power = null
    if (e.auth) nas.status = null
  }
}

/** Last zählt erst nach zwei Minuten, alles andere sofort. Gemeldet wird jedes Problem einmal, bis es vorbei ist. */
function warnNas(s) {
  const all = problems(s, cfg.nasLimit || 90, nas.ran || [])
  nas.high = all.has('cpu') || all.has('ram') ? nas.high || s.t : 0
  if (s.t - nas.high < 120000) { all.delete('cpu'); all.delete('ram') }
  if (s.containers) nas.ran = [...new Set([...(nas.ran || []), ...s.containers.filter((c) => c.running).map((c) => c.name)])].filter((n) => s.containers.some((c) => c.name === n))
  if (cfg.nasWarn !== false) for (const [k, text] of all) if (!nas.told.has(k)) new Notification({ title: cfg.nas.name, body: text }).show()
  // Schwankt ein Wert um die Grenze, soll nicht jedes Mal eine Meldung kommen.
  for (const k of all.keys()) nas.told.set(k, s.t)
  for (const [k, t] of nas.told) if (!all.has(k) && (k.startsWith('c:') || s.t - t > 600000)) nas.told.delete(k)
}

function view() {
  const list = devices()
  return {
    version: app.getVersion(), platform: process.platform, installed: !!cli(),
    on: !!local?.on, needsLogin: !!local?.needsLogin, pending, me: local?.me || null, self: local?.self || null,
    devices: list, users: remote?.users || [], invites: remote?.invites || [],
    hasToken: !!cfg.token, expires: cfg.expires, error: localError || apiError,
    links: cfg.links, up: services.up, icons: services.icons, watched: cfg.watched, theme: cfg.theme, tray: cfg.tray, newWarn: cfg.newWarn !== false,
    autostart: app.getLoginItemSettings().openAtLogin,
    series: { '5m': traffic.series('5m'), '1h': traffic.series('1h'), '24h': traffic.series('24h') },
    nas: { connected: !!cfg.nas, key: cfg.nas?.key, name: cfg.nas?.name, status: nas.status, error: nas.error, power: nas.power?.what || null, blocked: nas.blocked, history: nas.history, warn: cfg.nasWarn !== false, limit: cfg.nasLimit || 90 },
    totals: traffic.totals, update: updates.state(), now: Date.now(),
  }
}

function push() {
  if (win && !win.isDestroyed()) win.webContents.send('state', view())
  drawTray()
}

const pollServices = () => services.check(Object.values(cfg.links).flat().map((l) => l.url), !!local?.on)

async function pollLocal() {
  const c = cli()
  if (!c) { local = null; localError = null; return }
  try {
    local = await ts.status(c); localError = null
  } catch (e) { local = null; localError = e.message }
  traffic.add(local?.on ? local.peers : null, devices().filter((d) => d.online).length)
  if (!cfg.token && local?.on) watch()
}

async function pollRemote() {
  if (!cfg.token) { remote = null; apiError = null; return }
  try {
    const a = api()
    const devs = await a.devices()
    const [users, invites] = await Promise.allSettled([a.users(), a.invites()])
    remote = { devices: devs, users: users.value ?? remote?.users ?? [], invites: invites.value ?? remote?.invites ?? [] }
    apiError = users.reason?.message ?? invites.reason?.message ?? null
    watch(); watchNew(); watchExpiry()
  } catch (e) { apiError = e.message }
}

/** Meldet ein Gerät erst, wenn es zwei Prüfungen im Abstand von mindestens einer Minute fehlt. */
function watch(now = Date.now()) {
  for (const d of devices()) {
    if (!cfg.watched.includes(d.key) || d.online) { offline.delete(d.key); continue }
    const seen = offline.get(d.key) || { since: now, told: false }
    if (!seen.told && now - seen.since >= 60000) {
      seen.told = true
      new Notification({ title: `${d.name} ist offline`, body: 'Das Gerät ist nicht mehr mit Tailscale verbunden.' }).show()
    }
    offline.set(d.key, seen)
  }
}

const tell = (title, body) => new Notification({ title, body }).show()

/** Neue Geräte und Personen. Beim ersten Mal wird nur gemerkt, wer schon da ist. */
function watchNew() {
  const seen = (what, list, id, title, body) => {
    const known = cfg['known' + what]
    if (known && cfg.newWarn !== false) for (const x of list) if (!known.includes(id(x))) tell(title(x), body(x))
    if (list.length && (!known || list.some((x) => !known.includes(id(x))))) { cfg['known' + what] = [...new Set([...(known || []), ...list.map(id)])]; save() }
  }
  seen('Devices', remote.devices, (d) => d.nodeId || d.id, (d) => `Neues Gerät: ${(d.name || d.hostname || '').split('.')[0]}`, (d) => d.authorized === false ? 'Es wartet auf deine Freigabe.' : `Gehört zu ${d.user || 'unbekannt'}.`)
  seen('Users', remote.users, (u) => u.id, (u) => `Neue Person: ${u.displayName || u.loginName}`, (u) => u.status === 'needs-approval' ? 'Sie wartet auf deine Freigabe.' : 'Sie ist jetzt in deinem Netzwerk.')
}

/** Warnt 14 Tage und 2 Tage bevor Tailscale ein Gerät abmeldet. Lange nicht benutzte Geräte zählen nicht. */
function watchExpiry(now = Date.now()) {
  const told = cfg.expiryTold || {}, next = {}
  for (const d of devices()) {
    if (!d.expires || d.external || (!d.online && now - (Date.parse(d.lastSeen) || 0) > 30 * 86400000)) continue
    const days = Math.floor((d.expires - now) / 86400000), stage = days < 2 ? 2 : days < 14 ? 14 : 0
    if (!stage) continue
    if (!(told[d.key] <= stage)) tell(days < 0 ? `${d.name} wurde abgemeldet` : `${d.name} wird ${days === 0 ? 'heute' : days === 1 ? 'morgen' : `in ${days} Tagen`} abgemeldet`, days < 0 ? 'Melde es in der Tailscale-App neu an.' : 'Schalte den Ablauf in den Gerätedetails aus oder melde es neu an.')
    next[d.key] = Math.min(stage, told[d.key] ?? stage)
  }
  if (JSON.stringify(next) !== JSON.stringify(told)) { cfg.expiryTold = next; save() }
}

function loop(fn, visible, hidden) {
  let last = 0
  const tick = async () => {
    // Im Hintergrund seltener, aber sofort wieder im Takt, sobald das Fenster erscheint.
    if (win?.isVisible() || Date.now() - last >= hidden) {
      await fn().catch(() => {})
      last = Date.now()
      push()
    }
    setTimeout(tick, visible)
  }
  tick()
}

async function setVpn(on) {
  const c = cli()
  if (!c) throw new Error('Die Tailscale-App ist auf diesem PC nicht installiert')
  if (on && local?.needsLogin) throw new Error('Melde dich zuerst in der Tailscale-App an')
  pending = on; push()
  try { await (on ? ts.up(c) : ts.down(c)) } finally { await pollLocal(); pending = null; push() }
}

const LINK = /^(https?|smb|ftp|sftp|ssh|rdp|vnc):\/\/[^\s]+$/i
const remoteChange = (fn) => async (args) => { const r = await fn(api(), args); await pollRemote(); return r }

const actions = {
  vpn: ({ on }) => setVpn(!!on),
  async exitNode({ ip, lan }) {
    if (!local?.on) throw new Error('Schalte Tailscale zuerst ein')
    if (ip && !devices().some((d) => d.ipv4 === ip && d.exitOption)) throw new Error('Dieses Gerät ist kein Exit Node')
    await ts.exitNode(cli(), ip, lan); await pollLocal()
  },
  async refresh() { await Promise.all([pollLocal(), pollRemote()]) },
  async login({ token: raw }) {
    const { token: t, error } = readToken(raw)
    if (error) throw new Error(error)
    if (!safeStorage.isEncryptionAvailable()) throw new Error('Dieser PC kann den Schlüssel nicht verschlüsselt speichern')
    const a = api(t)
    await a.devices()
    const info = keyId(t) ? await a.key(keyId(t)).catch(() => null) : null
    cfg.token = safeStorage.encryptString(t).toString('base64')
    cfg.expires = Date.parse(info?.expires) || 0
    save(); await pollRemote()
  },
  logout() { delete cfg.token; cfg.expires = 0; remote = null; apiError = null; save() },
  invite: remoteChange((a, { role }) => a.invite(role === 'admin' ? 'admin' : 'member')),
  revoke: remoteChange((a, { id }) => a.revoke(id)),
  role: remoteChange((a, { id, role }) => a.user(id, 'role', { role: role === 'admin' ? 'admin' : 'member' })),
  approve: remoteChange((a, { id }) => a.user(id, 'approve')),
  suspend: remoteChange((a, { id }) => a.user(id, 'suspend')),
  restore: remoteChange((a, { id }) => a.user(id, 'restore')),
  removeUser: remoteChange((a, { id }) => a.user(id, 'delete')),
  rename: remoteChange((a, { id, name }) => a.rename(id, name)),
  authorize: remoteChange((a, { id }) => a.authorize(id)),
  expiry: remoteChange((a, { id, off }) => a.expiry(id, !!off)),
  removeDevice: remoteChange((a, { id }) => a.removeDevice(id)),
  copy: ({ text }) => clipboard.writeText(String(text)),
  open({ url }) {
    if (!LINK.test(url)) throw new Error('Diese Adresse kann nicht geöffnet werden')
    return shell.openExternal(url)
  },
  links({ key, list }) {
    const clean = list.filter((l) => l.label && LINK.test(l.url)).map((l) => ({ label: String(l.label), url: String(l.url) }))
    if (clean.length) cfg.links[key] = clean; else delete cfg.links[key]
    save()
    pollServices().then(push, () => {})
  },
  watch({ key, on }) { cfg.watched = cfg.watched.filter((k) => k !== key).concat(on ? [key] : []); offline.delete(key); save() },
  theme({ theme }) { cfg.theme = ['light', 'system'].includes(theme) ? theme : 'dark'; nativeTheme.themeSource = cfg.theme; save() },
  tray({ on }) { cfg.tray = !!on; save() },
  autostart({ on }) { app.setLoginItemSettings({ openAtLogin: !!on, args: ['--hidden'] }) },
  async nasLogin({ key, port, user, password, otp }) {
    const d = devices().find((x) => x.key === key)
    if (!d?.ipv4) throw new Error('Wähle dein NAS aus')
    if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error('Der Port muss zwischen 1 und 65535 liegen')
    if (!user || !password) throw new Error('Gib Benutzer und Passwort ein')
    if (!dev.nas && !inTunnel(d.ipv4)) throw new Error('Schalte Tailscale zuerst ein')
    if (!safeStorage.isEncryptionAvailable()) throw new Error('Dieser PC kann das Passwort nicht verschlüsselt speichern')
    const { base } = dev.nas ? { base: dev.nas } : await probe(d.ipv4, port)
    const client = new Nas({ base, user, password })
    try { await client.login(otp || undefined) } catch (e) { if (e instanceof NasError && e.otp) return { otp: true, message: e.message }; throw e }
    const s = await client.read()
    resetNas()
    const secret = safeStorage.encryptString(JSON.stringify({ user, password, device: client.cfg.device })).toString('base64')
    cfg.nas = { key, ip: d.ipv4, name: d.name, base, secret }
    Object.assign(nas, { client, status: s, history: [{ t: s.t, cpu: s.cpu, ram: s.ram, rx: s.rx, tx: s.tx }] })
    warnNas(s); save()
    return { otp: false }
  },
  async nasContainer({ name, what }) {
    if (!nas.status?.containers?.some((c) => c.name === name)) throw new Error('Diesen Container gibt es nicht mehr')
    // Selbst gestoppt ist kein Problem, darum keine Meldung.
    if (what !== 'start') nas.ran = (nas.ran || []).filter((n) => n !== name)
    await nasReady().container(name, what); await pollNas()
  },
  async nasPower({ what }) {
    await nasReady().power(what)
    nas.power = { what, t: Date.now() }; nas.ran = []
  },
  newWarn({ on }) { cfg.newWarn = !!on; save() },
  nasLogout() { delete cfg.nas; resetNas(); save() },
  nasWarn({ on, limit }) { if (on !== undefined) cfg.nasWarn = !!on; if (limit >= 50 && limit <= 99) cfg.nasLimit = Math.round(limit); save() },
  checkUpdate: () => updates.check(),
  update: () => updates.install(() => { quitting = true }),
}

ipcMain.handle('state', () => view())
ipcMain.handle('act', async (_e, name, args) => {
  if (!Object.hasOwn(actions, name)) return { error: 'Unbekannte Aktion' }
  try {
    const value = await actions[name](args || {})
    push()
    return { value: value ?? null }
  } catch (e) { return { error: e.message } }
})

const asset = (n) => path.join(__dirname, '..', 'ui', n)

function show() { if (win) { win.show(); win.focus() } }

function drawTray() {
  if (!tray) return
  tray.setToolTip(local?.on ? 'TailDeck: verbunden' : 'TailDeck: getrennt')
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: local?.on ? 'Verbunden' : 'Getrennt', enabled: false },
    { label: local?.on ? 'Trennen' : 'Verbinden', enabled: pending === null, click: () => setVpn(!local?.on).catch(show) },
    { type: 'separator' },
    { label: 'TailDeck öffnen', click: show },
    { label: 'Beenden', click: () => { quitting = true; app.quit() } },
  ]))
}

app.on('second-instance', show)
app.on('before-quit', () => { quitting = true; save() })
app.on('window-all-closed', () => app.quit())
app.whenReady().then(() => {
  nativeTheme.themeSource = cfg.theme
  session.defaultSession.setSpellCheckerEnabled(false) // lädt sonst Wörterbücher von Google
  Menu.setApplicationMenu(process.platform === 'darwin' ? undefined : null)
  win = new BrowserWindow({
    width: 1240, height: 820, minWidth: 900, minHeight: 600, show: false, title: 'TailDeck',
    backgroundColor: nativeTheme.shouldUseDarkColors ? '#000000' : '#f5f5f6', icon: asset('icon.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), sandbox: true, contextIsolation: true, nodeIntegration: false, spellcheck: false },
  })
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }))
  win.webContents.on('will-navigate', (e) => e.preventDefault())
  win.webContents.session.setPermissionRequestHandler((_w, _p, cb) => cb(false))
  try { tray = new Tray(asset('tray.png')); tray.on('click', show) } catch { tray = null }
  win.on('close', (e) => { if (!quitting && cfg.tray && tray) { e.preventDefault(); win.hide() } })
  win.once('ready-to-show', () => { if (!process.argv.includes('--hidden') || !tray) win.show() })
  win.loadFile(asset('index.html'))
  loop(pollLocal, 4000, 30000)
  loop(pollRemote, 30000, 60000)
  loop(pollNas, 5000, 60000)
  loop(pollServices, 15000, 600000)
  setInterval(save, 5 * 60 * 1000)
  updates.start(push)
})
