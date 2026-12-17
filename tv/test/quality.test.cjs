const assert = require('node:assert/strict');
const test = require('node:test');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const window = { ondaDesktopNetwork: {} };
for (const name of ['data', 'quality']) vm.runInNewContext(
    fs.readFileSync(path.join(__dirname, '../src/' + name + '.js'), 'utf8'), { window, URL }
);
const { group, order, savedRows } = window.OndaQuality;
function channel(label, custom = {}) {
    return { id: label, name: 'TV| Team+ 1 ' + label, group: 'Sports', tvgId: 'guide', ...custom };
}
const channels = ['HD', 'SD', 'HD [BK]', 'FHD', '4K', 'HEVC'].map(q => channel(q));
const playlist = { id: 'list', channels };

test('quality choices are ordered, reversible and scoped to a playlist', () => {
    const [row] = group(playlist, true);
    assert.deepEqual(Array.from(row.sources, s => s.label), ['4K', 'FHD', 'HD', 'HD backup', 'SD', 'HEVC']);
    assert.equal(row.id, '4K');
    assert.equal(row.qualityKey, group({ id: 'list', channels: [...channels].reverse() }, true)[0].qualityKey);
    assert.notEqual(row.qualityKey, group({ id: 'other', channels }, true)[0].qualityKey);
    assert.equal(group(playlist, false), channels);
    assert.equal(window.OndaData.searchChannels([row], 'Team hd bk').length, 1);
    assert.equal(window.OndaData.searchChannels([row], 'Team fhd bk').length, 0);
    const queue = order(row, 'HD', 0);
    assert.equal(queue.shift().label, 'HD');
    assert.equal(queue.shift().label, 'HD backup');
    assert.equal(queue.shift().label, 'SD');
    assert.equal(order(row, 'HD', 0)[0].label, 'HD');
    assert.equal(order(row, 'missing', 1)[0].label, 'FHD');
    assert.equal(order(row, null, 0)[0].label, '4K');
});

test('both saved versions retain their original IDs across grouping and reordering', () => {
    const [row] = group(playlist, true);
    const map = new Map(channels.map(c => [c.id, row]));
    map.set('solo', { id: 'solo' });
    const ids = ['HD', 'solo', 'FHD'];
    const saved = savedRows(new Set(ids), map);
    assert.deepEqual([...saved.keys()], ['4K', 'solo']);
    assert.deepEqual([...saved.get('4K')], ['HD', 'FHD']);
    assert.deepEqual(['solo', '4K'].flatMap(id => saved.get(id)), ['solo', 'HD', 'FHD']);
    assert.deepEqual(ids, ['HD', 'solo', 'FHD']);
});

test('ambiguous sets, codec-only variants and regions stay separate', () => {
    for (const extra of [channel('HD', { tvgId: '' }), channel('HD', { group: 'PPV' }),
        channel('HD', { tvgId: 'other' }), channel('HD', { name: 'TV| Team 1 HD' }),
        channel('HD', { name: 'TV| Team+ 2 HD' }), channel('HD', { name: 'TV| Team+ 1 +1 HD' }),
        channel('HEVC'), channel('FHD [BK]')]) {
        assert.equal(group({ channels: [channel('FHD'), extra] }, true).length, 2);
    }
    for (const extra of [channel(''), channel('HD', { id: 'other' })]) {
        assert.equal(group({ channels: [channel('FHD'), channel('HD'), extra] }, true).length, 3);
    }
});
