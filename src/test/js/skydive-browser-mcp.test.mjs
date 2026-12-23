import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { spawn } from 'node:child_process';
import { createInterface } from 'node:readline';
import {
    allowedUrl, checkAction, actionFingerprint,
    normalizeToolArgs, sanitizeToolSchema,
    verifyNavigationState, verifyAgentOutcome, extractYoutubeVideoRef
} from '../../../scripts/skydive-browser-policy.mjs';
import { isBrowserRequest, skydiveNavigation, parseMediaControlCommand } from '../../main/resources/static/js/assistant-browser-intent.js';

test('direct URLs and follow-up searches preserve case, accents and explicit destinations', () => {
    assert.equal(skydiveNavigation('Mở https://example.org/MyCourse?topic=AI').url,
        'https://example.org/MyCourse?topic=AI');
    const previous = 'https://www.youtube.com/results?search_query=AI';
    assert.equal(new URL(skydiveNavigation('Tìm thêm khóa học về Python', previous).url)
        .searchParams.get('search_query'), 'khóa học về Python');
    assert.equal(new URL(skydiveNavigation('Tìm Python trên Coursera', previous).url).hostname, 'www.coursera.org');
    assert.equal(skydiveNavigation('Đừng mở https://example.org'), null);
    assert.equal(skydiveNavigation('Mở https://user:password@example.org'), null);
});

test('routes spoken YouTube video searches even when speech drops the opening verb', () => {
    const transcript = 'Tôi muốn bạn ạ YouTube và tìm cho tôi một video về học máy đi tiếng Anh ý. Tìm một video học máy về tiếng Anh.';
    assert.equal(isBrowserRequest(transcript), true);
    const target = new URL(skydiveNavigation(transcript).url);
    assert.equal(target.hostname, 'www.youtube.com');
    assert.equal(target.pathname, '/results');
    assert.equal(target.searchParams.get('search_query'), 'học máy bằng tiếng Anh');

    for (const phrase of [
        'Lên YouTube tìm kiếm cho tôi video về thuật toán bằng tiếng Anh',
        'Ra ngoài lên YouTube tìm kiếm cho tôi video về thuật toán bằng tiếng Anh',
        'Di chuột ra khỏi EduRepo vào YouTube tìm video về thuật toán bằng tiếng Anh'
    ]) {
        assert.equal(isBrowserRequest(phrase), true, phrase);
        const yt = new URL(skydiveNavigation(phrase).url);
        assert.equal(yt.hostname, 'www.youtube.com', phrase);
        assert.equal(yt.searchParams.get('search_query'), 'thuật toán bằng tiếng Anh', phrase);
    }

    // "Đúng rồi" must NEVER be folded into "Đừng" (negation) and split YouTube search must route to MCP
    const spokenRight = 'Đúng rồi tìm kiếm tài liệu trên Youtube về một thuật toán khá hay';
    assert.equal(isBrowserRequest(spokenRight), true);
    const ytRight = new URL(skydiveNavigation(spokenRight).url);
    assert.equal(ytRight.hostname, 'www.youtube.com');
    assert.equal(ytRight.searchParams.get('search_query'), 'thuật toán khá hay');

    // Multi-step YouTube + click video marks continueAgent so MCP clicks the result
    const twoStep = skydiveNavigation('Lên YouTube tìm thuật toán rồi click vào video đầu tiên');
    assert.equal(twoStep.continueAgent, true);
    assert.equal(new URL(twoStep.url).searchParams.get('search_query'), 'thuật toán');

    // Direct YouTube video switching variants (spoken while watching video 1, including contrastive corrections)
    for (const [phrase, expectedIdx] of [
        ['Mở video thứ 2', 2],
        ['Mở cho tôi video thứ 2', 2],
        ['Mở video thứ hai giúp tôi', 2],
        ['Chuyển video thứ 2', 2],
        ['Bật video số 3 đi', 3],
        ['Chọn clip thứ hai trên YouTube', 2],
        ['Không phải video này, mở video thứ 3 đi', 3],
        ['Đừng xem cái này nữa, chọn video thứ 2', 2]
    ]) {
        assert.equal(isBrowserRequest(phrase), true, phrase);
        assert.deepEqual(skydiveNavigation(phrase), { videoAction: 'switch', videoIndex: expectedIdx }, phrase);
    }
    assert.deepEqual(skydiveNavigation('Mở bài thứ 2 trong danh sách phát'), { videoAction: 'switch', videoIndex: 2 });
    assert.deepEqual(skydiveNavigation('Video trước'), { videoAction: 'switch', direction: 'prev' });

    // In-place video playback & seek commands must route to mediaAction (never open a new page)
    for (const [phrase, expected] of [
        ['Tua đến đoạn giữa', { mediaAction: 'seek', ratio: 0.5, label: 'đoạn giữa' }],
        ['Tua tới giữa video đi', { mediaAction: 'seek', ratio: 0.5, label: 'đoạn giữa' }],
        ['Tua về đầu video', { mediaAction: 'seek', ratio: 0, label: 'đầu video' }],
        ['Xem lại từ đầu', { mediaAction: 'seek', ratio: 0, label: 'đầu video' }],
        ['Tua đến đoạn cuối', { mediaAction: 'seek', ratio: 0.85, label: 'đoạn cuối' }],
        ['Tua đến 30%', { mediaAction: 'seek', ratio: 0.3, label: '30%' }],
        ['Tua đến 12:30', { mediaAction: 'seek', seconds: 750 }],
        ['Tua đến phút 10', { mediaAction: 'seek', seconds: 600 }],
        ['Tua tới 1 giờ 20 phút', { mediaAction: 'seek', seconds: 4800 }],
        ['Tua nhanh 30 giây', { mediaAction: 'seek', deltaSeconds: 30 }],
        ['Lùi lại 15 giây', { mediaAction: 'seek', deltaSeconds: -15 }],
        ['Tạm dừng video', { mediaAction: 'pause' }],
        ['Phát tiếp video', { mediaAction: 'play' }],
        ['Tắt tiếng', { mediaAction: 'mute' }],
        ['Bật tiếng', { mediaAction: 'unmute' }],
        ['Tốc độ 1.5x', { mediaAction: 'speed', rate: 1.5 }],
        ['Bật phụ đề', { mediaAction: 'captions', enabled: true }],
        ['Toàn màn hình', { mediaAction: 'fullscreen', enabled: true }]
    ]) {
        assert.equal(isBrowserRequest(phrase), true, phrase);
        assert.deepEqual(parseMediaControlCommand(phrase), expected, phrase);
        assert.deepEqual(skydiveNavigation(phrase), expected, phrase);
    }

    // Verb-dropped + contrastive phrasing ("...không phải mở trên EduRepo đâu.") must route to external YouTube MCP and open a video
    for (const phrase of [
        'Youtube và một video về thuật toán không phải mở trên EduRepo đâu.',
        'Mở YouTube và một video về thuật toán chứ không phải trên EduRepo',
        'Không phải mở trên EduRepo đâu, mở YouTube xem một video về thuật toán',
        'Mở một video về thuật toán trên YouTube',
        'Xem video về thuật toán trên YouTube',
        'Trên YouTube mở một video về thuật toán',
        'Một video về thuật toán trên YouTube'
    ]) {
        assert.equal(isBrowserRequest(phrase), true, phrase);
        const nav = skydiveNavigation(phrase);
        assert.ok(nav?.url, phrase);
        const url = new URL(nav.url);
        assert.equal(url.hostname, 'www.youtube.com', phrase);
        assert.equal(url.pathname, '/results', phrase);
        assert.equal(url.searchParams.get('search_query'), 'thuật toán', phrase);
        assert.equal(nav.continueAgent, true, `should click/open a video: ${phrase}`);
    }

    // Site-leading searches for other public sites + negative guards
    assert.equal(new URL(skydiveNavigation('GitHub tìm dự án Spring Boot').url).hostname, 'github.com');
    assert.equal(new URL(skydiveNavigation('Coursera khóa học Machine Learning').url).hostname, 'www.coursera.org');
    for (const nonBrowser of [
        'YouTube là gì?',
        'YouTube có gì hay',
        'YouTube hay TikTok tốt hơn',
        'So sánh YouTube và Coursera'
    ]) {
        assert.equal(isBrowserRequest(nonBrowser), false, `must stay in chatbot: ${nonBrowser}`);
        assert.equal(skydiveNavigation(nonBrowser), null, `must not navigate: ${nonBrowser}`);
    }

    // External tab management: open new tab + search, switch tabs, close tab (both "tab" and spoken "tap")
    const newTabYt = skydiveNavigation('Ra khỏi website mở tap mới lên YouTube tìm thuật toán');
    assert.equal(isBrowserRequest('Ra khỏi website mở tap mới lên YouTube tìm thuật toán'), true);
    assert.equal(newTabYt.newTab, true);
    assert.equal(new URL(newTabYt.url).hostname, 'www.youtube.com');
    assert.equal(new URL(newTabYt.url).searchParams.get('search_query'), 'thuật toán');

    const newTabSearch = skydiveNavigation('Mở tap mới xong tìm thuật toán sắp xếp');
    assert.equal(isBrowserRequest('Mở tap mới xong tìm thuật toán sắp xếp'), true);
    assert.equal(newTabSearch.newTab, true);
    assert.equal(new URL(newTabSearch.url).hostname, 'www.bing.com');
    assert.equal(new URL(newTabSearch.url).searchParams.get('q'), 'thuật toán sắp xếp');

    const bareTab = skydiveNavigation('Mở tab mới');
    assert.equal(isBrowserRequest('Mở tab mới'), true);
    assert.equal(bareTab.tabAction, 'new');
    assert.equal(bareTab.newTab, true);

    assert.deepEqual(skydiveNavigation('Chuyển tap'), { tabAction: 'switch', direction: 'next' });
    assert.deepEqual(skydiveNavigation('Sang tab khác'), { tabAction: 'switch', direction: 'next' });
    assert.deepEqual(skydiveNavigation('Quay lại tab trước'), { tabAction: 'switch', direction: 'prev' });
    assert.deepEqual(skydiveNavigation('Chuyển sang tab 2'), { tabAction: 'switch', index: 2 });
    assert.deepEqual(skydiveNavigation('Chuyển sang tab YouTube'), { tabAction: 'switch', match: 'youtube' });
    assert.deepEqual(skydiveNavigation('Đóng tab hiện tại'), { tabAction: 'close' });

    // YouTube video searches automatically enable direct MCP video click unless explicitly opted out
    const autoYt = skydiveNavigation('Mở YouTube tìm video học máy bằng tiếng Anh');
    assert.equal(autoYt.openVideo, true);
    assert.equal(autoYt.videoIndex, undefined);
    const secondYt = skydiveNavigation('Lên YouTube tìm thuật toán rồi mở video thứ 2');
    assert.equal(secondYt.openVideo, true);
    assert.equal(secondYt.videoIndex, 2);
    const listOnlyYt = skydiveNavigation('Lên YouTube chỉ tìm danh sách thuật toán');
    assert.equal(listOnlyYt.openVideo, undefined);

    // extractYoutubeVideoRef deduplicates by video ID and prefers titled links over unlabeled thumbnails
    const sampleSnap = [
        '- link "YouTube Home" [ref=e14]:',
        '  - /url: /',
        '- link [ref=e148]:',
        '  - /url: /watch?v=abc123XYZ01',
        '- link "Machine Learning in 10 Minutes" [ref=e150] [cursor=pointer]:',
        '  - /url: /watch?v=abc123XYZ01&pp=ygU',
        '- link "Deep Learning Explained" [ref=e205] [cursor=pointer]:',
        '  - /url: /watch?v=def456UVW99'
    ].join('\n');
    assert.deepEqual(extractYoutubeVideoRef(sampleSnap, 1), {
        ref: 'e150',
        title: 'Machine Learning in 10 Minutes',
        videoId: 'abc123XYZ01',
        href: '/watch?v=abc123XYZ01&pp=ygU'
    });
    assert.equal(extractYoutubeVideoRef(sampleSnap, 2).ref, 'e205');
    assert.equal(extractYoutubeVideoRef(sampleSnap, 1, new Set(['abc123XYZ01'])).ref, 'e205');

    // Switching YouTube video by voice (including common Vietnamese typo/STT "trọng 1 video khác")
    for (const phrase of ['Chọn một video khác', 'Trọng 1 video khác', 'Video tiếp theo', 'Đổi video khác']) {
        assert.equal(isBrowserRequest(phrase), true, phrase);
        assert.deepEqual(skydiveNavigation(phrase), { videoAction: 'switch' }, phrase);
    }
    assert.deepEqual(skydiveNavigation('Mở video thứ 3'), { videoAction: 'switch', videoIndex: 3 });

    // Even when STT garbles or drops "YouTube" (e.g. "Diệp Quốc và tìm video về trí tuệ nhân tạo."),
    // an explicit find/open/watch video request still routes straight to YouTube with openVideo: true
    for (const garbled of [
        'Diệp Quốc và tìm video về trí tuệ nhân tạo.',
        'và tìm video về trí tuệ nhân tạo.',
        'Tìm video về trí tuệ nhân tạo',
        'Mở YouTube và tìm video về trí tuệ nhân tạo'
    ]) {
        assert.equal(isBrowserRequest(garbled), true, garbled);
        const nav = skydiveNavigation(garbled);
        assert.equal(new URL(nav.url).hostname, 'www.youtube.com', garbled);
        assert.equal(new URL(nav.url).searchParams.get('search_query'), 'trí tuệ nhân tạo', garbled);
        assert.equal(nav.openVideo, true, garbled);
    }
    assert.equal(isBrowserRequest('Tìm tài liệu về trí tuệ nhân tạo'), false);
    assert.equal(isBrowserRequest('Video là gì?'), false);

    // Commands targeting EduRepo itself must stay inside the running EduRepo tab, never spawn a separate browser
    for (const internalPhrase of [
        'Vào EduRepo',
        'Mở EduRepo',
        'Về trang EduRepo',
        'Tìm tài liệu về trí tuệ nhân tạo',
        'Tìm kiếm tài liệu đánh giá cao',
        'Tìm người dùng Nguyễn Văn A',
        'Bấm nút Đăng nhập',
        'Cuộn xuống cuối trang'
    ]) {
        assert.equal(isBrowserRequest(internalPhrase, true), false, `must stay inside running EduRepo even when active: ${internalPhrase}`);
    }
    assert.deepEqual(skydiveNavigation('Vào EduRepo'), { url: '/' });
    assert.deepEqual(skydiveNavigation('Mở EduRepo'), { url: '/' });
});

test('browser policy rejects local networks, file access, arbitrary scripts and destructive clicks', async () => {
    assert.equal(await allowedUrl('http://localhost:8080/assistant', 'http://localhost:8080'), true);
    for (const url of ['file:///C:/Windows/win.ini','http://169.254.169.254/', 'https://127.0.0.1/', 'https://10.0.0.1/', 'https://[::1]/'])
        assert.equal(await allowedUrl(url, 'http://localhost:8080'), false, url);
    assert.equal(await allowedUrl('https://public.test/', 'http://localhost:8080', async () => [{address:'10.0.0.1'}]), false);
    assert.throws(() => checkAction('browser_evaluate', {}, '', ''));
    assert.throws(() => checkAction('browser_snapshot', { filename: '../secret' }, '', ''));
    assert.throws(() => checkAction('browser_press_key', { key: 'Control+O' }, '', ''));
    assert.throws(() => checkAction('browser_click', { target: 'e1' }, '- button "Xóa tài liệu" [ref=e1]', 'Mở tài liệu'));
    assert.equal(isBrowserRequest('Trình duyệt tìm Java'), true);
    assert.equal(isBrowserRequest('Tìm tài liệu Java'), false);
    assert.equal(isBrowserRequest('Mở kết quả thứ hai', true), true);
    for (const text of ['Mở Facebook', 'Mở Spotify và tìm nhạc jazz', 'Mở YouTube và tìm khóa học về AI', 'Hãy mở github.com và tìm dự án AI',
        'Mở website Stack Overflow', 'Vào https://example.org']) {
        assert.equal(isBrowserRequest(text), true, text);
    }
    assert.equal(isBrowserRequest('Mở video đầu tiên', true), true);
    assert.equal(isBrowserRequest('Tìm khóa học khác', true), true);
    assert.equal(isBrowserRequest('Đừng mở YouTube'), false);
    assert.equal(isBrowserRequest('Mở YouTube như thế nào?'), false);
    assert.equal(actionFingerprint('browser_click', { target: 'e5', element: 'Gemini label' }),
        actionFingerprint('browser_click', { button: 'left', element: 'OpenAI label', target: 'e5' }));
    assert.equal(actionFingerprint('browser_snapshot', {}), null, 'Read-only snapshots must remain fresh');
});

test('post-action verification rejects blank, redirected, CAPTCHA, unexecuted and failed outcomes', () => {
    assert.equal(verifyNavigationState({
        expectedUrl: 'https://www.youtube.com/results?search_query=algorithms',
        actualUrl: 'https://www.youtube.com/results?search_query=algorithms',
        title: 'algorithms - YouTube',
        snapshot: '### Page\n- heading "algorithms" [ref=e1]\n- link "MIT Algorithms" [ref=e2]'
    }).ok, true);

    assert.equal(verifyNavigationState({
        expectedUrl: 'https://www.youtube.com/results?search_query=algorithms',
        actualUrl: 'about:blank',
        title: '',
        snapshot: ''
    }).ok, false);

    assert.equal(verifyNavigationState({
        expectedUrl: 'https://www.youtube.com/results?search_query=algorithms',
        actualUrl: 'https://consent.youtube.com/m?continue=...',
        title: 'Before you continue to YouTube',
        snapshot: '### Page\n- button "Accept all" [ref=e1]'
    }).ok, false);

    assert.equal(verifyNavigationState({
        expectedUrl: 'https://www.google.com/search?q=java',
        actualUrl: 'https://www.google.com/sorry/index',
        title: 'Sorry',
        snapshot: 'Our systems have detected unusual traffic from your computer network'
    }).ok, false);

    assert.equal(verifyNavigationState({
        expectedUrl: 'https://example.org/',
        actualUrl: 'https://other-domain.test/',
        title: 'Other',
        snapshot: '### Page\n- heading "Unexpected redirect" [ref=e1]'
    }).ok, false);

    // AI claiming success with 0 tools on an explicit action request must fail verification
    assert.equal(verifyAgentOutcome({
        instruction: 'Mở trang kiểm thử và bấm nút tìm kiếm',
        answer: 'Tôi đã mở trang và bấm nút tìm kiếm xong.',
        steps: [],
        actualUrl: 'https://edurepo.test/',
        title: 'EduRepo',
        snapshot: '### Page\n- heading "Home" [ref=e1]'
    }).ok, false);

    // Asking the user a clarifying question with 0 tools is allowed
    assert.equal(verifyAgentOutcome({
        instruction: 'Điền biểu mẫu giúp tôi',
        answer: 'Bạn muốn tôi điền nội dung nào vào biểu mẫu?',
        steps: [],
        actualUrl: 'https://edurepo.test/',
        title: 'EduRepo',
        snapshot: '### Page\n- textbox [ref=e1]'
    }).ok, true);

    // Failed last action step cannot claim completion
    assert.equal(verifyAgentOutcome({
        instruction: 'Bấm nút Chọn tài liệu',
        answer: 'Đã bấm xong.',
        steps: [{ tool: 'browser_click', ok: false }],
        actualUrl: 'https://edurepo.test/',
        title: 'EduRepo',
        snapshot: '### Page\n- button "Chọn tài liệu" [ref=e1]'
    }).ok, false);
});

test('installed Microsoft MCP navigates, reads, fills and clicks a real fixture without AI calls', { timeout: 60000 }, async () => {
    let aiCalls = 0, clicks = 0;
    const server = createServer(async (req, res) => {
        if (req.url === '/clicked') { clicks++; res.writeHead(204); res.end(); return; }
        if (req.url === '/v1/chat/completions') {
            const chunks = [];
            for await (const chunk of req) chunks.push(chunk);
            const request = JSON.parse(Buffer.concat(chunks));
            assert.ok(request.tools.some(t => t.function.name === 'browser_click'));
            assert.ok(request.tools.every(t => !('$schema' in (t.function.parameters || {}))), 'Must strip $schema for Gemini/OpenAI compatibility');
            aiCalls++;
            res.setHeader('Content-Type', 'application/json');
            res.end(JSON.stringify({ choices: [{ message: aiCalls === 1 ? {
                role: 'assistant', content: null, tool_calls: [{ id: 'test-tool', type: 'function',
                    function: { name: 'browser_navigate', arguments: JSON.stringify({ url: origin }) } }]
            } : { role: 'assistant', content: 'Đã đọc trang EduRepo MCP fixture.' } }] }));
            return;
        }
        res.setHeader('Content-Type', 'text/html; charset=utf-8');
        res.end('<title>EduRepo MCP fixture</title><label>Từ khóa<input id="q"></label><button onclick="fetch(\'/clicked\');document.querySelector(\'output\').textContent=document.querySelector(\'input\').value">Chọn tài liệu</button><output></output>');
    });
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    const origin = `http://127.0.0.1:${server.address().port}`;
    const child = spawn(process.execPath, ['scripts/skydive-browser-worker.mjs'], { env: {
        ...process.env, SKYDIVE_BROWSER_TEST: 'true', SKYDIVE_BROWSER_HEADLESS: 'true', SKYDIVE_APP_URL: origin
    }, stdio: ['pipe', 'pipe', 'pipe'] });
    const lines = createInterface({ input: child.stdout });
    const iterator = lines[Symbol.asyncIterator]();
    const exchange = async request => {
        child.stdin.write(JSON.stringify(request) + '\n');
        const next = await iterator.next();
        assert.equal(next.done, false);
        return JSON.parse(next.value);
    };
    const smoke = (tool, args) => exchange({ operation: 'smoke', tool, arguments: args });
    try {
        const diagnostics = await exchange({ operation: 'diagnostics' });
        assert.ok(diagnostics.tools.includes('browser_snapshot'));
        assert.ok(diagnostics.tools.includes('browser_find'));
        assert.ok(diagnostics.tools.includes('browser_wait_for'));
        assert.ok(diagnostics.tools.includes('browser_hover'));
        assert.ok(diagnostics.tools.includes('browser_tabs'));
        assert.equal(diagnostics.mcpPackage, '@playwright/mcp');

        // Verify @playwright/mcp 0.0.88 schema sanitization & legacy `ref` -> `target` normalization
        const sanitized = sanitizeToolSchema({
            $schema: 'https://json-schema.org/draft/2020-12/schema',
            type: 'object',
            properties: { target: { type: 'string' }, values: { type: 'array', items: { type: 'string' } } },
            additionalProperties: false
        });
        assert.equal('$schema' in sanitized, false);
        assert.deepEqual(
            normalizeToolArgs('browser_click', { ref: 'e9', extraJunk: true }, { properties: { target: { type: 'string' } } }),
            { target: 'e9' }
        );
        assert.deepEqual(
            normalizeToolArgs('browser_select_option', { ref: 'e4', values: 'top-rated' }),
            { target: 'e4', values: ['top-rated'] }
        );

        const nav = await smoke('browser_navigate', { url: origin });
        assert.equal(nav.ok, true, nav.answer);
        assert.equal(nav.metrics.toolCalls, 1, 'Navigation already returns a fresh snapshot');
        assert.match(nav.answer, /EduRepo MCP fixture/);
        const found = await smoke('browser_find', { text: 'Chọn tài liệu', maxResults: 5 });
        assert.equal(found.ok, true, found.answer);
        assert.match(found.answer, /Chọn tài liệu/);
        const tabs = await smoke('browser_tabs', { action: 'list' });
        assert.equal(tabs.ok, true, tabs.answer);
        const ref = nav.answer.match(/textbox[^\n]*\[ref=([^\]]+)\]/)?.[1];
        assert.ok(ref, nav.answer);
        // Also test legacy `ref` normalization against live @playwright/mcp 0.0.88 strict schema
        const fill = await smoke('browser_type', { ref, text: 'Java 25' });
        assert.equal(fill.ok, true, fill.answer);
        assert.equal(fill.metrics.toolCalls, 2, 'Typing without a returned snapshot must read a fresh snapshot');
        const button = fill.answer.match(/button "Chọn tài liệu"[^\n]*\[ref=([^\]]+)\]/)?.[1];
        assert.ok(button, fill.answer);
        assert.equal((await smoke('browser_click', { target: button })).ok, true);
        const snapshot = await smoke('browser_snapshot', {});
        assert.match(snapshot.answer, /Java 25/);
        const task = await exchange({ instruction: 'Mở trang kiểm thử', apiKey: 'test', model: 'fixture', baseUrl: origin + '/v1' });
        assert.equal(task.ok, true, task.answer);
        assert.equal(task.answer, 'Đã đọc trang EduRepo MCP fixture.');
        assert.equal(task.pageTitle, 'EduRepo MCP fixture');
        assert.ok(task.verifiedUrl.startsWith(origin));
        assert.deepEqual(task.steps, [{ tool: 'browser_navigate', ok: true }]);
        assert.equal(aiCalls, 2);

        // Model claiming completion on an action request without invoking any tool must be rejected
        const fakeSuccess = await exchange({ instruction: 'Bấm nút không tồn tại' });
        assert.equal(fakeSuccess.type, 'completion');
        const rejected = await exchange({
            type: 'completion_result',
            ok: true,
            body: { choices: [{ message: { role: 'assistant', content: 'Đã bấm xong rồi.' } }] }
        });
        assert.equal(rejected.ok, false);
        assert.equal(rejected.code, 'VERIFICATION_FAILED');

        const currentPage = await smoke('browser_snapshot', {});
        const target = currentPage.answer.match(/button "Chọn tài liệu"[^\n]*\[ref=([^\]]+)\]/)?.[1];
        assert.ok(target);
        const click = id => ({ choices: [{ message: { role: 'assistant', content: null, tool_calls: [
            { id, type: 'function', function: { name: 'browser_click', arguments: JSON.stringify({ target }) } }
        ] } }] });
        const clicksBefore = clicks;
        const first = await exchange({ instruction: 'Chọn tài liệu' });
        assert.equal(first.type, 'completion');
        const afterClick = await exchange({ type: 'completion_result', ok: true, body: click('call-1') });
        assert.equal(afterClick.type, 'completion');
        assert.ok(afterClick.body.messages.some(m => m.role === 'tool' && m.tool_call_id === 'call-1'));
        const failed = await exchange({ type: 'completion_result', ok: false, code: 'BOTH_PROVIDERS_FAILED', message: 'Mock outage' });
        assert.equal(failed.resumable, true);
        const resumed = await exchange({ instruction: 'Tiếp tục' });
        assert.equal(resumed.type, 'completion');
        assert.ok(resumed.body.messages.some(m => m.role === 'tool' && m.tool_call_id === 'call-1'));
        const afterDuplicate = await exchange({ type: 'completion_result', ok: true, body: click('call-2') });
        assert.equal(afterDuplicate.type, 'completion');
        const finished = await exchange({ type: 'completion_result', ok: true, body: { choices: [{ message: { role: 'assistant', content: 'Tiếp tục thành công.' } }] } });
        assert.equal(finished.ok, true);
        assert.equal(finished.steps.filter(s => s.tool === 'browser_click' && !s.reused).length, 1);
        assert.equal(clicks, clicksBefore + 1, 'The completed click must not run again after inference recovery');
    } finally {
        child.stdin.end(JSON.stringify({ operation: 'close' }) + '\n');
        await new Promise(resolve => child.once('exit', resolve));
        lines.close();
        await new Promise(resolve => server.close(resolve));
    }
});

test('attaching over CDP opens tabs directly on existing browser bar without touching user tabs or closing browser', { timeout: 60000 }, async () => {
    const { chromium } = await import('playwright');
    const net = await import('node:net');
    const freePort = await new Promise((resolve, reject) => {
        const s = net.createServer();
        s.listen(0, '127.0.0.1', () => { const p = s.address().port; s.close(() => resolve(p)); });
        s.on('error', reject);
    });
    let aiCalls = 0;
    const server = createServer(async (req, res) => {
        if (req.url === '/v1/chat/completions') {
            for await (const _ of req) {}
            aiCalls++;
            res.setHeader('Content-Type', 'application/json');
            res.end(JSON.stringify({ choices: [{ message: aiCalls === 1 ? {
                role: 'assistant', content: null, tool_calls: [{ id: 'cdp-nav', type: 'function',
                    function: { name: 'browser_navigate', arguments: JSON.stringify({ url: `${origin}/target1` }) } }]
            } : { role: 'assistant', content: 'Đã mở Trang Đích 1 trên tab mới.' } }] }));
            return;
        }
        res.setHeader('Content-Type', 'text/html; charset=utf-8');
        if (req.url === '/edurepo') { res.end('<title>Chatbot học liệu | EduRepo</title><h1>EduRepo</h1>'); return; }
        if (req.url === '/notes') { res.end('<title>Kiểm tra công thức</title><h1>User Notes</h1>'); return; }
        if (req.url === '/target1') { res.end('<title>Trang Đích 1</title><h1>Target One</h1>'); return; }
        if (req.url === '/target2') { res.end('<title>Trang Đích 2</title><h1>Target Two</h1>'); return; }
        if (req.url.startsWith('/watch')) {
            const vid = new URL(req.url, 'http://localhost').searchParams.get('v') || 'vid0001';
            const title = vid === 'vid0002' ? 'CS50 Harvard AI Python: Bài 0' : 'Bài Giảng Mở Đầu';
            res.end(`<!doctype html><title>${title} - YouTube</title>
                <div id="movie_player"><video class="html5-main-video"></video></div>
                <ytd-playlist-panel-renderer>
                    <ytd-playlist-panel-video-renderer ${vid === 'vid0001' ? 'selected' : ''} style="display:block;width:280px;height:60px">
                        <a id="wc-endpoint" href="/watch?v=vid0001&list=cs50&index=1"><span id="video-title">Bài Giảng Mở Đầu</span></a>
                    </ytd-playlist-panel-video-renderer>
                    <ytd-playlist-panel-video-renderer ${vid === 'vid0002' ? 'selected' : ''} style="display:block;width:280px;height:60px">
                        <a id="wc-endpoint" href="/watch?v=vid0002&list=cs50&index=2"><span id="video-title">CS50 Harvard AI Python: Bài 0</span></a>
                    </ytd-playlist-panel-video-renderer>
                    <ytd-playlist-panel-video-renderer ${vid === 'vid0003' ? 'selected' : ''} style="display:block;width:280px;height:60px">
                        <a id="wc-endpoint" href="/watch?v=vid0003&list=cs50&index=3"><span id="video-title">Kiến Thức - Bài 1</span></a>
                    </ytd-playlist-panel-video-renderer>
                </ytd-playlist-panel-renderer>
                <script>
                    const mp = document.getElementById('movie_player');
                    const v = mp.querySelector('video');
                    let t = 12, dur = 6584, paused = false;
                    Object.defineProperty(v, 'duration', { get: () => dur });
                    Object.defineProperty(v, 'currentTime', { get: () => t, set: val => { t = Number(val); } });
                    Object.defineProperty(v, 'paused', { get: () => paused });
                    v.pause = () => { paused = true; };
                    v.play = () => { paused = false; return Promise.resolve(); };
                    mp.getDuration = () => dur;
                    mp.getCurrentTime = () => t;
                    mp.seekTo = (val) => { t = Number(val); };
                    mp.pauseVideo = () => { paused = true; };
                    mp.playVideo = () => { paused = false; };
                </script>`);
            return;
        }
        res.end('<title>Fixture</title><h1>Home</h1>');
    });
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    const origin = `http://127.0.0.1:${server.address().port}`;
    let hostBrowser = null;
    let child = null;
    let lines = null;
    try {
        for (const channel of ['msedge', 'chrome', undefined]) {
            try {
                hostBrowser = await chromium.launch({
                    headless: true,
                    ...(channel ? { channel } : {}),
                    args: [`--remote-debugging-port=${freePort}`]
                });
                break;
            } catch (_) {}
        }
        assert.ok(hostBrowser, 'Expected msedge/chrome/chromium to launch for CDP attach test');
        const hostCtx = await hostBrowser.newContext();
        const eduPage = await hostCtx.newPage();
        await eduPage.goto(`${origin}/edurepo`);
        const notesPage = await hostCtx.newPage();
        await notesPage.goto(`${origin}/notes`);

        child = spawn(process.execPath, ['scripts/skydive-browser-worker.mjs'], { env: {
            ...process.env,
            SKYDIVE_BROWSER_TEST: 'true',
            SKYDIVE_BROWSER_CDP_ENDPOINT: `http://127.0.0.1:${freePort}`,
            SKYDIVE_APP_URL: origin
        }, stdio: ['pipe', 'pipe', 'pipe'] });
        lines = createInterface({ input: child.stdout });
        const iterator = lines[Symbol.asyncIterator]();
        const exchange = async request => {
            child.stdin.write(JSON.stringify(request) + '\n');
            const next = await iterator.next();
            assert.equal(next.done, false);
            return JSON.parse(next.value);
        };

        const diag = await exchange({ operation: 'diagnostics' });
        assert.equal(diag.ok, true);
        assert.equal(diag.attached, true, 'Worker must attach to existing browser over CDP');

        // Verify worker can read pre-existing user tabs and switch cleanly
        const switchToEdu = await exchange({ instruction: 'Chuyển sang tab EduRepo' });
        assert.equal(switchToEdu.ok, true, switchToEdu.answer);
        assert.equal(switchToEdu.attached, true);
        assert.match(switchToEdu.verifiedUrl, /\/edurepo$/);

        // Refuses to close protected EduRepo tab when no Skydive-managed tab exists
        const refuseClose = await exchange({ instruction: 'Đóng tab hiện tại' });
        assert.equal(refuseClose.ok, false);
        assert.equal(refuseClose.code, 'PROTECTED_TAB');

        // AI-driven navigation opens a dedicated 3rd tab on the existing browser bar without overwriting EduRepo/Notes
        const openTask = await exchange({ instruction: 'Mở trang đích 1', apiKey: 'test', model: 'fixture', baseUrl: origin + '/v1' });
        assert.equal(openTask.ok, true, openTask.answer);
        assert.equal(openTask.attached, true);
        assert.equal(openTask.verifiedUrl, `${origin}/target1`);
        assert.equal(eduPage.url(), `${origin}/edurepo`, 'Pre-existing EduRepo tab must never be overwritten');
        assert.equal(notesPage.url(), `${origin}/notes`, 'Pre-existing user tab must never be overwritten');
        const listAfterOpen = (await (await fetch(`http://127.0.0.1:${freePort}/json/list`)).json()).filter(t => t.type === 'page');
        assert.equal(listAfterOpen.length, 3, 'New tab must open inside the exact same existing browser');
        assert.ok(listAfterOpen.some(t => t.url === `${origin}/target1`), 'Target tab must appear on the existing browser tab bar');

        // Closing while focused on EduRepo closes only the Skydive-managed 3rd tab
        await exchange({ instruction: 'Chuyển sang tab EduRepo' });
        const closedManaged = await exchange({ instruction: 'Đóng tab hiện tại' });
        assert.equal(closedManaged.ok, true, closedManaged.answer);
        const listAfterClose = (await (await fetch(`http://127.0.0.1:${freePort}/json/list`)).json()).filter(t => t.type === 'page');
        assert.equal(listAfterClose.length, 2, 'Only Skydive-managed tab should be closed');
        assert.equal(eduPage.isClosed(), false, 'EduRepo tab must stay open');
        assert.equal(notesPage.isClosed(), false, 'User Notes tab must stay open');

        // Test in-place YouTube playlist video #2 selection AND seek-to-middle on live CDP tab (ZERO new tabs!)
        const ytPage = await hostCtx.newPage();
        await ytPage.goto(`${origin}/watch?v=vid0001&list=cs50`);
        const tabsBeforePlaylist = (await (await fetch(`http://127.0.0.1:${freePort}/json/list`)).json()).filter(t => t.type === 'page').length;

        const seekMid = await exchange({ instruction: 'Tua đến đoạn giữa' });
        assert.equal(seekMid.ok, true, seekMid.answer);
        assert.match(seekMid.answer, /đoạn giữa/);
        assert.match(seekMid.answer, /54:52 \/ 1:49:44/);
        const tabsAfterSeek = (await (await fetch(`http://127.0.0.1:${freePort}/json/list`)).json()).filter(t => t.type === 'page').length;
        assert.equal(tabsAfterSeek, tabsBeforePlaylist, 'Seeking video must NEVER open a new tab');

        const pickSecond = await exchange({ instruction: 'Mở video thứ 2' });
        assert.equal(pickSecond.ok, true, pickSecond.answer);
        assert.match(pickSecond.answer, /video số 2\/3 trong danh sách phát/);
        assert.match(pickSecond.answer, /CS50 Harvard AI Python: Bài 0/);
        assert.match(ytPage.url(), /v=vid0002/, 'Must switch video #2 directly inside the exact same YouTube tab');
        const tabsAfterPick = (await (await fetch(`http://127.0.0.1:${freePort}/json/list`)).json()).filter(t => t.type === 'page').length;
        assert.equal(tabsAfterPick, tabsBeforePlaylist, 'Picking playlist video #2 must NEVER open a new tab');

        const pauseVid = await exchange({ instruction: 'Tạm dừng video' });
        assert.equal(pauseVid.ok, true, pauseVid.answer);
        assert.match(pauseVid.answer, /tạm dừng/i);

        // Disconnecting worker must NOT close user browser or pre-existing tabs
        child.stdin.end(JSON.stringify({ operation: 'close' }) + '\n');
        await new Promise(resolve => child.once('exit', resolve));
        child = null;
        assert.equal(hostBrowser.isConnected(), true, 'Disconnecting worker must NOT close user browser');
        assert.equal(eduPage.isClosed(), false, 'User EduRepo tab must remain open after worker disconnects');
        assert.equal(notesPage.isClosed(), false, 'User Notes tab must remain open after worker disconnects');
    } finally {
        if (child) {
            child.stdin.end(JSON.stringify({ operation: 'close' }) + '\n');
            await new Promise(resolve => child.once('exit', resolve));
        }
        lines?.close();
        await hostBrowser?.close().catch(() => {});
        await new Promise(resolve => server.close(resolve));
    }
});
