'use strict';

const { app, BrowserWindow, ipcMain, protocol, safeStorage, session } = require('electron');
const { randomUUID } = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { createMediaProxy, download, NetworkFailure } = require('./host-network.cjs');

const SCHEME = 'onda-app';
const ORIGIN = SCHEME + '://local';
const ENTRY = ORIGIN + '/index.html';
const RENDERER = path.join(__dirname, 'renderer');
const STORE_LIMIT = 64 * 1024 * 1024;
const MIME = new Map([
    ['.html', 'text/html; charset=utf-8'],
    ['.js', 'application/javascript; charset=utf-8'],
    ['.css', 'text/css; charset=utf-8'],
    ['.png', 'image/png'],
    ['.jpg', 'image/jpeg'],
    ['.webp', 'image/webp'],
    ['.txt', 'text/plain; charset=utf-8'],
]);
const CSP = [
    "default-src 'none'",
    "script-src 'self'",
    "style-src 'self' 'unsafe-inline'",
    "img-src 'self' http: https: data: blob:",
    "media-src 'self' blob:",
    "connect-src 'self'",
    "worker-src 'self' blob:",
    "frame-src 'none'",
    "object-src 'none'",
    "base-uri 'none'",
    "form-action 'none'",
    "frame-ancestors 'none'",
].join('; ');

protocol.registerSchemesAsPrivileged([{
    scheme: SCHEME,
    privileges: { standard: true, secure: true, supportFetchAPI: true, stream: true, corsEnabled: true },
}]);
app.enableSandbox();

let window;
let desktopSession;
const media = createMediaProxy(ORIGIN);

function appAddress(value) {
    try {
        const url = new URL(value);
        return url.protocol === SCHEME + ':' && url.host === 'local' && !url.username && !url.password ? url : null;
    } catch {
        return null;
    }
}

function isAppDocument(value) {
    return appAddress(value)?.pathname === '/index.html';
}

function authorized(event) {
    const contents = window?.webContents;
    const frame = event.senderFrame;
    return Boolean(contents && !contents.isDestroyed() && event.sender === contents &&
        frame && frame === contents.mainFrame && isAppDocument(frame.url));
}

function localResponse(body, status, type) {
    return new Response(body, {
        status,
        headers: {
            'Cache-Control': 'no-store',
            'Content-Security-Policy': CSP,
            'Content-Type': type,
            'Referrer-Policy': 'no-referrer',
            'X-Content-Type-Options': 'nosniff',
        },
    });
}

async function serveLocal(request) {
    const address = appAddress(request.url);
    if (!address || !['GET', 'HEAD'].includes(request.method) ||
        (request.initiatorOrigin && request.initiatorOrigin !== ORIGIN)) {
        return localResponse(null, 403, 'text/plain');
    }
    if (address.pathname.startsWith('/media/')) return media.handle(request, address);

    const asset = address.pathname === '/' ? 'index.html' : address.pathname.slice(1);
    const type = MIME.get(path.extname(asset));
    const segments = asset.split('/');
    if (!type || segments.some((segment) => !/^[a-z\d_.-]+$/i.test(segment) || segment === '.' || segment === '..')) {
        return localResponse(null, 404, 'text/plain');
    }
    try {
        const bytes = await fs.promises.readFile(path.join(RENDERER, ...segments));
        return localResponse(request.method === 'HEAD' ? null : bytes, 200, type);
    } catch {
        return localResponse(null, 404, 'text/plain');
    }
}

function storeFile() {
    if (!safeStorage.isEncryptionAvailable() ||
        (process.platform === 'linux' && safeStorage.getSelectedStorageBackend() === 'basic_text')) {
        throw new Error('Encrypted storage unavailable');
    }
    return path.join(app.getPath('userData'), 'library.encrypted');
}

function readLibrary() {
    const file = storeFile();
    try {
        const stat = fs.statSync(file);
        if (stat.size > STORE_LIMIT + 1024) throw new Error('Saved library too large');
        return safeStorage.decryptString(fs.readFileSync(file));
    } catch (error) {
        if (error.code === 'ENOENT') return null;
        throw error;
    }
}

function writeLibrary(value) {
    if (typeof value !== 'string' || Buffer.byteLength(value) > STORE_LIMIT) throw new Error('Library too large');
    const file = storeFile();
    const staging = file + '.' + randomUUID() + '.tmp';
    fs.mkdirSync(path.dirname(file), { recursive: true });
    try {
        fs.writeFileSync(staging, safeStorage.encryptString(value), { flag: 'wx', mode: 0o600 });
        fs.renameSync(staging, file);
    } finally {
        fs.rmSync(staging, { force: true });
    }
}

function handleNetwork(channel, action, fallback) {
    ipcMain.handle(channel, async (event, ...args) => {
        if (!authorized(event)) return { ok: false, error: 'Request denied.' };
        try {
            return { ok: true, value: await action(...args) };
        } catch (error) {
            return { ok: false, error: error instanceof NetworkFailure ? error.message : fallback };
        }
    });
}

function handleStore(channel, action, error) {
    ipcMain.on(channel, (event, ...args) => {
        let result = { ok: false, error };
        if (authorized(event)) {
            try {
                result = { ok: true, value: action(...args) };
            } catch {
                // Storage paths and contents must never appear in renderer errors.
            }
        }
        event.returnValue = result;
    });
}

function createWindow() {
    window = new BrowserWindow({
        width: 1240,
        height: 810,
        minWidth: 720,
        minHeight: 520,
        show: false,
        title: 'Onda Live',
        backgroundColor: '#F6F1E5',
        icon: path.join(RENDERER, 'icon.png'),
        autoHideMenuBar: true,
        webPreferences: {
            session: desktopSession,
            preload: path.join(__dirname, 'preload.cjs'),
            sandbox: true,
            contextIsolation: true,
            nodeIntegration: false,
            webviewTag: false,
            devTools: !app.isPackaged,
            webSecurity: true,
            allowRunningInsecureContent: false,
        },
    });
    window.removeMenu();
    const contents = window.webContents;
    contents.setWindowOpenHandler(() => ({ action: 'deny' }));
    for (const eventName of ['will-navigate', 'will-frame-navigate', 'will-redirect', 'will-attach-webview']) {
        contents.on(eventName, (event) => event.preventDefault());
    }
    contents.on('render-process-gone', () => media.stop());
    window.once('ready-to-show', () => window?.show());
    window.on('closed', () => {
        media.stop();
        window = null;
    });
    window.loadURL(ENTRY);
}

if (!app.requestSingleInstanceLock()) {
    app.quit();
} else {
    app.on('second-instance', () => {
        if (!window) return;
        if (window.isMinimized()) window.restore();
        window.focus();
    });
    app.whenReady().then(() => {
        desktopSession = session.fromPartition('onda-desktop', { cache: false });
        desktopSession.protocol.handle(SCHEME, serveLocal);
        desktopSession.setPermissionCheckHandler((contents, permission, requestingOrigin) =>
            permission === 'fullscreen' && contents === window?.webContents && requestingOrigin === ORIGIN);
        desktopSession.setPermissionRequestHandler((contents, permission, callback, details) => {
            callback(permission === 'fullscreen' && contents === window?.webContents && isAppDocument(details.requestingUrl));
        });
        desktopSession.on('will-download', (event) => event.preventDefault());
        desktopSession.webRequest.onBeforeRequest({ urls: ['http://*/*', 'https://*/*'] }, (details, callback) => {
            callback({ cancel: details.resourceType !== 'image' });
        });

        handleNetwork('onda:download', download, 'Could not reach the provider.');
        handleNetwork('onda:open-media', (channel) => media.open(channel), 'This channel has an invalid stream address.');
        handleNetwork('onda:close-media', (url) => media.release(url), 'Could not close this channel.');
        handleStore('onda:read-library', readLibrary, 'Could not open the encrypted library.');
        handleStore('onda:write-library', writeLibrary, 'Could not save the encrypted library.');
        createWindow();
    });
    app.on('window-all-closed', () => app.quit());
    app.on('before-quit', () => media.stop());
}
