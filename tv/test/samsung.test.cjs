const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

function run(file, context) {
    vm.runInContext(fs.readFileSync(path.resolve(__dirname, file), 'utf8'), context, { filename: file });
}

test('Samsung live-only path filters VOD across UTF-8 chunks and keeps the original title and group', async () => {
    const window = {};
    const cx = vm.createContext({ window, Element: class {}, URL, TextEncoder, TextDecoder, URLSearchParams });
    run('../tizen/platform.js', cx);
    run('../src/data.js', cx);
    run('../../desktop/feed.js', cx);
    const prefix = 'http://fixture.test/';
    const before = Buffer.from('#EXTM3U\n#EXTINF:-1,Movie\n' + prefix + 'movie/test/demo/1.mp4\n' +
        '#EXTINF:-1 tvg-id="news" tvg-logo="https://images.test/news.png" group-title="Geral",Notícias HD\n' + prefix + 'live/test/demo/2.ts\n' +
        '#EXTINF:-1,Episode\n' + prefix + 'series/test/demo/3.mkv\n');
    let index = 0;
    const url = prefix + 'get.php?username=test&password=demo';
    const result = await window.OndaSamsung.filter(async () => index === before.length ? { done: true } :
        { done: false, value: before.subarray(index, ++index) }, url, 'xtream');
    assert.match(result, /Geral",Notícias HD/);
    assert.ok(result.includes('tvg-logo="https://images.test/news.png"'));
    assert.doesNotMatch(result, /Movie|Episode|\.mkv|\.mp4/);
});

test('Samsung imports live channels from a mixed download over 64 MiB in bounded reads', async () => {
    const prefix = 'https://fixture.test/';
    const movie = '#EXTINF:-1,' + 'V'.repeat(990) + '\n' + prefix + 'movie/test/demo/1.mp4\n';
    const block = Buffer.from(movie.repeat(120));
    const last = Buffer.from('#EXTINF:-1,News HD\n' + prefix + 'live/test/demo/2.ts');
    const size = block.length * 570 + last.length;
    assert.ok(size > 64 * 1024 * 1024);
    let offset = 0, closed = false, removed = false;
    const input = {
        get bytesAvailable() { return size - offset; },
        readBytes(n) {
            assert.ok(n <= 131072);
            const bytes = n >= block.length ? block : last;
            offset += bytes.length;
            return bytes;
        },
        close() { closed = true; }
    };
    const file = { fileSize: size, openStream: (mode, ready) => ready(input) };
    const window = { tizen: {
        DownloadRequest: class {}, download: { start(_, callbacks) { callbacks.oncompleted(); return 2; } },
        filesystem: { resolve(_, ready) { ready({ resolve: () => file, deleteFile() { removed = true; } }); } }
    } };
    const cx = vm.createContext({ window, Element: class {}, URL, TextEncoder, TextDecoder, URLSearchParams, setTimeout, clearTimeout });
    for (const file of ['../tizen/network.js', '../tizen/platform.js', '../src/data.js', '../../desktop/feed.js']) run(file, cx);
    const { text } = await window.ondaDesktopNetwork.get(prefix + 'get.php', 'text/plain', false, 'xtream');
    assert.equal(text, last.toString());
    assert.equal(offset, size);
    assert.ok(removed && closed);
});

test('Samsung retries a failed startup, stops on a channel change and ignores obsolete callbacks', () => {
    const scheduled = new Map(), opens = [], errors = [];
    let listener, fail, n = 0;
    const avplay = {
        open(url) { opens.push(url); }, close() {}, stop() {}, play() {}, setDisplayRect() {}, setDisplayMethod() {},
        setListener(l) { listener = l; }, prepareAsync(ready, failed) { fail = failed; }
    };
    const window = {
        webapis: { avplay }, OndaSamsung: { player: { open() {}, clear() {}, prepared() {} } },
        setTimeout(action, ms) { scheduled.set(++n, { action, ms }); return n; },
        clearTimeout(id) { scheduled.delete(id); }
    };
    run('../src/playback.js', vm.createContext({ window, URL }));
    const playback = window.OndaPlayback.create({ video: { hasAttribute: () => false }, onError: e => errors.push(e) });
    const tune = id => playback.play({ url: 'https://fixture.test/' + id });
    tune(1);
    const old = listener;
    fail();
    assert.equal(scheduled.size, 1);
    tune(2);
    old.onerror();
    for (const wait of [1000, 2000, 4000]) {
        fail();
        assert.equal(scheduled.size, 1);
        const [id, timer] = [...scheduled][0];
        assert.equal(timer.ms, wait);
        scheduled.delete(id);
        timer.action();
    }
    fail();
    assert.equal(errors.length, 1);
    assert.equal(opens.length, 5);
    assert.equal(scheduled.size, 0);
});

test('Samsung auto-sync uses live audio samples, corrects both directions, and rejects silence', () => {
    let now = 0, tick, spectrum, scheduled;
    const controls = {}, offsets = [];
    const el = () => ({ append() {}, appendChild() {}, classList: { toggle() {}, add() {} }, setAttribute() {},
        style: { setProperty() {} }, focus() {}, prepend() {}, isConnected: true, querySelector: el });
    const avplay = {
        setSoundAnalysisListener(f) { spectrum = f; }, unsetSoundAnalysisListener() {}, setSilentSubtitle() {},
        getTotalTrackInfo: () => [{ type: 'TEXT', index: 1 }], getCurrentStreamInfo: () => [],
        setSelectTrack() {}, getDuration: () => 600000, getState: () => 'PLAYING',
        setSubtitlePosition(n) { offsets.push(n); }
    };
    const window = { webapis: { avplay }, OndaSamsung: {}, OndaWatch: { ...require('../../desktop/watch.js'), find() {} } };
    const document = { querySelector: () => ({ ...el(), lastElementChild: el() }), getElementById: el };
    run('../tizen/player.js', vm.createContext({ window, document, localStorage: { getItem() {} },
        performance: { now: () => now }, setInterval(f) { tick = f; }, clearInterval() {}, setTimeout(fn, ms) { scheduled = ms; }, clearTimeout() {} }));
    const player = window.OndaSamsung.player;
    player.setup({ node: el, hide() {}, setModal() {}, closeModal() {}, focus() {}, modal: () => true,
        drawDialog: el, button(text, cls, key, action) { controls[key] = action; return el(); } });
    for (const offset of [1200, -800, null]) {
        now = 0;
        player.open({ onDemand: true });
        player.prepared();
        controls.tracks();
        controls.TEXT1();
        controls.tracks();
        controls.timing();
        controls['auto-sync']();
        const count = offsets.length;
        for (let bin = 0; bin < 300; ++bin) {
            const period = 24 + Math.floor(bin / 60) * 3;
            now = bin * 100;
            spectrum(Array(31).fill(offset != null && bin % period < 12 ? 40 : 0));
            if (bin % period < 12) { now += offset || 0; player.cue(100, 'Dialogue'); }
        }
        now = 31000;
        player.progress(now);
        tick();
        if (offset == null) assert.equal(offsets.length, count);
        else if (offset > 0) assert.equal(offsets.at(-1), -offset);
        else {
            player.cue(500, 'Next line');
            assert.equal(scheduled, -offset);
        }
        player.clear();
    }
});
