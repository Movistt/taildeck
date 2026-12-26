'use strict'
const { contextBridge, ipcRenderer } = require('electron')

contextBridge.exposeInMainWorld('deck', {
  state: () => ipcRenderer.invoke('state'),
  act: (name, args) => ipcRenderer.invoke('act', name, args),
  onState: (fn) => ipcRenderer.on('state', (_e, s) => fn(s)),
})
