const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

function load(file, window, additions = {}) {
    const source = fs.readFileSync(path.join(__dirname, '..', 'src', file), 'utf8');
    vm.runInNewContext(source, { window, URL, Promise, Date, ...additions }, { filename: file });
}

test('channel search matches partial words across names and groups in lineup order', () => {
    const window = {};
    load('data.js', window);
    const channels = [
        { id: 'cinema', name: 'Ciné—Top', group: 'PT | Filmes' },
        { id: 'sports', name: 'PT: Sport TV 2', group: 'Desporto' },
        { id: 'cinema-hd', name: 'Ciné HD Top+', group: 'PT | Filmes' },
        { id: 'cinema-kids', name: 'Ciné Kids', group: 'PT | Filmes' }
    ];
    const search = window.OndaData.searchChannels;
    const numbers = { cinema: 4, sports: 1, 'cinema-hd': 2, 'cinema-kids': 3 };

    assert.deepEqual(search(channels, '  film / TOP, cine  '), [channels[0], channels[2]]);
    assert.deepEqual(search(channels, 'desp SPORT'), [channels[1]]);
    assert.deepEqual(search(channels, 'sport missing'), []);
    assert.deepEqual(search(channels, '2', numbers), [channels[1], channels[2]]);
    assert.deepEqual(search(channels, '2'), [channels[1]]);
    assert.deepEqual(search(channels, '+'), [channels[2]]);
    assert.equal(search(channels, '   '), channels);
});

test('Xtream requests HLS, filters on-demand channels, derives XMLTV, and keeps account identity', async () => {
    const calls = [];
    const window = {
        ondaWebOsRequest(url) {
            calls.push(url);
            return Promise.resolve({ url, text: `#EXTM3U x-tvg-url="https://other.example/guide.xml"
#EXTINF:-1 tvg-id="example" group-title="City, News",City News
./live/user/pass/12
#EXTINF:-1,Film
./movie/user/pass/13.mp4
#EXTINF:-1,Series
./series/user/pass/14.mp4` });
        }
    };
    load('data.js', window);
    const first = await window.OndaData.importXtream('EXAMPLE.com:8443/provider/player_api.php', ' user&+ ', 'old?#');
    const second = await window.OndaData.importXtream('https://example.com:8443/provider/', 'user&+', 'new');

    assert.equal(calls[0], 'https://example.com:8443/provider/get.php?username=user%26%2B&password=old%3F%23&type=m3u_plus&output=m3u8');
    assert.equal(first.guideUrl, 'https://example.com:8443/provider/xmltv.php?username=user%26%2B&password=old%3F%23');
    assert.equal(first.channels.length, 1);
    assert.equal(first.channels[0].group, 'City, News');
    assert.equal(first.channels[0].tvgId, 'example');
    assert.equal(first.channels[0].mimeType, 'application/vnd.apple.mpegurl');
    assert.equal(first.id, second.id);
    assert.equal(first.channels[0].id, second.channels[0].id);
    assert.doesNotMatch(first.id, /user|old|example/);
});

test('M3U resolves metadata and stream URLs against the final server location', async () => {
    class Request {
        open(method, url) { assert.equal(method, 'GET'); assert.equal(url, 'https://example.com/start.m3u'); }
        send() {
            this.status = 200;
            this.responseURL = 'https://example.net/final/start.m3u';
            this.responseText = `\uFEFF#EXTM3U url-tvg="guide.xml"
#EXTINF:-1 tvg-logo="logos/a,b.png" tvg-name="TV A", Channel A
#EXTGRP:Local
#EXTVLCOPT:http-user-agent=Default
player.m3u8?ticket=a+b%7Cc|User-Agent=TV+Player%2B1&Cookie=hidden`;
            this.onload();
        }
    }
    const window = {};
    load('data.js', window, { XMLHttpRequest: Request });
    const result = await window.OndaData.importM3u('https://example.com/start.m3u');
    const channel = result.channels[0];

    assert.equal(result.guideUrl, 'https://example.net/final/guide.xml');
    assert.equal(channel.url, 'https://example.net/final/player.m3u8?ticket=a+b%7Cc');
    assert.equal(channel.logo, 'https://example.net/final/logos/a,b.png');
    assert.equal(channel.name, 'Channel A');
    assert.equal(channel.group, 'Local');
    assert.equal(channel.headers['User-Agent'], 'TV Player+1');
    assert.deepEqual(Object.keys(channel.headers), ['User-Agent']);
});

test('Xtream uses TS if the server rejects HLS output and does not echo the URL', async () => {
    const calls = [];
    const window = {
        ondaWebOsRequest(url) {
            calls.push(url);
            if (url.endsWith('output=m3u8')) return Promise.reject(Object.assign(new Error('Unsupported format'), { status: 400 }));
            return Promise.resolve({ url, text: '#EXTM3U\n#EXTINF:-1,Live\nhttps://example.com/live.ts' });
        }
    };
    load('data.js', window);
    const result = await window.OndaData.importXtream('https://example.com', 'person', 'secret');

    assert.equal(calls.length, 2);
    assert.match(calls[1], /output=ts$/);
    assert.equal(result.channels[0].mimeType, null);
    await assert.rejects(window.OndaData.importXtream('https://admin:secret@example.com', 'person', 'secret'),
        error => !error.message.includes('secret'));
});

test('Tizen transport handles XHR network failures but preserves HTTP rejections', async () => {
    let status = 0;
    let useErrorEvent = false;
    class Request {
        open() {}
        send() {
            this.status = status;
            if (useErrorEvent) this.onerror();
            else this.onload();
        }
    }
    const calls = [];
    const window = {
        ondaTizenRequest(url) {
            calls.push(url);
            return Promise.resolve({ url, text: '#EXTM3U\n#EXTINF:-1,Live\nhttps://example.com/live.m3u8' });
        }
    };
    load('data.js', window, { XMLHttpRequest: Request });
    const url = 'https://example.com/channels.m3u';
    assert.equal((await window.OndaData.importM3u(url)).channels[0].name, 'Live');
    useErrorEvent = true;
    assert.equal((await window.OndaData.importM3u(url)).channels[0].name, 'Live');
    assert.deepEqual(calls, [url, url]);

    status = 403;
    useErrorEvent = false;
    await assert.rejects(window.OndaData.importM3u(url), /denied access/);
    assert.deepEqual(calls, [url, url]);
});

test('AVPlay switches channels, ignores stale preparation, and closes the active player', () => {
    const events = [];
    const callbacks = [];
    let listener;
    let avState = 'NONE';
    const avplay = {
        open() { avState = 'IDLE'; },
        setDisplayRect(...values) { assert.deepEqual(values, [0, 0, 1920, 1080]); },
        setDisplayMethod() {},
        setListener(value) { listener = value; },
        prepareAsync(success) { callbacks.push(success); },
        play() { avState = 'PLAYING'; },
        pause() { avState = 'PAUSED'; },
        getState() { return avState; },
        stop() { avState = 'IDLE'; },
        close() { avState = 'NONE'; }
    };
    const window = { webapis: { avplay }, setTimeout, clearTimeout };
    load('playback.js', window);
    const player = window.OndaPlayback.create({
        video: { hasAttribute: () => false }, object: {},
        onState(state) { events.push(state); },
        onError(message) { assert.fail(message); }
    });

    player.play({ url: 'https://example.com/one.m3u8' });
    player.play({ url: 'https://example.com/two.m3u8' });
    callbacks[0]();
    assert.equal(avState, 'IDLE');
    callbacks[1]();
    listener.oncurrentplaytime();
    player.pause();
    player.resume();
    player.stop();
    assert.equal(avState, 'NONE');
    assert.deepEqual(events, ['loading', 'playing', 'paused', 'loading', 'playing', 'idle']);
});
