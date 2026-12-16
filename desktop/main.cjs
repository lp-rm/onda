'use strict';

const { app, BrowserWindow, ipcMain, protocol, safeStorage, session } = require('electron');
const { randomUUID } = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { createMediaProxy, download, NetworkFailure } = require('./host-network.cjs');
const { createVlc } = require('./vlc-host.cjs');

const SCHEME = 'onda-app';
const ORIGIN = SCHEME + '://local';
const ENTRY = ORIGIN + '/index.html';
const RENDERER = path.join(__dirname, 'renderer');
const STORE_LIMIT = 128 * 1024 * 1024;
const GUIDE_LIMIT = 256 * 1024;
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
const vlc = createVlc();

function stopPlayback() {
    vlc.stop();
    media.stop();
}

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
    if (address.pathname.startsWith('/frames/')) return vlc.frames(request, address.pathname);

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

function readLibrary(file = storeFile()) {
    try {
        const stat = fs.statSync(file);
        if (stat.size > STORE_LIMIT + 1024) throw new Error('Saved library too large');
        return safeStorage.decryptString(fs.readFileSync(file));
    } catch (error) {
        if (error.code === 'ENOENT') return null;
        throw error;
    }
}

function writeLibrary(value, file = storeFile()) {
    if (typeof value !== 'string' || Buffer.byteLength(value) > STORE_LIMIT) throw new Error('Library too large');
    const staging = file + '.' + randomUUID() + '.tmp';
    fs.mkdirSync(path.dirname(file), { recursive: true });
    try {
        fs.writeFileSync(staging, safeStorage.encryptString(value), { flag: 'wx', mode: 0o600 });
        fs.renameSync(staging, file);
    } finally {
        fs.rmSync(staging, { force: true });
    }
}

function guidePath(key) {
    if (typeof key !== 'string' || !/^[a-z0-9-]{1,120}$/.test(key)) throw new Error('Invalid guide key');
    return path.join(path.dirname(storeFile()), 'guides', key + '.cache');
}

async function readGuide(key) {
    const file = guidePath(key);
    try {
        if ((await fs.promises.stat(file)).size > GUIDE_LIMIT + 1024) return null;
        return safeStorage.decryptString(await fs.promises.readFile(file));
    } catch {
        return null;
    }
}

let guidesWritten = 0;
async function writeGuide(key, text) {
    if (typeof text !== 'string' || Buffer.byteLength(text) > GUIDE_LIMIT) return;
    const file = guidePath(key);
    const dir = path.dirname(file);
    await fs.promises.mkdir(dir, { recursive: true });
    await fs.promises.writeFile(file, safeStorage.encryptString(text));
    if (guidesWritten++ % 32 !== 0) return;
    const names = (await fs.promises.readdir(dir)).filter(name => /^[a-z0-9-]+\.cache$/.test(name));
    if (names.length <= 256) return;
    const entries = await Promise.all(names.map(async name => {
        const entry = path.join(dir, name);
        return { entry, time: (await fs.promises.stat(entry)).mtimeMs };
    }));
    entries.sort((a, b) => b.time - a.time);
    await Promise.all(entries.slice(256).map(({ entry }) => fs.promises.unlink(entry)));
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
            additionalArguments: vlc.available ? ['--onda-vlc'] : [],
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
    contents.on('render-process-gone', stopPlayback);
    contents.on('did-start-loading', stopPlayback);
    window.once('ready-to-show', () => window?.show());
    window.on('closed', () => {
        stopPlayback();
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
        handleNetwork('onda:read-guide', readGuide, 'Could not open the saved schedule.');
        handleNetwork('onda:write-guide', writeGuide, 'Could not save the schedule.');
        handleNetwork('onda:open-media', (channel) => media.open(channel), 'This channel has an invalid stream address.');
        handleNetwork('onda:close-media', (url) => media.release(url), 'Could not close this channel.');
        handleNetwork('onda:vlc-start', vlc.start, 'Could not start the Windows player.');
        ipcMain.on('onda:vlc-control', (event, id, action, value) => {
            if (authorized(event)) vlc.control(id, action, value);
        });
        handleStore('onda:read-library', () => readLibrary(), 'Could not open the encrypted library.');
        handleStore('onda:write-library', value => writeLibrary(value), 'Could not save the encrypted library.');
        const history = () => path.join(path.dirname(storeFile()), 'watch.encrypted');
        handleStore('onda:read-watch', () => readLibrary(history()), 'Could not open watch history.');
        handleStore('onda:write-watch', value => writeLibrary(value, history()), 'Could not save watch history.');
        createWindow();
    });
    app.on('window-all-closed', () => app.quit());
    app.on('before-quit', stopPlayback);
}
