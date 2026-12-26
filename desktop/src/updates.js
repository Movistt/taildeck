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
  const check = () => updater.checkForUpdates().catch(() => {})
  check()
  setInterval(check, 6 * 60 * 60 * 1000)
}

function install(before) {
  if (!current.ready) throw new Error('Kein Update bereit')
  before()
  updater.quitAndInstall()
}

module.exports = { start, install, state: () => current }
