(function () {
    'use strict';

    const source = 'https://whichchannel.tv';
    const matchPath = /^\/football\/[a-z0-9-]+\/[a-z0-9-]+\/$/;
    const featured = [
        'portugal/liga-portugal', 'europe/champions-league', 'world/world-cup', 'world/fifa-world-cup', 'europe/euro',
        'england/premier-league', 'spain/laliga', 'italy/serie-a', 'germany/bundesliga', 'france/ligue-1',
        'europe/europa-league', 'europe/conference-league', 'europe/uefa-nations-league',
        'portugal/taca-de-portugal', 'portugal/league-cup', 'portugal/super-cup'
    ];
    const topFlights = new Set([
        'eredivisie', 'jupiler-pro-league', 'super-lig', 'premiership', 'super-league', 'superliga', 'eliteserien',
        'allsvenskan', 'ekstraklasa', 'bundesliga', 'premier-league', 'serie-a', 'primera-division', 'liga-profesional',
        'mls', 'liga-mx', 'ligue-1', 'saudi-professional-league', 'saudi-pro-league', 'persian-gulf-pro-league',
        'uae-league', 'ligat-ha-al', 'j1-league', 'k-league-1', 'a-league', 'nifl-premiership', 'stars-league'
    ]);
    const two = n => ('0' + n).slice(-2);
    const dateParts = date => [date.getFullYear(), two(date.getMonth() + 1), two(date.getDate())];
    const text = node => node ? node.textContent.trim().replace(/\s+/g, ' ') : '';
    const key = name => window.OndaFootballChannels.key(name);

    function parse(html) {
        // Keep external images, frames and scripts inert, including in older TV browsers.
        const doc = new DOMParser().parseFromString('', 'text/html');
        const template = doc.createElement('template');
        template.innerHTML = html;
        return template.content;
    }

    function rank(group) {
        if (group.some(m => m.home === 'Portugal' || m.away === 'Portugal')) return -1;
        const id = group[0].competition;
        const index = featured.indexOf(id);
        if (index >= 0) return index;
        if (topFlights.has(id.split('/')[1])) return featured.length;
        if (id === 'portugal/liga-portugal-2') return featured.length + 1;
        return featured.length + (id === 'england/championship' ? 2 : 3);
    }

    function ordered(matches) {
        const groups = new Map();
        for (const match of matches.values()) {
            if (!groups.has(match.competition)) groups.set(match.competition, []);
            groups.get(match.competition).push(match);
        }
        const finished = group => group.every(m => m.finished);
        const phase = m => m.finished ? 3 : m.live ? 0 : m.status ? 2 : 1;
        const leagues = Array.from(groups.values()).sort((a, b) =>
            finished(a) - finished(b) || rank(a) - rank(b) || a[0].league.localeCompare(b[0].league));
        const result = [];
        for (const group of leagues) {
            group.sort((a, b) => phase(a) - phase(b) || b.hasListing - a.hasListing || a.time.localeCompare(b.time));
            result.push(...group);
        }
        return result;
    }

    function allowed(name, country, guide) {
        return name && name.toLowerCase() !== 'canal a confirmar' &&
            (country !== 'pt' || (key(name) !== 'sporttv+' && (!guide || guide.has(key(name)))));
    }

    function readRows(doc, completed, matches, from, until) {
        let league = '', competition = '';
        for (const row of doc.querySelectorAll('table.ev tr')) {
            if (row.classList.contains('lg')) {
                const header = row.querySelector('th a[href]');
                league = text(header);
                competition = header ? header.getAttribute('href').replace(/^\/football\/|\/$/g, '') : '';
                continue;
            }
            const event = row.querySelector('td.e a[href]');
            if (!event) continue;
            const path = event.getAttribute('href');
            if (!matchPath.test(path)) continue;
            const name = text(event);
            const [home, away = ''] = name.split(' vs ');
            const status = text(row.querySelector('td.r'));
            const finished = completed || /^\d+\s*-\s*\d+/.test(status);
            const clock = row.querySelector('time');
            const kickoff = Date.parse(clock && clock.getAttribute('datetime'));
            if (kickoff < from || kickoff >= until) continue;
            const local = new Date(kickoff);
            const time = Number.isFinite(kickoff) ? two(local.getHours()) + ':' + two(local.getMinutes()) : text(clock);
            const stations = new Map();
            for (const link of row.querySelectorAll('td.ch a[href^="/channel/portugal/"]')) {
                const station = text(link);
                if (allowed(station, 'pt') && !stations.has(key(station))) stations.set(key(station), station);
            }
            const portugal = competition.startsWith('portugal/') || /(?:^| vs | - )Portugal(?:$| vs | - | U\d+| W\b)/.test(name);
            const hasListing = !row.querySelector('td.ab.x') || stations.size > 0 ||
                !!row.querySelector('td.ch a:not([href^="/channel/portugal/"])');
            matches.set(path, { path, name, home, away, league, competition, kickoff, time, status, finished,
                live: !finished && status.toLowerCase() === 'live', portugal, hasListing, portugalTv: Array.from(stations.values()) });
        }
    }

    async function day(date, request) {
        const from = new Date(date).setHours(0, 0, 0, 0);
        const until = new Date(date).setHours(24, 0, 0, 0);
        const matches = new Map();
        async function section(base, finished) {
            let hasFinished = false;
            for (let page = 1; ; page++) {
                const url = base + (finished ? '&finished=1' : '') + (page > 1 ? '&page=' + page : '');
                const doc = parse(await request(url));
                if (!doc.querySelector('table.ev, h2.dayhead.s-football')) throw new Error('Football listings unavailable');
                if (page === 1) hasFinished = Number(text(doc.querySelector('.views a[href*="finished=1"] small'))) > 0;
                readRows(doc, finished, matches, from, until);
                if (!Array.from(doc.querySelectorAll('.pager a')).some(a => Number(text(a)) === page + 1)) return hasFinished;
            }
        }
        // The cookie-free site partitions days in UTC. Local midnight can span two pages.
        const utcDate = ms => new Date(ms).toISOString().slice(0, 10);
        const dates = new Set([utcDate(from), utcDate(until - 1)]);
        await Promise.all(Array.from(dates, async date => {
            const base = source + '/' + date + '/?sport=football&all=1';
            if (await section(base, false)) await section(base, true);
        }));
        return ordered(matches);
    }

    function team(name) {
        return name.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/f\.c\./g, 'fc')
            .replace(/ utd/g, ' united').replace(/\b(fc|cp|sc|ac|afc|sl|cf)\b/g, '')
            .replace(/[^a-z0-9\u00c0-\u1fff\u3040-\ud7ff\uf900-\ufeff]+/g, ' ').trim();
    }

    function portugalGuide(html) {
        const guide = new Map();
        const lisbon = new Intl.DateTimeFormat('en-GB', {
            timeZone: 'Europe/Lisbon', hour: '2-digit', minute: '2-digit', hour12: false
        });
        for (const section of parse(html).querySelectorAll('section.calendarGame[data-date]')) {
            for (const game of section.querySelectorAll('.gameMatch')) {
                const home = team(text(game.querySelector('.homeTeam p')));
                const away = team(text(game.querySelector('.awayTeam p')));
                const time = text(game.querySelector('.gameTime h4'));
                const utc = Date.parse(section.getAttribute('data-date') + 'T' + time + ':00Z');
                if (!home || !away || !Number.isFinite(utc)) continue;
                // Lisbon uses UTC in winter and UTC+1 during daylight saving.
                const kickoff = lisbon.format(utc) === time ? utc : utc - 3600000;
                const names = Array.from(game.querySelectorAll('.badge-logo .col-12'), text).filter(Boolean);
                if (names.length) guide.set([kickoff, home, away].join(':'), new Map(names.map(name => [key(name), name])));
            }
        }
        return guide;
    }

    function crestTeam(entry) {
        if (!entry || !Number.isSafeInteger(entry.id) || entry.id <= 0 ||
            !Number.isSafeInteger(entry.imageVersion) || entry.imageVersion <= 0) return null;
        const names = [entry.name, entry.shortName].filter(n => typeof n === 'string').map(team).filter(Boolean);
        const url = 'https://imagecache.365scores.com/image/upload/f_png,w_100,h_100,c_limit,q_auto:eco/v' +
            entry.imageVersion + '/Competitors/' + entry.id;
        return { names, url };
    }

    function crests(json) {
        const index = new Map();
        for (const game of JSON.parse(json).games || []) {
            if (!game) continue;
            const kickoff = Date.parse(game.startTime);
            const home = crestTeam(game.homeCompetitor), away = crestTeam(game.awayCompetitor);
            if (!Number.isFinite(kickoff) || !home || !away) continue;
            if (!index.has(kickoff)) index.set(kickoff, []);
            index.get(kickoff).push({ home, away });
        }
        return index;
    }

    // One side may have an extra city or club suffix if the match is unambiguous.
    function artwork(games, home, away) {
        const extended = (short, names) => short.length >= 4 &&
            names.some(n => n.startsWith(short + ' ') && /^[a-z]{3,}$/.test(n.slice(short.length + 1)));
        let candidate;
        for (const game of games) {
            const host = game.home.names.includes(home), guest = game.away.names.includes(away);
            if (host && guest) return game;
            if ((host && extended(away, game.away.names)) || (guest && extended(home, game.home.names))) {
                candidate = candidate === undefined ? game : null;
            }
        }
        return candidate;
    }

    async function extras(date, request) {
        const day = encodeURIComponent(dateParts(date).reverse().join('/'));
        const zone = encodeURIComponent(Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC');
        const url = 'https://webws.365scores.com/web/games/allscores/?appTypeId=5&langId=1&timezoneName=' +
            zone + '&userCountryId=1&sports=1&startDate=' + day + '&endDate=' + day;
        async function optional(url, read) {
            try { return read(await request(url)); } catch (error) { return new Map(); }
        }
        const [guide, badges] = await Promise.all([
            optional('https://vsports.pt/vsports/agenda/', portugalGuide), optional(url, crests)
        ]);
        return { guide, badges };
    }

    function applyExtras(matches, extra) {
        if (!extra) return matches;
        return matches.map(match => {
            const home = team(match.home), away = team(match.away);
            const guide = extra.guide.get([match.kickoff, home, away].join(':'));
            const pair = artwork(extra.badges.get(match.kickoff) || [], home, away);
            // Full names can fill a missing card caption. Only an exact fixture filters the picker.
            const summary = guide || (pair && extra.guide.get([match.kickoff, pair.home.names[0], pair.away.names[0]].join(':')));
            const listed = match.portugalTv.length || !summary ? match.portugalTv : Array.from(summary.values());
            const portugalTv = listed.filter(name => allowed(name, 'pt', guide));
            return Object.assign({}, match, { guide, portugalTv,
                homeCrest: pair ? pair.home.url : '', awayCrest: pair ? pair.away.url : '' });
        });
    }

    async function stations(match, request) {
        if (!matchPath.test(match.path)) throw new Error('Invalid match');
        const doc = parse(await request(source + match.path));
        const result = new Map();
        for (const row of doc.querySelectorAll('tr[id^="c-"]')) {
            const country = row.id.slice(2);
            const names = Array.from(row.querySelectorAll('td.ch a[href^="/channel/"]'), text)
                .filter(name => allowed(name, country, match.guide));
            if (names.length) result.set(country, new Set(names));
        }
        return result;
    }

    window.OndaFootballData = { day, stations, extras, applyExtras };
})();
