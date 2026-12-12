'use strict';

const { createHash } = require('node:crypto');
const { mkdir, open, rename, unlink } = require('node:fs/promises');
const { resolve, join } = require('node:path');

const columns = ['at_utc', 'target', 'id', 'name', 'group', 'status', 'reason', 'http_status', 'latency_ms', 'bytes'];
const statuses = new Set(['up', 'down', 'skipped']);
const privateText = /(?:\/\/|https?(?:%3a|:)|www\.|\b(?:user(?:name)?|pass(?:word)?|token|authorization|api[_ -]?key)\s*(?:[:=]|%3[ad]))/i;

function timestamp(value) {
    const date = typeof value === 'string' ? new Date(value) : value;
    if (!(date instanceof Date) || !Number.isFinite(date.getTime())) throw new TypeError('Expected a valid report timestamp.');
    return date.toISOString();
}

function label(value) {
    if (typeof value !== 'string') return '';
    if (privateText.test(value)) return '[redacted]';
    return value.replace(/[\u0000-\u001f\u007f-\u009f\u2028\u2029]/g, ' ').trim().slice(0, 160);
}

function csvCell(value) {
    let text = String(value ?? '');
    if (/^[\s\u200b-\u200d\u2060]*[=+@-]/u.test(text)) text = "'" + text;
    return /[",]/.test(text) ? '"' + text.replace(/"/g, '""') + '"' : text;
}

function markdown(value) {
    return String(value).replace(/[\\`*_\[\]<>|]/g, '\\$&');
}

function formatDuration(milliseconds) {
    const seconds = Math.max(0, Math.round(milliseconds / 1000));
    const parts = [
        [Math.floor(seconds / 3600), 'h'],
        [Math.floor(seconds / 60) % 60, 'm'],
        [seconds % 60, 's'],
    ];
    return parts.filter(([value]) => value).map(([value, unit]) => value + ' ' + unit).join(' ') || '0 s';
}

function sample(input) {
    const { target, status } = input;
    if (!['playlist', 'channel'].includes(target) || !statuses.has(status)) throw new TypeError('Invalid report target or status.');
    const name = label(input.name) || (target === 'playlist' ? 'Playlist' : 'Unnamed channel');
    const group = label(input.group);
    const rawId = typeof input.id === 'string' && input.id ? input.id : target + '\n' + name + '\n' + group;
    const id = /^[a-z0-9_][a-z0-9_.:-]{0,95}$/i.test(rawId) && !privateText.test(rawId)
        ? rawId : createHash('sha256').update(rawId).digest('hex').slice(0, 20);
    const reason = typeof input.reason === 'string' && /^[a-z][a-z0-9_-]{0,47}$/i.test(input.reason)
        ? input.reason.toLowerCase() : (status === 'up' ? '' : 'other');
    const httpStatus = Number.isInteger(input.httpStatus) && input.httpStatus >= 100 && input.httpStatus < 600 ? input.httpStatus : null;
    const latencyMs = Number.isFinite(input.latencyMs) && input.latencyMs >= 0 ? Math.round(input.latencyMs) : null;
    const bytes = Number.isSafeInteger(input.bytes) && input.bytes >= 0 ? input.bytes : null;
    return { at: timestamp(input.at), target, id, name, group, status, reason, httpStatus, latencyMs, bytes };
}

function newStats() {
    return { attempted: 0, up: 0, down: 0, skipped: 0, longestDownRun: 0, firstAt: null, lastAt: null };
}

function includeTimes(stats, first, last) {
    if (first && (!stats.firstAt || first < stats.firstAt)) stats.firstAt = first;
    if (last && (!stats.lastAt || last > stats.lastAt)) stats.lastAt = last;
}

function uptime(stats) {
    return stats.attempted ? Math.round(10_000 * stats.up / stats.attempted) / 100 : null;
}

function update(grouped, row) {
    const key = row.target + ':' + row.id;
    if (!grouped.has(key)) {
        grouped.set(key, {
            target: row.target, id: row.id, name: row.name, group: row.group,
            ...newStats(), run: 0, downReasons: {}, skippedReasons: {},
        });
    }
    const stats = grouped.get(key);
    stats[row.status]++;
    if (row.status !== 'skipped') stats.attempted++;
    includeTimes(stats, row.at, row.at);
    stats.run = row.status === 'down' ? stats.run + 1 : 0;
    stats.longestDownRun = Math.max(stats.longestDownRun, stats.run);
    if (row.status !== 'up') {
        const reasons = row.status === 'down' ? stats.downReasons : stats.skippedReasons;
        reasons[row.reason] = (Object.hasOwn(reasons, row.reason) ? reasons[row.reason] : 0) + 1;
    }
}

function reportText(result, durationMs, intervalMs) {
    const { startedAt, endedAt, stopped, missedRounds, targets, totals } = result;
    const rows = [
        '# Onda Live uptime report', '',
        `- Started (UTC) ${startedAt}`,
        `- Ended (UTC) ${endedAt}`,
        `- Run ${stopped ? 'stopped early' : 'completed'} after ${formatDuration(new Date(endedAt) - new Date(startedAt))}`,
        `- Planned duration ${formatDuration(durationMs)}`,
        `- Check interval ${formatDuration(intervalMs)}`,
        `- Missed rounds ${missedRounds}`, '',
        'Observed uptime is successful checks divided by attempted checks. Skips and missed rounds are tracked separately.',
        'The longest failure run counts consecutive recorded failures for one target.', '',
    ];
    if (!targets.length) return rows.concat('No checks were recorded.', '').join('\n');
    rows.push('| Target | Name | Group | Attempted | Up | Down | Skipped | Observed uptime | Longest failure run |',
        '| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |');
    for (const item of targets.concat({ ...totals, target: 'Total', name: 'All checks', group: '' })) {
        const observed = item.uptimePct === null ? '—' : item.uptimePct.toFixed(2) + '%';
        rows.push(`| ${item.target} | ${markdown(item.name)} | ${markdown(item.group)} | ${item.attempted} | ${item.up} | ${item.down} | ${item.skipped} | ${observed} | ${item.longestDownRun} |`);
    }
    const incomplete = targets.filter(item => item.down || item.skipped);
    if (incomplete.length) {
        rows.push('', '## Failure and skip reasons', '');
        for (const item of incomplete) {
            const counts = Object.entries(item.downReasons).map(([reason, count]) => `down / ${markdown(reason)} × ${count}`)
                .concat(Object.entries(item.skippedReasons).map(([reason, count]) => `skipped / ${markdown(reason)} × ${count}`));
            rows.push(`- ${markdown(item.name)} (${item.target}) — ${counts.join(', ')}`);
        }
    }
    return rows.concat('').join('\n');
}

async function createReport(directory, { startedAt, durationMs, intervalMs }) {
    const start = timestamp(startedAt);
    const root = resolve(directory);
    await mkdir(root, { recursive: true });
    const checksPath = join(root, 'checks.csv');
    const summaryPath = join(root, 'summary.md');
    const checks = await open(checksPath, 'ax');
    try {
        await checks.writeFile('\uFEFF' + columns.join(',') + '\r\n', 'utf8');
        await checks.sync();
    } catch (error) {
        await checks.close();
        throw error;
    }

    const grouped = new Map();
    let writes = Promise.resolve();
    let finished;

    async function record(input) {
        if (finished) throw new Error('The uptime report is already closed.');
        const row = sample(input);
        writes = writes.then(async () => {
            await checks.writeFile(Object.values(row).map(csvCell).join(',') + '\r\n', 'utf8');
            await checks.sync();
            update(grouped, row);
        });
        await writes;
    }

    async function finish({ endedAt, stopped = false, missedRounds = 0 }) {
        if (finished) return finished;
        const end = timestamp(endedAt);
        finished = (async () => {
            try { await writes; } finally { await checks.close(); }
            const targets = Array.from(grouped.values(), ({ run, ...item }) => ({ ...item, uptimePct: uptime(item) }))
                .sort((a, b) => b.target.localeCompare(a.target) || a.name.localeCompare(b.name));
            const totals = newStats();
            for (const item of targets) {
                for (const field of ['attempted', 'up', 'down', 'skipped']) totals[field] += item[field];
                totals.longestDownRun = Math.max(totals.longestDownRun, item.longestDownRun);
                includeTimes(totals, item.firstAt, item.lastAt);
            }
            totals.uptimePct = uptime(totals);
            const missed = Number.isSafeInteger(missedRounds) && missedRounds >= 0 ? missedRounds : 0;
            const result = { checksPath, summaryPath, totals, targets, startedAt: start,
                endedAt: end, stopped: Boolean(stopped), missedRounds: missed };
            const temporary = summaryPath + '.tmp';
            const summary = await open(temporary, 'wx');
            try {
                try {
                    await summary.writeFile(reportText(result, durationMs, intervalMs), 'utf8');
                    await summary.sync();
                } finally { await summary.close(); }
                await rename(temporary, summaryPath);
            } catch (error) {
                await unlink(temporary).catch(() => {});
                throw error;
            }
            return result;
        })();
        return finished;
    }

    return { record, finish, checksPath, summaryPath };
}

module.exports = { createReport };
