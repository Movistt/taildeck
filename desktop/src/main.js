'use strict'
const { app, BrowserWindow, Menu, Notification, Tray, clipboard, ipcMain, nativeTheme, safeStorage, session, shell } = require('electron')
const fs = require('node:fs')
const path = require('node:path')
const ts = require('./tailscale')
const { Api, keyId, readToken } = require('./api')
const { merge } = require('./model')
const { Traffic } = require('./traffic')
const updates = require('./updates')

// Nur in der Entwicklung: Tests ersetzen Tailscale und die Schnittstelle durch Attrappen.
const dev = app.isPackaged ? {} : { cli: process.env.TAILDECK_CLI && JSON.parse(process.env.TAILDECK_CLI), api: process.env.TAILDECK_API, data: process.env.TAILDECK_DATA }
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
const offline = new Map()

const devices = () => merge(remote?.devices, local)

function view() {
  const list = devices()
  return {
    version: app.getVersion(), platform: process.platform, installed: !!cli(),
    on: !!local?.on, needsLogin: !!local?.needsLogin, pending, me: local?.me || null, self: local?.self || null,
    devices: list, users: remote?.users || [], invites: remote?.invites || [],
    hasToken: !!cfg.token, expires: cfg.expires, error: localError || apiError,
    links: cfg.links, watched: cfg.watched, theme: cfg.theme, tray: cfg.tray,
    autostart: app.getLoginItemSettings().openAtLogin,
    series: { '5m': traffic.series('5m'), '1h': traffic.series('1h'), '24h': traffic.series('24h') },
    totals: traffic.totals, update: updates.state(), now: Date.now(),
  }
}

function push() {
  if (win && !win.isDestroyed()) win.webContents.send('state', view())
  drawTray()
}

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
    watch()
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

function loop(fn, visible, hidden) {
  const tick = async () => {
    await fn().catch(() => {})
    push()
    setTimeout(tick, win?.isVisible() ? visible : hidden)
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
  },
  watch({ key, on }) { cfg.watched = cfg.watched.filter((k) => k !== key).concat(on ? [key] : []); offline.delete(key); save() },
  theme({ theme }) { cfg.theme = ['light', 'system'].includes(theme) ? theme : 'dark'; nativeTheme.themeSource = cfg.theme; save() },
  tray({ on }) { cfg.tray = !!on; save() },
  autostart({ on }) { app.setLoginItemSettings({ openAtLogin: !!on, args: ['--hidden'] }) },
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
  setInterval(save, 5 * 60 * 1000)
  updates.start(push)
})
