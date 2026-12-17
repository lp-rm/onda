(function () {
    'use strict';

    function provider(playlist) {
        if (!URL.canParse(playlist.source)) return null;
        const address = new URL(playlist.source);
        if (!/^https?:$/.test(address.protocol) || address.username || address.password ||
            !/\/get\.php$/i.test(address.pathname)) return null;
        const username = address.searchParams.get('username');
        const password = address.searchParams.get('password');
        if (!username || !password) return null;
        return { base: new URL('.', address).href, username, password, id: playlist.id, name: playlist.name };
    }

    function api(source, action, params) {
        const { username, password } = source;
        const query = new URLSearchParams();
        for (const [key, value] of Object.entries({ username, password, action, ...params })) query.set(key, value);
        return source.base + 'player_api.php?' + query;
    }

    function stream(source, item, show) {
        const type = show ? 'series' : 'movie';
        const path = [source.username, source.password].map(encodeURIComponent).join('/');
        const suffix = String(item.container_extension || '').replace(/^\./, '').toLowerCase();
        const ext = /^[a-z0-9]{1,12}$/.test(suffix) ? suffix : 'mp4';
        return {
            id: source.id + '-' + type + '-' + item.id,
            name: item.name, group: show ? show.name : 'Movies', logo: show ? show.art : item.art,
            url: source.base + type + '/' + path + '/' + item.id + '.' + ext, headers: {}, onDemand: true,
        };
    }

    let marks;
    try { marks = new RegExp('\\p{M}', 'gu'); }
    catch { marks = /[\u0300-\u036f]/g; }

    function normalized(value) {
        return value.normalize('NFD').replace(marks, '').toLowerCase();
    }

    function titles(text, movies) {
        const rows = JSON.parse(text);
        if (!Array.isArray(rows)) throw new Error('Invalid catalog.');
        const result = [];
        const ids = new Set();
        for (const row of rows) {
            const id = String(movies ? row?.stream_id : row?.series_id);
            const name = String(row?.name || row?.title || '').trim();
            if (!/^\d{1,20}$/.test(id) || !name || ids.has(id)) continue;
            ids.add(id);
            result.push({
                id, name, key: normalized(name), art: movies ? row.stream_icon : row.cover,
                container_extension: row.container_extension,
            });
        }
        return result;
    }

    function matches(rows, query) {
        const words = normalized(query).trim().split(/\s+/);
        const result = [];
        for (const row of rows) {
            if (words.every(word => row.key.includes(word))) result.push(row);
            if (result.length === 500) break;
        }
        return result;
    }

    function seasons(data) {
        const grouped = new Map();
        const episodes = data?.episodes;
        if (!episodes || typeof episodes !== 'object') throw new Error('Missing episodes.');
        const entries = Array.isArray(episodes) ? [['', episodes]] : Object.entries(episodes);
        for (const [season, rows] of entries) {
            if (!Array.isArray(rows)) continue;
            for (const row of rows) {
                if (!/^\d{1,20}$/.test(row?.id)) continue;
                const index = /^\d+$/.test(season) ? +season : /^\d+$/.test(row.season) ? +row.season : 1;
                if (!grouped.has(index)) grouped.set(index, new Map());
                const group = grouped.get(index);
                const id = String(row.id);
                if (group.has(id)) continue;
                const number = Number(row.episode_num) > 0 ? Number(row.episode_num) : null;
                const name = row.title || row.name || (number ? 'Episode ' + number : 'Episode');
                group.set(id, { id, number, name, container_extension: row.container_extension });
            }
        }
        return Array.from(grouped, ([season, items]) => ({
            season, episodes: [...items.values()].sort((a, b) => (a.number || Infinity) - (b.number || Infinity)),
        })).sort((a, b) => a.season - b.season);
    }

    if (typeof module !== 'undefined') {
        module.exports = { provider, api, stream, titles, matches, seasons };
        return;
    }

    // Parse large provider responses off the UI thread. Only compact title records leave the worker.
    if (typeof document === 'undefined') {
        self.onmessage = ({ data }) => {
            try { self.postMessage(titles(data.text, data.movies)); }
            catch { self.postMessage(null); }
        };
        return;
    }

    const script = document.currentScript.src;
    function readTitles(text, movies) {
        if (text.length < 1024 * 1024) return titles(text, movies);
        return new Promise((resolve, reject) => {
            let worker;
            try { worker = new Worker(script); }
            catch (error) {
                if (!window.OndaSamsung) throw error;
                resolve(titles(text, movies));
                return;
            }
            worker.onmessage = ({ data }) => {
                worker.terminate();
                if (data) resolve(data);
                else reject(new Error('Invalid catalog.'));
            };
            worker.onerror = event => {
                event.preventDefault();
                worker.terminate();
                if (window.OndaSamsung) resolve(Promise.resolve().then(() => titles(text, movies)));
                else reject(new Error('Could not read the catalog.'));
            };
            worker.postMessage({ text, movies });
        });
    }

    function library(source) {
        const cache = new Map();
        async function request(action, params) {
            const result = await window.ondaDesktopNetwork.get(api(source, action, params), 'application/json', false);
            if (!result.text) throw new Error('Missing data.');
            return result.text;
        }
        function cached(key, load) {
            if (!cache.has(key)) cache.set(key, load().catch(error => {
                cache.delete(key);
                throw error;
            }));
            return cache.get(key);
        }
        return {
            categories(movies) {
                const action = movies ? 'get_vod_categories' : 'get_series_categories';
                return cached(action, async () => {
                    const rows = JSON.parse(await request(action));
                    return rows.filter(row => row?.category_name && /^\d{1,20}$/.test(row.category_id));
                });
            },
            titles(movies, category) {
                const action = movies ? 'get_vod_streams' : 'get_series';
                const load = async () => readTitles(await request(action, category ? { category_id: category } : {}), movies);
                return category ? load() : cached(action, load);
            },
            async seasons(id) {
                return seasons(JSON.parse(await request('get_series_info', { series_id: id })));
            },
        };
    }

    function element(tag, style, text) {
        const node = document.createElement(tag);
        node.className = style;
        if (text !== undefined) node.textContent = text;
        return node;
    }

    function button(label, style, key, click) {
        const node = element('button', style, label);
        node.dataset.focus = 'vod-' + key;
        node.onclick = click;
        return node;
    }

    function picker(label, change) {
        const node = element('select', 'vod-select');
        node.dataset.focus = 'vod-' + label;
        node.setAttribute('aria-label', label);
        node.onchange = () => change(node.value);
        return node;
    }

    function problem(host, message, retry) {
        host.replaceChildren(element('p', '', message), button('Retry', 'button', 'retry', retry));
    }

    function build(host, sources, actions) {
        const root = element('section', 'vod');
        const header = element('header', 'vod-head');
        header.append(element('h1', '', 'Movies & Shows'));
        root.append(header);
        if (!sources.length) {
            const empty = element('div', 'empty');
            empty.append(element('p', '', 'Connect an Xtream Codes playlist to browse movies and shows.'),
                button('Add playlist', 'button primary', 'add', actions.addPlaylist));
            root.append(empty);
            return { root, back: () => false };
        }

        let source = sources[0];
        let catalog = library(source);
        let movies = true;
        let requestId = 0;
        let timer;
        let previous;
        let playing;
        const browse = element('div', 'vod-browse');
        const detail = element('div', 'vod-detail');
        const toolbar = element('div', 'vod-tools');
        const results = element('div', 'vod-results');
        const kinds = element('div', 'vod-kinds');
        const search = element('input', 'search-field');
        search.type = 'search';
        search.setAttribute('aria-label', 'Search titles');
        search.dataset.focus = 'vod-search';
        search.oninput = () => {
            clearTimeout(timer);
            requestId++;
            timer = setTimeout(load, 160);
        };
        const categories = picker('Category', load);
        const movieButton = button('Movies', '', 'movies', () => selectKind(true));
        const showButton = button('Shows', '', 'shows', () => selectKind(false));
        kinds.append(movieButton, showButton);
        if (sources.length > 1) {
            const providers = picker('Playlist source', index => {
                source = sources[index];
                catalog = library(source);
                if (previous) back();
                selectKind(movies);
            });
            sources.forEach((entry, index) => providers.add(new Option(entry.name, index)));
            header.append(providers);
        }
        toolbar.append(kinds, categories, search);
        const history = element('section', 'vod-history');
        const watch = window.OndaWatch;
        browse.append(toolbar, history, results);
        detail.hidden = true;
        root.append(browse, detail);

        function selectKind(next) {
            movies = next;
            showHistory();
            movieButton.setAttribute('aria-pressed', String(movies));
            showButton.setAttribute('aria-pressed', String(!movies));
            search.placeholder = movies ? 'Search all movies' : 'Search all shows';
            categories.replaceChildren();
            load();
        }

        async function load() {
            clearTimeout(timer);
            const ticket = ++requestId;
            const query = search.value.trim();
            categories.hidden = !!query || !categories.length;
            results.replaceChildren(element('p', '', query ? 'Searching titles…' : 'Loading titles…'));
            try {
                if (!query && !categories.length) {
                    const rows = await catalog.categories(movies);
                    if (ticket !== requestId) return;
                    for (const row of rows) categories.add(new Option(row.category_name, row.category_id));
                    categories.hidden = !rows.length;
                }
                const rows = await catalog.titles(movies, query ? '' : categories.value);
                if (ticket !== requestId) return;
                grid(query ? matches(rows, query) : rows, query);
            } catch {
                if (ticket === requestId) problem(results, 'Couldn’t load titles. Check your connection or try another category.', load);
            }
        }

        function play(node, item, show, next) {
            playing = { node, scroll: host.scrollTop };
            const channel = stream(source, item, show);
            channel.watch = { source: source.id, item, show, next };
            actions.play(channel);
        }

        function progress(record) {
            if (!record) return '';
            if (record.done) return '✓ Watched';
            return Math.ceil((record.duration - record.time) / 60) + ' min left';
        }

        function showHistory() {
            const records = watch.recent(source.id, movies);
            history.replaceChildren();
            if (!records.length) return;
            const pending = records.filter(r => !r.done || r.next);
            const tabs = element('div', 'vod-kinds');
            const list = element('div', 'vod-strip');
            const resume = button('Continue watching', '', 'continue', () => show(true));
            const recent = button('Recently watched', '', 'recent', () => show(false));
            if (pending.length) tabs.append(resume);
            tabs.append(recent);
            history.append(tabs, list);
            function show(continuing) {
                resume.setAttribute('aria-pressed', String(continuing));
                recent.setAttribute('aria-pressed', String(!continuing));
                list.replaceChildren();
                for (const r of (continuing ? pending : records).slice(0, 20)) {
                    const item = continuing && r.done ? r.next : r.item;
                    const card = button('', 'vod-watch', 'watch-' + r.id, async () => {
                        if (!r.show) return play(card, item);
                        if (!continuing) return openShow(card, r.show);
                        if (!r.done) return play(card, item, r.show, r.next);
                        // Refresh the episode list before moving into a new episode.
                        const ticket = ++requestId;
                        try {
                            const groups = await catalog.seasons(r.show.id);
                            if (ticket !== requestId) return;
                            const episode = groups.find(g => g.season === item.season)?.episodes.find(e => e.id === item.id);
                            if (episode) return play(card, item, r.show, watch.nextEpisode(groups, item.season, episode));
                        } catch { /* Offer the episode picker and its retry action. */ }
                        if (ticket === requestId) openShow(card, r.show);
                    });
                    const episode = r.show ? 'S' + item.season + ' E' + (item.number || '–') + ' · ' : '';
                    const text = continuing && r.done ? 'Play next' : progress(r);
                    card.append(element('strong', 'vod-name', (r.show || item).name), element('span', '', episode + text));
                    if (!r.done) {
                        const bar = element('progress', '');
                        bar.value = r.time / r.duration;
                        card.append(bar);
                    }
                    list.append(card);
                }
            }
            show(!!pending.length);
        }

        function grid(rows, query) {
            const count = rows.length.toLocaleString();
            const summary = !rows.length ? (query ? 'No matching titles.' : 'No titles in this category.') :
                query && rows.length === 500 ? 'First 500 matches. Refine your search for more specific results.' :
                    count + (rows.length === 1 ? ' title' : ' titles');
            const cards = element('div', 'vod-grid');
            results.replaceChildren(element('p', 'vod-summary', summary), cards);
            let index = 0;
            const more = button('Show more', 'button', 'more', append);
            function append() {
                for (const row of rows.slice(index, index + 48)) {
                    const card = button('', 'vod-card', 'title-' + row.id, () => {
                        if (movies) play(card, row);
                        else openShow(card, row);
                    });
                    card.title = row.name;
                    const poster = element('span', 'vod-poster', row.name.slice(0, 1));
                    poster.setAttribute('aria-hidden', 'true');
                    if (row.art && URL.canParse(row.art, source.base)) {
                        const url = new URL(row.art, source.base);
                        if (/^https?:$/.test(url.protocol) && !url.username && !url.password) {
                            const image = new Image();
                            image.alt = '';
                            image.loading = 'lazy';
                            image.onerror = () => image.remove();
                            image.src = url.href;
                            poster.append(image);
                        }
                    }
                    card.append(poster, element('span', 'vod-name', row.name));
                    cards.append(card);
                    index++;
                }
                if (index >= rows.length) more.remove();
            }
            results.append(more);
            append();
        }

        async function openShow(card, show) {
            const ticket = ++requestId;
            previous = { node: card, scroll: host.scrollTop };
            browse.hidden = true;
            detail.hidden = false;
            const close = button('‹  Back to shows', 'button', 'back', back);
            const list = element('div', 'vod-episodes');
            detail.replaceChildren(close, element('h2', '', show.name), list);
            host.scrollTop = 0;
            close.focus();
            async function loadEpisodes() {
                list.replaceChildren(element('p', '', 'Loading episodes…'));
                try {
                    const items = await catalog.seasons(show.id);
                    if (ticket !== requestId) return;
                    if (!items.length) return list.replaceChildren(element('p', '', 'No episodes available.'));
                    const season = picker('Season', index => display(items[index]));
                    items.forEach((item, index) => season.add(new Option('Season ' + item.season, index)));
                    detail.insertBefore(season, list);
                    function display(item) {
                        list.replaceChildren();
                        for (const episode of item.episodes) {
                            const row = button('', 'vod-episode', 'episode-' + episode.id, () =>
                                play(row, { ...episode, season: item.season }, show, watch.nextEpisode(items, item.season, episode)));
                            row.dataset.watch = source.id + '-series-' + episode.id;
                            row.append(element('span', '', episode.number || '▶'), element('strong', '', episode.name),
                                element('small', '', progress(watch.find(row.dataset.watch))));
                            list.append(row);
                        }
                    }
                    const last = watch.recent(source.id, false).find(r => r.show.id === show.id);
                    season.selectedIndex = Math.max(0, items.findIndex(g => g.season === last?.item.season));
                    display(items[season.selectedIndex]);
                } catch {
                    if (ticket === requestId) problem(list, 'Couldn’t load episodes.', loadEpisodes);
                }
            }
            await loadEpisodes();
        }

        function restore(position) {
            host.scrollTop = position.scroll;
            position.node.focus({ preventScroll: true });
        }

        function back() {
            if (previous) {
                requestId++;
                detail.hidden = true;
                browse.hidden = false;
                restore(previous);
                previous = null;
                return true;
            }
            if (search.value) {
                search.value = '';
                load();
                search.focus();
                return true;
            }
            return false;
        }

        selectKind(true);
        return {
            root, back,
            dispose() {
                clearTimeout(timer);
                requestId++;
            },
            resume() {
                if (playing) {
                    showHistory();
                    for (const row of detail.querySelectorAll('[data-watch]'))
                        row.lastChild.textContent = progress(watch.find(row.dataset.watch));
                    if (!playing.node.isConnected)
                        playing.node = [...history.querySelectorAll('button')].find(b =>
                            b.dataset.focus === playing.node.dataset.focus) || history.querySelector('button') || search;
                    restore(playing);
                }
                playing = null;
            },
        };
    }

    let view;
    let previousSources = [];
    window.OndaCatalog = {
        render(host, playlists, actions) {
            const sources = playlists.map(provider).filter(Boolean);
            if (!view || sources.length !== previousSources.length || sources.some((source, i) =>
                Object.keys(source).some(key => source[key] !== previousSources[i][key]))) {
                view?.dispose?.();
                previousSources = sources;
                view = build(host, sources, actions);
            }
            host.append(view.root);
            if (view.resume) queueMicrotask(view.resume);
        },
        reset(playlists, remembered) {
            window.OndaWatch.reset(playlists, remembered);
            view?.dispose?.();
            view = null;
            previousSources = [];
        },
        back: () => view?.back() || false,
    };
})();
