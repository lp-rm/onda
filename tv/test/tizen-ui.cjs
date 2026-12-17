const { test } = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const fs = require('node:fs');
const { chromium } = require('playwright-core');

const root = path.resolve(__dirname, '../../build/tv/tizen');

function seed() {
    if (localStorage.seeded) return;
    const channels = Array.from({ length: 92 }, (_, n) => ({
        id: 'c' + n, name: n ? 'Test station ' + n : 'News HD', group: 'Group ' + (n % 23),
        tvgId: 'guide' + n, url: 'https://fixture.test/live/user/test/' + n + '.ts'
    }));
    channels.push({ ...channels[0], name: 'News FHD', id: 'high', url: 'https://fixture.test/live/user/test/100.ts' });
    // Older Samsung libraries omitted the logo field, including on grouped favorites.
    const playlist = { id: 'test', name: 'Local test', channels,
        source: 'https://fixture.test/get.php?username=user&password=test' };
    localStorage.setItem('onda-live-tv-v1', JSON.stringify({ playlists: [playlist], favorites: ['c0', 'c1', 'c2'] }));
    localStorage.seeded = 'yes';
}

// Check actual foreground/background pairs, including selection and focus on top of each other.
function appearance() {
    const failures = [];
    function luminance(css) {
        const c = css.match(/[0-9.]+/g).slice(0, 3).map(n => n / 255)
            .map(n => n <= .04045 ? n / 12.92 : ((n + .055) / 1.055) ** 2.4);
        return .2126 * c[0] + .7152 * c[1] + .0722 * c[2];
    }
    const root = document.getElementById('overlay').hidden ? document.body : document.getElementById('dialog');
    for (const el of root.querySelectorAll('button, strong, p, small, h1, h2, input, .vod-name, .quality-summary')) {
        if (!el.getClientRects().length || el.disabled) continue;
        const style = getComputedStyle(el);
        let parent = el;
        while (parent && getComputedStyle(parent).backgroundColor === 'rgba(0, 0, 0, 0)') parent = parent.parentElement;
        if (!parent) continue;
        const a = luminance(style.color), b = luminance(getComputedStyle(parent).backgroundColor);
        if ((Math.max(a, b) + .05) / (Math.min(a, b) + .05) < 4.5) failures.push(el.dataset.focus || el.className || el.tagName);
    }
    return failures;
}

for (const height of [720, 1080]) test('Samsung remote and both palettes at ' + height + 'p', async t => {
    const browser = await chromium.launch({ channel: 'chrome', headless: true });
    t.after(() => browser.close());
    const page = await browser.newPage({ viewport: { width: height * 16 / 9, height } });
    page.setDefaultTimeout(4000);
    const errors = [];
    let logoRequests = 0;
    page.on('pageerror', e => errors.push(e.message));
    await page.route('**/*', route => {
        const url = new URL(route.request().url());
        if (url.hostname === 'images.test') return url.pathname === '/valid.png'
            ? route.fulfill({ path: path.join(root, 'icon.png') }) : route.fulfill({ status: 404 });
        if (url.hostname === 'fixture.test') {
            if (url.searchParams.get('action') === 'get_live_streams') {
                logoRequests++;
                return route.fulfill({ json: [
                    { stream_id: 0, stream_icon: 'https://images.test/valid.png' },
                    { stream_id: '1', stream_icon: 'https://images.test/missing.png' },
                    { stream_id: 2, stream_icon: 'https://images.test/valid.png', epg_channel_id: 'different' }
                ], headers: { 'Access-Control-Allow-Origin': '*' } });
            }
            const movies = url.searchParams.get('action') === 'get_vod_streams';
            return route.fulfill({ json: movies ? [{ name: 'Example Movie', stream_id: 1, container_extension: 'mp4' }]
                : [{ category_name: 'Cinema', category_id: 1 }], headers: { 'Access-Control-Allow-Origin': '*' } });
        }
        const file = path.join(root, path.basename(url.pathname));
        if (url.hostname === 'onda.test' && fs.existsSync(file)) return route.fulfill({ path: file });
        return route.abort();
    });
    await page.addInitScript(seed);
    const el = key => page.locator('[data-focus="' + key + '"]');
    const press = async (...keys) => { for (const key of keys) await page.keyboard.press(key); };
    async function focused(key) {
        assert.equal(await page.evaluate(() => document.activeElement.dataset.focus), key);
        assert.ok(await el(key).evaluate(node => {
            const r = node.getBoundingClientRect();
            const top = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
            return node.contains(top) && getComputedStyle(node).boxShadow !== 'none';
        }), key + ' should have visible focus');
    }
    const check = async () => assert.deepEqual(await page.evaluate(appearance), []);
    async function checkLogos() {
        const logo = el('live-tune-high').locator('.logo img');
        await logo.waitFor({ state: 'visible' });
        assert.ok(await logo.evaluate(img => img.naturalWidth > 0 && img.parentNode.firstChild.hidden));
        for (const id of ['c1', 'c2']) {
            const fallback = el('live-tune-' + id).locator('.logo span');
            assert.ok(await fallback.isVisible());
            assert.equal(await fallback.innerText(), 'TS');
        }
    }
    await page.goto('http://onda.test/index.html');
    await el('live-tune-high').waitFor();
    for (const night of [false, true]) {
        if (night) {
            await el('night').click();
            await el('nav-live').click();
        }
        assert.equal(await el('night').getAttribute('aria-checked'), String(night));
        await checkLogos();
        await press('ArrowRight');
        await focused('live-tune-high');
        await check();
        await press('ArrowRight', 'ArrowDown');
        await focused('live-tune-c4');
        await press(...Array(6).fill('ArrowDown'));
        await focused('live-tune-c22');
        await press(...Array(8).fill('ArrowUp'));
        await focused('live-groups');
        await press('Enter');
        await focused('choice--1');
        await check();
        await press('Escape', 'ArrowRight', 'Enter');
        await el('channel-query').fill('station 72');
        await press('Enter');
        assert.equal(await page.locator('.screen .channel').count(), 1);
        await press('Escape');
        await el('nav-favorites').click();
        await el('favorites-tune-high').locator('.logo img').waitFor();
        await press('ArrowRight', 'ArrowRight');
        await focused('favorites-save-high');
        await press('Enter');
        await focused('cancel-favorite');
        await check();
        await press('Escape');
        await el('reorder').click();
        await check();
        await press('Escape');
        await el('nav-playlists').click();
        await check();
        await el('quality-mode').click();
        await check();
        await press('Escape');
        await el('nav-ondemand').click();
        await el('vod-title-1').waitFor();
        assert.ok(await el('vod-title-1').evaluate(card => {
            const title = card.querySelector('.vod-name').getBoundingClientRect();
            return title.height > 8 && title.right <= card.getBoundingClientRect().right && title.bottom <= card.getBoundingClientRect().bottom;
        }));
        await check();
        await el('nav-live').click();
    }
    await page.reload();
    await el('live-tune-high').waitFor();
    await checkLogos();
    assert.equal(logoRequests, 1, 'saved artwork must survive a restart without another download');
    assert.equal(await el('night').getAttribute('aria-checked'), 'true');
    assert.deepEqual(errors, []);
});
