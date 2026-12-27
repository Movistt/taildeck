import { SERIES, bytes, donut, lineChart, rate, spark } from './charts.js'

const ICONS = {
  home: 'M4 4h7v7H4zM13 4h7v4h-7zM13 12h7v8h-7zM4 15h7v5H4z', devices: 'M3 5h18v11H3zM8 20h8M12 16v4',
  people: 'M9 4a3.5 3.5 0 1 1 0 7a3.5 3.5 0 1 1 0-7zM2.5 20c0-3.5 3-5.5 6.500-5.500s6.500 2 6.500 5.500M16 4.500a3.500 3.500 0 0 1 0 6.500M18 14.800c2 .7 3.500 2.500 3.500 5.200',
  globe: 'M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18zM3 12h18M12 3c-5 5-5 13 0 18M12 3c5 5 5 13 0 18',
  gear: 'M4 8h8M17 8h3M14.500 5.500a2.500 2.500 0 1 1 0 5a2.500 2.500 0 1 1 0-5zM4 16h3M12 16h8M9.500 13.500a2.500 2.500 0 1 1 0 5a2.500 2.500 0 1 1 0-5z',
  search: 'M11 4a7 7 0 1 1 0 14a7 7 0 1 1 0-14zM16 16l4 4', plus: 'M12 5v14M5 12h14', close: 'M6 6l12 12M18 6L6 18',
  sun: 'M12 8a4 4 0 1 1 0 8a4 4 0 1 1 0-8zM12 2.500v2M12 19.500v2M2.500 12h2M19.500 12h2M5.300 5.300l1.400 1.400M17.300 17.300l1.400 1.400M5.300 18.700l1.400-1.400M17.300 6.700l1.400-1.400',
  moon: 'M20 14.500A8.500 8.500 0 1 1 9.500 4a7 7 0 0 0 10.500 10.500z', down: 'M12 4v14M6 12.500l6 6l6-6', up: 'M12 20V6M6 11.500l6-6l6 6',
  link: 'M14 5h5v5M19 5l-8 8M11 6H6a1 1 0 0 0-1 1v11a1 1 0 0 0 1 1h11a1 1 0 0 0 1-1v-5', copy: 'M9 9h10v11H9zM5 15V4h10', trash: 'M4.500 7h15M9 7V4.500h6V7M6.500 7l1 13h9l1-13',
}
ICONS.power = 'M12 3v8M7 6.500a7.500 7.500 0 1 0 10 0'
ICONS.server = 'M5 4h14v7H5zM5 13h14v7H5zM8 7.500h.01M8 16.500h.01M12 7.500h4M12 16.500h4'
ICONS.temp = 'M10 13.500V5.500a2 2 0 1 1 4 0v8a4 4 0 1 1-4 0zM12 9v8'
ICONS.disk = 'M12 4c4.500 0 8 1.200 8 3s-3.500 3-8 3s-8-1.200-8-3s3.500-3 8-3zM4 7v10c0 1.800 3.500 3 8 3s8-1.200 8-3V7M4 12c0 1.800 3.500 3 8 3s8-1.200 8-3'
const $ = (id) => document.getElementById(id)
function h(tag, props = {}, ...kids) {
  const e = document.createElement(tag)
  for (const [k, v] of Object.entries(props || {})) {
    if (v == null || v === false) continue
    if (k.startsWith('on')) e.addEventListener(k.slice(2), v)
    else if (k === 'style') Object.assign(e.style, v)
    else if (k in e && typeof v !== 'string') e[k] = v
    else e.setAttribute(k, v === true ? '' : v)
  }
  e.append(...kids.flat().filter((k) => k != null && k !== false))
  return e
}
function icon(name) {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg')
  s.setAttribute('viewBox', '0 0 24 24'); s.setAttribute('class', 'i'); s.setAttribute('aria-hidden', 'true')
  const p = document.createElementNS('http://www.w3.org/2000/svg', 'path'); p.setAttribute('d', ICONS[name]); s.append(p)
  return s
}

let S = null, page = 'home', range = '5m', table = false, open = null, lan = true
let toastTimer
function toast(text) {
  $('toast').textContent = text; $('toast').classList.add('on')
  clearTimeout(toastTimer); toastTimer = setTimeout(() => $('toast').classList.remove('on'), 3500)
}
async function act(name, args, done) {
  const r = await window.deck.act(name, args)
  if (r.error) { toast(r.error); return null }
  if (done) toast(done)
  return r
}
const copy = (text, what) => act('copy', { text }, `${what} kopiert`)
const go = (p) => { page = p; render(true) }
const ROLE = { owner: 'Inhaber', admin: 'Admin', member: 'Benutzer', 'it-admin': 'IT-Admin', 'network-admin': 'Netzwerk-Admin', 'billing-admin': 'Rechnungs-Admin', auditor: 'Prüfer' }
const role = (r) => ROLE[r] || r
const initials = (n) => (n || '?').split(/[\s.@_-]+/).filter(Boolean).slice(0, 2).map((x) => x[0].toUpperCase()).join('')
const owner = (d) => S.users.find((u) => u.loginName === d.user)?.displayName || d.user || d.tags[0]?.replace('tag:', '') || ''
function ago(t) {
  if (!t) return 'offline'
  const m = Math.floor((Date.now() - Date.parse(t)) / 60000)
  if (m < 1) return 'gerade eben'
  if (m < 60) return `vor ${m} Min.`
  if (m < 1440) return `vor ${Math.floor(m / 60)} Std.`
  const d = Math.floor(m / 1440)
  return d === 1 ? 'vor 1 Tag' : `vor ${d} Tagen`
}

// ---------- Rahmen
const allServices = () => S.devices.flatMap((d) => (S.links[d.key] || []).map((l) => ({ ...l, d })))
function upDot(l) {
  const up = S.up[l.url]
  if (up == null) return null
  const text = up ? 'erreichbar' : 'nicht erreichbar'
  return h('span', { class: 'dot' + (up ? ' on' : ''), role: 'img', title: text, 'aria-label': text })
}
function side() {
  const item = (id, ic, text, extra) => h('button', { 'data-k': 'n' + id, 'aria-current': page === id ? 'page' : null, onclick: () => go(id) }, icon(ic), h('span', { class: 'grow cut' }, text), extra)
  const services = allServices()
  const mine = S.users.find((u) => u.loginName === S.me?.login)
  $('side').replaceChildren(
    h('div', { class: 'brand' }, h('img', { src: 'icon.png', alt: '' }), 'TailDeck'),
    h('nav', {},
      h('h3', {}, 'Übersicht'),
      item('home', 'home', 'Dashboard'), item('devices', 'devices', 'Geräte'),
      item('people', 'people', 'Personen', S.invites.length ? h('span', { class: 'count', title: 'Offene Einladungen' }, String(S.invites.length)) : null),
      item('nas', 'server', 'NAS'), item('exit', 'globe', 'Exit Node'), item('settings', 'gear', 'Einstellungen'),
      services.length ? h('h3', {}, 'Dienste') : null,
      services.map((l, i) => h('button', { 'data-k': 's' + i, title: `${l.d.name}: ${l.url}`, onclick: () => act('open', { url: l.url }) }, S.icons[l.url] ? h('img', { class: 'i', src: S.icons[l.url], alt: '' }) : icon('link'), h('span', { class: 'cut grow' }, l.label), upDot(l))),
    ),
    S.me ? h('div', { class: 'me' }, h('span', { class: 'face' }, initials(S.me.name)), h('div', { class: 'grow' }, h('div', { class: 'cut name' }, S.me.name), mine ? h('div', { class: 'dim' }, role(mine.role)) : null)) : '',
  )
}

function buildTop() {
  const input = h('input', { type: 'text', placeholder: 'Gerät, IP oder Person suchen', 'aria-label': 'Suchen' })
  const hits = h('div', { class: 'hits', hidden: true })
  let found = [], at = 0
  const close = () => { hits.hidden = true }
  const pick = (f) => { input.value = ''; close(); input.blur(); f.go() }
  const search = () => {
    const q = input.value.trim().toLowerCase()
    const has = (...v) => v.some((x) => x && x.toLowerCase().includes(q))
    found = !q ? [] : [
      ...S.devices.filter((d) => has(d.name, d.ipv4, d.ipv6, d.user)).map((d) => ({ a: d.name, b: d.ipv4 || '', go: () => openDrawer(d.key) })),
      ...S.users.filter((u) => has(u.displayName, u.loginName)).map((u) => ({ a: u.displayName || u.loginName, b: role(u.role), go: () => go('people') })),
    ].slice(0, 7)
    at = Math.min(at, Math.max(found.length - 1, 0))
    hits.hidden = !q
    hits.replaceChildren(...(found.length
      ? found.map((f, i) => h('button', { class: i === at ? 'on' : '', onmousedown: (e) => { e.preventDefault(); pick(f) } }, h('span', { class: 'grow cut' }, f.a), h('span', { class: 'dim num' }, f.b)))
      : [h('div', { class: 'dim', style: { padding: '8px 10px' } }, 'Nichts gefunden')]))
  }
  input.addEventListener('input', () => { at = 0; search() })
  input.addEventListener('blur', close)
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Escape') { input.value = ''; close(); input.blur() }
    if (e.key === 'ArrowDown') { at = Math.min(at + 1, found.length - 1); search(); e.preventDefault() }
    if (e.key === 'ArrowUp') { at = Math.max(at - 1, 0); search(); e.preventDefault() }
    if (e.key === 'Enter' && found[at]) { e.preventDefault(); pick(found[at]) }
  })
  addEventListener('keydown', (e) => {
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') { e.preventDefault(); input.focus() }
    if (e.key === 'Escape') { if ($('modal').firstChild) $('modal').replaceChildren(); else if (open) closeDrawer() }
  })
  $('top').append(h('div', { class: 'search' }, icon('search'), input, hits), h('span', { class: 'grow' }), h('div', { id: 'tools', class: 'row' }))
}
function tools() {
  const on = S.pending ?? S.on, dark = document.documentElement.dataset.theme !== 'light'
  $('tools').replaceChildren(
    h('button', { class: 'btn solid', 'data-k': 'invite', onclick: inviteDialog }, icon('plus'), 'Einladen'),
    h('button', { class: 'icon', 'data-k': 'theme', 'aria-label': dark ? 'Hell anzeigen' : 'Dunkel anzeigen', title: dark ? 'Hell' : 'Dunkel', onclick: () => act('theme', { theme: dark ? 'light' : 'dark' }) }, icon(dark ? 'sun' : 'moon')),
    h('button', { class: 'power', 'data-k': 'vpn', role: 'switch', 'aria-checked': String(!!on), disabled: S.pending !== null || !S.installed, onclick: () => act('vpn', { on: !S.on }) },
      S.pending === null ? (S.on ? 'Verbunden' : 'Getrennt') : S.pending ? 'Verbinde…' : 'Trenne…', h('span', { class: 'sw' })),
  )
}

// ---------- Seiten
const head = (title, text, ...right) => h('div', { class: 'head' }, h('div', { class: 'grow' }, h('h1', {}, title), text ? h('p', {}, text) : null), right)
/** Hinweis, wenn Tailscale das Gerät in den nächsten 14 Tagen abmeldet. */
function soon(d) {
  if (!d.expires || d.external) return null
  const n = Math.floor((d.expires - Date.now()) / 86400000)
  return n < 0 ? 'Anmeldung abgelaufen' : n < 14 ? `Wird ${n === 0 ? 'heute' : n === 1 ? 'morgen' : `in ${n} Tagen`} abgemeldet` : null
}
const dot = (d) => h('span', { class: 'dot' + (d.online ? ' on' : ''), title: d.online ? 'online' : 'offline', role: 'img', 'aria-label': d.online ? 'online' : 'offline' })
const ip = (d) => d.ipv4 ? h('button', { class: 'ip', 'data-k': 'ip' + d.key, title: 'IP kopieren', onclick: (e) => { e.stopPropagation(); copy(d.ipv4, 'IP') } }, d.ipv4) : null

function notes() {
  const out = []
  const add = (text, label, run) => out.push(h('div', { class: 'note' }, h('span', { class: 'grow' }, text), label ? h('button', { class: 'btn', 'data-k': 'note' + out.length, onclick: run }, label) : null))
  if (!S.installed) add('Auf diesem PC fehlt die Tailscale-App. Ohne sie lässt sich die Verbindung nicht schalten.', 'Herunterladen', () => act('open', { url: 'https://tailscale.com/download' }))
  else if (S.needsLogin) add('Melde dich in der Tailscale-App auf diesem PC an, dann geht es hier weiter.')
  if (S.error) add(S.error, 'Nochmals versuchen', () => act('refresh'))
  const days = S.expires ? Math.floor((S.expires - Date.now()) / 86400000) : null
  if (S.hasToken && days !== null && days < 7) add(days < 0 ? 'Der Zugangsschlüssel ist abgelaufen.' : days === 0 ? 'Der Zugangsschlüssel läuft heute ab.' : `Der Zugangsschlüssel läuft in ${days} ${days === 1 ? 'Tag' : 'Tagen'} ab.`, 'Erneuern', () => go('settings'))
  if (S.update.ready) add(`TailDeck ${S.update.ready} ist bereit.`, 'Neu starten', () => act('update'))
  return out
}

function stat(label, value, sub, ic, color, line) {
  return h('div', { class: 'card stat' }, h('span', { class: 'dim' }, label), h('b', { class: 'num' }, value), h('span', { class: 'dim' }, sub),
    h('span', { class: 'tile', style: { color, background: `color-mix(in srgb, ${color} 16%, transparent)` } }, icon(ic)), line)
}

function home() {
  const online = S.devices.filter((d) => d.online), pts = S.series['5m'], hour = S.series['1h'], last = S.on ? pts.at(-1) : null
  const admins = S.users.filter((u) => u.role === 'admin' || u.role === 'owner').length
  const chart = h('div', { class: 'card pad' },
    h('div', { class: 'row' }, h('div', { class: 'grow' }, h('h2', {}, 'Datenverkehr'), h('p', { class: 'dim' }, 'Über Tailscale, gemessen auf diesem PC')),
      h('button', { class: 'btn', 'data-k': 'table', 'aria-pressed': String(table), onclick: () => { table = !table; render() } }, table ? 'Diagramm' : 'Tabelle'),
      h('div', { class: 'seg' }, [['5m', '5 Min.'], ['1h', '1 Std.'], ['24h', '24 Std.']].map(([k, t]) => h('button', { 'data-k': 'r' + k, 'aria-pressed': String(range === k), onclick: () => { range = k; render() } }, t)))),
    h('div', { class: 'legend' }, SERIES.map(([, n, c]) => h('span', {}, h('span', { class: 'key', style: { background: c } }), n))))
  const pageWidth = $('page').clientWidth - 48, wide = innerWidth > 1080
  chart.append(table ? trafficTable(S.series[range]) : lineChart(S.series[range], range, S.now, (wide ? pageWidth - 330 : pageWidth) - 38, 330))

  const used = S.devices.filter((d) => S.totals[d.key]).map((d) => ({ label: d.name, value: S.totals[d.key] })).sort((a, b) => b.value - a.value)
  const colors = ['var(--s1)', 'var(--s2)', 'var(--s3)', 'var(--s4)']
  const slices = used.slice(0, 4).map((s, i) => ({ ...s, color: colors[i] }))
  const rest = used.slice(4).reduce((a, s) => a + s.value, 0)
  if (rest) slices.push({ label: 'Übrige', value: rest, color: 'var(--rest)' })
  const total = used.reduce((a, s) => a + s.value, 0)

  return [
    head('Dashboard', S.self?.ipv4 && S.on ? `Dieser PC hat ${S.self.ipv4}` : 'Tailscale ist auf diesem PC getrennt'),
    ...notes(),
    h('div', { class: 'stats' },
      stat('Geräte online', String(online.length), `von ${S.devices.length} Geräten`, 'devices', 'var(--s1)', spark(hour, 'online', 'var(--s1)')),
      stat('Empfangen', last ? rate(last.rx) : '–', 'aktuell', 'down', 'var(--s3)', spark(pts, 'rx', 'var(--s3)')),
      stat('Gesendet', last ? rate(last.tx) : '–', 'aktuell', 'up', 'var(--s2)', spark(pts, 'tx', 'var(--s2)')),
      stat('Personen', S.hasToken ? String(S.users.length) : '–', S.hasToken ? `davon ${admins} mit Admin-Rechten` : 'Schlüssel nötig', 'people', 'var(--s4)', null)),
    allServices().length ? h('div', { class: 'services' }, allServices().map((l, i) => h('button', { class: 'card', 'data-k': 'q' + i, title: l.url, onclick: () => act('open', { url: l.url }) },
      h('span', { class: 'logo' }, S.icons[l.url] ? h('img', { src: S.icons[l.url], alt: '' }) : l.label.trim()[0]?.toUpperCase()),
      h('span', { class: 'grow' }, h('div', { class: 'cut name' }, l.label), h('div', { class: 'cut dim' }, l.d.name)), upDot(l)))) : null,
    h('div', { class: 'grid' }, h('div', { class: 'stack' }, chart), h('div', { class: 'stack' },
      h('div', { class: 'card pad' }, h('h2', {}, 'Verkehr nach Gerät'), h('p', { class: 'dim' }, 'Seit dem Start von TailDeck'),
        slices.length ? h('div', { class: 'donut' }, donut(slices, bytes(total)), h('ul', {}, slices.map((s) => h('li', {}, h('span', { class: 'dotk', style: { background: s.color } }), h('span', { class: 'grow cut' }, s.label), h('span', { class: 'num' }, `${Math.round(s.value / total * 100)}%`)))))
          : h('div', { class: 'empty' }, 'Noch kein Verkehr gemessen')),
      h('div', { class: 'card pad grow' }, h('h2', {}, 'Jetzt online'), h('p', { class: 'dim', style: { marginBottom: '8px' } }, 'IP anklicken zum Kopieren'),
        online.length ? online.slice(0, 6).map((d) => h('div', { class: 'line' }, dot(d), h('button', { class: 'grow cut', 'data-k': 'o' + d.key, onclick: () => openDrawer(d.key) }, d.name), ip(d)))
          : h('div', { class: 'empty' }, 'Kein Gerät online'),
        online.length > 6 ? h('button', { class: 'btn', 'data-k': 'all', style: { marginTop: '8px' }, onclick: () => go('devices') }, `Alle ${online.length} anzeigen`) : null))),
  ]
}
function trafficTable(points) {
  if (!points.length) return h('div', { class: 'empty' }, 'Noch keine Messwerte')
  return h('div', { class: 'plot', style: { overflow: 'auto' } }, h('table', {}, h('thead', {}, h('tr', {}, h('th', {}, 'Zeit'), h('th', {}, 'Empfangen'), h('th', {}, 'Gesendet'))),
    h('tbody', { class: 'num' }, [...points].reverse().slice(0, 150).map((p) => h('tr', {}, h('td', {}, new Date(p.t).toLocaleTimeString('de-CH')), h('td', {}, rate(p.rx)), h('td', {}, rate(p.tx)))))))
}

function devices() {
  const waiting = S.devices.filter((d) => !d.authorized).length
  return [
    head('Geräte', `${S.devices.filter((d) => d.online).length} von ${S.devices.length} online${waiting ? `, ${waiting} ${waiting === 1 ? 'wartet' : 'warten'} auf Freigabe` : ''}`), ...notes(),
    S.devices.length ? h('div', { class: 'card' }, h('table', {},
      h('thead', {}, h('tr', {}, ['Name', 'IP', 'Gehört zu', 'System', 'Zustand'].map((t) => h('th', {}, t)))),
      h('tbody', {}, S.devices.map((d) => h('tr', { class: 'go', onclick: () => openDrawer(d.key) },
        h('td', {}, h('div', { class: 'row' }, dot(d), h('button', { class: 'name cut', 'data-k': 'd' + d.key }, d.name), d.self ? h('span', { class: 'dim' }, 'dieser PC') : null)),
        h('td', {}, ip(d)), h('td', { class: 'dim' }, owner(d)), h('td', { class: 'dim' }, d.os),
        h('td', { class: 'dim' }, !d.authorized ? 'Wartet auf Freigabe' : soon(d) ? soon(d) : !d.online ? ago(d.lastSeen).replace(/^./, (c) => c.toUpperCase()) : d.link ? `Online, ${d.link}` : 'Online'))))))
      : h('div', { class: 'card empty' }, 'Noch keine Geräte. Schalte Tailscale ein oder hinterlege einen Zugangsschlüssel.'),
  ]
}

function people() {
  if (!S.hasToken) return [head('Personen'), h('div', { class: 'card empty' }, h('div', {}, h('p', { style: { marginBottom: '14px' } }, 'Für Personen und Einladungen braucht TailDeck deinen Zugangsschlüssel.'), h('button', { class: 'btn solid', 'data-k': 'tosettings', onclick: () => go('settings') }, 'Schlüssel hinterlegen')))]
  const confirmDo = (title, text, label, name, id, done) => confirmBox(title, text, label, () => act(name, { id }, done))
  return [
    head('Personen', `${S.users.length} in deinem Netzwerk`), ...notes(),
    S.invites.length ? h('div', { class: 'card', style: { marginBottom: '14px' } }, S.invites.map((i) => h('div', { class: 'person row' },
      h('div', { class: 'grow' }, h('div', { class: 'name' }, 'Offene Einladung'), h('div', { class: 'dim' }, i.email || `Als ${role(i.role)}`)),
      i.inviteUrl ? h('button', { class: 'btn', 'data-k': 'c' + i.id, onclick: () => copy(i.inviteUrl, 'Einladungslink') }, 'Link kopieren') : null,
      h('button', { class: 'btn red', 'data-k': 'x' + i.id, onclick: () => confirmDo('Einladung zurückziehen?', 'Der Link funktioniert danach nicht mehr.', 'Zurückziehen', 'revoke', i.id, 'Einladung zurückgezogen') }, 'Zurückziehen')))) : null,
    h('div', { class: 'card' }, S.users.map((u) => {
      const name = u.displayName || u.loginName, own = S.devices.filter((d) => d.user === u.loginName), blocked = u.status === 'suspended'
      const b = (k, t, run, red) => h('button', { class: 'btn' + (red ? ' red' : ''), 'data-k': k + u.id, onclick: run }, t)
      return h('div', { class: 'person' },
        h('div', { class: 'row' }, h('span', { class: 'face' }, initials(name)),
          h('div', { class: 'grow' }, h('div', { class: 'name cut' }, name), h('div', { class: 'dim cut' }, u.loginName)),
          h('span', { class: blocked ? 'bad' : 'dim' }, blocked ? 'Gesperrt' : u.status === 'needs-approval' ? 'Wartet auf Freigabe' : u.type === 'shared' ? 'Geteilter Zugriff' : role(u.role)),
          u.role !== 'owner' && u.type !== 'shared' && u.loginName !== S.me?.login ? [
            u.status === 'needs-approval' ? b('ok', 'Freigeben', () => act('approve', { id: u.id }, 'Person freigegeben')) : null,
            b('ro', 'Rolle', () => roleBox(`Rolle von ${name}`, 'Ändern', u.role, (r) => act('role', { id: u.id, role: r }, 'Rolle geändert'))),
            blocked ? b('re', 'Sperre aufheben', () => act('restore', { id: u.id }, 'Sperre aufgehoben'))
              : b('su', 'Sperren', () => confirmDo(`${name} sperren?`, 'Die Person verliert den Zugang, bis du die Sperre aufhebst.', 'Sperren', 'suspend', u.id, 'Person gesperrt')),
            b('de', 'Entfernen', () => confirmDo(`${name} entfernen?`, 'Die Person und ihre Geräte werden endgültig aus dem Netzwerk gelöscht.', 'Entfernen', 'removeUser', u.id, 'Person entfernt'), true)] : null),
        own.length ? h('div', { class: 'own' }, own.map((d) => h('div', { class: 'line' }, dot(d), h('button', { class: 'grow cut', 'data-k': 'p' + d.key, onclick: () => openDrawer(d.key) }, d.name), ip(d)))) : null)
    })),
  ]
}

let nasRange = '5m'
function nas() {
  const n = S.nas, s = n.status
  if (!n.connected) return [head('NAS', 'Auslastung, Temperatur und Container deines Synology-NAS'), ...notes(),
    h('div', { class: 'card empty' }, h('div', {}, h('p', { style: { marginBottom: '14px' } }, 'Auf dem NAS musst du nichts installieren. TailDeck liest die Werte direkt aus DSM.'), h('button', { class: 'btn solid', 'data-k': 'nasin', onclick: nasBox }, 'NAS verbinden')))]
  const top = head(n.name, s?.model || 'Synology', h('button', { class: 'btn', 'data-k': 'nasin', onclick: nasBox }, 'Neu verbinden'),
    h('button', { class: 'btn red', 'data-k': 'nasout', onclick: () => confirmBox('Verbindung zum NAS löschen?', 'TailDeck vergisst Benutzer und Passwort. Auf dem NAS ändert sich nichts.', 'Löschen', () => act('nasLogout', {}, 'Verbindung gelöscht')) }, 'Trennen'))
  const note = n.power || n.error ? h('div', { class: 'note' }, h('span', { class: 'grow' }, n.power === 'reboot' ? 'Das NAS startet neu. Das dauert ein paar Minuten.' : n.power ? 'Das NAS fährt herunter.' : n.error)) : null
  const warn = h('div', { class: 'card pad' },
    h('button', { class: 'setting', role: 'switch', 'data-k': 'naswarn', 'aria-checked': String(n.warn), onclick: () => act('nasWarn', { on: !n.warn }) }, h('span', { class: 'grow' }, 'Bei Problemen melden', h('div', { class: 'dim' }, 'Kranke oder heisse Festplatten, voller Speicher, hohe Last und gestoppte Container')), h('span', { class: 'sw' })),
    n.warn ? h('div', { class: 'setting' }, h('span', { class: 'grow' }, 'CPU, RAM und Speicher ab'), h('div', { class: 'seg' }, [80, 90, 95].map((v) => h('button', { 'data-k': 'nl' + v, 'aria-pressed': String(n.limit === v), onclick: () => act('nasWarn', { limit: v }) }, `${v}%`)))) : null)
  if (!s) return [top, note, n.error ? null : h('div', { class: 'card empty' }, 'Verbinde mit dem NAS…'), warn]
  const heat = s.disks.filter((d) => d.temp != null).reduce((a, d) => (a && a.temp >= d.temp ? a : d), null)
  const pts = n.history, five = pts.filter((p) => S.now - p.t < 300000), full = s.space.reduce((a, v) => (a && a.percent >= v.percent ? a : v), null)
  const shown = nasRange === '5m' ? five : pts, w = Math.floor(($('page').clientWidth - 48 - (innerWidth > 1080 ? 14 : 0)) / (innerWidth > 1080 ? 2 : 1)) - 38
  const chart = (title, id, series, opts) => h('div', { class: 'card pad' }, h('h2', {}, title),
    h('div', { class: 'legend' }, series.map(([, t, c]) => h('span', {}, h('span', { class: 'key', style: { background: c } }), t))),
    lineChart(shown, nasRange, S.now, w, 230, { series, id, label: title, empty: 'Der Verlauf erscheint nach ein paar Sekunden.', ...opts }))
  const plot = [chart('CPU und RAM', 'load', [['cpu', 'CPU', 'var(--s1)'], ['ram', 'RAM', 'var(--s2)']], { max: 100, format: (v) => `${Math.round(v)}%` }), chart('Netzwerk', 'net', SERIES)]
  plot.forEach((p) => { p.querySelector('.plot').style.height = '230px' })
  return [
    top, note,
    h('div', { class: 'stats' },
      stat('CPU', `${s.cpu}%`, 'ausgelastet', 'gear', 'var(--s1)', spark(five, 'cpu', 'var(--s1)', 100)),
      stat('RAM', `${s.ram}%`, s.ramTotal ? `von ${Math.round(s.ramTotal / 2 ** 30)} GB belegt` : 'belegt', 'devices', 'var(--s2)', spark(five, 'ram', 'var(--s2)', 100)),
      heat ? stat('Temperatur', `${heat.temp} °C`, heat.hot || s.hot ? 'zu heiss' : 'wärmste Platte', 'temp', 'var(--s3)', null)
        : stat('Temperatur', s.temperature == null ? '–' : `${s.temperature} °C`, s.hot ? 'zu heiss' : 'laut DSM', 'temp', 'var(--s3)', null),
      stat('Speicher', full ? `${full.percent}%` : '–', full ? `belegt auf ${full.name}` : 'keine Angabe', 'disk', 'var(--s4)', null)),
    h('div', { class: 'row', style: { marginBottom: '14px' } }, h('span', { class: 'grow' }), h('div', { class: 'seg' }, [['5m', '5 Min.'], ['1h', '1 Std.']].map(([k, t]) => h('button', { 'data-k': 'nr' + k, 'aria-pressed': String(nasRange === k), onclick: () => { nasRange = k; render() } }, t)))),
    h('div', { class: 'two' }, plot),
    s.disks.length ? h('div', { class: 'card', style: { marginTop: '14px' } }, h('table', {}, h('thead', {}, h('tr', {}, ['Festplatte', 'Modell', 'Zustand', 'Temperatur'].map((t) => h('th', {}, t)))),
      h('tbody', {}, s.disks.map((d) => h('tr', {}, h('td', { class: 'name' }, d.name), h('td', { class: 'dim' }, d.model),
        h('td', { class: d.trouble ? 'bad' : 'dim' }, d.trouble || `In Ordnung${d.life == null ? '' : `, ${d.life}% Lebensdauer übrig`}`), h('td', { class: 'num' + (d.hot ? ' bad' : '') }, d.temp == null ? '–' : `${d.temp} °C`)))))) : null,
    h('div', { class: 'card', style: { margin: '14px 0' } }, s.containers === null ? h('div', { class: 'empty' }, 'Container Manager ist auf diesem NAS nicht installiert oder für dieses Konto gesperrt.')
      : s.containers.length ? h('table', {}, h('thead', {}, h('tr', {}, ['Container', 'Zustand', 'CPU', 'RAM', ''].map((t) => h('th', {}, t)))),
        h('tbody', {}, s.containers.map((c) => h('tr', {}, h('td', { class: 'name' }, c.name), h('td', { class: 'dim' }, h('div', { class: 'row' }, h('span', { class: 'dot' + (c.running ? ' on' : '') }), c.running ? 'Läuft' : 'Gestoppt')),
          h('td', { class: 'num' }, c.running && c.cpu != null ? `${c.cpu.toLocaleString('de-CH', { maximumFractionDigits: 1 })}%` : '–'), h('td', { class: 'num' }, c.running && c.memory ? bytes(c.memory) : '–'), h('td', {}, containerButtons(c))))))
        : h('div', { class: 'empty' }, 'Noch keine Container')),
    warn,
    h('div', { class: 'row', style: { marginTop: '14px' } },
      h('button', { class: 'btn', 'data-k': 'reboot', onclick: () => powerBox('reboot') }, icon('power'), 'NAS neu starten'),
      h('button', { class: 'btn red', 'data-k': 'shutdown', onclick: () => powerBox('shutdown') }, 'NAS herunterfahren')),
  ]
}
const working = new Set()
function containerButtons(c) {
  if (working.has(c.name)) return h('div', { class: 'dim tools' }, 'Moment…')
  const run = async (what, done) => { working.add(c.name); render(); await act('nasContainer', { name: c.name, what }, done); working.delete(c.name); render() }
  const ask = (what, title, text, label, done) => confirmBox(title, text, label, () => { run(what, done) })
  return h('div', { class: 'row tools' }, c.running ? [
    h('button', { class: 'btn', 'data-k': 'cr' + c.name, onclick: () => ask('restart', `${c.name} neu starten?`, 'Der Container ist kurz nicht erreichbar.', 'Neu starten', `${c.name} neu gestartet`) }, 'Neu starten'),
    h('button', { class: 'btn', 'data-k': 'cs' + c.name, onclick: () => ask('stop', `${c.name} stoppen?`, 'Der Container bleibt aus, bis du ihn wieder startest.', 'Stoppen', `${c.name} gestoppt`) }, 'Stoppen'),
  ] : h('button', { class: 'btn', 'data-k': 'ca' + c.name, onclick: () => run('start', `${c.name} gestartet`) }, 'Starten'))
}
const powerBox = (what) => what === 'reboot'
  ? confirmBox('NAS neu starten?', 'Alle Dienste und offenen Dateien auf dem NAS werden unterbrochen. Nach ein paar Minuten ist es wieder da.', 'Neu starten', () => act('nasPower', { what }, 'Das NAS startet neu'))
  : confirmBox('NAS herunterfahren?', 'Einschalten kannst du es danach nur am Gerät selbst, nicht von unterwegs.', 'Herunterfahren', () => act('nasPower', { what }, 'Das NAS fährt herunter'))
function nasBox() {
  const list = S.devices.filter((d) => d.ipv4 && !d.self), guess = list.find((d) => d.key === S.nas.key) || list.find((d) => /nas|syno|diskstation|^ds\d/i.test(d.name)) || list.find((d) => /linux/i.test(d.os))
  let key = guess?.key
  const group = h('div', { class: 'picks', role: 'radiogroup', 'aria-label': 'Gerät' })
  const draw = () => group.replaceChildren(...list.map((d) => h('button', { type: 'button', class: 'btn', role: 'radio', 'aria-checked': String(key === d.key), onclick: () => { key = d.key; draw() } }, d.name)))
  draw()
  inputBox('NAS verbinden', [{ label: 'Benutzer', value: '' }, { label: 'Passwort', type: 'password', raw: true }, { label: 'Port von DSM', value: '5000' }, { label: 'Code aus der Authenticator-App', hidden: true }], 'Verbinden',
    async ([user, password, port, otp], show) => {
      const r = await window.deck.act('nasLogin', { key, user, password, port: Number(port), otp })
      if (r.error) return r.error
      if (r.value.otp) { show(3); return r.value.message }
      toast('NAS verbunden')
    }, h('div', { class: 'stack' }, h('p', { class: 'dim' }, 'Nimm ein DSM-Konto aus der Gruppe «administrators», nur diese dürfen die Auslastung sehen. Das Passwort bleibt verschlüsselt auf diesem PC und geht nur durch den Tailscale-Tunnel.'), group))
}

function exit() {
  const nodes = S.devices.filter((d) => d.exitOption && !d.self), active = nodes.find((d) => d.exitActive)
  const opt = (d) => h('button', { class: 'opt', role: 'radio', 'data-k': 'e' + (d?.key || ''), 'aria-checked': String((active?.key || null) === (d?.key || null)), disabled: !S.on, onclick: () => act('exitNode', { ip: d?.ipv4 || null, lan }, d ? `Internet läuft über ${d.name}` : 'Exit Node ausgeschaltet') },
    h('span', { class: 'radio' }), h('span', { class: 'grow' }, d ? d.name : 'Aus'), d ? h('span', { class: 'dim' }, d.online ? 'online' : 'offline') : null)
  return [
    head('Exit Node', 'Leitet den ganzen Internetverkehr dieses PCs über eines deiner Geräte'), ...notes(),
    h('div', { class: 'form' },
      h('div', { class: 'card', role: 'radiogroup', 'aria-label': 'Exit Node', style: { overflow: 'hidden' } }, opt(null), nodes.map(opt)),
      nodes.length ? h('button', { class: 'setting', role: 'switch', 'data-k': 'lan', 'aria-checked': String(lan), onclick: () => { lan = !lan; if (active) act('exitNode', { ip: active.ipv4, lan }); render() } }, h('span', { class: 'grow' }, 'Geräte im lokalen Netz bleiben erreichbar'), h('span', { class: 'sw' }))
        : h('p', { class: 'dim' }, 'Kein Gerät ist freigegeben. Schalte den Exit Node auf dem NAS in Tailscale ein und bestätige ihn auf login.tailscale.com.')),
  ]
}

function settings() {
  const sw = (key, text, on, run) => h('button', { class: 'setting', role: 'switch', 'data-k': key, 'aria-checked': String(!!on), onclick: run }, h('span', { class: 'grow' }, text), h('span', { class: 'sw' }))
  return [
    head('Einstellungen', `TailDeck ${S.version}`), ...notes(),
    h('div', { class: 'form' },
      h('div', { class: 'card pad stack' }, h('div', {}, h('h2', {}, 'Zugangsschlüssel'), h('p', { class: 'dim' }, S.hasToken ? (S.expires ? `Gültig bis ${new Date(S.expires).toLocaleDateString('de-CH')}` : 'Hinterlegt') : 'Nötig für Personen, Einladungen und das Verwalten von Geräten. Er bleibt verschlüsselt auf diesem PC.')),
        h('div', { class: 'row' },
          h('button', { class: 'btn solid', 'data-k': 'key', onclick: tokenBox }, S.hasToken ? 'Schlüssel erneuern' : 'Schlüssel hinterlegen'),
          S.hasToken ? h('button', { class: 'btn red', 'data-k': 'nokey', onclick: () => confirmBox('Schlüssel löschen?', 'Personen und Einladungen sind danach nicht mehr sichtbar.', 'Löschen', () => act('logout', {}, 'Schlüssel gelöscht')) }, 'Löschen') : null)),
      h('div', { class: 'card pad' },
        h('div', { class: 'setting' }, h('span', { class: 'grow' }, 'Darstellung'), h('div', { class: 'seg' }, [['dark', 'Dunkel'], ['light', 'Hell'], ['system', 'Automatisch']].map(([k, t]) => h('button', { 'data-k': 't' + k, 'aria-pressed': String(S.theme === k), onclick: () => act('theme', { theme: k }) }, t)))),
        sw('tray', 'Beim Schliessen im Infobereich weiterlaufen', S.tray, () => act('tray', { on: !S.tray })),
        sw('newwarn', 'Neue Geräte und Personen melden', S.newWarn, () => act('newWarn', { on: !S.newWarn })),
        S.platform !== 'linux' ? sw('auto', 'Mit dem PC starten', S.autostart, () => act('autostart', { on: !S.autostart })) : null,
        h('div', { class: 'setting' }, h('span', { class: 'grow' }, 'Updates', h('div', { class: 'dim' }, `Installiert ist Version ${S.version}`)),
          h('button', { class: 'btn', 'data-k': 'updates', onclick: async () => { const r = await act('checkUpdate'); if (r) toast(r.value) } }, 'Nach Updates suchen')))),
  ]
}

// ---------- Gerätedetails
function openDrawer(key) { open = key; drawer(true) }
function closeDrawer() { open = null; $('drawer').replaceChildren() }
function drawer(focus) {
  const d = S.devices.find((x) => x.key === open)
  if (!d) return closeDrawer()
  const links = S.links[d.key] || [], watched = S.watched.includes(d.key)
  const field = (label, value) => value ? h('button', { class: 'field', 'data-k': 'f' + label, title: 'Kopieren', onclick: () => copy(value, label) }, h('span', { class: 'grow' }, h('small', {}, label), h('span', { class: 'num', style: { wordBreak: 'break-all' } }, value)), icon('copy')) : null
  const panel = h('div', { class: 'panel', role: 'dialog', 'aria-label': d.name },
    h('div', { class: 'row' }, h('div', { class: 'grow' }, h('h1', { class: 'cut' }, d.name), h('p', { class: 'dim' }, d.online ? `Online${d.link ? `, ${d.link}` : ''}` : `Offline, zuletzt ${ago(d.lastSeen)}`)), h('button', { class: 'icon', 'data-k': 'close', 'aria-label': 'Schliessen', onclick: closeDrawer }, icon('close'))),
    !d.authorized && d.apiId ? h('button', { class: 'btn solid', 'data-k': 'auth', onclick: () => act('authorize', { id: d.apiId }, `${d.name} freigegeben`) }, 'Gerät freigeben') : null,
    h('div', {}, field('IP-Adresse', d.ipv4), field('Name im Netz', d.dns), field('IPv6', d.ipv6), field('Gehört zu', d.user)),
    h('div', {}, h('h2', { style: { marginBottom: '8px' } }, 'Dienste'),
      links.map((l, i) => h('div', { class: 'row', style: { marginBottom: '8px' } }, h('button', { class: 'btn grow', 'data-k': 'l' + i, onclick: () => act('open', { url: l.url }) }, l.label), h('button', { class: 'icon', 'data-k': 'lx' + i, 'aria-label': `${l.label} löschen`, onclick: () => act('links', { key: d.key, list: links.filter((x) => x !== l) }) }, icon('trash')))),
      h('button', { class: 'btn', 'data-k': 'addlink', onclick: () => linkBox(d, links) }, 'Dienst hinzufügen')),
    h('button', { class: 'setting', role: 'switch', 'data-k': 'watch', 'aria-checked': String(watched), onclick: () => act('watch', { key: d.key, on: !watched }) }, h('span', { class: 'grow' }, 'Melden, wenn offline'), h('span', { class: 'sw' })),
    d.apiId && !d.external && !d.tags.length ? h('button', { class: 'setting', role: 'switch', 'data-k': 'expiry', 'aria-checked': String(!!d.neverExpires), onclick: () => act('expiry', { id: d.apiId, off: !d.neverExpires }, d.neverExpires ? 'Der Ablauf ist eingeschaltet' : `${d.name} bleibt angemeldet`) },
      h('span', { class: 'grow' }, 'Immer angemeldet lassen', h('div', { class: 'dim' }, d.neverExpires ? 'Sinnvoll für Geräte wie dein NAS' : d.expires ? (d.expires < Date.now() ? 'Die Anmeldung ist abgelaufen' : `Sonst meldet Tailscale es am ${new Date(d.expires).toLocaleDateString('de-CH')} ab`) : 'Sinnvoll für Geräte wie dein NAS')), h('span', { class: 'sw' })) : null,
    d.apiId && !d.external ? h('div', { class: 'row' },
      h('button', { class: 'btn', 'data-k': 'rename', onclick: () => renameBox(d) }, 'Umbenennen'),
      h('button', { class: 'btn red', 'data-k': 'remove', onclick: () => confirmBox(`${d.name} entfernen?`, 'Das Gerät verliert den Zugang und muss sich neu anmelden.', 'Entfernen', async () => { if (await act('removeDevice', { id: d.apiId }, `${d.name} entfernt`)) closeDrawer() }) }, 'Entfernen')) : null)
  if (!focus) panel.style.animation = 'none'
  $('drawer').replaceChildren(h('div', { class: 'shade', onclick: closeDrawer }), panel)
  if (focus) panel.querySelector('[data-k=close]').focus()
}

// ---------- Fenster
function box(title, body, buttons) {
  const back = document.activeElement?.dataset?.k
  const close = () => { $('modal').replaceChildren(); if (back) document.querySelector(`[data-k="${CSS.escape(back)}"]`)?.focus() }
  const b = h('form', { class: 'box', role: 'dialog', 'aria-modal': 'true', 'aria-label': title, onsubmit: (e) => e.preventDefault() }, h('h1', {}, title), body, h('div', { class: 'end' }, buttons(close)))
  $('modal').replaceChildren(h('div', { class: 'shade', onclick: close }), b)
  ;(b.querySelector('input') || b.querySelector('button')).focus()
}
const cancel = (close) => h('button', { type: 'button', class: 'btn', onclick: close }, 'Abbrechen')
const confirmBox = (title, text, label, run) => box(title, h('p', { class: 'dim' }, text), (close) => [cancel(close), h('button', { type: 'button', class: 'btn red', onclick: () => { close(); run() } }, label)])

function roleBox(title, label, current, run) {
  let pick = current === 'admin' ? 'admin' : 'member'
  const group = h('div', { class: 'card', role: 'radiogroup', 'aria-label': 'Rolle', style: { overflow: 'hidden' } })
  const draw = () => group.replaceChildren(...[['member', 'Benutzer', 'Kann dein Netzwerk nutzen'], ['admin', 'Admin', 'Kann auch Geräte, Personen und Einstellungen verwalten']].map(([k, t, s]) =>
    h('button', { type: 'button', class: 'opt', role: 'radio', 'aria-checked': String(pick === k), onclick: () => { pick = k; draw() } }, h('span', { class: 'radio' }), h('span', { class: 'grow' }, t, h('div', { class: 'dim' }, s)))))
  draw()
  box(title, group, (close) => [cancel(close), h('button', { type: 'button', class: 'btn solid', onclick: () => { close(); run(pick) } }, label)])
}
function inviteDialog() {
  if (!S.hasToken) { go('settings'); return toast('Hinterlege zuerst einen Zugangsschlüssel') }
  roleBox('Person einladen', 'Link erstellen', 'member', async (r) => {
    const res = await act('invite', { role: r })
    if (!res) return
    const url = res.value?.inviteUrl
    box('Einladungslink bereit', h('div', { class: 'stack' }, h('p', { class: 'dim' }, `Wer den Link öffnet, tritt als ${role(r)} bei. Er gilt für eine Person.`), h('div', { class: 'link' }, url || 'Tailscale hat keinen Link geliefert.')),
      (close) => [h('button', { type: 'button', class: 'btn', onclick: close }, 'Schliessen'), url ? h('button', { type: 'button', class: 'btn solid', onclick: () => { copy(url, 'Einladungslink'); close() } }, 'Link kopieren') : null])
  })
}
function inputBox(title, fields, label, run, extra) {
  const inputs = fields.map((f) => h('input', { type: f.type || 'text', value: f.value || '', placeholder: f.placeholder || '', 'aria-label': f.label, spellcheck: 'false' }))
  const error = h('p', { class: 'bad', hidden: true })
  const rows = fields.map((f, i) => h('label', { hidden: f.hidden }, h('div', { class: 'dim', style: { marginBottom: '6px' } }, f.label), inputs[i]))
  const show = (i) => { rows[i].hidden = false; inputs[i].focus() }
  box(title, h('div', { class: 'stack' }, extra, rows, error), (close) => [cancel(close), h('button', {
    class: 'btn solid', onclick: async (e) => {
      const button = e.currentTarget; button.disabled = true
      const problem = await run(inputs.map((x, i) => fields[i].raw ? x.value : x.value.trim()), show)
      button.disabled = false
      if (problem) { error.textContent = problem; error.hidden = false } else close()
    },
  }, label)])
}
const tokenBox = () => inputBox('Zugangsschlüssel', [{ label: 'Schlüssel', type: 'password', placeholder: 'tskey-api-…' }], 'Speichern',
  async ([t]) => { const r = await window.deck.act('login', { token: t }); if (r.error) return r.error; toast('Schlüssel gespeichert') },
  h('div', { class: 'stack' }, h('p', { class: 'dim' }, 'Öffne die Schlüsselseite, scrolle zu «API access tokens» (nicht «Auth keys»), klicke auf «Generate access token», wähle 90 Tage und füge den Schlüssel hier ein.'), h('div', {}, h('button', { type: 'button', class: 'btn', onclick: () => act('open', { url: 'https://login.tailscale.com/admin/settings/keys' }) }, 'Schlüsselseite öffnen'))))
const renameBox = (d) => inputBox('Gerät umbenennen', [{ label: 'Kleinbuchstaben, Zahlen und Bindestriche', value: d.name }], 'Speichern',
  async ([n]) => { if (!/^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$/.test(n)) return 'Dieser Name ist nicht erlaubt'; const r = await window.deck.act('rename', { id: d.apiId, name: n }); if (r.error) return r.error; toast(`Umbenannt in ${n}`) })
const linkBox = (d, links) => inputBox('Dienst hinzufügen', [{ label: 'Name', placeholder: 'NAS-Oberfläche' }, { label: 'Adresse mit Port', value: `http://${d.ipv4 || d.name}:` }], 'Speichern',
  async ([label, raw]) => {
    const url = raw.replace(/:$/, '')
    if (!label) return 'Gib dem Dienst einen Namen'
    if (!/^(https?|smb|ftp|sftp|ssh|rdp|vnc):\/\/[^\s]+$/i.test(url)) return 'Die Adresse muss mit http://, https://, smb:// oder ssh:// beginnen'
    const r = await window.deck.act('links', { key: d.key, list: [...links, { label, url }] }); if (r.error) return r.error
  })

// ---------- Zeichnen
const PAGES = { home, devices, people, nas, exit, settings }
const systemLight = matchMedia('(prefers-color-scheme: light)')
function render(moved) {
  if (!S) return
  document.documentElement.dataset.theme = S.theme === 'system' ? (systemLight.matches ? 'light' : 'dark') : S.theme
  // Neu gezeichnet wird alle paar Sekunden: Fokus und Scrollposition bleiben erhalten.
  const inModal = $('modal').contains(document.activeElement)
  const k = document.activeElement?.dataset?.k, top = $('page').scrollTop
  side(); tools()
  $('page').replaceChildren(...PAGES[page]().filter(Boolean))
  $('page').scrollTop = moved ? 0 : top
  if (open) drawer(false)
  if (k && !inModal) document.querySelector(`[data-k="${CSS.escape(k)}"]`)?.focus({ preventScroll: true })
}
buildTop()
window.deck.onState((s) => { S = s; render() })
systemLight.addEventListener('change', () => render())
addEventListener('resize', () => render())
S = await window.deck.state()
render()
