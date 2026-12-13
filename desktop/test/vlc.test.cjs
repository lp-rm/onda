const test = require('node:test');
const assert = require('node:assert/strict');
const { existsSync, readFileSync } = require('node:fs');
const { once } = require('node:events');
const { join } = require('node:path');
const http = require('node:http');
const vm = require('node:vm');

const app = join(__dirname, '../../build/desktop/app');
const native = join(app, '../vlc', process.arch, 'onda-player.exe');
const built = process.platform === 'win32' && existsSync(native) && existsSync(join(app, 'vlc-host.cjs'));

test('native player decodes changing frames and releases the previous channel on retune',
    { skip: built ? false : 'Build the Windows app first', timeout: 25000 }, async t => {
        const { createVlc } = require(join(app, 'vlc-host.cjs'));
        const host = createVlc();
        const video = Buffer.concat([Buffer.from('YUV4MPEG2 W160 H96 F25:1 Ip A1:1 C420jpeg\n'),
            ...Array.from({ length: 80 }, (_, i) => Buffer.concat([
                Buffer.from('FRAME\n'), Buffer.alloc(160 * 96, 32 + i), Buffer.alloc(160 * 48, 128)
            ]))]);
        const server = http.createServer((req, res) => {
            res.writeHead(200, { 'Content-Type': 'video/x-yuv4mpeg' });
            res.end(video);
        });
        t.after(() => { host.stop(); server.close(); });
        server.listen(0, '127.0.0.1');
        await once(server, 'listening');
        const channel = { url: 'http://127.0.0.1:' + server.address().port + '/sample.y4m' };
        const open = () => host.start(channel, { volume: 0 });
        const frames = id => host.frames(new Request('https://local/frames/' + id), '/frames/' + id);
        const first = open();
        const active = open();
        host.control(first, 'stop');
        assert.equal(frames(first).status, 404);
        const response = frames(active);
        assert.equal(response.status, 200);
        assert.equal(frames(active).status, 404);
        const samples = new Set();
        const window = {
            ondaVlc: { start: async () => active, control: host.control },
            OndaDesktopPlayer: { nativeSettings: () => ({}), updateNative() {} }
        };
        let resolve;
        const result = new Promise(done => { resolve = done; });
        const context = vm.createContext({
            window, AbortController, setTimeout, clearTimeout, TextDecoder, performance,
            fetch: async () => response, MediaStream: class { constructor([track]) { this.getVideoTracks = () => [track]; } },
            VideoFrame: class {
                constructor(data, format) { this.sample = data[0]; this.format = format; }
                close() {}
            },
            MediaStreamTrackGenerator: class {
                writable = new WritableStream({
                    write(frame) {
                        samples.add(frame.sample);
                        if (samples.size === 3) resolve(frame.format);
                    }
                });
                stop() {}
            }
        });
        vm.runInContext(readFileSync(join(__dirname, '../vlc.js'), 'utf8'), context);
        const element = {};
        const playback = window.OndaVlc.open(element, channel, { ready() {}, error: resolve });
        t.after(() => playback.stop());
        const frame = await result;
        assert.equal(frame.format, 'I420');
        assert.equal(frame.codedWidth, 160);
        assert.ok(playback.isReady());
        playback.stop();
        assert.equal(element.srcObject, null);
    });
