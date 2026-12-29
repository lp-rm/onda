'use strict';

window.OndaFootball = function ({ node, button, icon, channelLogo, setModal, drawDialog, closeModal, restoreFocus,
    channels, tune, desktop }) {
    const data = window.OndaFootballData;
    const stations = window.OndaFootballChannels;
    const filters = ['All', 'Live', 'Portugal'];
    let day, matches, extras, selected;
    let filter = 'All', updated = 0, enriched = 0, loading = false, failed = false;

    async function request(url) {
        const json = url.includes('365scores.com');
        let timer;
        try {
            const response = await Promise.race([
                window.ondaDesktopNetwork.get(url, json ? 'application/json' : 'text/html', false),
                new Promise((_, reject) => { timer = setTimeout(() => reject(new Error('Timeout')), 12000); })
            ]);
            if (response.status !== 200 || !response.text) throw new Error('No football data');
            return response.text;
        } finally {
            clearTimeout(timer);
        }
    }

    async function refresh(force) {
        const today = new Date();
        if (loading) return;
        if (!day || day.toDateString() !== today.toDateString()) {
            day = today;
            matches = null;
            filter = 'All';
            updated = enriched = 0;
            failed = false;
            draw();
        }
        if (!force && today - updated < 60000) return;
        loading = true;
        const refreshButton = document.querySelector('.football-refresh');
        if (refreshButton) refreshButton.setAttribute('aria-busy', 'true');
        if (force || today - enriched >= 900000) {
            enriched = today.getTime();
            extras = data.extras(day, request);
        }
        try {
            const games = await data.day(day, request);
            failed = false;
            if (!matches) {
                matches = games;
                draw();
            }
            matches = data.applyExtras(games, await extras);
        } catch {
            failed = true;
        }
        updated = today.getTime();
        loading = false;
        draw();
    }

    function render(screen) {
        screen.appendChild(node('div', 'football'));
        if (day) draw();
        refresh();
    }

    function draw() {
        const root = document.querySelector('.football');
        if (!root) return;
        const screen = root.parentNode;
        const scroll = screen.scrollTop;
        const focused = root.contains(document.activeElement) && document.activeElement.dataset.focus;
        const head = node('header', 'page-head football-head');
        const title = node('div', 'page-title');
        const date = day.toLocaleDateString('en-GB', { weekday: 'short', day: 'numeric', month: 'short' });
        title.append(node('h1', '', 'Football'), node('p', '', failed ? 'Couldn’t update matches' : 'Today · ' + date));
        head.appendChild(title);
        const groups = new Map();
        for (const name of filters) {
            const games = name === 'All' ? matches || [] : (matches || []).filter(game => game[name.toLowerCase()]);
            const choice = button(name, 'football-filter', 'football-' + name, () => {
                filter = name;
                screen.scrollTop = 0;
                draw();
            });
            choice.setAttribute('aria-pressed', String(name === filter));
            if (name === 'Live' && games.length) choice.classList.add('has-live');
            choice.appendChild(node('span', '', ' ' + games.length));
            head.appendChild(choice);
            if (name !== filter) continue;
            for (const game of games) {
                if (!groups.has(game.competition)) groups.set(game.competition, []);
                groups.get(game.competition).push(game);
            }
        }
        const update = button('', 'control football-refresh', 'football-refresh', () => refresh(true), 'Refresh matches');
        update.title = 'Refresh matches';
        update.setAttribute('aria-busy', String(loading));
        update.appendChild(icon('refresh'));
        head.appendChild(update);
        root.textContent = '';
        root.appendChild(head);
        if (!groups.size) {
            const message = !matches ? failed ? 'Use Refresh to try again.' : 'Loading today’s matches…'
                : filter === 'Live' ? 'No matches are live right now.'
                : filter === 'Portugal' ? 'No Portuguese fixtures today.' : 'No football matches listed for today.';
            root.appendChild(node('p', 'football-empty', message));
        }
        groups.forEach(games => {
            const parts = games[0].league.split(': ');
            const league = node('h2', 'football-league', parts.pop());
            league.append(node('span'), node('small', '', parts.join(': ')));
            const grid = node('div', 'football-grid');
            for (const game of games) grid.appendChild(card(game));
            root.append(league, grid);
        });
        screen.scrollTop = scroll;
        if (focused) restoreFocus(focused, 'football-' + filter);
    }

    function crest(name, url) {
        const initials = name.trim().split(/\s+/).slice(0, 2).map(word => word[0]).join('').toUpperCase();
        const badge = node('span', 'football-crest', initials);
        badge.setAttribute('aria-hidden', 'true');
        if (url) {
            const image = node('img');
            image.alt = '';
            image.loading = 'lazy';
            image.referrerPolicy = 'no-referrer';
            image.onload = () => { badge.firstChild.remove(); badge.classList.add('loaded'); };
            image.onerror = () => image.remove();
            badge.appendChild(image);
            image.src = url;
        }
        return badge;
    }

    function caption(game) {
        if (game.finished) return 'Full time';
        if (!game.live && game.status) return game.status;
        if (!game.hasListing) return 'No TV listing';
        const station = game.portugalTv[0];
        if (!station) return 'Channels';
        const key = stations.key(station);
        if (key === 'btv') return 'BTV';
        return key.startsWith('sporttv') ? 'Sport TV ' + key.slice(7) : station;
    }

    function card(game) {
        const item = button('', 'football-match', 'football-' + game.path, () => {
            item.focus();
            open(game);
        }, game.name);
        const teams = node('span', 'football-teams');
        const time = node('span', 'football-time');
        if (game.live) time.appendChild(node('b', '', 'LIVE'));
        time.appendChild(node('strong', '', game.finished && game.status || game.time));
        for (const side of ['home', 'away']) {
            const team = node('span', 'football-team');
            team.append(crest(game[side], game[side + 'Crest']), node('span', 'football-name', game[side]));
            teams.appendChild(team);
        }
        teams.appendChild(time);
        const foot = node('span', 'football-footer');
        foot.append(icon('live'), node('span', '', caption(game)));
        item.append(teams, foot);
        return item;
    }

    function dialog(game) {
        setModal('football');
        const body = drawDialog(game.name, true);
        const panel = body.parentNode;
        panel.classList.add('football-dialog');
        const title = panel.querySelector('h2');
        const status = game.finished ? 'Full time' : game.live ? 'Live now' : game.status || 'Kickoff · ' + game.time;
        title.appendChild(node('small', '', game.league.split(': ').pop() + '  ·  ' + status));
        title.parentNode.prepend(crest(game.home, game.homeCrest), crest(game.away, game.awayCrest));
        restoreFocus('dialog-close');
        return body;
    }

    async function open(game) {
        const body = dialog(game);
        if (!game.hasListing || !channels().length) {
            body.textContent = !game.hasListing ? 'No broadcaster listed for this match yet.'
                : 'Add a playlist to find channels for this match.';
            return;
        }
        body.textContent = 'Checking broadcasters…';
        try {
            const verified = data.applyExtras([game], await extras)[0];
            if (!body.isConnected) return;
            const listings = await data.stations(verified, request);
            if (!body.isConnected) return;
            const lineup = stations.match(channels(), listings, game.competition);
            if (!lineup.length) {
                body.textContent = 'No matching channels in your playlist.';
                return;
            }
            selected = verified;
            choices(body, lineup);
        } catch {
            if (!body.isConnected) return;
            body.textContent = 'Couldn’t load the broadcasters. ';
            body.appendChild(button('Retry', 'button', 'football-retry', () => open(game)));
            restoreFocus('football-retry');
        }
    }

    function choices(body, lineup, current) {
        const count = node('div', 'football-count');
        count.appendChild(node('strong', '', lineup.length === 1 ? '1 channel' : lineup.length + ' channels'));
        if (lineup.length > 1) count.appendChild(node('small', '', (desktop ? 'PgUp / PgDn' : 'CH+ / CH−') + ' to switch during playback'));
        body.parentNode.insertBefore(count, body);
        body.textContent = '';
        const grid = node('div', 'football-grid');
        lineup.forEach((channel, index) => {
            const label = stations.label(channel);
            const item = button('', 'football-channel', 'football-channel-' + index, () => {
                closeModal();
                tune(channel, lineup);
            });
            if (channel === current) item.setAttribute('aria-current', 'true');
            if (channel.logo) item.appendChild(channelLogo(channel));
            const copy = node('span', 'football-copy');
            const title = node('span');
            title.appendChild(node('strong', '', label.title));
            const qualities = channel.sources ? Array.from(new Set(channel.sources.map(source => source.quality))).join(' · ') : label.quality;
            if (qualities) title.appendChild(node('b', '', qualities));
            copy.append(title, node('small', '', label.detail));
            item.appendChild(copy);
            grid.appendChild(item);
        });
        body.appendChild(grid);
        restoreFocus('football-channel-' + Math.max(0, lineup.indexOf(current)));
    }

    return { render, refresh, title: () => selected.name, switcher: (lineup, current) => choices(dialog(selected), lineup, current) };
};
