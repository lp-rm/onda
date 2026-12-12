'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const test = require('node:test');
const { setTimeout: wait } = require('node:timers/promises');
const { loadSource, SourceFailure } = require('./source.cjs');

async function fixture(t, text) {
    const directory = await fs.mkdtemp(path.join(os.tmpdir(), 'onda-uptime-'));
    const file = path.join(directory, 'fixture.txt');
    await fs.writeFile(file, text);
    t.after(async () => {
        await fs.unlink(file);
        await fs.rmdir(directory);
    });
    return file;
}

test('loads a local playlist afresh and requires absolute stream URLs', async (t) => {
    const playlistFile = await fixture(t, [
        '\uFEFF#EXTM3U', '#EXTINF:-1,Relative', 'relative.ts', '#EXTINF:-1,Schemeless', '//radio.example.test/radio.ts',
        '#EXTINF:-1,Absolute', 'https://radio.example.test/radio.ts', ''
    ].join('\r\n'));
    const source = await loadSource({ playlistFile });
    const first = await source.load();
    assert.equal(first.channels.length, 1);
    assert.equal(first.channels[0].name, 'Absolute');
    assert.equal((await source.load()).channels[0].id, first.channels[0].id);
    await fs.writeFile(playlistFile, '#EXTM3U\nhttps://radio.example.test/second.ts\n');
    const second = await source.load();
    assert.equal(second.channels[0].name, 'second.ts');
});

test('retains UTF-16LE credential password spaces, redacts its label, and retries Xtream TS output', async (t) => {
    const credentialsFile = await fixture(t, Buffer.from(
        '\uFEFFhttps://provider.example.test/panel/\r\n account \r\n  fictional&password  \r\n', 'utf16le'
    ));
    const requests = [];
    t.mock.method(globalThis, 'fetch', async (address) => {
        requests.push(address);
        if (address.searchParams.get('output') === 'm3u8') return new Response(null, { status: 415 });
        return new Response([
            '#EXTM3U', '#EXTINF:-1 group-title="Group fictional&password",Test Channel',
            'https://provider.example.test/panel/live/test/fictional/1.ts',
            'https://provider.example.test/panel/movie/test/fictional/1.mp4'
        ].join('\n'));
    });

    const source = await loadSource({ credentialsFile });
    const { channels } = await source.load();
    assert.deepEqual(requests.map((request) => request.searchParams.get('output')), ['m3u8', 'ts']);
    assert.equal(requests[1].searchParams.get('username'), 'account');
    assert.equal(requests[1].searchParams.get('password'), '  fictional&password  ');
    assert.equal(channels.length, 1);
    assert.equal(channels[0].name, 'Test Channel');
    assert.equal(channels[0].group, '[redacted]');
});

test('resolves playlist entries against the final URL after validated redirects', async (t) => {
    const urlFile = await fixture(t, Buffer.from(
        '\uFEFFhttps://provider.example.test/list?token=fictional\r\n', 'utf16le'
    ).swap16());
    t.mock.method(globalThis, 'fetch', async (address, options) => {
        assert.equal(options.redirect, 'manual');
        assert.ok(options.signal instanceof AbortSignal);
        if (address.pathname === '/list') return new Response(null, { status: 301, headers: { Location: '/folder/channels.m3u' } });
        return new Response('#EXTM3U\n#EXTINF:-1,Test\nlive.m3u8\n');
    });

    const source = await loadSource({ urlFile });
    const { channels } = await source.load();
    assert.equal(channels[0].url, 'https://provider.example.test/folder/live.m3u8');
});

test('reports status without secret response text and honours cancellation', async (t) => {
    const urlFile = await fixture(t, 'https://provider.example.test/list?token=fictional\n');
    t.mock.method(globalThis, 'fetch', async () => new Response('fictional', { status: 403 }));
    const source = await loadSource({ urlFile });
    await assert.rejects(source.load(), (failure) => failure instanceof SourceFailure
        && failure.reason === 'source_http' && failure.httpStatus === 403 && !failure.message.includes('fictional'));

    const controller = new AbortController();
    controller.abort();
    await assert.rejects(source.load(controller.signal), { reason: 'source_aborted', httpStatus: null });
});

test('distinguishes caller timeouts and rejects non-web redirect targets', async (t) => {
    const urlFile = await fixture(t, 'https://provider.example.test/list\n');
    const fetch = t.mock.method(globalThis, 'fetch', async (address, options) => {
        await wait(500, null, { signal: options.signal });
        return new Response('unused');
    });
    const source = await loadSource({ urlFile });
    await assert.rejects(source.load(AbortSignal.timeout(25)), { reason: 'source_timeout', httpStatus: null });
    fetch.mock.mockImplementation(() => new Response(null, { status: 302, headers: { Location: 'file:///unread.txt' } }));
    const previousCalls = fetch.mock.callCount();
    await assert.rejects(source.load(), { reason: 'source_network', httpStatus: null });
    assert.equal(fetch.mock.callCount() - previousCalls, 1);
});

test('cancels an oversized provider response while streaming', async (t) => {
    const urlFile = await fixture(t, 'https://provider.example.test/list\n');
    const chunk = new Uint8Array(1024 * 1024);
    let cancelled = false;
    t.mock.method(globalThis, 'fetch', async () => {
        return new Response(new ReadableStream({
            pull(controller) { controller.enqueue(chunk); },
            cancel() { cancelled = true; }
        }));
    });
    const source = await loadSource({ urlFile });
    await assert.rejects(source.load(), { reason: 'source_too_large', httpStatus: null });
    assert.equal(cancelled, true);
});
