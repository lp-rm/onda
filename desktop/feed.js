(function () {
    'use strict';

    const MIB = 1024 * 1024;
    const MAX_LINE = 256 * 1024;
    class PlaylistFailure extends Error {}

    // Used by the main process for downloads and the renderer for local files.
    // Keep metadata only until its URL identifies the entry as live TV.
    async function livePlaylist(stream, source, base, xtream) {
        const folders = [source, base].filter(Boolean).map(url => new URL('.', url).pathname)
            .sort((a, b) => b.length - a.length);
        let user, password;
        if (source && /\/get\.php$/i.test(source.pathname)) {
            for (const [key, value] of source.searchParams) {
                if (key.toLowerCase() === 'username') user = value;
                if (key.toLowerCase() === 'password') password = value;
            }
        }
        function include(line) {
            try {
                const url = new URL(line.split('|', 1)[0], base);
                if (!/^https?:$/.test(url.protocol)) return false;
                const folder = folders.find(dir => url.pathname.startsWith(dir));
                const path = url.pathname.slice(folder?.length || 0).replace(/^\/+/, '');
                if (/^(movie|series|vod)\//i.test(path)) return false;
                if (xtream || /^live\//i.test(path)) return true;
                if (!user || !password) return /\.(ts|m3u8|mpd)$/i.test(path);
                const match = /^([^/]+)\/([^/]+)\/\d+(?:\.(?:ts|m3u8))?$/i.exec(path);
                return match && decodeURIComponent(match[1]) === user && decodeURIComponent(match[2]) === password;
            } catch {
                return false;
            }
        }

        const encoder = new TextEncoder();
        const lines = [];
        let metadata = '', hasInfo = false, size = 0, retained = 0;
        function keep(line) {
            retained += encoder.encode(line).length + 1;
            if (retained > 64 * MIB) throw new PlaylistFailure('The live channels exceed 64 MB.');
            lines.push(line);
        }
        function consume(raw) {
            if (raw.length > MAX_LINE) throw new PlaylistFailure('The playlist contains a line longer than 256 KB.');
            const line = raw.trim();
            if (!line) return;
            if (/^#EXT(?:M3U|-X-)/i.test(line)) {
                keep(line);
            } else if (line[0] !== '#') {
                if (include(line)) keep(metadata + line);
                hasInfo = false;
                metadata = '';
            } else if (/^#(?:EXTINF|EXTGRP|EXTVLCOPT|KODIPROP):/i.test(line)) {
                if (/^#EXTINF:/i.test(line)) {
                    if (hasInfo) metadata = '';
                    hasInfo = true;
                }
                metadata += line + '\n';
                if (metadata.length > MAX_LINE) throw new PlaylistFailure('The playlist contains too much metadata for one channel.');
            }
        }

        let pending = '', decoder;
        for await (const chunk of stream) {
            size += chunk.byteLength;
            if (size > 1024 * MIB) throw new PlaylistFailure('The source playlist exceeds 1 GB.');
            decoder ??= new TextDecoder(chunk[0] === 255 ? 'utf-16le' : chunk[0] === 254 ? 'utf-16be' : 'utf-8');
            const batch = (pending + decoder.decode(chunk, { stream: true })).split(/[\r\n]/);
            pending = batch.pop();
            if (pending.length > MAX_LINE) throw new PlaylistFailure('The playlist contains a line longer than 256 KB.');
            for (const line of batch) consume(line);
        }
        if (decoder) consume(pending + decoder.decode());
        if (!lines.length && !xtream) throw new PlaylistFailure('The playlist contains no recognized live channels.');
        return lines.join('\n');
    }

    if (typeof module !== 'undefined') {
        module.exports = { livePlaylist, PlaylistFailure };
        return;
    }

    if (window.OndaSamsung) window.OndaSamsung.livePlaylist = livePlaylist;
    const data = window.OndaData;
    async function importXtream(server, username, password) {
        const playlist = await data.importXtream(server, username, password);
        return { ...playlist, xtream: true, liveOnly: true };
    }

    async function importM3u(url, name, liveOnly) {
        const playlist = await data.importM3u(url, name, liveOnly);
        return { ...playlist, xtream: false, liveOnly: !!liveOnly };
    }

    async function importFile(file, liveOnly) {
        if (file && liveOnly) {
            const text = window.OndaSamsung ? await window.OndaSamsung.filterFile(file) : await livePlaylist(file.stream());
            file = new File([text], file.name);
        }
        const playlist = await data.importFile(file);
        return { ...playlist, liveOnly: !!liveOnly };
    }

    async function refresh(playlist) {
        if (!playlist.source) throw new Error('Choose the playlist file again to refresh it.');
        const source = new URL(playlist.source);
        const server = new URL('.', source).href.slice(0, -1);
        const username = source.searchParams.get('username');
        const password = source.searchParams.get('password');
        // Original desktop imports did not store the account type.
        const xtream = playlist.xtream ?? (username && password &&
            data.stableId('xtream\n' + server + '\n' + encodeURIComponent(username)) === playlist.id);
        const result = xtream ? await importXtream(server, username, password)
            : await importM3u(playlist.source, playlist.name, playlist.liveOnly);
        result.name = playlist.name;
        const override = playlist.guideOverride || (xtream && playlist.guideUrl !== data.xtreamGuide(source) && playlist.guideUrl);
        if (override) {
            result.guideOverride = override;
            result.guideUrl = override;
        }
        return result;
    }

    function supportsGuide(playlist) {
        if (!playlist?.source || !playlist.guideUrl || playlist.guideOverride) return false;
        try {
            return playlist.guideUrl === data.xtreamGuide(new URL(playlist.source));
        } catch {
            return false;
        }
    }

    function streamNumber(playlist, channel) {
        const folder = new URL('.', playlist.source).pathname;
        const path = URL.parse(channel.url)?.pathname;
        if (!path) return null;
        const relative = path.startsWith(folder) ? path.slice(folder.length) : path.slice(1);
        return /^(?:.*\blive\/)?[^/]+\/[^/]+\/(\d{1,20})(?:\.(?:ts|m3u8))?$/i.exec(relative)?.[1];
    }

    function programmeText(value) {
        if (typeof value !== 'string') return '';
        const text = value.trim();
        if (!/^[\da-z+/]+={0,2}$/i.test(text)) return text;
        try {
            const bytes = Uint8Array.from(atob(text), ch => ch.charCodeAt(0));
            const decoded = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
            return /[\x00-\x08\x0e-\x1f\x7f-\x9f]/.test(decoded) ? text : decoded.trim();
        } catch {
            return text;
        }
    }

    function millis(timestamp) {
        const value = Number(timestamp);
        return value < 1e10 ? value * 1000 : value;
    }

    async function shortGuide(playlist, number) {
        const api = new URL(playlist.guideUrl);
        api.pathname = api.pathname.replace(/xmltv\.php$/i, 'player_api.php');
        const address = api.href + '&action=get_short_epg&stream_id=' + number + '&limit=48';
        const response = await window.ondaDesktopNetwork.get(address, 'application/json', false, 'schedule');
        if (response.status !== 200) throw new Error('Guide unavailable');
        const rows = JSON.parse(response.text).epg_listings;
        const entries = new Map();
        for (const row of rows) {
            const start = millis(row?.start_timestamp);
            const end = millis(row?.stop_timestamp || row?.end_timestamp);
            const title = programmeText(row?.title).slice(0, 256);
            if (!title || !(start > 0 && end > start && end > Date.now()) || entries.has(start)) continue;
            entries.set(start, { start, end, title, description: programmeText(row.description).slice(0, 1024) });
        }
        return [...entries.values()].sort((a, b) => a.start - b.start).slice(0, 48);
    }

    const cache = new Map();
    const pending = new Map();
    const queue = [];
    let active = 0;

    // Only the provider needs throttling. Cached rows must stay instant while scrolling.
    async function fetchSchedule(playlist, number) {
        if (active >= 2) await new Promise(resolve => queue.push(resolve));
        else active++;
        try {
            return await shortGuide(playlist, number);
        } finally {
            if (queue.length) queue.shift()();
            else active--;
        }
    }

    async function readSchedule(playlist, number, key, force) {
        const store = window.ondaDesktopStore;
        let entry = cache.get(key);
        if (!entry && store?.readGuide) {
            try {
                entry = JSON.parse(await store.readGuide(key));
            } catch { /* Missing cache entries are fetched as needed. */ }
        }
        const now = Date.now();
        const previous = Array.isArray(entry?.programmes) ? entry.programmes.filter(item => item.end > now) : [];
        if (force || !(entry?.retryAt > now)) {
            try {
                const programmes = await fetchSchedule(playlist, number);
                const retryAt = programmes.length ? Math.max(now + 30_000, Math.min(programmes.at(-1).end, now + 21_600_000))
                    : now + 900_000;
                entry = { programmes: programmes.length ? programmes : previous, retryAt };
                if (store?.writeGuide) store.writeGuide(key, JSON.stringify(entry)).catch(() => {});
            } catch {
                entry = { programmes: previous, retryAt: now + 60_000 };
            }
        }
        cache.delete(key);
        cache.set(key, entry);
        if (cache.size > 256) cache.delete(cache.keys().next().value);
        return entry.programmes.filter(item => item.end > now);
    }

    function schedule(playlist, channel, force = false) {
        if (!supportsGuide(playlist)) return Promise.resolve([]);
        const number = streamNumber(playlist, channel);
        if (!number) return Promise.resolve([]);
        const key = channel.id + '-' + number;
        if (pending.has(key)) return pending.get(key);
        const request = readSchedule(playlist, number, key, force)
            .catch(() => []).then(items => { pending.delete(key); return items; });
        pending.set(key, request);
        return request;
    }

    window.OndaFeed = { importXtream, importM3u, importFile, refresh, supportsGuide, streamNumber, schedule };
}());
