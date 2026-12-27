'use strict'
// Holt neue Versionen aus den GitHub-Releases. Installiert wird erst auf Klick oder beim Beenden.
const { app } = require('electron')

let current = { ready: null }
let updater = null

function start(changed) {
  if (!app.isPackaged) return
  updater = require('electron-updater').autoUpdater
  updater.autoDownload = true
  updater.autoInstallOnAppQuit = true
  updater.on('update-downloaded', (info) => { current = { ready: info.version }; changed() })
  updater.on('error', () => {})
  const auto = () => updater.checkForUpdates().catch(() => {})
  auto()
  setInterval(auto, 6 * 60 * 60 * 1000)
}

/** Sucht sofort und sagt, was dabei herauskam. */
async function check() {
  if (!updater) return 'Updates gibt es nur in der installierten App'
  if (current.ready) return `TailDeck ${current.ready} ist bereit, starte die App neu`
  try {
    const r = await updater.checkForUpdates()
    return r?.isUpdateAvailable ? `TailDeck ${r.updateInfo.version} wird im Hintergrund geladen` : 'Du hast die neueste Version'
  } catch (e) {
    return /404|no published versions/i.test(e.message) ? 'Es ist noch keine Version veröffentlicht' : 'Keine Verbindung zu GitHub'
  }
}

function install(before) {
  if (!current.ready) throw new Error('Kein Update bereit')
  before()
  updater.quitAndInstall()
}

module.exports = { start, check, install, state: () => current }
