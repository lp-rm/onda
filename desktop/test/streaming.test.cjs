const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const source = readFileSync(join(__dirname, '..', 'streaming.js'), 'utf8');
const tvPlayback = readFileSync(join(__dirname, '..', '..', 'tv', 'src', 'playback.js'), 'utf8');
const turn = () => new Promise(resolve => setImmediate(resolve));

function mount(overrides) {
    const window = { location: new URL('onda://app/index.html'), setTimeout, clearTimeout, ...overrides };
    const context = vm.createContext({ window, URL, TextDecoder, AbortController });
    vm.runInContext(source, context);
    vm.runInContext(tvPlayback, context);
    return window;
}

class Video extends EventTarget {
    constructor() {
        super();
        this.src = '';
        this.plays = 0;
        this.pauses = 0;
    }
    play() {
        this.plays++;
        this.dispatchEvent(new Event('playing'));
        return Promise.resolve();
    }
    pause() { this.pauses++; }
    load() {}
    hasAttribute(name) { return name === 'src' && Boolean(this.src); }
    removeAttribute(name) { if (name === 'src') this.src = ''; }
}

test('HLS uses the broker URL and shares playback pause, resume and teardown', async () => {
    let engine;
    class Hls {
        static isSupported() { return true; }
        static Events = { MEDIA_ATTACHED: 'attached', MANIFEST_PARSED: 'parsed', ERROR: 'error' };

        constructor() {
            this.listeners = {};
            engine = this;
        }
        on(event, callback) { this.listeners[event] = callback; }
        attachMedia() { this.listeners.attached(); }
        loadSource(address) { this.address = address; }
        destroy() { this.destroyed = true; }
    }
    const channel = { url: 'https://provider.example/live.m3u8?password=test', headers: { 'User-Agent': 'TV' } };
    const released = [];
    const window = mount({
        Hls,
        ondaDesktopNetwork: {
            media(value) {
                assert.equal(value, channel);
                return Promise.resolve('onda://app/media/secret-token/stream.m3u8');
            },
            releaseMedia(url) { released.push(url); }
        }
    });
    const video = new Video();
    const states = [];
    const playback = window.OndaPlayback.create({ video, onState: value => states.push(value), onError: assert.fail });

    playback.play(channel);
    await turn();
    assert.match(engine.address, /^onda:\/\/app\/media\//);
    assert.equal(video.plays, 0);
    engine.listeners.parsed();
    playback.pause();
    playback.resume();
    assert.equal(video.plays, 2);
    playback.stop();
    await turn();

    assert.equal(engine.destroyed, true);
    assert.deepEqual(states, ['loading', 'playing', 'paused', 'loading', 'playing', 'idle']);
    assert.deepEqual(released, [engine.address]);
});

test('invalid HLS refreshes are distinguished from network failures without exposing provider URLs', async t => {
    let report;
    class Hls {
        static isSupported() { return true; }
        static Events = { ERROR: 'error' };
        static ErrorTypes = { NETWORK_ERROR: 'network' };
        on(event, callback) { if (event === 'error') report = callback; }
        attachMedia() {}
        destroy() {}
    }
    const window = mount({ Hls, ondaDesktopNetwork: { media: () => '/media/token/stream.m3u8' } });
    const errors = [];
    const video = new Video();
    const playback = window.OndaPlayback.create({ video, onError: message => errors.push(message) });
    t.after(() => playback.stop());
    playback.play({ url: 'https://provider.example/live.m3u8' });
    await turn();
    video.dispatchEvent(new Event('playing'));
    report(null, { type: 'network', fatal: true, details: 'levelParsingError', reason: 'https://provider.example/private' });
    assert.equal(errors.length, 1);
    assert.match(errors[0], /playlist/i);
    assert.doesNotMatch(errors[0], /unreachable|provider.example/);
});

test('stream signatures select MPEG-TS for an extensionless IPTV channel', async () => {
    const player = { on() {}, attachMediaElement() {}, load() {}, destroy() {} };
    let input;
    const samples = new Uint8Array(640);
    [0, 188, 376].forEach(offset => { samples[offset] = 0x47; });
    const window = mount({
        mpegts: {
            getFeatureList: () => ({ mseLivePlayback: true }),
            createPlayer(data) { input = data; return player; },
            Events: { ERROR: 'error' }
        },
        ondaDesktopNetwork: { media: async () => '/media/token/stream' },
        fetch: async (url, options) => {
            assert.match(url, /^onda:\/\/app\/media\//);
            assert.equal(options.headers.Range, 'bytes=0-1023');
            return new Response(samples, { headers: { 'Content-Type': 'application/octet-stream' } });
        }
    });
    const video = new Video();
    const playback = window.OndaPlayback.create({ video, onError: assert.fail });

    playback.play({ url: 'https://provider.example/live/account/password/123' });
    await turn();

    assert.equal(input.type, 'mpegts');
    assert.equal(input.isLive, true);
    assert.equal(input.url, 'onda://app/media/token/stream');
    assert.equal(video.plays, 1);
    playback.stop();
});

test('rapid retune ignores a stale broker reply while the new native channel plays', async () => {
    let resolveOld;
    const released = [];
    const window = mount({
        ondaDesktopNetwork: {
            media(channel) {
                if (channel.url.endsWith('/one.mp4')) return new Promise(resolve => { resolveOld = resolve; });
                return Promise.resolve('/media/new/stream.webm');
            },
            releaseMedia(url) { released.push(url); }
        }
    });
    const video = new Video();
    const playback = window.OndaPlayback.create({ video, onError: assert.fail });

    playback.play({ url: 'https://provider.example/one.mp4' });
    await turn();
    playback.play({ url: 'https://provider.example/two.webm' });
    await turn();
    resolveOld('onda://app/media/old/stream.mp4');
    await turn();

    assert.equal(video.src, 'onda://app/media/new/stream.webm');
    assert.equal(video.plays, 1);
    playback.stop();
    await turn();
    assert.deepEqual(released, ['onda://app/media/old/stream.mp4', 'onda://app/media/new/stream.webm']);
});

function fakeClock() {
    const timers = new Map();
    return {
        setTimeout(callback, delay) { timers.set(callback, delay); return callback; },
        clearTimeout(callback) { timers.delete(callback); },
        async advance(delay) {
            const [callback, next] = [...timers].sort((a, b) => a[1] - b[1])[0] || [];
            assert.equal(next, delay);
            timers.delete(callback);
            callback();
            await turn();
        },
        pending: () => timers.size
    };
}

test('three transient startup retries use increasing delays before reporting failure', async () => {
    const clock = fakeClock();
    let attempts = 0;
    const errors = [];
    const window = mount({ ...clock, ondaDesktopNetwork: {
        async media() { attempts++; throw new Error('test network failure'); }
    } });
    const playback = window.OndaPlayback.create({ video: new Video(), onError: message => errors.push(message) });
    playback.play({ url: 'https://provider.example/live.ts' });
    await turn();
    for (const delay of [1000, 2000, 4000]) {
        assert.deepEqual(errors, []);
        await clock.advance(delay);
    }
    assert.equal(attempts, 4);
    assert.equal(errors.length, 1);
    assert.equal(clock.pending(), 0);
});

test('stalled startup retries, retuning cancels a pending retry, and established playback never loops', async () => {
    const clock = fakeClock();
    const video = new Video();
    const errors = [];
    const window = mount({ ...clock, ondaDesktopNetwork: {
        media(channel) { return channel.url.endsWith('first') ? new Promise(() => {}) : '/media/new/stream.mp4'; }
    } });
    const playback = window.OndaPlayback.create({ video, onError: message => errors.push(message) });
    playback.play({ url: 'https://provider.example/first' });
    await turn();
    await clock.advance(22000);
    assert.equal(clock.pending(), 2);
    playback.play({ url: 'https://provider.example/second.mp4' });
    await turn();
    assert.deepEqual(errors, []);
    assert.equal(video.plays, 1);
    assert.equal(clock.pending(), 0);
    video.error = { code: 2 };
    video.dispatchEvent(new Event('error'));
    assert.equal(errors.length, 1);
    assert.equal(clock.pending(), 0);
});

test('provider authentication failures stop immediately, forbidden gets one retry, and server errors can recover', async () => {
    const clock = fakeClock();
    const failures = [401, 403, 403, 503, -1];
    const releases = [];
    const errors = [];
    const ts = {
        Events: { ERROR: 'error' }, ErrorTypes: { NETWORK_ERROR: 'network' },
        getFeatureList: () => ({ mseLivePlayback: true }),
        createPlayer() {
            return {
                on(_, callback) { this.error = callback; },
                attachMediaElement() {}, destroy() {},
                load() { if (failures.length) this.error('network', null, { code: failures.shift() }); }
            };
        }
    };
    const window = mount({
        ...clock, mpegts: ts,
        ondaDesktopNetwork: { media: () => '/media/token/stream.ts', releaseMedia: src => releases.push(src) }
    });
    const video = new Video();
    const playback = window.OndaPlayback.create({ video, onError: message => errors.push(message) });
    const channel = { url: 'https://provider.example/live.ts' };
    playback.play(channel);
    await turn();
    assert.equal(errors.length, 1);
    assert.equal(clock.pending(), 0);
    playback.play(channel);
    await turn();
    assert.equal(errors.length, 1);
    await clock.advance(2500);
    assert.equal(errors.length, 2);
    assert.equal(clock.pending(), 0);
    playback.play(channel);
    await turn();
    await clock.advance(1000);
    await clock.advance(2000);
    assert.equal(video.plays, 1);
    assert.equal(clock.pending(), 0);
    playback.stop();
    await turn();
    assert.equal(releases.length, 6);
});

test('completed on-demand movies stay available for replay without a live disconnect error', async () => {
    const window = mount({ ondaDesktopNetwork: { media: () => '/media/token/stream.mp4' } });
    const video = new Video();
    const states = [];
    const playback = window.OndaPlayback.create({ video, onState: state => states.push(state), onError: assert.fail });
    playback.play({ url: 'https://provider.example/movie.mp4', onDemand: true });
    await turn();
    video.dispatchEvent(new Event('ended'));
    assert.equal(states.at(-1), 'paused');
    playback.resume();
    assert.equal(video.plays, 2);
    assert.equal(states.at(-1), 'playing');
    playback.stop();
});
