(function (root) {
    'use strict';
    var modes = ['Highest available', 'Prefer FHD', 'Prefer HD', 'Prefer SD', 'Grouping off'];
    var levels = ['4K', 'UHD', 'FHD', 'HD', 'SD', 'HEVC'];

    function group(playlist, enabled) {
        if (!enabled) return playlist.channels;
        var sets = new Map(), rows = new Map();
        playlist.channels.forEach(function (channel) {
            var display = channel.name.normalize('NFC').trim().replace(/\s+/g, ' ');
            var name = display.toUpperCase();
            var parts = /^(.+) (4K|UHD|FHD|HD|SD|HEVC)(?: \[(BK[0-9]*)\])?$/i.exec(display);
            var base = parts ? parts[1].toUpperCase() : name;
            var key = JSON.stringify([channel.group, base]);
            if (!sets.has(key)) sets.set(key, []);
            var backup = parts && parts[3] ? parts[3].toUpperCase() : '';
            var level = parts ? parts[2].toUpperCase() : '';
            sets.get(key).push({ channel: channel, base: base, name: parts ? parts[1] : display, quality: level, backup: backup,
                label: level + (backup ? ' backup' + (backup.length > 2 ? ' ' + backup.slice(2) : '') : '') });
        });
        sets.forEach(function (sources) {
            if (sources.length < 2) return;
            var first = sources[0].channel, guide = first.tvgId;
            if (!guide || !guide.trim() || /^(0|-|null|none|n\/a|unknown)$/i.test(guide)) return;
            var labels = new Set(), resolutions = new Set();
            for (var i = 0; i < sources.length; i++) {
                var s = sources[i];
                if (!s.quality || s.channel.tvgId !== guide || labels.has(s.label)) return;
                labels.add(s.label);
                if (s.quality !== 'HEVC') resolutions.add(s.quality === 'UHD' ? '4K' : s.quality);
            }
            if (resolutions.size < 2) return;
            sources.sort(function (a, b) {
                return levels.indexOf(a.quality) - levels.indexOf(b.quality) || a.backup.localeCompare(b.backup);
            });
            var row = Object.assign({}, sources[0].channel, { name: sources[0].name, sources: sources,
                qualityKey: root.OndaData.stableId(JSON.stringify([playlist.id, first.group, sources[0].base, guide])) });
            sources.forEach(function (s) { rows.set(s.channel, s.channel === first ? row : null); });
        });
        return playlist.channels.map(function (c) { return rows.has(c) ? rows.get(c) : c; }).filter(Boolean);
    }

    function order(row, preferred, mode) {
        var list = row.sources || [];
        var pick = list.find(function (s) { return s.label === preferred; }) ||
            list.find(function (s) { return s.quality === ['', 'FHD', 'HD', 'SD'][mode]; });
        if (!pick) return list.slice();
        return [pick].concat(list.filter(function (s) { return s !== pick && s.quality === pick.quality; }),
            list.filter(function (s) { return levels.indexOf(s.quality) > levels.indexOf(pick.quality); }),
            list.filter(function (s) { return levels.indexOf(s.quality) < levels.indexOf(pick.quality); }));
    }

    // Favorite records always retain the original stream IDs, including hidden duplicates.
    function savedRows(ids, rows) {
        var byRow = new Map();
        ids.forEach(function (id) {
            var row = rows.get(id);
            if (!row) return;
            if (!byRow.has(row.id)) byRow.set(row.id, []);
            byRow.get(row.id).push(id);
        });
        return byRow;
    }
    root.OndaQuality = { modes: modes, group: group, order: order, savedRows: savedRows };
})(window);
