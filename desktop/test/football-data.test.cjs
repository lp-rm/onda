const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const { chromium } = require(require.resolve('playwright-core', { paths: [path.join(__dirname, '../../tv')] }));

test('football fixtures, crests and broadcaster lookups in the renderer', async t => {
    const browser = await chromium.launch({ channel: 'chrome', headless: true });
    t.after(() => browser.close());
    const page = await browser.newPage({ timezoneId: 'Europe/Berlin' });
    const downloads = [];
    await page.route('**/*', route => {
        downloads.push(route.request().url());
        return route.abort();
    });
    await page.addScriptTag({ path: path.join(__dirname, '../football-channels.js') });
    await page.addScriptTag({ path: path.join(__dirname, '../football-data.js') });
    const result = await page.evaluate(async () => {
        const api = window.OndaFootballData;
        const date = new Date(2026, 6, 9);
        const paths = [];
        const league = id => `<tr class="lg"><th><a href="/football/${id}/">${id}</a></th></tr>`;
        const row = (name, status = '') => `
            <tr><td><time datetime="2026-07-09T17:00:00Z">17:00</time></td>
            <td class="e"><a href="/football/cup/${name.split(' ')[0].toLowerCase()}/">${name}</a></td>
            <td class="r">${status}</td><td class="ch">
                <a href="/channel/portugal/btv/">Benfica TV</a><a href="/channel/portugal/btv1/">BTV1 HD</a>
                <a href="/channel/portugal/plus/">Sport TV+</a><a href="/channel/portugal/s1/">Sport TV 1</a>
            </td></tr>`;
        const matches = await api.day(date, async url => {
            paths.push(url);
            if (url.includes('2026-07-08')) return '<table class="ev">' + league('england/premier-league') +
                row('Early vs Rovers').replace('09T17:00', '08T23:30') + row('Old vs Match').replace('09T', '08T') + '</table>';
            const body = url.includes('finished=1') ? league('europe/champions-league') + row('Finished vs Team', '1-0')
                : url.includes('page=2') ? league('portugal/liga-portugal') + row('Benfica vs Sporting CP', 'live')
                : league('england/premier-league') + row('Hull vs Leeds') + league('portugal/liga-portugal') +
                    row('Porto vs Braga') + '<tr><td class="e"><a href="//other.test">Bad</a></td></tr>';
            return `<img src="https://other.test/x"><table class="ev">${body}</table>` +
                (!url.includes('page=') && !url.includes('finished=') ? '<div class="pager"><a>2</a></div>' +
                    '<div class="views"><a href="?finished=1"><small>1</small></a></div>' : '');
        });
        const guide = `<section class="calendarGame" data-date="2026-07-09"><div class="gameMatch">
            <div class="homeTeam"><p>SL Benfica</p></div><div class="awayTeam"><p>Sporting</p></div>
            <div class="gameTime"><h4>18:00</h4></div><div class="badge-logo"><div class="col-12">BTV</div></div>
            <iframe src="https://other.test/frame"></iframe></div>
            <div class="gameMatch"><div class="homeTeam"><p>Hull City</p></div><div class="awayTeam"><p>Leeds United</p></div>
            <div class="gameTime"><h4>18:00</h4></div><div class="badge-logo"><div class="col-12">DAZN 3</div></div></div></section>`;
        const team = (name, id) => ({ name, id, imageVersion: 4 });
        const game = (home, away) => ({ startTime: '2026-07-09T17:00:00+00:00', homeCompetitor: home, awayCompetitor: away });
        const scores = JSON.stringify({ games: [game(team('Benfica', 888), team('Sporting', 890)),
            game(team('Porto', '../img'), team('Braga', 2)),
            game(team('Hull City', 11), { ...team('Leeds United', 36), shortName: 'Leeds' })] });
        const extra = await api.extras(date, async url => url.includes('vsports.pt') ? guide : scores);
        const [derby, porto, early, hull] = api.applyExtras(matches, extra);
        const noCookie = api.applyExtras([{ ...matches[0], portugalTv: [] }], extra)[0];
        const aliases = api.applyExtras([{ ...hull, portugalTv: [] }], extra)[0];
        const detail = `<table><tr id="c-pt"><td class="ch"><a href="/channel/btv/">Benfica TV</a>
            <a href="/channel/plus/">Sport TV+</a><a href="/channel/s1/">Sport TV 1</a></td></tr>
            <tr id="c-gb"><td class="ch"><a href="/channel/sky/">Sky Sports</a></td>
            <td class="net"><a href="/channel/stream/">App</a></td></tr></table>`;
        const stations = await api.stations(derby, async url => { paths.push(url); return detail; });
        const unverified = await api.stations(matches[0], async () => detail);
        const missing = await api.extras(date, async () => { throw new Error('offline'); });
        return { paths, names: matches.map(m => m.name), live: derby.live, time: derby.time, early: early.time,
            noCookie: noCookie.portugalTv, aliases: aliases.portugalTv,
            verified: derby.portugalTv, unverified: api.applyExtras(matches, missing)[0].portugalTv,
            unverifiedStationNames: Array.from(unverified.get('pt')),
            crests: [derby.homeCrest, derby.awayCrest, hull.homeCrest, porto.homeCrest].map(url => url ? url.split('/').pop() : ''),
            stations: Array.from(stations, ([country, names]) => [country, Array.from(names)]) };
    });
    const day = 'https://whichchannel.tv/2026-07-09/?sport=football&all=1';
    assert.deepEqual(result.paths, [day.replace('-09/', '-08/'), day, day + '&page=2', day + '&finished=1',
        'https://whichchannel.tv/football/cup/benfica/']);
    assert.deepEqual(result.names, ['Benfica vs Sporting CP', 'Porto vs Braga', 'Early vs Rovers', 'Hull vs Leeds', 'Finished vs Team']);
    assert.equal(result.live, true);
    assert.equal(result.time, '19:00');
    assert.equal(result.early, '01:30');
    assert.deepEqual(result.noCookie, ['BTV']);
    assert.deepEqual(result.aliases, ['DAZN 3']);
    assert.deepEqual(result.verified, ['Benfica TV']);
    assert.deepEqual(result.unverified, ['Benfica TV', 'Sport TV 1']);
    assert.deepEqual(result.unverifiedStationNames, ['Benfica TV', 'Sport TV 1']);
    assert.deepEqual(result.crests, ['888', '890', '11', '']);
    assert.deepEqual(result.stations, [['pt', ['Benfica TV']], ['gb', ['Sky Sports']]]);
    assert.deepEqual(downloads, []);
});
