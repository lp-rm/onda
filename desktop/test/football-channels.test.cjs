const assert = require('node:assert/strict');
const test = require('node:test');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const window = { ondaDesktopNetwork: {} };
for (const file of ['../../tv/src/data.js', '../../tv/src/quality.js', '../football-channels.js']) {
    vm.runInNewContext(fs.readFileSync(path.join(__dirname, file), 'utf8'), { window, URL });
}
const { key, match, label } = window.OndaFootballChannels;
function channel(name, tvgId, group = 'Sports') {
    return { id: name, name, group, tvgId };
}
function lineup(channels, stations, competition) {
    const markets = new Map(Object.entries(stations).map(([code, names]) => [code, new Set(names)]));
    return Array.from(match(channels, markets, competition));
}

test('Portugal, Brazil and Spain keep their backups after distinct stations in each market', () => {
    const pt = channel('PT| BTV 1 FHD'), ptBackup = channel('[PT] BTV 1 HD');
    const br = channel('BR| ESPN 3 HD'), brBackup = channel('ESPN 3 SD', 'espn3.br');
    const other = channel('ESPN 4 HD'), es = channel('ES| DAZN 1 HD');
    const esBackup = channel('DAZN 1 SD', null, 'ES | Sports');
    const fr = channel('FR| BEIN SPORTS 1 HD'), uk = channel('UK| TNT SPORT 1 50 FPS');
    const stations = { fr: ['beIN Sports 1'], gb: ['TNT Sports 1'], es: ['DAZN 1'],
        br: ['ESPN3', 'ESPN 4'], pt: ['Benfica TV', 'Benfica TV - BTV 1'] };
    const rows = [fr, es, esBackup, br, brBackup, uk, pt, ptBackup, other, { ...br }];
    assert.deepEqual(lineup(rows, stations), [pt, ptBackup, br, other, brBackup, es, esBackup, fr, uk]);
    assert.deepEqual(lineup(rows, {}), []);
});

test('Portuguese Sport TV+ is excluded without losing numbered, international or grouped feeds', () => {
    const channels = ['FHD', 'HD', 'HD [BK]'].map(q => channel('PT: Sport TV 2 ' + q, 'sporttv2.pt'));
    const [row] = window.OndaQuality.group({ id: 'list', channels }, true);
    const foreign = channel('BR| Sport TV+ HD');
    const stations = { pt: ['Sport TV2', 'Sport TV Plus', 'Sport TV Mais'], br: ['Sport TV+'] };
    const found = lineup([foreign, channel('PT| SPORT.TV PLUS HD [BK]'), channel('SPORT TV+ HD', 'sporttvplus.pt'),
        channel('PT| Sport TV + Plus'), channel('[PT] SPORT TV MAIS'), row, channel('SPORT TV+'),
        channel('PT| Sport TV 21 HD'), channel('PT| Sport TV 2 +1')], stations);
    assert.deepEqual(found, [row, foreign]);
    assert.equal(found[0], row);
    assert.equal(found[0].sources.length, 3);
    assert.equal(key('Sport TV Mais'), 'sporttv+');
    assert.equal(key('Sport TV + Plus'), 'sporttv+');
});

test('UEFA relays only supplement European competitions and normal PPV slots stay hidden', () => {
    const relay = channel('UEFA-PT| SPORT TV 1 4K', 'sporttv1.pt', 'VIP | UEFA PPV');
    const dazn = channel('PT| DAZN SPORT 2 HD [BK]'), sport = channel('PT| SPORT TV 1 FHD');
    const sky = channel('UK| SKY SPORTS MAIN EVENTS 50 FPS');
    const rows = [relay, sky, dazn, sport, channel('PT| DAZN SPORT 1 HD'), channel('UK| TNT SPORT 1', null, 'UK PPV')];
    const stations = { pt: ['DAZN2 Portugal', 'Sport TV1'], uk: ['Sky Sports Main Event', 'TNT Sports 1'] };
    assert.deepEqual(lineup(rows, stations, 'portugal/liga-portugal'), [dazn, sport, sky]);
    for (const slug of ['champions-league', 'europa-league', 'conference-league', 'euro', 'uefa-nations-league']) {
        assert.deepEqual(lineup(rows, stations, 'europe/' + slug), [dazn, sport, relay, sky]);
    }
});

test('guide aliases cannot override mismatched channel numbers, regions or plus signs', () => {
    const de = channel('DE| DAZN 1 BAR HD', 'dazn1.de');
    const es = { ...channel('ES| DAZN 1 ESPAÑA HD'), tvgName: 'DAZN 1' };
    const fr = channel('FR| BEIN SPORTS MAX4 HD (EVENT ONLY)', 'beinsportsmax4.fr');
    const stations = { de: ['DAZN 1', 'Sky Sport 1'], es: ['DAZN 1'], fr: ['beIN Sports MAX 4', 'CANAL+ Sport'] };
    assert.deepEqual(lineup([de, es, fr, channel('DE| DAZN 11 HD', 'dazn1.de'), channel('DE| DAZN 1 +1', 'dazn1.de'),
        channel('DE| SKY SPORT F1 HD', 'skysport1.de'), channel('FR| Canal Sport'), channel('DAZN 1', 'dazn1.pt'),
        channel('Cinema', null, 'DAZN 1')], stations), [es, de, fr]);
    assert.equal(key('DAZN España'), 'daznespana');
    assert.notEqual(key('الرياضية 1'), key('1'));
});

test('Arabic beIN, Argentine ESPN and international alternatives stay distinct', () => {
    const bein = channel('AR| BEIN SPORTS 02 HD'), backup = channel('AR| BEIN SPORTS 02 HD [BK1]');
    const espn = channel('ARG| ESPN 2 FHD'), za = channel('DSTV| SUPER SPORT PREMIER LEAGUE HD');
    const stations = { qa: ['beIN Sports MENA 2'], ar: ['ESPN 2'], za: ['SuperSport Premier League'] };
    assert.deepEqual(lineup([bein, backup, espn, za, channel('FR| BEIN SPORTS 2 HD'), channel('AR| BEIN SPORTS 12'),
        channel('AR| BEIN SPORTS MAX 2')], stations), [bein, espn, za, backup]);
    assert.equal(key('beIN Sports HD 2'), 'beinsports2');
    assert.equal(key('beIN Sport Arabia 2 HD'), 'beinsports2');
});

test('picker separates country, quality and event-only information from the display name', () => {
    assert.deepEqual({ ...label(channel('PT| BTV 1 FHD')) }, { title: 'BTV 1', detail: 'Portugal', quality: 'FHD' });
    assert.deepEqual({ ...label(channel('FR| BEIN SPORTS MAX4 HD (EVENT ONLY)')) },
        { title: 'BEIN SPORTS MAX4', detail: 'France · Event only', quality: 'HD' });
    assert.deepEqual({ ...label(channel('Sport TV 1')) }, { title: 'Sport TV 1', detail: 'Sports', quality: '' });
    assert.equal(label(channel('AR| BEIN SPORTS 02 HD')).detail, 'Middle East');
    const legacy = {};
    vm.runInNewContext(fs.readFileSync(path.join(__dirname, '../football-channels.js'), 'utf8'), { window: legacy, Intl: {} });
    assert.equal(legacy.OndaFootballChannels.label(channel('UEFA-UK| SKY SPORTS HD')).detail, 'United Kingdom');
    assert.equal(legacy.OndaFootballChannels.label(channel('BR| ESPN 3 HD')).detail, 'Brazil');
});
