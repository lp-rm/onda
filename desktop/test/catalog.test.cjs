const assert = require('node:assert/strict');
const test = require('node:test');
const { provider, api, stream, titles, matches, seasons } = require('../catalog.js');

const source = provider({
    id: 'list',
    name: 'Local',
    source: 'https://tv.invalid/panel/get.php?username=a%2Bb&password=x%26y%2Fz&type=m3u_plus&output=ts',
});

test('Xtream catalogs preserve subpaths and encode each credential once', () => {
    assert.equal(provider({ source: 'https://tv.invalid/playlist.m3u' }), null);
    assert.equal(provider({ source: 'file:///get.php?username=a&password=b' }), null);
    assert.equal(provider({ source: 'https://tv.invalid/get.php?username=a' }), null);
    assert.equal(api(source, 'get_vod_streams', { category_id: '13' }),
        'https://tv.invalid/panel/player_api.php?username=a%2Bb&password=x%26y%2Fz&action=get_vod_streams&category_id=13');
});

test('movie search is partial, accent-insensitive and independent of word order', () => {
    const movies = titles(JSON.stringify([
        { stream_id: 91, name: 'Café Central', stream_icon: '/cover.jpg', container_extension: '.MKV' },
        { stream_id: 92, title: 'Central Library', container_extension: '../bad' },
        { stream_id: '91', name: 'Duplicate' },
        { stream_id: '../93', name: 'Invalid' },
        { stream_id: 94 },
    ]), true);
    assert.equal(movies.length, 2);
    assert.deepEqual(matches(movies, 'tral   CAFE'), [movies[0]]);
    const movie = stream(source, movies[0]);
    assert.equal(movie.onDemand, true);
    assert.equal(movie.url, 'https://tv.invalid/panel/movie/a%2Bb/x%26y%2Fz/91.mkv');
    assert.equal(stream(source, movies[1]).url.endsWith('92.mp4'), true);
    assert.throws(() => titles('{}', true));
});

test('show catalogs support grouped and flat episodes, sort numerically and skip invalid IDs', () => {
    const [show] = titles('[{"series_id":"51","name":"North Shore","cover":"poster.jpg"}]', false);
    const episodes = [
        { id: '54', episode_num: '12', season: 2 },
        { id: 53, episode_num: 2, season: 2, title: 'Home', container_extension: 'mp4' },
        { id: '53', episode_num: 2, season: 2 },
        { id: 'x', episode_num: 3, season: 2 },
    ];
    const grouped = seasons({ episodes: { 2: episodes, 0: [{ id: 52, title: 'Pilot' }] } });
    assert.deepEqual(grouped.map(item => item.season), [0, 2]);
    assert.deepEqual(grouped[1], seasons({ episodes })[0]);
    assert.deepEqual(grouped[1].episodes.map(item => item.name), ['Home', 'Episode 12']);
    const episode = stream(source, grouped[1].episodes[0], show);
    assert.equal(episode.url, 'https://tv.invalid/panel/series/a%2Bb/x%26y%2Fz/53.mp4');
    assert.equal(episode.group, 'North Shore');
    assert.equal(episode.logo, show.art);
    assert.throws(() => seasons({}));
});

test('broad searches keep the first 500 results in provider order', () => {
    const results = matches(Array.from({ length: 550 }, (_, i) => ({ id: i, key: 'library' })), 'LIB');
    assert.equal(results.length, 500);
    assert.equal(results.at(-1).id, 499);
});
