'use strict';

const assert = require('node:assert/strict');
const { once } = require('node:events');
const { createServer } = require('node:http');
const { test } = require('node:test');
const { probeChannel } = require('./probe.cjs');

function tsPackets(pid = 32) {
    const bytes = Buffer.alloc(188 * 4, 0x11);
    for (let index = 0; index < bytes.length; index += 188) {
        bytes.set([0x47, 0x40 | (pid >> 8), pid & 0xff, 0x10], index);
    }
    return bytes;
}

async function serve(t, handler) {
    const server = createServer(handler);
    t.after(() => {
        server.closeAllConnections();
        return new Promise(resolve => server.close(resolve));
    });
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    return `http://127.0.0.1:${server.address().port}`;
}

test('probes the newest non-gap HLS segment across redirects and extensionless variant nesting', async t => {
    const calls = [];
    let sampled = null;
    const base = await serve(t, (request, response) => {
        calls.push(request.url);
        if (request.url === '/entry') {
            response.writeHead(302, { Location: '/base/master' }).end();
        } else if (request.url === '/base/master') {
            response.end('#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100000\nlevels/low\n');
        } else if (request.url === '/base/levels/low') {
            response.end('#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=200000\n/alt/manifest\n');
        } else if (request.url === '/alt/manifest') {
            response.end('#EXTM3U\n#EXT-X-TARGETDURATION:7\n#EXTINF:6,\nold.ts\n#EXTINF:6,\nlive.ts\n#EXTINF:6,\n#EXT-X-GAP\ngap.ts\n');
        } else if (request.url === '/alt/live.ts') {
            sampled = request.headers;
            response.writeHead(200, { 'Content-Type': 'video/mp2t' }).end(tsPackets());
        } else {
            response.writeHead(404).end();
        }
    });
    const result = await probeChannel({ url: `${base}/entry`, headers: {
        'User-Agent': 'Authorized IPTV Client', Referer: 'https://provider.example/watch',
        Origin: 'https://provider.example/ignored', Authorization: 'secret', Cookie: 'session=secret'
    } }, AbortSignal.timeout(5000));

    assert.deepEqual(result, { status: 'up', reason: 'hls_segment', httpStatus: 200, bytes: 752 });
    assert.deepEqual(calls, ['/entry', '/base/master', '/base/levels/low', '/alt/manifest', '/alt/live.ts']);
    assert.equal(sampled['user-agent'], 'Authorized IPTV Client');
    assert.equal(sampled.referer, 'https://provider.example/watch');
    assert.equal(sampled.origin, 'https://provider.example');
    assert.equal(sampled.authorization, undefined);
    assert.equal(sampled.cookie, undefined);
});

test('probes a recent older segment when the newest returns a 404', async t => {
    const base = await serve(t, (request, response) => {
        if (request.url === '/live.m3u8') {
            response.end('#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:5,\nold.ts\n#EXTINF:5,\nrecent.ts\n');
        } else if (request.url === '/old.ts') {
            response.end(tsPackets());
        } else {
            response.writeHead(404).end();
        }
    });

    assert.equal((await probeChannel({ url: `${base}/live.m3u8` })).reason, 'hls_segment');
});

test('does not count an old cached segment when the most recent HLS entries are gaps', async t => {
    const base = await serve(t, (request, response) => {
        assert.equal(request.url, '/live.m3u8');
        response.end('#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:5,\nold.ts\n' +
            Array.from({ length: 4 }, (_, i) => `#EXTINF:5,\n#EXT-X-GAP\ngap${i}.ts\n`).join(''));
    });

    assert.equal((await probeChannel({ url: `${base}/live.m3u8` })).reason, 'hls_no_segment');
});

test('requests the exact HLS byte-range offset when a resource is reused', async t => {
    const ranges = [];
    const base = await serve(t, (request, response) => {
        if (request.url === '/live.m3u8') {
            response.end('#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:5,\n#EXT-X-BYTERANGE:752@128\nboth.ts\n' +
                '#EXTINF:5,\n#EXT-X-BYTERANGE:752\nboth.ts\n');
        } else {
            ranges.push(request.headers.range);
            response.writeHead(206, { 'Content-Range': 'bytes 880-1631/1632' }).end(tsPackets());
        }
    });

    const result = await probeChannel({ url: `${base}/live.m3u8` });
    assert.deepEqual(result, { status: 'up', reason: 'hls_segment', httpStatus: 206, bytes: 752 });
    assert.deepEqual(ranges, ['bytes=880-1631']);
});

test('samples a continuous TS GET and closes rather than waiting for stream completion', async t => {
    let close;
    const closed = new Promise(resolve => { close = resolve; });
    const base = await serve(t, (request, response) => {
        assert.equal(request.method, 'GET');
        response.once('close', close);
        response.write(tsPackets());
    });

    const result = await probeChannel({ url: `${base}/stream`, mimeType: 'application/x-mpegURL' });
    assert.deepEqual(result, { status: 'up', reason: 'mpeg_ts', httpStatus: 200, bytes: 752 });
    await closed;
});

test('recognizes progressive media and rejects HTML, null packets, fake variants and authentication failures', async t => {
    const mp4 = Buffer.alloc(512);
    mp4.writeUInt32BE(24, 0);
    mp4.write('ftypisom', 4);
    const webm = Buffer.alloc(512);
    webm.set([0x1a, 0x45, 0xdf, 0xa3]);
    const base = await serve(t, (request, response) => {
        const path = request.url.split('?')[0];
        if (path === '/one') response.end(mp4);
        else if (path === '/two') response.end(webm);
        else if (path === '/null.ts') response.end(tsPackets(0x1fff));
        else if (path === '/html.ts') response.writeHead(200, { 'Content-Type': 'video/mp2t' }).end('<!DOCTYPE html><html>Login required</html>');
        else if (path === '/variant.m3u8') response.end('#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=32\nraw.ts\n');
        else if (path === '/raw.ts') response.end(tsPackets());
        else response.writeHead(401).end('Access denied');
    });

    assert.equal((await probeChannel({ url: `${base}/one` })).reason, 'mp4');
    assert.equal((await probeChannel({ url: `${base}/two` })).reason, 'webm');
    assert.equal((await probeChannel({ url: `${base}/html.ts` })).reason, 'not_media');
    assert.equal((await probeChannel({ url: `${base}/null.ts` })).reason, 'not_media');
    assert.equal((await probeChannel({ url: `${base}/variant.m3u8` })).reason, 'invalid_manifest');
    assert.deepEqual(await probeChannel({ url: `${base}/denied?password=secret` }), {
        status: 'down', reason: 'authorization_required', httpStatus: 401, bytes: 0
    });
});

test('distinguishes deadlines, cancellations and unsupported protocols without disclosing input', async t => {
    const base = await serve(t, () => {});
    const controller = new AbortController();
    controller.abort(new Error('private cancellation detail'));

    assert.equal((await probeChannel({ url: `${base}/stall` }, AbortSignal.timeout(50))).reason, 'timeout');
    assert.deepEqual(await probeChannel({ url: `${base}/stall` }, controller.signal), {
        status: 'skipped', reason: 'cancelled', httpStatus: null, bytes: 0
    });
    assert.equal((await probeChannel({ url: 'udp://239.0.0.1:8080' })).reason, 'unsupported_protocol');
    assert.equal((await probeChannel({ url: 'http://user:secret@example.com/' })).reason, 'invalid_url');
});
