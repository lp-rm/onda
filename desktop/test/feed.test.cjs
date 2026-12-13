const test = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const vm = require('node:vm');
const { Readable } = require('node:stream');
const { EventEmitter } = require('node:events');
const { gzipSync } = require('node:zlib');
const { livePlaylist } = require('../feed.js');
const { download } = require('../host-network.cjs');

const source = 'https://test.invalid/base/get.php?username=u&password=p&type=m3u_plus&output=m3u8';
const text = [
    '#EXTM3U',
    '#EXTINF:-1 tvg-name="Noticias" group-title="Portugal",Notícias',
    'live/u/p/21.m3u8',
    '#EXTINF:-1,Film', 'movie/u/p/22.mp4',
    '#EXTINF:-1,Episode', 'series/u/p/23.ts',
    '#EXTINF:-1,Sport', 'u/p/24',
].join('\r\n');

function mount(get, store) {
    class FileReader {
        async readAsText(file) {
            this.result = await file.text();
            this.onload();
        }
    }
    const window = { ondaDesktopNetwork: { get }, ondaDesktopStore: store };
    const context = vm.createContext({ window, URL, File, FileReader, TextDecoder, TextEncoder, atob });
    for (const file of ['../../tv/src/data.js', '../feed.js']) {
        vm.runInContext(readFileSync(join(__dirname, file), 'utf8'), context, { filename: file });
    }
    return window;
}

function provider(t, payload) {
    return t.mock.method(require('node:https'), 'request', (url, options, deliver) => {
        const request = new EventEmitter();
        request.setTimeout = () => {};
        request.end = () => {
            const response = Readable.from([gzipSync(payload)]);
            response.headers = { 'content-encoding': 'gzip' };
            response.statusCode = 200;
            response.complete = true;
            deliver(response);
        };
        return request;
    });
}

test('streaming live filter handles split UTF-8 lines, relative routes and metadata without collecting VOD', async () => {
    const data = Buffer.from(text);
    const chunks = Array.from(data, byte => Uint8Array.of(byte));
    const filtered = await livePlaylist(chunks, new URL(source), new URL(source), false);
    assert.match(filtered, /Portugal",Notícias\nlive\/u\/p\/21.m3u8/);
    assert.match(filtered, /Sport\nu\/p\/24/);
    assert.doesNotMatch(filtered, /Episode|Film/);
    await assert.rejects(livePlaylist([Buffer.alloc(262145, 0x41)]), /line longer/);
});

test('a live playlist can exceed 64 MiB while only a few channels reach the renderer', async () => {
    const movies = Buffer.from(('#EXTINF:-1,' + 'V'.repeat(8000) + '\nhttps://test.invalid/movie/u/p/1.mp4\n').repeat(16));
    async function* sourceChunks() {
        for (let i = 0; i < 540; i++) yield movies;
        yield Buffer.from('#EXTINF:-1,Live\nhttps://test.invalid/live/u/p/2.ts');
    }
    assert.ok(540 * movies.length > 64 * 1024 * 1024);
    assert.equal(await livePlaylist(sourceChunks()), '#EXTINF:-1,Live\nhttps://test.invalid/live/u/p/2.ts');
});

test('desktop imports and refreshes retain stable IDs, filtering and custom XMLTV settings', async t => {
    const request = provider(t, text);
    const { OndaFeed, OndaData } = mount(download);
    const old = await OndaData.importXtream('test.invalid/base', 'u', 'p');
    const fresh = await OndaFeed.refresh(old);
    assert.equal(fresh.xtream, true);
    assert.equal(fresh.source, source);
    assert.equal(fresh.id, old.id);
    assert.equal(fresh.channels[0].id, old.channels[0].id);
    assert.equal(fresh.channels.length, 2);
    assert.equal(request.mock.calls[0].arguments[1].headers['User-Agent'], 'Onda Live Desktop/' + require('../package.json').version);
    const m3u = await OndaFeed.importM3u(source, 'Weekends', true);
    const full = await OndaFeed.importM3u(source, 'Weekends', false);
    assert.equal(full.channels.length, 4);
    assert.equal(m3u.channels.length, 2);
    assert.equal(m3u.id, full.id);
    assert.ok(OndaFeed.supportsGuide(m3u));
    const updated = await OndaFeed.refresh({ ...m3u, guideOverride: 'https://test.invalid/weekends.xml' });
    assert.equal(updated.guideUrl, 'https://test.invalid/weekends.xml');
    assert.equal(updated.name, m3u.name);
    assert.equal(updated.channels.length, 2);
    assert.equal(updated.liveOnly, true);
    assert.equal(OndaFeed.supportsGuide(updated), false);
});

test('local file supports live-only import and skips video-file routes', async () => {
    const { OndaFeed } = mount(assert.fail);
    const file = new File([text.replaceAll(/\n(live|series|movie|u)\//g, '\nhttps://test.invalid/$1/')], 'Local.m3u');
    const playlist = await OndaFeed.importFile(file, true);
    assert.equal(playlist.name, 'Local');
    assert.equal(playlist.channels.length, 1);
    assert.equal(playlist.channels[0].name, 'Notícias');
    await assert.rejects(OndaFeed.refresh(playlist), /file again/);
});

test('per-channel schedules decode base64, drop expired programmes and deduplicate requests across sessions', async () => {
    const now = Math.floor(Date.now() / 1000);
    const title = 'Futebol em direto';
    const calls = [];
    const storage = new Map();
    const store = {
        readGuide: async key => storage.get(key),
        writeGuide: async (key, value) => storage.set(key, value),
    };
    const get = async (url, accept, binary, mode) => {
        if (mode === 'xtream') return { status: 200, text, url };
        calls.push(url);
        return { status: 200, text: JSON.stringify({ epg_listings: [
            { start_timestamp: now - 60, end_timestamp: now - 30, title: 'Yesterday' },
            { start_timestamp: now + 60, end_timestamp: now + 120, title: 'Next show' },
            { start_timestamp: now - 30, stop_timestamp: now + 60, title: btoa(title), description: 'Live on TV' },
            { start_timestamp: now - 30, stop_timestamp: now + 60, title: 'Duplicate' },
        ] }) };
    };
    const { OndaFeed } = mount(get, store);
    const list = await OndaFeed.importXtream('test.invalid/base', 'u', 'p');
    const channel = list.channels[0];
    const requests = Array.from({ length: 5 }, () => OndaFeed.schedule(list, channel));
    const [result] = await Promise.all(requests);
    assert.deepEqual(Array.from(result, item => item.title), [title, 'Next show']);
    assert.equal(result[0].description, 'Live on TV');
    assert.equal(result[0].start, (now - 30) * 1000);
    assert.deepEqual(calls, ['https://test.invalid/base/player_api.php?username=u&password=p&action=get_short_epg&stream_id=21&limit=48']);
    assert.equal(storage.size, 1);
    assert.doesNotMatch(JSON.stringify([...storage]), /username|password|https:|test.invalid/);
    const second = mount(get, store).OndaFeed;
    assert.equal((await second.schedule(list, channel))[0].title, title);
    assert.equal(calls.length, 1);
    await second.schedule(list, channel, true);
    assert.equal(calls.length, 2);
});

test('guide requests are throttled to two and transient failures back off', async () => {
    let count = 0, active = 0, peak = 0;
    const stored = JSON.stringify({ retryAt: Date.now() + 60000,
        programmes: [{ start: Date.now(), end: Date.now() + 60000, title: 'Cached show' }] });
    const cache = { readGuide: async key => key === 'saved-18' ? stored : null };
    const { OndaFeed } = mount(async (url, accept, binary, mode) => {
        if (mode === 'xtream') return { status: 200, text, url };
        count++;
        active++;
        peak = Math.max(peak, active);
        await new Promise(resolve => setImmediate(resolve));
        active--;
        return { status: 503 };
    }, cache);
    const list = await OndaFeed.importXtream('test.invalid/base', 'u', 'p');
    const channels = Array.from({ length: 6 }, (_, id) => ({ id, url: 'https://test.invalid/live/u/p/' + id + '.ts' }));
    const batch = () => Promise.all(channels.map(channel => OndaFeed.schedule(list, channel)));
    const first = batch();
    const cached = await OndaFeed.schedule(list, { id: 'saved', url: 'https://test.invalid/live/u/p/18.ts' });
    assert.equal(cached[0].title, 'Cached show');
    assert.equal(count, 2);
    assert.ok((await first).every(items => items.length === 0));
    assert.ok((await batch()).every(items => items.length === 0));
    assert.equal(count, 6);
    assert.equal(peak, 2);
});
