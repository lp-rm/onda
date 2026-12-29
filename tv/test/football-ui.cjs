const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require('playwright-core');

const matches = [
    ['portugal/liga-portugal-2', 'Liga Portugal 2', 'Penafiel vs Amarante', 'penafiel', 'live'],
    ['spain/laliga', 'LaLiga', 'Real Madrid vs Sevilla', 'madrid', ''],
    ['england/premier-league', 'Premier League', 'Liverpool vs Chelsea', 'liverpool', 'live'],
    ['portugal/liga-portugal', 'Liga Portugal', 'Benfica vs Sporting CP', 'derby', '']
];
const day = '<table class="ev">' + matches.map(([competition, league, name, slug, status]) => `
    <tr class="lg"><th><a href="/football/${competition}/">${league}</a></th></tr>
    <tr><td class="t"><time>20:00</time></td><td class="e"><a href="/football/cup/${slug}/">${name}</a></td>
    <td class="r">${status}</td><td class="ch"></td></tr>`).join('') + '</table>';
const derby = `<table class="cc">
    <tr id="c-gb"><td class="ch"><a href="/channel/uk/sky/">Sky Sports Football</a></td></tr>
    <tr id="c-es"><td class="ch"><a href="/channel/spain/dazn-2/">DAZN 2</a></td></tr>
    <tr id="c-br"><td class="ch"><a href="/channel/brazil/espn-4/">ESPN 4</a></td></tr>
    <tr id="c-pt"><td class="ch"><a href="/channel/portugal/btv/">Benfica TV</a></td></tr>
</table>`;

function seed() {
    const names = ['UK | Sky Sports Football HD', 'ES | DAZN 22 HD', 'ES | DAZN 2 HD',
        'BR | ESPN 4 HD', 'US | ESPN 4 HD', 'PT | BTV FHD', 'PT | Sport TV 1 HD', 'ES | DAZN 2 FHD'];
    const channels = names.map((name, i) => ({
        id: 'c' + i, name, group: 'Sports', url: location.origin + '/station-' + i + '.mp4',
        tvgId: name.includes('DAZN 2 ') ? 'dazn2.es' : ''
    }));
    const library = JSON.stringify({ playlists: [{ id: 'fixture', name: 'Local', channels }] });
    localStorage.setItem('onda-live-tv-v1', library);
    window.ondaDesktopStore = { read: () => library, write() {}, readWatch: () => null };
    async function request(url) {
        const response = await fetch(url);
        return { status: response.status, text: await response.text(), url };
    }
    window.ondaDesktopNetwork = { get: request, media: channel => channel.url };
    window.ondaTizenRequest = request;
}

for (const [platform, folder] of [['Windows', 'desktop/app/renderer'], ['Samsung', 'tv/tizen']]) {
    test(platform + ' football filters, broadcaster order and channel switching', async t => {
        const root = path.resolve(__dirname, '../../build', folder);
        const browser = await chromium.launch({ channel: 'chrome', headless: true });
        t.after(() => browser.close());
        const page = await browser.newPage({ viewport: { width: 1280, height: 720 } });
        page.setDefaultTimeout(4000);
        const errors = [];
        let unavailable = false;
        page.on('pageerror', e => errors.push(e.message));
        await page.addInitScript(seed);
        await page.route('**/*', route => {
            const url = new URL(route.request().url());
            if (url.hostname === 'onda.test') {
                const file = path.join(root, path.basename(url.pathname));
                if (fs.existsSync(file)) return route.fulfill({ path: file });
                // An unavailable stream must still allow changing channels.
                return route.fulfill({ status: 404 });
            }
            const headers = { 'Access-Control-Allow-Origin': '*' };
            if (url.hostname === 'whichchannel.tv') {
                if (unavailable) return route.fulfill({ headers, status: 503 });
                if (url.pathname === '/football/cup/derby/') return route.fulfill({ headers, body: derby });
                if (url.searchParams.get('sport') === 'football') return route.fulfill({ headers, body: day });
            }
            return route.fulfill({ headers, status: 404 });
        });
        await page.goto('http://onda.test/index.html');
        const nav = page.locator('[data-focus="nav-football"]');
        await nav.click();
        const cards = page.locator('button.football-match');
        const filter = name => page.locator('[data-focus="football-' + name + '"]').click();
        async function expectTeams(teams) {
            await cards.last().waitFor();
            const labels = await cards.allTextContents();
            assert.equal(labels.length, teams.length);
            teams.forEach((team, i) => assert.ok(labels[i].includes(team), labels[i] + ' should contain ' + team));
        }
        const all = ['Benfica', 'Liverpool', 'Real Madrid', 'Penafiel'];
        await expectTeams(all);
        await filter('Live');
        await expectTeams(['Liverpool', 'Penafiel']);
        await filter('Portugal');
        await expectTeams(['Benfica', 'Penafiel']);
        await filter('All');
        await expectTeams(all);
        unavailable = true;
        await page.locator('.football-refresh').click();
        await page.getByText('Couldn’t update matches').waitFor();
        await expectTeams(all);
        const match = cards.filter({ hasText: 'Benfica' }).filter({ hasText: 'Sporting CP' });
        await match.click();
        await page.locator('[data-focus="football-retry"]').waitFor();
        await page.keyboard.press('Escape');
        unavailable = false;
        await page.locator('.football-refresh').click();
        await page.locator('.football-refresh[aria-busy=false]').waitFor();
        assert.equal(await page.getByText('Couldn’t update matches').count(), 0);
        if (platform === 'Samsung') {
            await nav.focus();
            await page.keyboard.press('ArrowRight');
            for (const direction of ['Down', 'Down', 'Down', 'Up', 'Up', 'Up']) {
                await page.keyboard.press('Arrow' + direction);
                assert.equal(await page.locator('.football-match:focus').count(), 1);
            }
            assert.ok(await match.evaluate(card => card === document.activeElement));
            await page.keyboard.press('Enter');
        } else await match.click();
        const choices = page.locator('button.football-channel');
        await choices.first().waitFor();
        const rows = await choices.allTextContents();
        assert.equal(rows.length, 4);
        assert.ok(rows[2].includes('FHD · HD'));
        ['BTV', 'ESPN 4', 'DAZN 2', 'Sky Sports Football'].forEach((name, i) => assert.ok(rows[i].includes(name), rows[i]));
        if (platform === 'Samsung') {
            await page.locator('button.football-channel:focus').waitFor();
            await page.keyboard.press('Enter');
        } else await choices.first().click();
        await page.locator('[data-focus="retry-play"]').waitFor();
        const current = page.locator('#player-name');
        assert.equal(await current.innerText(), 'PT | BTV FHD');
        assert.equal(await page.locator('#player-current').textContent(), 'Benfica vs Sporting CP');
        assert.ok(await page.locator('#player-guide').isHidden());
        assert.ok(await page.locator('#previous').isDisabled());
        if (platform === 'Windows') await page.keyboard.press('PageUp');
        else await page.locator('#player').dispatchEvent('keydown', { key: 'ChannelUp' });
        assert.equal(await current.innerText(), 'BR | ESPN 4 HD');
        if (platform === 'Windows') await page.keyboard.press('PageDown');
        else await page.locator('#player').dispatchEvent('keydown', { key: 'ChannelDown' });
        assert.equal(await current.innerText(), 'PT | BTV FHD');
        await page.locator('#next').click();
        assert.equal(await current.innerText(), 'BR | ESPN 4 HD');
        await page.locator('#previous').click();
        assert.equal(await current.innerText(), 'PT | BTV FHD');
        await page.locator('#player-channels').click();
        await choices.first().waitFor();
        assert.deepEqual(await choices.allTextContents(), rows);
        await page.keyboard.press('Escape');
        await page.keyboard.press('Escape');
        await nav.waitFor();
        assert.equal(await nav.getAttribute('aria-current'), 'page');
        await expectTeams(all);
        assert.ok(await match.evaluate(card => card === document.activeElement));
        assert.deepEqual(errors, []);
    });
}
