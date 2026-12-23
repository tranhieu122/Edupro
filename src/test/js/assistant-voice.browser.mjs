// Real UI regression with stubbed recognition and chat; no microphone or paid calls.
// Run: node --test src/test/js/assistant-voice.browser.mjs
import { before, after, test } from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { chromium } from 'playwright-core';

let server, browser, origin;
const root = new URL('../../main/resources/static/', import.meta.url);
const fakeAudio = `
window.submissions = []; window.spoken = []; window.sockets = [];
window.WebSocket = class {
    static OPEN = 1;
    constructor() { this.readyState = 1; this.sent = []; window.sockets.push(this); queueMicrotask(() => this.onopen?.()); }
    send(msg) { this.sent.push(msg); } close() { this.readyState = 3; }
};
Object.defineProperty(window, 'speechSynthesis', { configurable: true, value: {
    cancel() {}, getVoices: () => [{ name: 'Vietnamese', lang: 'vi-VN', voiceURI: 'vietnamese' }],
    addEventListener() {}, removeEventListener() {},
    speak(part) { window.spoken.push(part.text); part.onstart?.(); queueMicrotask(() => part.onend?.()); }
} });
window.SpeechSynthesisUtterance = class { constructor(text) { this.text = text; } };
window.finishSpeech = text => window.sockets.at(-1).onmessage?.({
    data: JSON.stringify({ type: 'FINAL_TRANSCRIPT', text })
});
`;
const html = `<!doctype html><html><head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Voice fixture</title></head>
<body><main id="host"><form id="chat"><textarea id="question"></textarea></form></main>
<script type="module">
import { mountAssistantVoice } from '/js/assistant-voice.js';
${fakeAudio}
const form = document.querySelector('#chat');
form.addEventListener('submit', event => {
    event.preventDefault();
    window.submissions.push(document.querySelector('#question').value);
    document.dispatchEvent(new CustomEvent('edurepo:voice-stage', {
        detail: { scope: 'workspace', stage: 'RETRIEVING', message: 'Đang tìm học liệu…' }
    }));
    setTimeout(() => document.dispatchEvent(new CustomEvent('edurepo:voice-answer', {
        detail: { scope: 'workspace', text: 'Bạn có thể bắt đầu với Java Core.' }
    })), 30);
});
window.voice = mountAssistantVoice({ host: document.querySelector('#host'),
    form, textarea: document.querySelector('#question'), scope: 'workspace' });
</script></body></html>`;

before(async () => {
    const header = await readFile(new URL('../templates/fragments/header.html', root), 'utf8');
    const widget = header.match(/<section class="assistant-chat-popover[^]*?data-assistant-trigger[^]*?<\/button>/)?.[0];
    assert.ok(widget);
    const workspace = (await readFile(new URL('../templates/assistant/workspace.html', root), 'utf8'))
        .replace('id="main-content"', 'id="main-content" data-base="/"')
        .replace('name="csrf-header"', 'name="csrf-header" content="X-CSRF-TOKEN"')
        .replace('</body>', `${widget}<script>${fakeAudio}</script><script type="module" src="/js/assistant-widget.js"></script>
            <script type="module" src="/js/assistant.js"></script></body>`);
    server = createServer(async (req, res) => {
        try {
            const url = new URL(req.url, 'http://fixture.test');
            const name = url.pathname.split('/').at(-1);
            if (url.pathname === '/api/assistant/voice/status') {
                res.writeHead(200, { 'Content-Type': 'application/json' });
                res.end(JSON.stringify({ enabled: true, provider: 'WHISPER_LOCAL', whisperReady: true,
                    whisperWarm: true, language: 'vi-VN', browserFallbackEnabled: false }));
            } else if (url.pathname === '/api/assistant/voice/neural/status') {
                res.writeHead(200, { 'Content-Type': 'application/json' });
                res.end('{"available":false}');
            } else if (url.pathname === '/assistant') {
                res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
                res.end(workspace);
            } else if (url.pathname === '/api/assistant/client-status') {
                res.writeHead(200, { 'Content-Type': 'application/json' });
                res.end('{"enabled":true,"configured":true}');
            } else if (url.pathname === '/widget') {
                res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
                res.end(`<!doctype html><body>${widget}<script>${fakeAudio}</script>
                    <script type="module" src="/js/assistant-widget.js"></script></body>`);
            } else if (['/api/assistant/chat', '/api/assistant/chat/stream'].includes(url.pathname)) {
                res.writeHead(200, { 'Content-Type': 'application/json' });
                res.end(JSON.stringify({ sessionId: 81, status: 'COMPLETED', answer: 'Bạn có thể bắt đầu với Java Core.' }));
            } else if (['/api/assistant/sessions', '/api/assistant/sessions/81/messages'].includes(url.pathname)) {
                res.writeHead(200, { 'Content-Type': 'application/json' });
                res.end('{"items":[]}');
            } else if (url.pathname === '/api/assistant/skydive/plan') {
                res.writeHead(200, { 'Content-Type': 'application/json' });
                res.end(JSON.stringify({ ok: true, mode: 'ACT', requiresPermission: false,
                    steps: [{ type: 'NAVIGATE', url: '/repository', label: 'Mở kho' }] }));
            } else if (/^\/js\/(?:modules\/)?[\w.-]+\.js$/.test(url.pathname) || url.pathname === '/js/vendor/marked.esm.js'
                || /^\/css\/components\/assistant-[\w.-]+\.css$/.test(url.pathname)) {
                res.writeHead(200, { 'Content-Type': name.endsWith('.js') ? 'text/javascript' : 'text/css' });
                res.end(await readFile(new URL(url.pathname.slice(1), root)));
            } else if (url.pathname === '/') {
                res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' }); res.end(html);
            } else { res.writeHead(404); res.end(); }
        } catch (err) { res.writeHead(500); res.end(err.message); }
    });
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    origin = `http://127.0.0.1:${server.address().port}`;
    browser = await chromium.launch({ headless: true,
        executablePath: process.env.SKYDIVE_TEST_BROWSER || 'C:/Program Files/Google/Chrome/Application/chrome.exe' });
});
after(async () => {
    await browser?.close();
    if (server) await new Promise(resolve => server.close(resolve));
});

async function withPage(fn, viewport = { width: 1100, height: 800 }, path = '/') {
    const context = await browser.newContext({ viewport });
    const page = await context.newPage();
    const errors = [];
    page.on('pageerror', err => errors.push(err.message));
    page.on('response', response => {
        if (!response.ok() && response.request().resourceType() === 'script') errors.push(response.url());
    });
    try {
        page.setDefaultTimeout(6000);
        await page.goto(origin + path);
        assert.deepEqual(errors, []);
        if (path !== '/') {
            await page.keyboard.press('Alt+k');
            await page.locator('[data-skydive-input]').waitFor();
        } else {
            await page.waitForFunction(() => !!window.voice);
            await page.locator('.assistant-voice-open').click();
            await page.waitForFunction(() => window.sockets.length === 1);
        }
        await fn(page);
        assert.deepEqual(errors, []);
    } finally { await context.close(); }
}

test('spoken question reaches chat and is read aloud without choosing an action or clicking Send', () => withPage(async page => {
    assert.equal(await page.locator('[data-voice-action]').count(), 0);
    assert.equal(await page.locator('[data-voice-auto-send]').count(), 0);
    await page.evaluate(() => window.finishSpeech('Tìm tài liệu về Java'));
    await page.waitForFunction(() => window.spoken.length === 1);
    assert.deepEqual(await page.evaluate(() => window.submissions), ['Tìm tài liệu về Java']);
    assert.deepEqual(await page.evaluate(() => window.spoken), ['Bạn có thể bắt đầu với Java Core.']);
    assert.equal(await page.locator('[data-voice-review]').isVisible(), false);
    assert.equal(await page.locator('[data-voice-send]').isVisible(), false);
    assert.equal(await page.locator('[data-voice-context]').isVisible(), false);
    assert.equal(new URL(page.url()).pathname, '/');
}));

test('closing before final recognition prevents late automatic submission', () => withPage(async page => {
    await page.evaluate(() => { window.lateFinal = window.sockets[0].onmessage; });
    await page.locator('[data-voice-close]').click();
    await page.evaluate(() => window.lateFinal({ data: JSON.stringify({ type: 'FINAL_TRANSCRIPT', text: 'Không gửi câu này' }) }));
    assert.deepEqual(await page.evaluate(() => window.submissions), []);
    assert.equal(await page.locator('[data-voice-panel]').isVisible(), false);
}));

test('mobile voice keeps the call controls visible while answering automatically', () => withPage(async page => {
    await page.evaluate(() => window.finishSpeech('Spring Boot là gì?'));
    await page.waitForFunction(() => window.spoken.length === 1);
    const end = await page.locator('[data-voice-end]').boundingBox();
    assert.ok(end && end.x >= 0 && end.y >= 0 && end.y + end.height <= 780);
    assert.equal(await page.locator('[data-voice-action]').count(), 0);
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true);
}, { width: 390, height: 780 }));

const withWidget = fn => withPage(fn, undefined, '/widget');

for (const viewport of [{ width: 1100, height: 800 }, { width: 390, height: 780 }]) {
    test(`Skydive microphone opens no extra panel at ${viewport.width}px`, () => withPage(async page => {
        // A native recognition API must also use the unified Skydive conversation.
        await page.evaluate(() => { window.SpeechRecognition = class { start() { throw new Error('Unexpected native dictation'); } }; });
        await page.locator('[data-skydive-voice]').click();
        await page.waitForFunction(() => window.sockets.length === 1);
        const panel = page.locator('[data-voice-panel]');
        assert.equal(await panel.getAttribute('data-voice-surface'), 'skydive');
        assert.equal(await panel.getAttribute('aria-modal'), 'false');
        assert.equal(await panel.isVisible(), false);
        assert.equal(await page.locator('.skydive-sheet-backdrop').isVisible(), true);
        assert.equal(await page.locator('[data-skydive-wave]').isVisible(), true);
        assert.notEqual(await page.locator('[data-skydive-pill-status]').innerText(), '');
        assert.equal(await page.locator('.edurepo-voice-orb-wrap').isVisible(), false);
        assert.equal(await page.locator('[data-voice-transcript-pane]').isVisible(), false);
        assert.equal(await page.locator('[data-voice-backdrop]').isVisible(), false);
        assert.equal(await page.locator('[data-voice-follow-up]').isChecked(), true);
        assert.notEqual(await page.evaluate(() => document.body.style.overflow), 'hidden');
        assert.equal(await page.locator('[data-assistant-popover]').isVisible(), false);
        await page.screenshot({ path: `artifacts/skydive-inline-${viewport.width}.png` });
        await page.locator('[data-skydive-wave]').click();
        assert.equal(await panel.isVisible(), false);
        assert.equal(await panel.getAttribute('data-voice-surface'), null);
        assert.equal(await page.locator('[data-skydive-wave]').isVisible(), false);
    }, viewport, '/widget'));
}

test('workspace takes precedence over the floating widget for online and follow-up questions', () => withPage(async page => {
    const posts = [];
    page.on('request', req => {
        if (req.method() === 'POST') posts.push([new URL(req.url()).pathname, req.postDataJSON()]);
    });
    const input = page.locator('[data-skydive-input]');
    await input.fill('Tìm online tài liệu Java');
    assert.equal(await page.locator('[data-skydive-pill-status]').innerText(), 'Hỏi EduRepo AI');
    await input.press('Enter');
    await page.waitForFunction(() => document.querySelector('#messages').textContent.includes('Java Core'));
    await page.locator('#open-skydive').click();
    await input.fill('Còn Python thì sao?');
    await page.locator('[data-skydive-plan-btn]').click();
    await page.waitForFunction(() => document.querySelectorAll('#messages article[data-role="ASSISTANT"]').length === 2);
    assert.deepEqual(posts.map(([path, body]) => [path, body.question, body.sessionId]), [
        ['/api/assistant/chat/stream', 'Tìm online tài liệu Java', null],
        ['/api/assistant/chat/stream', 'Còn Python thì sao?', 81]
    ]);
}, undefined, '/assistant'));

test('Skydive sends a typed question and a spoken follow-up to the same real widget session', () => withWidget(async page => {
    const chat = [], plans = [];
    page.on('request', req => {
        if (req.url().endsWith('/api/assistant/chat')) chat.push(req.postDataJSON());
        if (req.url().endsWith('/skydive/plan')) plans.push(req.url());
    });
    const input = page.locator('[data-skydive-input]');
    await input.fill('Tìm tài liệu về Java');
    await input.press('Enter');
    await page.locator('.assistant-msg-bot').first().waitFor();
    assert.equal(await page.locator('[data-assistant-popover]').isVisible(), true);
    await page.keyboard.press('Alt+k');
    await page.locator('[data-skydive-voice]').click();
    await page.waitForFunction(() => window.sockets.length === 1);
    assert.equal(await page.locator('[data-voice-panel]').isVisible(), false);
    assert.equal(await page.locator('[data-voice-follow-up]').isChecked(), true);
    await page.evaluate(() => window.finishSpeech('Còn cuốn thứ hai thì sao?'));
    await page.waitForFunction(() => window.spoken.length === 1 && window.sockets.length === 2);
    await page.locator('[data-voice-follow-up]').evaluate(node => { node.checked = false; });
    await page.evaluate(() => window.finishSpeech('Tóm tắt nó'));
    await page.waitForFunction(() => window.spoken.length === 2);
    await page.waitForTimeout(550);
    assert.equal(await page.evaluate(() => window.sockets.length), 2);
    assert.deepEqual(chat.map(q => [q.question, q.sessionId]), [
        ['Tìm tài liệu về Java', null], ['Còn cuốn thứ hai thì sao?', '81'], ['Tóm tắt nó', '81']
    ]);
    assert.deepEqual(plans, []);
    assert.equal(await page.evaluate(() => localStorage.getItem('edurepo_skydive_cmd_history_v1')), null);
}));

test('spoken Skydive navigation waits for approval even if the planner permits automatic execution', () => withWidget(async page => {
    const posts = [];
    page.on('request', req => { if (req.method() === 'POST') posts.push(new URL(req.url()).pathname); });
    await page.locator('[data-skydive-voice]').click();
    await page.waitForFunction(() => window.sockets.length === 1);
    await page.evaluate(() => window.finishSpeech('Mở kho học liệu'));
    await page.locator('[data-skydive-plan-card]').waitFor();
    assert.equal(await page.locator('[data-voice-panel]').isVisible(), false);
    assert.deepEqual(posts, ['/api/assistant/skydive/plan']);
    assert.equal(new URL(page.url()).pathname, '/widget');
}));

test('admin spoken YouTube search reaches Microsoft MCP without sending a chat or planner request', () => withWidget(async page => {
    const posts = [];
    page.on('request', request => { if (request.method() === 'POST') posts.push(new URL(request.url()).pathname); });
    let instruction;
    await page.route('**/api/assistant/skydive/browser/run', async route => {
        instruction = route.request().postDataJSON().instruction;
        await route.fulfill({ json: { ok: true, answer: 'Đã mở YouTube', steps: [{ tool: 'browser_navigate', ok: true }] } });
    });
    await page.evaluate(() => document.body.setAttribute('data-admin', 'true'));
    await page.locator('[data-skydive-voice]').click();
    await page.waitForFunction(() => window.sockets.length === 1);
    await page.evaluate(() => window.finishSpeech('Mở YouTube và tìm video về kỹ sư AI.'));
    await page.waitForFunction(() => document.body.textContent.includes('Đã mở YouTube'));
    assert.equal(instruction, 'Mở YouTube và tìm video về kỹ sư AI.');
    assert.deepEqual(posts, ['/api/assistant/skydive/browser/run']);
}));

test('repeated Enter cannot submit a second MCP run while the first is pending', () => withWidget(async page => {
    let calls = 0;
    let complete;
    const pending = new Promise(resolve => { complete = resolve; });
    await page.route('**/api/assistant/skydive/browser/run', async route => {
        calls++;
        await pending;
        await route.fulfill({ json: { ok: true, answer: 'Đã hoàn tất một lần.', steps: [] } });
    });
    await page.evaluate(() => document.body.setAttribute('data-admin', 'true'));
    const input = page.locator('[data-skydive-input]');
    await input.fill('Mở YouTube');
    await input.press('Enter');
    await page.waitForFunction(() => document.body.textContent.includes('Đang thao tác trong trình duyệt'));
    await input.press('Enter');
    complete();
    await page.waitForFunction(() => document.body.textContent.includes('Đã hoàn tất một lần.'));
    assert.equal(calls, 1);
}));

test('stopping the inline mic discards a late transcript without opening any panel', () => withWidget(async page => {
    let posts = 0;
    page.on('request', req => { if (req.method() === 'POST') posts++; });
    await page.locator('[data-skydive-voice]').click();
    await page.waitForFunction(() => window.sockets.length === 1);
    await page.evaluate(() => { window.lateInlineFinal = window.sockets[0].onmessage; });
    await page.locator('[data-skydive-close]').click();
    await page.evaluate(() => window.lateInlineFinal({
        data: JSON.stringify({ type: 'FINAL_TRANSCRIPT', text: 'Mở kho học liệu' })
    }));
    assert.equal(posts, 0);
    assert.equal(await page.locator('[data-voice-panel]').isVisible(), false);
    assert.equal(await page.locator('[data-assistant-popover]').isVisible(), false);
    assert.equal(await page.locator('[data-skydive-voice]').isVisible(), true);
}));

test('tab switch pauses the mic, returns a usable button and resumes questions on return', () => withWidget(async page => {
    const chat = [];
    page.on('request', req => { if (req.url().endsWith('/api/assistant/chat')) chat.push(req.postDataJSON()); });
    await page.locator('[data-skydive-voice]').click();
    await page.waitForFunction(() => window.sockets.length === 1);
    await page.evaluate(() => {
        window.oldFinal = window.sockets[0].onmessage;
        window.fixtureHidden = true;
        Object.defineProperty(document, 'hidden', { configurable: true, get: () => window.fixtureHidden });
        document.dispatchEvent(new Event('visibilitychange'));
    });
    assert.equal(await page.locator('[data-skydive-wave]').isVisible(), false);
    assert.equal(await page.locator('[data-skydive-voice]').isVisible(), true);
    await page.evaluate(() => {
        window.oldFinal({ data: JSON.stringify({ type: 'FINAL_TRANSCRIPT', text: 'Không gửi bản ghi cũ' }) });
        window.fixtureHidden = false;
        document.dispatchEvent(new Event('visibilitychange'));
    });
    await page.waitForFunction(() => window.sockets.length === 2);
    await page.evaluate(() => {
        document.querySelector('[data-voice-follow-up]').checked = false;
        window.finishSpeech('Giải thích Java sau khi quay lại');
    });
    await page.waitForFunction(() => window.spoken.length === 1);
    assert.deepEqual(chat.map(q => q.question), ['Giải thích Java sau khi quay lại']);
    assert.equal(await page.locator('[data-voice-panel]').isVisible(), false);
}));

test('an inline recognition error leaves a retryable microphone instead of a stuck listening bar', () => withWidget(async page => {
    await page.locator('[data-skydive-voice]').click();
    await page.waitForFunction(() => window.sockets.length === 1);
    await page.evaluate(() => window.sockets[0].onmessage({ data: JSON.stringify({ type: 'ERROR', code: 'STT_FAILED', message: 'Lỗi nhận dạng kiểm thử' }) }));
    await page.locator('[data-skydive-voice]').waitFor();
    assert.equal(await page.locator('[data-skydive-wave]').isVisible(), false);
    await page.locator('[data-skydive-voice]').click();
    await page.waitForFunction(() => window.sockets.length === 2);
    await page.evaluate(() => {
        document.querySelector('[data-voice-follow-up]').checked = false;
        window.finishSpeech('Giải thích Java Core sau lỗi');
    });
    await page.waitForFunction(() => window.spoken.length === 1);
    assert.equal(await page.locator('[data-voice-panel]').isVisible(), false);
}));

test('closing a paused inline session prevents automatic microphone restart', () => withWidget(async page => {
    await page.locator('[data-skydive-voice]').click();
    await page.waitForFunction(() => window.sockets.length === 1);
    await page.evaluate(() => {
        window.fixtureHidden = true;
        Object.defineProperty(document, 'hidden', { configurable: true, get: () => window.fixtureHidden });
        document.dispatchEvent(new Event('visibilitychange'));
    });
    await page.keyboard.press('Alt+k');
    await page.evaluate(() => {
        window.fixtureHidden = false;
        document.dispatchEvent(new Event('visibilitychange'));
    });
    await page.waitForTimeout(600);
    assert.equal(await page.evaluate(() => window.sockets.length), 1);
    assert.equal(await page.locator('[data-voice-panel]').getAttribute('data-voice-surface'), null);
}));

test('admin sees Screen Vision tool without Quick Tasks menu and speaks a command directly without approval', () => withWidget(async page => {
    assert.equal(await page.locator('[data-skydive-screen-btn]').isVisible(), false);
    assert.equal(await page.locator('[data-skydive-menu-btn]').count(), 0);
    await page.evaluate(() => { document.body.dataset.admin = 'true'; });
    await page.route('**/api/assistant/skydive/plan', route => route.fulfill({
        json: { ok: true, mode: 'ACT', requiresPermission: false,
            steps: [{ type: 'SET_THEME', value: 'dark', label: 'Bật chế độ tối' }] }
    }));
    await page.keyboard.press('Alt+k');
    await page.keyboard.press('Alt+k');
    assert.equal(await page.locator('[data-skydive-screen-btn]').isVisible(), true);
    assert.equal(await page.locator('[data-skydive-menu-btn]').count(), 0);
    await page.locator('[data-skydive-voice]').click();
    await page.waitForFunction(() => window.sockets.length === 1);
    await page.evaluate(() => window.finishSpeech('Bật chế độ tối'));
    await page.waitForFunction(() => document.documentElement.dataset.theme === 'dark');
    assert.equal(await page.locator('[data-skydive-plan-card]').isVisible(), false);
}));

test('spoken browser command reaches the admin MCP route, stays live in background on YouTube, and stops on spoken stop', () => withWidget(async page => {
    await page.evaluate(() => { document.body.dataset.admin = 'true'; });
    const requests = [];
    await page.route('**/api/assistant/skydive/browser/run', async route => {
        const body = route.request().postDataJSON();
        requests.push(body);
        await route.fulfill({
            json: {
                ok: true,
                answer: requests.length === 1 ? 'Đã mở và phát video "Thuật toán".' : 'Đã chuyển sang video khác.',
                verifiedUrl: 'https://www.youtube.com/watch?v=abc123XYZ01',
                steps: [{ tool: 'browser_navigate', ok: true }, { tool: 'browser_click', ok: true }]
            }
        });
    });
    await page.locator('[data-skydive-voice]').click();
    await page.waitForFunction(() => window.sockets.length === 1);
    await page.evaluate(() => window.finishSpeech('Mở YouTube tìm video thuật toán'));
    await page.locator('[data-skydive-hud-text]').filter({ hasText: 'Đã mở và phát video "Thuật toán".' }).waitFor();
    // Normal browser success does NOT pop up the large blocking report modal
    assert.equal(await page.locator('[data-skydive-report-title]').isVisible(), false);
    // Continuous mode re-arms listening automatically even while YouTube is in front (document.hidden === true)
    await page.waitForFunction(() => window.sockets.length === 2);
    await page.evaluate(() => {
        window.fixtureHidden = true;
        Object.defineProperty(document, 'hidden', { configurable: true, get: () => window.fixtureHidden });
        document.dispatchEvent(new Event('visibilitychange'));
    });
    await page.evaluate(() => window.finishSpeech('Chọn một video khác'));
    await page.locator('[data-skydive-hud-text]').filter({ hasText: 'Đã chuyển sang video khác.' }).waitFor();
    assert.deepEqual(requests, [
        { instruction: 'Mở YouTube tìm video thuật toán' },
        { instruction: 'Chọn một video khác' }
    ]);
    // Re-arms again and stops cleanly when user says "Dừng lại"
    await page.waitForFunction(() => window.sockets.length === 3);
    await page.evaluate(() => window.finishSpeech('Dừng lại'));
    await page.locator('[data-skydive-hud-text]').filter({ hasText: 'Đã dừng lắng nghe Skydive.' }).waitFor();
    await page.waitForTimeout(600);
    assert.equal(await page.evaluate(() => window.sockets.length), 3);
    assert.equal(await page.locator('[data-voice-panel]').isVisible(), false);
}));

test('Skydive leaves an existing composer draft and its own question intact', () => withWidget(async page => {
    const draft = page.locator('#assistant-widget-question');
    await draft.evaluate(node => node.value = 'Đang viết');
    const input = page.locator('[data-skydive-input]');
    await input.fill('Tìm online tài liệu Java');
    await input.press('Enter');
    assert.equal(await input.inputValue(), 'Tìm online tài liệu Java');
    assert.equal(await draft.inputValue(), 'Đang viết');
    assert.equal(await page.locator('[data-skydive-plan-card]').isVisible(), false);
}));

test('starting Skydive voice clears the composer draft and sends only the spoken request', () => withWidget(async page => {
    const chat = [];
    page.on('request', req => {
        if (req.url().endsWith('/api/assistant/chat')) chat.push(req.postDataJSON());
    });
    const draft = page.locator('#assistant-widget-question');
    await draft.evaluate(node => {
        node.value = 'Bản nháp cũ không được gửi';
        node.dispatchEvent(new Event('input', { bubbles: true }));
    });
    await page.locator('[data-skydive-voice]').click();
    await page.waitForFunction(() => window.sockets.length === 1);
    assert.equal(await draft.inputValue(), '');
    assert.equal(await page.locator('[data-voice-panel]').isVisible(), false);
    assert.equal(await page.locator('[data-skydive-hud-text]').innerText().then(text => text.includes('tin nhắn nháp')), false);
    await page.evaluate(() => {
        document.querySelector('[data-voice-follow-up]').checked = false;
        window.finishSpeech('Giải thích Java Core');
    });
    await page.waitForFunction(() => window.spoken.length === 1);
    assert.deepEqual(chat.map(item => item.question), ['Giải thích Java Core']);
}));

test('uncertain STT never sends gibberish and a clear full Vietnamese sentence can be retried', () => withWidget(async page => {
    const questions = [];
    page.on('request', req => { if (req.url().endsWith('/api/assistant/chat')) questions.push(req.postDataJSON().question); });
    await page.locator('[data-skydive-voice]').click();
    await page.waitForFunction(() => window.sockets.length === 1);
    await page.evaluate(() => window.sockets[0].onmessage({ data: JSON.stringify({
        type: 'FINAL_TRANSCRIPT', text: 'Quạp bè vá. Náen ziný vá.', provider: 'WHISPER_LOCAL', requiresReview: true
    }) }));
    assert.deepEqual(questions, []);
    assert.equal(await page.locator('[data-skydive-input]').inputValue(), '');
    assert.equal(await page.locator('[data-voice-panel]').isVisible(), false);
    await page.locator('[data-skydive-voice]').click();
    await page.waitForFunction(() => window.sockets.length === 2);
    const sentence = 'Hiện tại tôi là sinh viên năm 4, hãy soạn cho tôi một khóa học về AI Engineer.';
    await page.evaluate(text => {
        document.querySelector('[data-voice-follow-up]').checked = false;
        window.sockets[1].onmessage({ data: JSON.stringify({ type: 'FINAL_TRANSCRIPT', text, requiresReview: false }) });
    }, sentence);
    await page.waitForFunction(() => window.spoken.length === 1);
    assert.deepEqual(questions, [sentence]);
}));

test('Skydive uses OpenAI cloud STT when ready while regular Voice modal stays on Whisper local', () => withWidget(async page => {
    await page.route('**/api/assistant/voice/status', route => route.fulfill({
        json: {
            enabled: true, provider: 'WHISPER_LOCAL', whisperReady: true, whisperWarm: true,
            skydiveCloudSttReady: true, skydiveSilenceTimeoutMs: 950,
            language: 'vi-VN', browserFallbackEnabled: false
        }
    }));
    await page.locator('[data-skydive-voice]').click();
    await page.waitForFunction(() => window.sockets.length === 1 && window.sockets[0].sent.length >= 1);
    const skydiveStart = JSON.parse(await page.evaluate(() => window.sockets[0].sent[0]));
    assert.equal(skydiveStart.provider, 'OPENAI_STT');

    // Close Skydive and open the regular Voice modal -> must still use WHISPER_LOCAL
    await page.locator('[data-skydive-close]').click();
    await page.locator('[data-assistant-trigger]').click();
    await page.locator('[data-assistant-send-btn]').click();
    await page.waitForFunction(() => window.sockets.length === 2 && window.sockets[1].sent.length >= 1);
    const modalStart = JSON.parse(await page.evaluate(() => window.sockets[1].sent[0]));
    assert.equal(modalStart.provider, 'WHISPER_LOCAL');
}));
