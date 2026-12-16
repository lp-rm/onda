const { test } = require('node:test');
const assert = require('node:assert/strict');
const { history, matchDelay, nextEpisode } = require('../watch.js');

function sample(offset, repeated = false) {
    const rows = [];
    for (let bin = 0; bin < 300; bin++) {
        const period = repeated ? 27 : 24 + Math.floor(bin / 60) * 3;
        const speaking = bin % period < 12;
        rows.push([bin * 100, 0, speaking ? 2400 + bin : 12]);
        if (speaking) rows.push([bin * 100 + offset, (bin + 1) * 100 + offset, -1]);
    }
    return rows;
}

test('match compensates early and late captions with the correct sign', () => {
    for (const ms of [1200, -800, 0, -100, 2600]) assert.equal(matchDelay(sample(ms)), 0 - ms);
});

test('missing audio, silence, missing subtitles and ambiguous rhythms cannot change timing', () => {
    const data = sample(1200);
    assert.equal(matchDelay(data.filter(r => r[2] < 0)), null);
    assert.equal(matchDelay(data.map(r => [r[0], r[1], Math.min(0, r[2])])), null);
    assert.equal(matchDelay(data.filter(r => r[2] >= 0)), null);
    assert.equal(matchDelay(sample(1200, true)), null);
});

test('only move to consecutive episodes, including across seasons', () => {
    const one = { id: '1', number: 1 }, two = { id: '2', number: 2 }, three = { id: '3', number: 3 };
    const seasons = [{ season: 1, episodes: [one, two] }, { season: 2, episodes: [one] }];
    assert.deepEqual(nextEpisode(seasons, 1, one), { ...two, season: 1 });
    assert.deepEqual(nextEpisode(seasons, 1, two), { ...one, season: 2 });
    assert.equal(nextEpisode(seasons, 2, one), undefined);
    seasons[0].episodes = [one, three];
    assert.equal(nextEpisode(seasons, 1, one), undefined);
    assert.equal(nextEpisode(seasons, 0, one), undefined);
});

test('restart retains per-episode positions, one history card per show and only remembered playlists', () => {
    let saved;
    const store = { readWatch: () => saved, writeWatch: s => { saved = s; } };
    const lib = history(store);
    lib.reset([{ id: 'p' }, { id: 'tmp' }], new Set(['p']));
    const show = { id: '42' };
    lib.save({ id: 'a', url: 'private', watch: { source: 'p', show, item: { id: '1' } } }, 25, 100, false, { 3: -100 });
    lib.save({ id: 'b', watch: { source: 'p', show, item: { id: '2' } } }, 96, 100, false, {});
    lib.save({ id: 'c', watch: { source: 'tmp', item: { id: '1' } } }, 8, 100, false, {});
    assert.doesNotMatch(saved, /private|tmp/);
    const loaded = history(store);
    assert.equal(loaded.recent('p', false).length, 1);
    assert.equal(loaded.recent('p', false)[0].done, true);
    assert.equal(loaded.recent('p', true).length, 0);
    assert.equal(loaded.find('a').time, 25);
    assert.equal(loaded.find('a').delays[3], -100);
    loaded.reset([], new Set());
    assert.equal(saved, '[]');
});
