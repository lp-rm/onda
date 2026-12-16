(function () {
    'use strict';

    // Compare caption occupancy with audio energy in 100 ms bins. Exclude both
    // edges so that every candidate is scored over the same audio interval.
    function matchDelay(readings) {
        const base = readings.find(r => r[2] >= 0)?.[0];
        if (base == null) return null;
        const levels = new Float64Array(300);
        const counts = new Uint16Array(300);
        const text = new Uint8Array(300);
        for (const [start, end, level] of readings) {
            const index = (start - base) / 100;
            if (level < 0) {
                if (end > base) text.fill(1, Math.max(0, Math.round(index)), Math.round((end - base) / 100));
            } else if (index >= 0 && index < 300) {
                levels[Math.floor(index)] += level;
                counts[Math.floor(index)]++;
            }
        }
        if (counts.subarray(50, 250).some(n => !n)) return null;
        const sorted = levels.map((value, i) => value / (counts[i] || 1)).sort();
        const range = sorted[255] - sorted[30];
        if (range < 80) return null;
        const audio = levels.map((value, i) => Math.min(1, Math.max(0, (value / (counts[i] || 1) - sorted[30]) / range)));
        const scores = [];
        for (let shift = -50; shift <= 50; shift++) {
            let x = 0, xx = 0, y = 0, xy = 0, starts = 0;
            for (let i = 50; i < 250; i++) {
                const visible = text[i - shift];
                x += audio[i];
                xx += audio[i] ** 2;
                y += visible;
                xy += audio[i] * visible;
                if (visible && !text[i - shift - 1]) starts++;
            }
            if (starts < 3 || y < 25 || y > 175 || xx - x*x/200 < 1) continue;
            const score = (xy - x*y/200) / Math.sqrt((xx - x*x/200) * (y - y*y/200));
            scores.push({ shift, score });
        }
        const best = scores.sort((a, b) => b.score - a.score)[0];
        if (!best || best.score < .55 || Math.abs(best.shift) === 50 ||
            scores.some(s => Math.abs(s.shift - best.shift) >= 8 && s.score > best.score - .1)) return null;
        return best.shift * 100;
    }

    function nextEpisode(groups, season, current) {
        if (!season || !current.number) return;
        const episodes = groups.find(g => g.season === season).episodes;
        const next = episodes.find(e => e.number === current.number + 1);
        if (next) return { ...next, season };
        if (episodes.at(-1) !== current) return;
        const first = groups.find(g => g.season === season + 1)?.episodes[0];
        if (first?.number === 1) return { ...first, season: season + 1 };
    }

    function history(store) {
        let saved, records;
        try { records = JSON.parse(store?.readWatch() || '[]'); }
        catch { records = []; store = null; }
        function persist() {
            try { store?.writeWatch(JSON.stringify(records.filter(r => saved.has(r.source)))); }
            catch { /* Continue in memory when the device store is unavailable. */ }
        }
        function find(id) { return records.find(r => r.id === id); }
        return {
            find,
            reset(playlists, remembered) {
                const ids = new Set(playlists.map(p => p.id));
                const before = records.length;
                records = records.filter(r => ids.has(r.source));
                saved = remembered;
                if (before !== records.length || records.some(r => !saved.has(r.source))) persist();
            },
            save(channel, time, duration, done, delays) {
                const { id, watch } = channel;
                if (!watch || !duration) return;
                const record = { id, ...watch, time, duration, done: done || time >= duration * .95, delays };
                records = [record, ...records.filter(r => r.id !== id)].slice(0, 1000);
                persist();
            },
            recent(source, movies) {
                const seen = new Set();
                return records.filter(r => {
                    if (r.source !== source || !!r.show === movies) return false;
                    const key = r.show?.id || r.id;
                    if (seen.has(key)) return false;
                    seen.add(key);
                    return true;
                });
            },
        };
    }

    if (typeof module !== 'undefined') module.exports = { history, matchDelay, nextEpisode };
    else window.OndaWatch = { ...history(window.ondaDesktopStore), matchDelay, nextEpisode };
})();
