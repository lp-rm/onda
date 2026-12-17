(function () {
    'use strict';
    // Compatibility for the TV web engine. Only the Samsung package loads this bridge.
    if (!Element.prototype.replaceChildren) Element.prototype.replaceChildren = function () {
        this.textContent = '';
        this.append.apply(this, arguments);
    };
    if (!Array.prototype.at) Array.prototype.at = function (n) { return this[n < 0 ? this.length + n : n]; };
    if (!URL.parse) URL.parse = function (value, base) { try { return new URL(value, base); } catch (_) { return null; } };
    if (!URL.canParse) URL.canParse = function (value, base) { return !!URL.parse(value, base); };
    if (!window.queueMicrotask) window.queueMicrotask = function (fn) { Promise.resolve().then(fn); };
    if (!('searchParams' in URL.prototype)) Object.defineProperty(URL.prototype, 'searchParams', {
        get: function () { return new URLSearchParams(this.search); }
    });

    var db, previous = [], pending = Promise.resolve();
    var tv = window.OndaSamsung = { ready: false };
    function request(store, key, value) {
        return new Promise(function (resolve, reject) {
            var write = value !== undefined;
            var tx = db.transaction(store, write ? 'readwrite' : 'readonly');
            var table = tx.objectStore(store);
            var result = write ? table.put(value, key) : table.get(key);
            tx.oncomplete = function () { resolve(result.result); };
            tx.onabort = function () { reject(tx.error); };
        });
    }

    tv.open = async function (legacyKey) {
        var initial;
        try {
            db = await new Promise(function (resolve, reject) {
                var open = indexedDB.open('onda-tv-library', 1);
                open.onupgradeneeded = function () {
                    open.result.createObjectStore('library');
                    open.result.createObjectStore('guide');
                };
                open.onsuccess = function () { resolve(open.result); };
                open.onerror = open.onblocked = reject;
            });
            initial = await request('library', 'state');
            if (initial) {
                previous = await Promise.all(initial.ids.map(function (id) { return request('library', id); }));
                if (previous.some(function (p) { return !p; })) throw new Error('Missing playlist');
                initial.playlists = previous.slice();
            } else {
                initial = JSON.parse(localStorage.getItem(legacyKey) || 'null');
                if (initial && Array.isArray(initial.playlists)) {
                    await tv.save(initial);
                    localStorage.removeItem(legacyKey);
                }
            }
        } catch (_) {
            tv.storageError = true; // Never overwrite a library that could not be read.
            if (!initial) {
                try { initial = JSON.parse(localStorage.getItem(legacyKey)); } catch (_) { /* Storage unavailable. */ }
            }
        }
        tv.ready = true;
        return initial;
    };

    tv.save = function (state) {
        // Compare with the last committed playlists, even when several saves arrive together.
        var result = pending.then(function () { return writeLibrary(state); });
        pending = result.catch(function () {});
        return result;
    };

    // Older compact TV libraries omitted logo entirely. New imports store null for missing art.
    tv.restoreLogos = async function (playlist) {
        if (tv.storageError || !playlist.source || !playlist.channels.length ||
            playlist.channels.some(function (c) { return 'logo' in c; })) return false;
        var guide = window.OndaData.xtreamGuide(new URL(playlist.source));
        if (!guide) return false;
        var api = new URL(guide);
        api.pathname = api.pathname.replace(/xmltv\.php$/i, 'player_api.php');
        var response = await get(api.href + '&action=get_live_streams', 'application/json');
        if (response.status !== 200) return false;
        var rows = JSON.parse(response.text);
        if (!Array.isArray(rows) || !rows.length) return false;
        var icons = new Map();
        rows.forEach(function (row) {
            var id = String(row.stream_id);
            icons.set(id, icons.has(id) ? null : row);
        });
        var logos = [];
        for (var i = 0; i < playlist.channels.length; i++) {
            if (i && i % 500 === 0) await new Promise(function (resume) { setTimeout(resume, 0); });
            var channel = playlist.channels[i];
            var row = icons.get(window.OndaFeed.streamNumber(playlist, channel));
            if (!row || typeof row.stream_icon !== 'string' || !row.stream_icon.trim()) continue;
            if (channel.tvgId && row.epg_channel_id && channel.tvgId !== row.epg_channel_id) continue;
            var url = URL.parse(row.stream_icon, api.origin + '/');
            if (url && /^https?:$/.test(url.protocol) && !url.username && !url.password) logos[i] = url.href;
        }
        await pending;
        // A refresh or removal may have replaced this playlist while the request was in flight.
        if (!logos.length || previous.indexOf(playlist) < 0) return false;
        playlist.channels.forEach(function (channel, i) { channel.logo = logos[i] || null; });
        await request('library', playlist.id, playlist);
        return true;
    };

    function writeLibrary(state) {
        return new Promise(function (resolve, reject) {
            if (tv.storageError || !db) { reject(new Error('Storage unavailable')); return; }
            var tx = db.transaction('library', 'readwrite');
            var store = tx.objectStore('library');
            var next = state.playlists.slice();
            var ids = next.map(function (p) { return p.id; });
            previous.forEach(function (p) { if (p && ids.indexOf(p.id) < 0) store.delete(p.id); });
            next.forEach(function (p) { if (previous.indexOf(p) < 0) store.put(p, p.id); });
            store.put(Object.assign({}, state, { ids: ids, playlists: undefined }), 'state');
            tx.oncomplete = function () { previous = next; resolve(); };
            tx.onabort = function () { reject(tx.error); };
        });
    };

    window.ondaDesktopStore = {
        readWatch: function () { return localStorage.getItem('onda-watch'); },
        writeWatch: function (value) { localStorage.setItem('onda-watch', value); },
        readGuide: function (key) { return request('guide', key); },
        writeGuide: function (key, value) { return request('guide', key, value); }
    };

    // Use the same incremental live-only filter as Windows. Never materialize the VOD part of an M3U.
    tv.filterFile = function (file) {
        var offset = 0;
        return tv.filter(function () {
            if (offset >= file.size) return Promise.resolve({ done: true });
            return new Promise(function (resolve, reject) {
                var reader = new FileReader();
                reader.onerror = reject;
                reader.onload = function () { resolve({ done: false, value: new Uint8Array(reader.result) }); };
                reader.readAsArrayBuffer(file.slice(offset, offset + 131072));
                offset += 131072;
            });
        });
    };
    tv.filter = function (read, address, mode) {
        var stream = {};
        stream[Symbol.asyncIterator || Symbol.for("Symbol.asyncIterator")] = function () { return { next: read }; };
        var url = address ? new URL(address) : undefined;
        return tv.livePlaylist(stream, url, url, mode === 'xtream');
    };

    async function get(url, accept, binary, mode) {
        var filtered = mode === 'xtream' || mode === 'live';
        var limit = (filtered ? 1024 : accept === 'application/json' ? 128 : 64) * 1024 * 1024;
        var nativeFirst = window.ondaTizenRequest && (filtered || accept === 'application/json' && mode !== 'schedule');
        if (nativeFirst) {
            try { return await window.ondaTizenRequest(url, limit, filtered ? mode : null); }
            catch (error) { if (!error.unavailable) throw error; }
        }
        if (filtered) {
            var response = await fetch(url);
            if (!response.ok) return { status: response.status };
            var reader = response.body.getReader();
            try {
                var text = await tv.filter(function () { return reader.read(); }, url, mode);
                return { status: 200, text: text, url: response.url || url };
            } finally { reader.cancel(); }
        }
        return new Promise(function (resolve, reject) {
            var xhr = new XMLHttpRequest();
            xhr.open('GET', url, true);
            xhr.timeout = mode === 'schedule' ? 10000 : 90000;
            if (binary) xhr.responseType = 'arraybuffer';
            xhr.onprogress = function (e) { if (e.loaded > limit) { xhr.abort(); reject(new Error('Response too large')); } };
            xhr.onerror = function () {
                if (nativeFirst || !window.ondaTizenRequest) { reject(new Error('Network unavailable')); return; }
                window.ondaTizenRequest(url, limit).then(function (result) {
                    if (binary) result.bytes = new TextEncoder().encode(result.text).buffer;
                    resolve(result);
                }, reject);
            };
            xhr.ontimeout = reject;
            xhr.onload = function () {
                resolve({ status: xhr.status, text: binary ? null : xhr.responseText,
                    bytes: binary ? xhr.response : null, url: xhr.responseURL || url });
            };
            xhr.send();
        });
    }
    window.ondaDesktopNetwork = { get: get };
})();
