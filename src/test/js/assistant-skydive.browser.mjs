// Focused browser regression fixture; no database, account or AI requests.
// Run: node --test src/test/js/assistant-skydive.browser.mjs
import { after, before, test } from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { readFile, access } from 'node:fs/promises';
import { chromium } from 'playwright-core';

let server, browser, origin;
const root = new URL('../../main/resources/static/', import.meta.url);
const fixture = `<!doctype html><html><head><title>Skydive regression fixture</title></head><body>
<header><h1>EduRepo fixture</h1></header><main>
<form action="/repository" method="get" class="hero-search">
<input id="keyword" name="keyword" aria-label="Từ khóa"><button id="search" type="submit">Tìm kiếm</button></form>
<form action="/repository" method="get"><select id="sort" name="sort" data-document-sort>
<option value="newest">Mới nhất</option><option value="top-rated">Đánh giá cao</option></select></form>
<button id="action" type="button">Thao tác</button><output id="count">0</output>
<a id="jump" href="#target">Đến mục</a><div id="target">Nội dung</div>
</main><script type="module">
import { mountSkydiveCopilot } from '/js/assistant-skydive.js';
document.querySelector('#sort').addEventListener('change', e => e.target.form.requestSubmit());
document.querySelector('#action').onclick = () => document.querySelector('#count').textContent++;
window.skydive = mountSkydiveCopilot();
document.body.append(window.skydive.createTriggerButton());
</script></body></html>`;
const step = (type, extra = {}) => ({ id: type, type, label: type, detail: '', ...extra });
function plan(instruction) {
    const click = step('CLICK', { selector: '#action' });
    const steps = instruction === 'navigate' ? [
        step('NAVIGATE', { url: '/repository' }), step('TYPE', { selector: '#keyword', value: 'Java Spring' }),
        step('SUBMIT_OR_CLICK', { selector: '#search' }), step('AUDIT_UI')
    ] : instruction === 'sort' ? [step('SELECT', { selector: '#sort', value: 'top-rated' }), step('AUDIT_UI')]
        : instruction === 'missing' ? [step('TYPE', { selector: '#missing', value: 'Java' }), click]
            : instruction === 'last-navigation' ? [step('NAVIGATE', { url: '/repository' })]
                : instruction === 'hash' ? [step('CLICK', { selector: '#jump' })]
                    : [step('TYPE', { selector: '#keyword', value: 'Java Spring' }), click];
    return { ok: true, mode: 'ACT', goal: instruction, summary: instruction, steps, notes: [] };
}

before(async () => {
    server = createServer(async (req, res) => {
        try {
            const pathname = new URL(req.url, 'http://fixture.test').pathname;
            if (pathname === '/api/assistant/skydive/plan') {
                const chunks = [];
                for await (const chunk of req) chunks.push(chunk);
                const { instruction, page } = JSON.parse(Buffer.concat(chunks));
                if (instruction === 'old') await new Promise(resolve => setTimeout(resolve, 350));
                res.writeHead(200, { 'Content-Type': 'application/json' });
                const result = plan(instruction);
                if (instruction === 'by-ref') {
                    const target = page.targets.find(t => t.text === 'Thao tác');
                    result.steps = [step('CLICK', { targetRef: target.ref, selector: '#action' })];
                }
                res.end(JSON.stringify(result));
            } else if (pathname === '/api/assistant/skydive/browser/run') {
                res.writeHead(502, { 'Content-Type': 'text/html' });
                res.end('<html><body>502 Bad Gateway</body></html>');
            } else if (pathname === '/api/assistant/skydive/browser/stop') {
                res.writeHead(204); res.end();
            } else if (['/js/assistant-skydive.js', '/js/assistant-skydive-intent.js', '/js/assistant-skydive-run.js',
                '/js/assistant-browser-intent.js', '/css/components/assistant-skydive.css'].includes(pathname)) {
                res.writeHead(200, { 'Content-Type': pathname.endsWith('.js') ? 'text/javascript' : 'text/css' });
                res.end(await readFile(new URL(pathname.slice(1), root)));
            } else {
                res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' }); res.end(fixture);
            }
        } catch (err) { res.writeHead(500); res.end(err.message); }
    });
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    origin = `http://127.0.0.1:${server.address().port}`;
    let executablePath = process.env.SKYDIVE_TEST_BROWSER;
    if (!executablePath) {
        for (const path of ['C:/Program Files/Google/Chrome/Application/chrome.exe',
            'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe']) {
            try { await access(path); executablePath = path; break; } catch (_) {}
        }
    }
    browser = await chromium.launch({ executablePath, headless: true });
});
after(async () => {
    await browser?.close();
    if (server) await new Promise(resolve => server.close(resolve));
});

async function withPage(fn) {
    const context = await browser.newContext();
    const page = await context.newPage();
    const errors = [];
    page.on('pageerror', err => errors.push(err.message));
    try {
        await page.goto(origin + '/assistant');
        await page.waitForFunction(() => !!window.skydive);
        await fn(page);
        assert.deepEqual(errors, []);
    } finally { await context.close(); }
}
async function preview(page, instruction) {
    await page.evaluate(instruction => window.skydive.openSheet(instruction), instruction);
    await page.locator('[data-skydive-plan-btn]').click();
    await page.locator('[data-skydive-plan-card]').waitFor({ state: 'visible' });
}
async function run(page, instruction) {
    await preview(page, instruction);
    await page.locator('[data-skydive-approve-btn]').click();
}

test('home and newest-document search run on the site without planning or chat requests', () => withPage(async page => {
    await page.locator('header').evaluate(header => header.dataset.admin = 'true');
    const navigations = [];
    const posts = [];
    page.on('request', request => {
        if (request.method() === 'POST') posts.push(request.url());
        if (request.isNavigationRequest()) navigations.push(new URL(request.url()).pathname);
    });
    await page.evaluate(() => window.skydive.openSheet('Mở trang chủ và tìm kiếm tài liệu mới'));
    await page.locator('[data-skydive-input]').press('Enter');
    await page.waitForURL('**/repository?sort=newest');
    assert.deepEqual(navigations, ['/', '/repository']);
    assert.deepEqual(posts, []);
}));

test('snapshot reference clicks the original control without showing a blocking report card', () => withPage(async page => {
    await run(page, 'by-ref');
    await page.waitForFunction(() => document.querySelector('#count')?.textContent === '1');
    await page.locator('[data-skydive-hud-text]').filter({ hasText: '✓' }).waitFor();
    assert.equal(await page.locator('[data-skydive-report-title]').isVisible(), false);
}));

test('a relabeled control cannot reuse the approved reference', () => withPage(async page => {
    await preview(page, 'by-ref');
    await page.locator('#action').evaluate(el => el.textContent = 'Xóa tài liệu');
    await page.locator('[data-skydive-approve-btn]').click();
    await page.locator('[data-skydive-report-title]').filter({ hasText: 'Chưa hoàn tất' }).waitFor();
    assert.equal(await page.locator('#count').innerText(), '0');
}));

test('navigation and GET submission continue on destination, preserving all steps and keeping Skydive open', () => withPage(async page => {
    await run(page, 'navigate');
    await page.waitForURL('**/repository?keyword=Java+Spring');
    await page.locator('[data-skydive-report-title]').filter({ hasText: 'Đã hoàn tất' }).waitFor();
    const report = await page.locator('[data-skydive-report-list]').innerText();
    assert.match(report, /Đã mở trang \/repository/);
    assert.match(report, /TYPE/);
    assert.match(report, /SUBMIT_OR_CLICK/);
    assert.match(report, /Khung nhìn/);
    assert.equal(await page.evaluate(() => window.skydive.getState().open), true);
    assert.equal(await page.locator('[data-skydive-menu-btn]').count(), 0);
}));

test('auto-submitting sort hands off before audit runs', () => withPage(async page => {
    await run(page, 'sort');
    await page.waitForURL('**/repository?sort=top-rated');
    await page.locator('[data-skydive-report-title]').filter({ hasText: 'Đã hoàn tất' }).waitFor();
    assert.match(await page.locator('[data-skydive-report-list]').innerText(), /SELECT/);
}));

test('pause prevents the next side effect, then resume completes the plan', () => withPage(async page => {
    await run(page, 'pause');
    await page.locator('[data-skydive-pause]').click();
    assert.equal(await page.locator('[data-skydive-pause]').getAttribute('aria-pressed'), 'true');
    await page.waitForTimeout(1100);
    assert.equal(await page.locator('#count').innerText(), '0');
    await page.locator('[data-skydive-pause]').click();
    await page.waitForFunction(() => document.querySelector('#count')?.textContent === '1');
    await page.locator('[data-skydive-hud-text]').filter({ hasText: '✓' }).waitFor();
    assert.equal(await page.locator('[data-skydive-report-title]').isVisible(), false);
}));

test('stop while paused cancels the next click and reports interruption', () => withPage(async page => {
    await run(page, 'pause');
    await page.locator('[data-skydive-pause]').click();
    await page.keyboard.press('Escape'); await page.keyboard.press('Escape');
    await page.locator('[data-skydive-report-title]').filter({ hasText: 'Đã dừng' }).waitFor();
    assert.equal(await page.locator('#count').innerText(), '0');
    assert.equal(await page.evaluate(() => sessionStorage.getItem('edurepo_skydive_active_run_v2')), null);
}));

test('missing target stops dependent actions and does not claim completion', () => withPage(async page => {
    await run(page, 'missing');
    await page.locator('[data-skydive-report-title]').filter({ hasText: 'Chưa hoàn tất' }).waitFor();
    assert.match(await page.locator('[data-skydive-report-list]').innerText(), /Không tìm thấy/);
    assert.equal(await page.locator('#count').innerText(), '0');
}));

test('editing a request invalidates its preview and any older response', () => withPage(async page => {
    await preview(page, 'pause');
    await page.locator('[data-skydive-input]').fill('new instruction');
    assert.equal(await page.locator('[data-skydive-plan-card]').isVisible(), false);
    await page.locator('[data-skydive-input]').fill('old');
    const pending = page.waitForRequest('**/api/assistant/skydive/plan');
    await page.locator('[data-skydive-plan-btn]').click(); await pending;
    await page.locator('[data-skydive-input]').fill('changed while planning');
    await page.waitForTimeout(500);
    assert.equal(await page.locator('[data-skydive-plan-card]').isVisible(), false);
    assert.equal(await page.locator('[data-skydive-plan-btn]').isEnabled(), true);
}));

test('navigation as the last step completes cleanly on destination without blocking modal', () => withPage(async page => {
    await run(page, 'last-navigation');
    await page.waitForURL('**/repository');
    await page.locator('[data-skydive-hud-text]').filter({ hasText: '✓' }).waitFor();
    assert.equal(await page.locator('[data-skydive-report-title]').isVisible(), false);
}));

test('same-page hash links keep working without a navigation handoff', () => withPage(async page => {
    await run(page, 'hash');
    await page.locator('[data-skydive-hud-text]').filter({ hasText: '✓' }).waitFor();
    assert.equal(new URL(page.url()).hash, '#target');
    assert.equal(await page.evaluate(() => sessionStorage.getItem('edurepo_skydive_active_run_v2')), null);
}));

test('late screen permission after stop releases the newly acquired stream', () => withPage(async page => {
    await page.evaluate(() => {
        document.body.dataset.admin = 'true';
        window.stoppedTracks = 0;
        Object.defineProperty(navigator.mediaDevices, 'getDisplayMedia', { configurable: true,
            value: () => new Promise(resolve => { window.resolveScreen = resolve; }) });
        window.screenResult = window.skydive.startScreenShare();
    });
    await page.keyboard.press('Escape'); await page.keyboard.press('Escape');
    await page.evaluate(() => window.resolveScreen({ getTracks: () => [{ stop() { window.stoppedTracks++; } }] }));
    assert.equal(await page.evaluate(() => window.screenResult), false);
    assert.equal(await page.evaluate(() => window.stoppedTracks), 1);
    assert.equal(await page.locator('.skydive-vision-dock').isVisible(), false);
}));

test('non-admin cannot start screen capture through the controller', () => withPage(async page => {
    await page.evaluate(() => {
        window.captureCalls = 0;
        Object.defineProperty(navigator.mediaDevices, 'getDisplayMedia', { configurable: true,
            value: () => { window.captureCalls++; throw new Error('Must not request capture'); } });
    });
    assert.equal(await page.evaluate(() => window.skydive.startScreenShare()), false);
    assert.equal(await page.evaluate(() => window.captureCalls), 0);
}));

test('stop during video startup keeps the screen dock closed', () => withPage(async page => {
    await page.evaluate(() => {
        document.body.dataset.admin = 'true';
        window.stoppedTracks = 0;
        const video = document.querySelector('[data-skydive-video]');
        Object.defineProperty(video, 'srcObject', { configurable: true, writable: true, value: null });
        video.play = () => new Promise(resolve => { window.finishVideoPlay = resolve; });
        Object.defineProperty(navigator.mediaDevices, 'getDisplayMedia', { configurable: true,
            value: async () => ({ getTracks: () => [{ stop() { window.stoppedTracks++; } }],
                getVideoTracks: () => [] }) });
        window.screenResult = window.skydive.startScreenShare();
    });
    await page.waitForFunction(() => !!window.finishVideoPlay);
    await page.evaluate(() => { window.skydive.emergencyStop(); window.finishVideoPlay(); });
    assert.equal(await page.evaluate(() => window.screenResult), false);
    assert.ok(await page.evaluate(() => window.stoppedTracks) >= 1);
    assert.equal(await page.locator('.skydive-vision-dock').isVisible(), false);
}));

test('progressive Escape dismisses plan preview before closing pill and exposes controller state', () => withPage(async page => {
    await preview(page, 'pause');
    let state = await page.evaluate(() => window.skydive.getState());
    assert.equal(state.open, true);
    assert.equal(state.hasPlan, true);
    await page.keyboard.press('Escape');
    assert.equal(await page.locator('[data-skydive-plan-card]').isVisible(), false);
    state = await page.evaluate(() => window.skydive.getState());
    assert.equal(state.open, true);
    assert.equal(state.hasPlan, false);
    await page.waitForTimeout(700);
    await page.keyboard.press('Escape');
    state = await page.evaluate(() => window.skydive.getState());
    assert.equal(state.open, false);
}));

test('non-JSON browser error response reports cleanly without unhandled pageerror', () => withPage(async page => {
    await page.locator('header').evaluate(header => header.dataset.admin = 'true');
    await page.evaluate(() => window.skydive.openSheet('Mở YouTube'));
    await page.locator('[data-skydive-input]').press('Enter');
    await page.locator('[data-skydive-hud-text]').filter({ hasText: 'Máy chủ EduRepo đang gặp sự cố tạm thời' }).waitFor();
    const state = await page.evaluate(() => window.skydive.getState());
    assert.equal(state.planning, false);
}));

test('dark mode preserves light text contrast on pill input and step details', () => withPage(async page => {
    await page.evaluate(() => document.documentElement.setAttribute('data-theme', 'dark'));
    await preview(page, 'pause');
    const styles = await page.evaluate(() => {
        const input = document.querySelector('[data-skydive-input]');
        const stop = document.querySelector('[data-skydive-close]');
        const stepKind = document.querySelector('.skydive-step-kind');
        return {
            inputColor: getComputedStyle(input).color,
            stopBg: getComputedStyle(stop).backgroundColor,
            stepKindBg: getComputedStyle(stepKind).backgroundColor
        };
    });
    assert.equal(styles.inputColor, 'rgb(248, 250, 252)');
    assert.equal(styles.stopBg, 'rgb(226, 232, 240)');
    assert.notEqual(styles.stepKindBg, 'rgb(248, 250, 252)');
}));
