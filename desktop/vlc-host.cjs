'use strict';

const { spawn } = require('node:child_process');
const { randomUUID } = require('node:crypto');
const { existsSync } = require('node:fs');
const { join } = require('node:path');
const { Readable } = require('node:stream');
const { channelHeaders, webAddress } = require('./host-network.cjs');

const runtime = __dirname.endsWith('.asar') ? join(__dirname, '..', 'vlc') :
    join(__dirname, '..', 'vlc', process.arch);
const executable = join(runtime, 'onda-player.exe');
const available = existsSync(executable);

function volume(value) {
    return Number.isFinite(value) ? Math.round(100 * Math.max(0, Math.min(1, value))) : 100;
}

function createVlc() {
    let current;

    function stop(id) {
        if (!current || (id && id !== current.id)) return;
        const { child } = current;
        current = null;
        child.stdin.end();
        child.stdout.destroy();
        if (child.exitCode === null) child.kill();
    }

    function start(channel, settings) {
        if (!available) throw new Error('Missing libVLC');
        const address = webAddress(channel.url);
        const headers = channelHeaders(channel, address);
        const id = randomUUID();
        stop();
        const child = spawn(executable, [], {
            cwd: runtime, windowsHide: true, stdio: ['pipe', 'pipe', 'ignore'],
            env: { ...process.env, VLC_PLUGIN_PATH: join(runtime, 'plugins') }
        });
        current = { id, child, connected: false };
        child.on('error', () => stop(id));
        child.stdin.on('error', () => stop(id));
        child.stdout.on('error', () => stop(id));
        // Never put addresses, login details or provider headers on a process command line.
        child.stdin.write([address.href, headers['User-Agent'], headers.Referer || '',
            volume(settings.volume) + ' ' + Number(settings.background !== false) + ' ' + Number(!!channel.onDemand), ''].join('\n'));
        return id;
    }

    function control(id, action, value) {
        if (!current || current.id !== id) return;
        let number;
        if (action === 'stop') return stop(id);
        if (action === 'volume') number = volume(value);
        else if (action === 'seek' && Number.isFinite(value) && value >= 0) number = Math.round(value * 1000);
        else if (action === 'pause') number = value ? 1 : 0;
        else if (action === 'delay' && Number.isInteger(value) && Math.abs(value) <= 30000) number = value;
        else if (action === 'survey' && Number.isInteger(value) && value >= 0 && value <= 2147483647) number = value;
        else if ((action === 'audio' || action === 'subtitle') && /^(-1|\d{1,9})$/.test(value)) number = Number(value);
        if (Number.isSafeInteger(number)) current.child.stdin.write(action + ' ' + number + '\n');
    }

    function frames(request, path) {
        if (request.method !== 'GET' || !current || current.connected || path !== '/frames/' + current.id)
            return new Response(null, { status: 404 });
        current.connected = true;
        const { child, id } = current;
        request.signal.addEventListener('abort', () => stop(id), { once: true });
        return new Response(Readable.toWeb(child.stdout, {
            strategy: { highWaterMark: 256 * 1024, size: chunk => chunk.byteLength }
        }), { headers: { 'Content-Type': 'application/octet-stream', 'Cache-Control': 'no-store',
            'X-Content-Type-Options': 'nosniff', 'Content-Security-Policy': "default-src 'none'; sandbox" } });
    }
    return { start, control, frames, stop, available };
}

module.exports = { createVlc };
