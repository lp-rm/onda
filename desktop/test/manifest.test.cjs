const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const { once } = require('node:events');
const { createMediaProxy } = require('../host-network.cjs');

test('live HLS keeps overlapping segment URLs stable when the provider rotates directories', async t => {
    let start = 10;
    let folder = 'early';
    let leaf = 'part';
    let skipped = 0;
    const server = http.createServer((request, response) => {
        if (request.url.endsWith('.m3u8')) {
            response.setHeader('Content-Type', 'application/vnd.apple.mpegurl');
            if (request.url === '/master.m3u8') {
                response.end('#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2000000\nlive.m3u8\n' +
                    '#EXT-X-STREAM-INF:BANDWIDTH=1000000\nlow.m3u8\n');
                return;
            }
            const variant = request.url.slice(1, -5);
            response.end('#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXT-X-MEDIA-SEQUENCE:' + start + '\n' +
                (skipped ? '#EXT-X-SKIP:SKIPPED-SEGMENTS=' + skipped + '\n' : '') +
                [start + skipped, start + skipped + 1].map(n => '#EXTINF:10,\n/' + variant + '/' + folder + '/' + leaf + n + '.ts\n').join(''));
        } else response.end(request.url);
    });
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    const proxy = createMediaProxy('onda-app://local');
    t.after(() => { proxy.stop(); server.close(); });
    const root = proxy.open({ url: 'http://127.0.0.1:' + server.address().port + '/master.m3u8' });
    async function read(url) {
        const response = await proxy.handle(new Request(url), new URL(url));
        assert.equal(response.status, 200);
        return response.text();
    }
    const links = async url => (await read(url)).split('\n').filter(line => line && !line.startsWith('#'));
    const [live, low] = await links(root);
    const first = await links(live);
    assert.equal(await read(first[1]), '/live/early/part11.ts');
    start++;
    folder = 'late';
    const next = await links(live);
    assert.equal(next[0], first[1]);
    assert.notEqual(next[0], next[1]);
    assert.notEqual((await links(low))[0], next[0]);
    assert.equal(await read(first[1]), '/live/late/part11.ts');
    assert.equal(await read(next[1]), '/live/late/part12.ts');

    skipped = 1;
    assert.equal((await links(live))[0], next[1]);
    leaf = 'other';
    assert.notEqual((await links(live))[0], next[1]);
});
