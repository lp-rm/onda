(function () {
    'use strict';

    const prefix = /^\s*[\[|(]?\s*([a-z]{2}|portugal|arg|dstv)\s*(?:[:|)\]-]|$)/i;
    const quality = /(?:[\s._-]+\[?(?:uhd|fhd|hdr|hd|sd|4k|hevc|bk\d*|\d{2}\s*fps)\]?)+$/;
    const codes = { uk: 'gb', portugal: 'pt', arg: 'ar', dstv: 'za' };
    const regions = typeof Intl !== 'undefined' && Intl.DisplayNames && new Intl.DisplayNames('en', { type: 'region' });
    const markets = {
        pt: 'Portugal', br: 'Brazil', es: 'Spain', fr: 'France', gb: 'United Kingdom', de: 'Germany',
        it: 'Italy', us: 'United States', ca: 'Canada', ar: 'Argentina', za: 'South Africa', qa: 'Qatar'
    };

    function country(value) {
        const code = value.toLowerCase();
        return codes[code] || code;
    }

    function key(name) {
        const value = name.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').trim()
            .replace(quality, '').replace(/ portugal$/, '')
            .replace(/[^a-z0-9+\u00c0-\u1fff\u3040-\ud7ff\uf900-\ufeff]/g, '')
            .replace(/(^|\D)0+(?=\d)/g, '$1').replace(/plus/g, '+');
        if (value === 'skysportsmainevents') return 'skysportsmainevent';
        if (value === 'canal+360') return 'canal+sport360';
        if (value === 'benficatv' || value === 'benficatvbtv1' || value === 'btv1') return 'btv';
        if (value === 'sporttvmais' || value === 'sporttv++') return 'sporttv+';
        return value.replace(/^daznsports?(?=\d)/, 'dazn')
            .replace(/^beinsports?(?:mena|arabia|hd)?(?=\d)/, 'beinsports')
            .replace(/^tntsport(?=\d)/, 'tntsports');
    }

    function label(channel) {
        const raw = channel.name.replace(/^UEFA-/, '');
        const tag = prefix.exec(raw);
        const name = raw.slice(tag ? tag[0].length : 0).trim() || raw;
        const station = name.replace(/ \(EVENT ONLY\)$/, '');
        const level = / (FHD|HD|4K|UHD|SD)$/.exec(station);
        let detail = channel.group;
        if (tag) {
            const code = country(tag[1]);
            if (code === 'ar' && key(station).startsWith('bein')) detail = 'Middle East';
            else detail = regions ? regions.of(code.toUpperCase()) : markets[code] || code.toUpperCase();
        }
        if (name !== station) detail += ' · Event only';
        return { title: level ? station.slice(0, level.index).trim() : station, detail, quality: level ? level[1] : '' };
    }

    // A guide alias can shorten a name, but cannot change the feed number or a + variant.
    function numberedAlias(channel, station, listings) {
        if (!/\d/.test(station) || (!channel.tvgName && !channel.tvgId)) return;
        const number = station.replace(/[^\d+]/g, '');
        for (const alias of [channel.tvgName, channel.tvgId && channel.tvgId.replace(/\.[^.]*$/, '')]) {
            if (!alias) continue;
            const candidate = key(alias);
            if (station.startsWith(candidate) && candidate.replace(/[^\d+]/g, '') === number && listings.has(candidate)) {
                return listings.get(candidate);
            }
        }
    }

    function match(channels, stations, competition) {
        if (!stations.size) return [];
        const listings = new Map();
        stations.forEach((names, market) => {
            const code = country(market);
            names.forEach(name => {
                const station = key(name);
                if (!station) return;
                if (!listings.has(station)) listings.set(station, new Set());
                listings.get(station).add(code);
            });
        });

        const uefa = /^europe\/(?:uefa-|(?:champions-league|europa-league|conference-league|euro)$)/.test(competition);
        const seen = new Set(), broadcasters = new Set();
        // Separate primary and backup buckets keep playlist order even on older Samsung TVs.
        const buckets = Array.from({ length: 8 }, () => []);
        for (const channel of channels) {
            const relay = channel.name.startsWith('UEFA-');
            if (relay ? !uefa : /ppv/i.test(channel.group)) continue;
            const name = relay ? channel.name.slice(5) : channel.name;
            const tag = prefix.exec(name);
            const station = key(tag ? name.slice(tag[0].length) : name);
            const countries = listings.get(station) || numberedAlias(channel, station, listings);
            if (!countries) continue;
            const region = tag || /\.([a-z]{2})$/i.exec(channel.tvgId) || prefix.exec(channel.group);
            let code = region ? country(region[1]) : countries.size === 1 ? countries.values().next().value : null;
            if (region && /^ar$/i.test(region[1]) && station.startsWith('bein')) code = 'qa';
            if (code && !countries.has(code)) continue;
            const portuguese = code === 'pt' || (!code && countries.has('pt'));
            if ((portuguese && station === 'sporttv+') || seen.has(channel.id)) continue;
            seen.add(channel.id);
            const priority = portuguese ? 0 : code === 'br' ? 1 : code === 'es' ? 2 : 3;
            const broadcaster = code + ':' + station;
            const backup = relay || broadcasters.has(broadcaster);
            if (!relay) broadcasters.add(broadcaster);
            buckets[priority * 2 + (backup ? 1 : 0)].push(channel);
        }
        return [].concat(...buckets);
    }

    window.OndaFootballChannels = { key, match, label };
})();
