'use strict';

const { contextBridge, ipcRenderer } = require('electron');

function unwrap(result) {
    if (!result?.ok) throw new Error(result?.error || 'The desktop request failed.');
    return result.value;
}

contextBridge.exposeInMainWorld('ondaDesktopNetwork', {
    get: (url, accept, binary, mode) => ipcRenderer.invoke('onda:download', url, accept, binary === true, mode).then(unwrap),
    media: (channel) => ipcRenderer.invoke('onda:open-media', channel).then(unwrap),
    releaseMedia: (url) => ipcRenderer.invoke('onda:close-media', url).then(unwrap),
});

if (process.argv.includes('--onda-vlc')) {
    contextBridge.exposeInMainWorld('ondaVlc', {
        start: (channel, settings) => ipcRenderer.invoke('onda:vlc-start', channel, settings).then(unwrap),
        control: (id, action, value) => ipcRenderer.send('onda:vlc-control', id, action, value),
    });
}

contextBridge.exposeInMainWorld('ondaDesktopStore', {
    readWatch: () => unwrap(ipcRenderer.sendSync('onda:read-watch')),
    writeWatch: value => unwrap(ipcRenderer.sendSync('onda:write-watch', value)),
    read: () => unwrap(ipcRenderer.sendSync('onda:read-library')),
    write: (value) => unwrap(ipcRenderer.sendSync('onda:write-library', value)),
    readGuide: (key) => ipcRenderer.invoke('onda:read-guide', key).then(unwrap),
    writeGuide: (key, text) => ipcRenderer.invoke('onda:write-guide', key, text).then(unwrap),
});
