'use strict';

const assert = require('node:assert/strict');
const { mkdtemp, readFile, readdir, rmdir, unlink } = require('node:fs/promises');
const { tmpdir } = require('node:os');
const { join } = require('node:path');
const test = require('node:test');
const { createReport } = require('./report.cjs');

const start = '2026-11-30T08:00:00.000Z';
const end = '2026-11-30T08:02:00.000Z';

async function reportDirectory(t) {
    const folder = await mkdtemp(join(tmpdir(), 'onda-uptime-test-'));
    t.after(async () => {
        for (const file of await readdir(folder)) await unlink(join(folder, file));
        await rmdir(folder);
    });
    return folder;
}

test('records are durable, CSV fields are escaped, and uptime excludes skips', async t => {
    const folder = await reportDirectory(t);
    const report = await createReport(folder, { startedAt: new Date(start), durationMs: 120000, intervalMs: 1000 });
    const playlist = { at: start, target: 'playlist', id: 'playlist', name: 'Lineup', status: 'up', httpStatus: 200 };
    const channel = { at: start, target: 'channel', id: 'news', name: '=Ticker, "Live"', group: 'Notícias' };
    await Promise.all([
        report.record(playlist),
        report.record({ ...channel, status: 'down', reason: 'timeout' }),
        report.record({ ...channel, status: 'down', reason: 'http_status', httpStatus: 503 }),
        report.record({ ...channel, status: 'skipped', reason: 'account_busy' }),
        report.record({ ...channel, status: 'up', latencyMs: 12.9, bytes: 198 }),
    ]);
    const csv = await readFile(report.checksPath, 'utf8');
    assert.ok(csv.startsWith('\uFEFFat_utc,target,id,name,group,status,reason,http_status,latency_ms,bytes\r\n'));
    assert.match(csv, /,"'=Ticker, ""Live""",Notícias,down,http_status,503,/);
    assert.match(csv, /,up,,,13,198\r\n/);
    const finished = await report.finish({ endedAt: end, stopped: false, missedRounds: 2 });
    assert.deepEqual(finished.totals, {
        attempted: 4, up: 2, down: 2, skipped: 1, longestDownRun: 2, firstAt: start, lastAt: start, uptimePct: 50,
    });
    assert.equal(finished.targets.find(item => item.id === 'news').uptimePct, 33.33);
    const summary = await readFile(finished.summaryPath, 'utf8');
    assert.match(summary, /Missed rounds 2/);
    assert.match(summary, /Failure and skip reasons/);
    await assert.rejects(report.record(playlist), /already closed/);
});

test('reports redact provider references and tolerate an interrupted empty run', async t => {
    const folder = await reportDirectory(t);
    const empty = await createReport(folder, { startedAt: start, durationMs: 120000, intervalMs: 1000 });
    const finished = await empty.finish({ endedAt: end, stopped: true });
    assert.equal(finished.totals.uptimePct, null);
    assert.match(await readFile(finished.summaryPath, 'utf8'), /stopped early[\s\S]+No checks were recorded/);

    const redacted = await createReport(await reportDirectory(t), { startedAt: start, durationMs: 120000, intervalMs: 1000 });
    const secretUrl = 'https://example.invalid/live/username/password';
    await redacted.record({ at: start, target: 'channel', id: secretUrl, name: secretUrl,
        group: 'Password=example', status: 'down', reason: 'Failed request to ' + secretUrl });
    const paths = await redacted.finish({ endedAt: end });
    for (const path of [paths.checksPath, paths.summaryPath]) {
        const content = await readFile(path, 'utf8');
        assert.doesNotMatch(content, /example|password|https:\/\//i);
        assert.match(content, /redacted/);
    }
});
