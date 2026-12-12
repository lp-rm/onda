'use strict';

const { mkdir, mkdtemp } = require('node:fs/promises');
const { join, resolve } = require('node:path');
const { setTimeout: wait } = require('node:timers/promises');
const { parseArgs } = require('node:util');
const { loadSource, SourceFailure } = require('./source.cjs');
const { probeChannel } = require('./probe.cjs');
const { createReport } = require('./report.cjs');

const defaultChannels = ['PT: SIC', 'PT: Sport TV 1', 'PT: Da Zone 1', 'PT: TV Cine TOP', 'PT: Benfica TV'];

const help = `Onda Live uptime monitor

Usage: node tools/uptime/run.cjs <source> [options]

Source (choose one):
  --credentials-file PATH  Xtream server, username, and password on three lines
  --playlist-file PATH     Local M3U file with absolute HTTP(S) stream URLs
  --url-file PATH          Text file containing one HTTP(S) playlist URL

Options:
  --hours HOURS            Run duration, default 3 (accepts fractions)
  --interval SECONDS       Time between round starts, default 60
  --timeout SECONDS        Deadline per playlist or channel check, default 8
  --max-channels COUNT     Limit channel checks, default 5 (0 for playlist only)
  --channel TEXT           Override the default list with a name match. May be repeated.
  --help                   Show this help

Default channels: ${defaultChannels.join(', ')}
Reports appear under build/uptime. Press Enter to stop and write a summary.`;

function settings(args) {
    const { values } = parseArgs({ args, options: {
        'credentials-file': { type: 'string' },
        'playlist-file': { type: 'string' },
        'url-file': { type: 'string' },
        hours: { type: 'string', default: '3' },
        interval: { type: 'string', default: '60' },
        timeout: { type: 'string', default: '8' },
        'max-channels': { type: 'string', default: '5' },
        channel: { type: 'string', multiple: true, default: [] },
        help: { type: 'boolean' },
    } });
    if (values.help) return null;

    function milliseconds(value, unit, option) {
        const ms = Math.round(Number(value) * unit);
        if (!Number.isSafeInteger(ms) || ms < 1000 || ms > 2_147_483_647) {
            throw new Error(`--${option} must represent at least one second and at most 24.8 days.`);
        }
        return ms;
    }

    const maxChannels = Number(values['max-channels']);
    if (!values['max-channels'].trim() || !Number.isSafeInteger(maxChannels) || maxChannels < 0) {
        throw new Error('--max-channels must be a non-negative integer.');
    }
    const matches = values.channel.map(value => value.trim().toLowerCase());
    if (matches.some(value => !value) || (matches.length > 0 && maxChannels === 0)) {
        throw new Error('--channel needs a nonempty name and at least one channel to sample.');
    }
    return {
        credentialsFile: values['credentials-file'], playlistFile: values['playlist-file'], urlFile: values['url-file'],
        durationMs: milliseconds(values.hours, 3600000, 'hours'),
        intervalMs: milliseconds(values.interval, 1000, 'interval'),
        timeoutMs: milliseconds(values.timeout, 1000, 'timeout'),
        maxChannels, matches,
    };
}

function nameKey(name) {
    return name.trim().toLowerCase().replace(/\s+/g, ' ');
}

function selectChannels(channels, { maxChannels, matches }) {
    if (!matches.length) {
        return defaultChannels.slice(0, maxChannels).map(name => {
            const id = nameKey(name);
            const channel = channels.find(channel => nameKey(channel.name) === id);
            return { id, name: channel?.name ?? name, group: channel?.group ?? '' };
        });
    }
    const pool = channels.filter(channel => matches.some(text => channel.name.toLowerCase().includes(text)));
    if (pool.length <= maxChannels) return pool;
    // Keep the sample fixed for the run and spread its picks across the lineup.
    return Array.from({ length: maxChannels }, (_, index) => pool[Math.floor((index + .5) * pool.length / maxChannels)]);
}

function unattempted(reason) {
    return { status: 'skipped', reason, httpStatus: null, bytes: 0 };
}

async function monitor(options) {
    const source = await loadSource(options);
    const parent = resolve(__dirname, '..', '..', 'build', 'uptime');
    await mkdir(parent, { recursive: true });
    const startedAt = new Date();
    const directory = await mkdtemp(join(parent, startedAt.toISOString().replace(/[:.]/g, '-') + '-'));
    const report = await createReport(directory, {
        startedAt, durationMs: options.durationMs, intervalMs: options.intervalMs,
    });
    const controller = new AbortController();
    const { signal } = controller;
    const started = performance.now();
    const deadline = started + options.durationMs;
    const timer = setTimeout(() => controller.abort(), options.durationMs);
    let stopped = false;
    let rounds = 0;
    let slot = 0;
    let tracked;
    let available = new Map();
    let unmatched = false;
    const sourceKey = options.matches.length ? channel => channel.id : channel => nameKey(channel.name);

    function interrupt() {
        stopped = true;
        controller.abort();
    }

    function requestSignal() {
        return AbortSignal.any([signal, AbortSignal.timeout(options.timeoutMs)]);
    }

    function onInput(chunk) {
        if (/[\r\n]/.test(String(chunk))) interrupt();
    }

    const interactive = process.stdin.isTTY;
    process.once('SIGINT', interrupt);
    process.once('SIGTERM', interrupt);
    if (interactive) process.stdin.on('data', onInput);
    console.log(`Report folder: ${directory}`);
    console.log('Checking the playlist and sampled channels.' + (interactive ? ' Press Enter to finish early.' : ''));

    try {
        while (!signal.aborted) {
            const due = Math.min(started + slot * options.intervalMs, deadline);
            const remaining = due - performance.now();
            if (remaining > 0) {
                try { await wait(Math.ceil(remaining), undefined, { signal }); }
                catch (error) { if (error.name !== 'AbortError') throw error; }
            }
            if (signal.aborted || performance.now() >= deadline) break;
            slot = Math.max(slot, Math.floor((performance.now() - started) / options.intervalMs));
            rounds++;

            const playlistAt = new Date();
            const playlistStart = performance.now();
            let playlist;
            let channels;
            try {
                ({ channels } = await source.load(signal));
                playlist = { status: 'up', reason: 'playlist_loaded', httpStatus: null, bytes: 0 };
            } catch (error) {
                if (!(error instanceof SourceFailure)) throw error;
                playlist = signal.aborted ? unattempted('run_ended') : {
                    status: 'down', reason: error.reason, httpStatus: error.httpStatus, bytes: 0,
                };
            }
            await report.record({
                at: playlistAt, target: 'playlist', id: 'playlist', name: 'Playlist', group: '',
                ...playlist, latencyMs: Math.round(performance.now() - playlistStart),
            });

            if (channels) {
                const firstLineup = !tracked;
                if (firstLineup) {
                    tracked = selectChannels(channels, options).map((channel, index) => ({
                        sourceId: channel.id, id: `channel-${index + 1}`, name: channel.name, group: channel.group,
                    }));
                    if (options.matches.length && tracked.length === 0) {
                        unmatched = true;
                        stopped = true;
                        console.log('The playlist loaded, but no channel names matched --channel.');
                        break;
                    }
                }
                const keys = new Set(tracked.map(channel => channel.sourceId));
                available = new Map();
                for (const channel of channels) {
                    const key = sourceKey(channel);
                    if (keys.has(key) && !available.has(key)) available.set(key, channel);
                }
                if (firstLineup) console.log(`Tracking ${tracked.length} channels (${available.size} in the playlist).`);
            }

            const counts = { up: 0, down: 0, skipped: 0 };
            for (const { sourceId, ...target } of tracked || []) {
                if (signal.aborted) break;
                const at = new Date();
                const channel = available.get(sourceId);
                const checkStart = performance.now();
                const result = channel ? await probeChannel(channel, requestSignal()) : unattempted('not_in_playlist');
                counts[result.status]++;
                await report.record({
                    at, target: 'channel', ...target, ...result,
                    latencyMs: Math.round(performance.now() - checkStart),
                });
            }
            console.log(`${playlistAt.toISOString()}  Playlist ${playlist.status}  |  Channels ${counts.up} up / ${counts.down} down / ${counts.skipped} skipped`);
            slot++;
        }
    } catch (error) {
        stopped = true;
        throw error;
    } finally {
        clearTimeout(timer);
        process.removeListener('SIGINT', interrupt);
        process.removeListener('SIGTERM', interrupt);
        if (interactive) {
            process.stdin.removeListener('data', onInput);
            process.stdin.pause();
        }
        const elapsed = Math.min(performance.now(), deadline) - started;
        const missedRounds = Math.max(0, Math.ceil(elapsed / options.intervalMs) - rounds);
        const result = await report.finish({ endedAt: new Date(), stopped, missedRounds });
        console.log(`Summary: ${result.summaryPath}`);
        console.log(`Checks: ${result.checksPath}`);
    }
    if (unmatched) process.exitCode = 1;
}

async function main() {
    let options;
    try { options = settings(process.argv.slice(2)); }
    catch (error) {
        // Node's parser errors can echo argument text. Keep unknown inputs out of logs.
        const message = error.code?.startsWith('ERR_PARSE_ARGS') ? 'Invalid options. Run with --help.' : error.message;
        console.error(message);
        process.exitCode = 1;
        return;
    }
    if (!options || process.argv.length === 2) {
        console.log(help);
        return;
    }
    try { await monitor(options); }
    catch (error) {
        console.error(error instanceof SourceFailure ? error.message : 'The monitor stopped unexpectedly. Check the report folder.');
        process.exitCode = 1;
    }
}

main();
