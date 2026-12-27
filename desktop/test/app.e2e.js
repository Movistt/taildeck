'use strict'
// Startet die echte App gegen nachgestelltes Tailscale. Aufruf: xvfb-run node test/app.e2e.js
const assert = require('node:assert/strict')
const fs = require('node:fs')
const os = require('node:os')
const path = require('node:path')
const { _electron } = (() => { try { return require('playwright') } catch { return require('playwright-core') } })()
const { server, dsm } = require('./fakes')

;(async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'taildeck-')), fake = path.join(dir, 'fake.json'), shots = process.env.SHOTS || dir
  fs.writeFileSync(fake, JSON.stringify({ on: true, start: Date.now() }))
  // Messwerte der letzten 24 Stunden, damit auch das lange Diagramm geprüft wird.
  const minute = Math.floor(Date.now() / 60000) * 60000
  const minutes = Array.from({ length: 1400 }, (_, i) => ({ t: minute - (1400 - i) * 60000, n: 1, online: 4 + (i % 300 > 150), rx: 2e6 + 1.6e6 * Math.sin(i / 90) + 4e5 * Math.sin(i / 7), tx: 9e5 + 6e5 * Math.sin(i / 120 + 1) })).filter((_, i) => i < 500 || i > 620)
  fs.mkdirSync(path.join(dir, 'data')); fs.writeFileSync(path.join(dir, 'data', 'taildeck.json'), JSON.stringify({ minutes }))
  const web = await server(), box = await dsm()
  const app = await _electron.launch({
    executablePath: require('electron'), args: [path.join(__dirname, '..'), ...(process.platform === 'linux' ? ['--no-sandbox', '--password-store=basic'] : [])],
    env: { ...process.env, TAILDECK_CLI: JSON.stringify([process.execPath, path.join(__dirname, 'fakes.js')]), TAILDECK_FAKE: fake, TAILDECK_API: web.url, TAILDECK_NAS: box.url, TAILDECK_DATA: path.join(dir, 'data') },
  })
  const errors = []
  try {
    // Im Testcontainer fehlt ein Schlüsselbund, Linux erlaubt dafür ausdrücklich einen einfachen Ersatz.
    await app.evaluate(({ safeStorage }) => safeStorage.setUsePlainTextEncryption?.(true))
    const w = await app.firstWindow()
    // Kleiner Bildschirm wie auf den Windows-Rechnern von GitHub
    if (process.env.SMALL) await app.evaluate(({ BrowserWindow }) => BrowserWindow.getAllWindows()[0].setSize(1008, 700))
    w.setDefaultTimeout(8000)
    w.on('pageerror', (e) => errors.push(e.message)); w.on('console', (m) => m.type() === 'error' && errors.push(m.text()))
    const shot = (n) => w.screenshot({ path: path.join(shots, `pc-${n}.png`) })
    const nav = (t) => w.locator('nav button', { hasText: t }).click()
    await w.locator('h1', { hasText: 'Dashboard' }).waitFor()
    await w.getByText('Dieser PC hat 100.101.10.2').waitFor()

    // Falscher und richtiger Schlüssel
    await nav('Einstellungen'); await w.getByText('Schlüssel hinterlegen').click()
    await w.getByLabel('Schlüssel', { exact: true }).fill('tskey-api-kX-falsch'); await w.getByRole('button', { name: 'Speichern' }).click()
    await w.getByText('ungültig oder abgelaufen').waitFor()
    await w.getByLabel('Schlüssel', { exact: true }).fill('tskey-api-kTEST-geheim'); await w.getByRole('button', { name: 'Speichern' }).click()
    await w.getByText('Der Zugangsschlüssel läuft in 5 Tagen ab.').waitFor()
    assert.ok(!fs.readFileSync(path.join(dir, 'data', 'taildeck.json'), 'utf8').includes('geheim'))
    await w.getByText('Nach Updates suchen').click(); await w.getByText('Updates gibt es nur in der installierten App').waitFor()
    await shot('einstellungen')

    // Einladen als Admin, Link kopieren
    await w.locator('#tools').getByText('Einladen').click(); await w.getByRole('radio', { name: /Admin/ }).click(); await shot('einladen')
    await w.getByText('Link erstellen').click(); await w.locator('#modal').getByText('Link kopieren').click()
    assert.equal(await app.evaluate(({ clipboard }) => clipboard.readText()), 'https://login.tailscale.com/uinv/neu456')
    assert.deepEqual(web.calls.find((c) => c.method === 'POST').body, [{ role: 'admin' }])
    assert.equal(await w.locator('nav .count').textContent(), '2')

    // Personen
    await nav('Personen'); await w.getByText('Sperre aufheben').click(); await w.getByText('Sperre aufgehoben').waitFor()
    await shot('personen')

    // Suche, Dienst anlegen, umbenennen
    await w.keyboard.press('Control+k'); await w.keyboard.type('nas'); await w.keyboard.press('Enter')
    await w.getByText('Dienst hinzufügen').click(); await w.getByLabel('Name', { exact: true }).fill('NAS-Oberfläche'); await w.getByLabel('Adresse mit Port').fill('javascript:alert(1)')
    await w.getByRole('button', { name: 'Speichern' }).click(); await w.getByText('Die Adresse muss mit').waitFor()
    await w.getByLabel('Adresse mit Port').fill('http://100.101.10.1:5000'); await w.getByRole('button', { name: 'Speichern' }).click()
    await w.locator('nav').getByText('NAS-Oberfläche').waitFor(); await w.waitForTimeout(300)
    const never = w.getByRole('switch', { name: /Immer angemeldet/ }); assert.equal(await never.getAttribute('aria-checked'), 'false'); await shot('geraet')
    await never.click(); await w.getByText('nas bleibt angemeldet').waitFor(); assert.equal(await never.getAttribute('aria-checked'), 'true')
    assert.deepEqual(web.calls.findLast((c) => c.path.endsWith('/key')).body, { keyExpiryDisabled: true })
    // Ein Dienst, der antwortet: Symbol und Zustand erscheinen auf dem Dashboard
    await w.getByText('Dienst hinzufügen').click(); await w.getByLabel('Name', { exact: true }).fill('Home Assistant'); await w.getByLabel('Adresse mit Port').fill(box.url); await w.getByRole('button', { name: 'Speichern' }).click()
    await w.locator('.services').waitFor({ state: 'detached' }); await w.keyboard.press('Escape')
    await nav('Dashboard'); const tile = w.locator('.services button', { hasText: 'Home Assistant' })
    await tile.getByLabel('erreichbar', { exact: true }).waitFor(); await tile.locator('img').waitFor(); await w.locator('.services button', { hasText: 'NAS-Oberfläche' }).getByLabel('nicht erreichbar').waitFor()

    // Exit Node
    await nav('Exit Node'); await w.getByRole('radio', { name: /nas/ }).click(); await w.getByText('Internet läuft über nas').waitFor()
    assert.deepEqual(JSON.parse(fs.readFileSync(fake)).args, ['set', '--exit-node=100.101.10.1', '--exit-node-allow-lan-access=true'])
    await w.getByRole('radio', { name: 'Aus' }).click(); await w.getByText('Exit Node ausgeschaltet').waitFor()

    // Geräteliste und Dashboard
    await nav('Geräte'); await w.getByRole('row', { name: /nas/ }).getByText('100.101.10.1').click()
    assert.equal(await app.evaluate(({ clipboard }) => clipboard.readText()), '100.101.10.1'); await shot('geraete')
    await nav('Dashboard'); await w.waitForTimeout(14000); await w.getByText('24 Std.').click(); await w.waitForTimeout(3500)
    await shot('dashboard')
    await w.locator('.plot').scrollIntoViewIfNeeded(); const plot = await w.locator('.plot').boundingBox(); await w.mouse.move(plot.x + plot.width * .7, plot.y + 100); await w.locator('.tip').waitFor(); await shot('zeiger')
    await w.getByRole('button', { name: 'Hell anzeigen' }).click(); await w.mouse.move(5, 5); await w.waitForTimeout(300); await shot('hell')
    await w.getByRole('button', { name: 'Dunkel anzeigen' }).click()
    await app.evaluate(({ BrowserWindow }) => BrowserWindow.getAllWindows()[0].setSize(900, 700)); await w.waitForTimeout(500); await shot('schmal')
    assert.equal(await w.evaluate(() => document.documentElement.scrollWidth > innerWidth), false)

    // NAS: falsches Passwort, zweistufige Anmeldung, Werte, Meldung bei gestopptem Container
    await app.evaluate(({ BrowserWindow }) => BrowserWindow.getAllWindows()[0].setSize(1240, 900))
    await w.getByRole('button', { name: 'NAS', exact: true }).click(); await w.getByRole('button', { name: 'NAS verbinden' }).click()
    assert.equal(await w.getByRole('radio', { name: 'nas', exact: true }).getAttribute('aria-checked'), 'true')
    await w.getByLabel('Benutzer').fill('admin'); await w.getByLabel('Passwort').fill('falsch'); await w.getByRole('button', { name: 'Verbinden', exact: true }).click()
    await w.getByText('Benutzer oder Passwort stimmt nicht').waitFor(); await shot('nas-anmelden')
    await w.getByLabel('Passwort').fill('geh&eim '); await w.getByRole('button', { name: 'Verbinden', exact: true }).click()
    await w.getByLabel('Code aus der Authenticator-App').fill('123456'); await w.getByRole('button', { name: 'Verbinden', exact: true }).click()
    await w.getByText('wärmste Platte').waitFor(); await w.getByText('homeassistant').waitFor()
    assert.ok(!/geh&eim|gerät1/.test(fs.readFileSync(path.join(dir, 'data', 'taildeck.json'), 'utf8')))
    assert.ok(box.calls.every((c) => !/passwd|otp_code/.test(c.url)), 'Passwort darf nicht in der Adresse stehen')
    box.st.expire = true; box.st.stopped = true
    await w.waitForTimeout(16500); assert.equal(await w.getByRole('row', { name: /pihole/ }).getByText('Gestoppt').count(), 1)
    await shot('nas')
    // Container starten und stoppen, NAS neu starten
    const pi = w.getByRole('row', { name: /pihole/ })
    await pi.getByRole('button', { name: 'Starten' }).click(); await pi.getByText('Läuft').waitFor(); assert.equal(box.st.stopped, false)
    await pi.getByRole('button', { name: 'Stoppen' }).click(); await w.locator('#modal').getByRole('button', { name: 'Stoppen' }).click(); await pi.getByText('Gestoppt').waitFor(); assert.equal(box.st.stopped, true)
    await w.getByRole('button', { name: 'NAS neu starten' }).click(); await w.waitForTimeout(200); assert.equal(box.st.power, undefined)
    await shot('nas-unten'); await w.locator('#modal').getByRole('button', { name: 'Neu starten' }).click(); await w.getByText('Das NAS startet neu. Das dauert').waitFor(); assert.equal(box.st.power, 'reboot')
    await w.getByRole('button', { name: '80%' }).click(); await w.waitForTimeout(300)
    assert.equal(JSON.parse(fs.readFileSync(path.join(dir, 'data', 'taildeck.json'))).nasLimit, 80)
    // Verweigert DSM die Anmeldung, hört TailDeck auf zu fragen, sonst sperrt DSM die Adresse
    box.st.admin = false; await w.getByText('Gruppe «administrators»').waitFor(); const asked = box.calls.length
    await w.waitForTimeout(6000); assert.equal(box.calls.length, asked)
    await w.getByRole('button', { name: 'Trennen', exact: true }).click(); await w.getByRole('button', { name: 'Löschen' }).click(); await w.getByRole('button', { name: 'NAS verbinden' }).waitFor()

    // Trennen und verbinden
    const power = w.locator('#tools').getByRole('switch')
    await power.click(); await w.locator('#tools').getByText('Getrennt').waitFor(); assert.equal(JSON.parse(fs.readFileSync(fake)).on, false)
    await power.click(); await w.locator('#tools').getByText('Verbunden').waitFor()
    assert.deepEqual(errors, [])
    console.log('App-Test bestanden')
  } catch (e) {
    const w = app.windows()[0]; await w?.screenshot({ path: path.join(shots, 'pc-fehler.png') }).catch(() => {})
    console.error(e.message.split('\n').slice(0, 12).join('\n'), errors); process.exitCode = 1
  } finally { await app.evaluate(({ app: a }) => a.exit(0)).catch(() => {}); web.close(); box.close() }
})()
