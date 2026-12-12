'use strict';

const { contextBridge, ipcRenderer } = require('electron');

function unwrap(result) {
    if (!result?.ok) throw new Error(result?.error || 'The desktop request failed.');
    return result.value;
}

contextBridge.exposeInMainWorld('ondaDesktopNetwork', {
    get: (url, accept, binary) => ipcRenderer.invoke('onda:download', url, accept, binary === true).then(unwrap),
    media: (channel) => ipcRenderer.invoke('onda:open-media', channel).then(unwrap),
    releaseMedia: (url) => ipcRenderer.invoke('onda:close-media', url).then(unwrap),
});

contextBridge.exposeInMainWorld('ondaDesktopStore', {
    read: () => unwrap(ipcRenderer.sendSync('onda:read-library')),
    write: (value) => unwrap(ipcRenderer.sendSync('onda:write-library', value)),
});
