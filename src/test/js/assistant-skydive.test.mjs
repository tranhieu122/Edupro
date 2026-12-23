import test from 'node:test';
import assert from 'node:assert/strict';
import { skydiveIntent, isStopVoiceCommand, parseSkydiveModeCommand, parseOneShotAskCommand, parseConfirmAskCommand } from '../../main/resources/static/js/assistant-skydive-intent.js';
import { isBrowserRequest } from '../../main/resources/static/js/assistant-browser-intent.js';
import { createRunControl, abortableDelay, waitForElement, formatSkydiveHttpError,
    formatDuration, clampFloatingRect, safeInternalUrl, isValidPlan,
    savePendingRun, takePendingRun, RUN_STORAGE_KEY } from '../../main/resources/static/js/assistant-skydive-run.js';

const base = 'https://edurepo.test/assistant';
test('recognizes spoken click synonyms without turning explanatory questions into commands', () => {
    for (const phrase of ['Ấn vào nút Lưu', 'Nhấp chuột vào nút Lưu', 'Kích vào nút Lưu', 'Chạm vào nút Lưu', 'Clik nút Lưu']) {
        assert.equal(skydiveIntent(phrase), 'plan', phrase);
    }
    for (const phrase of ['Nhập môn Java', 'Ấn tượng về Java', 'Nhấp chuột là gì?', 'Đừng bấm nút Lưu']) {
        assert.equal(skydiveIntent(phrase), 'ask', phrase);
    }
});

test('questions, research, recommendations and ambiguous follow-ups stay in the chat', () => {
    for (const input of ['Tìm tài liệu về Java', 'Tìm kiếm online lộ trình Spring Boot',
        'Tìm tài liệu về thuật toán sắp xếp', 'Còn cuốn thứ hai thì sao', 'Tóm tắt nó',
        'Làm sao để mở kho học liệu', 'Mở kho học liệu như thế nào', 'Bật chế độ tối được không?',
        'Đừng mở trang chủ', 'Giải thích cách kiểm tra giao diện', 'What is dark mode?',
        'Nhân hai ma trận', 'Tìm trên web cách mở tài liệu', 'Java', 'Đọc tài liệu này và tóm tắt',
        'Tìm kiếm online và sắp xếp theo giá', 'Dark chocolate', 'Mở tài liệu có gì hay']) {
        assert.equal(skydiveIntent(input), 'ask', input);
    }
    assert.equal(skydiveIntent(' \n '), 'empty');
});

test('explicit navigation, inspection, document and sorting commands still use the planner', () => {
    for (const input of ['Hãy mở kho học liệu', 'Skydive ơi, mở tài liệu đầu tiên',
        'Mở trang 5 trong trình xem PDF', 'Cuộn xuống cuối trang', 'Kiem tra giao dien trang nay',
        'Tìm kiếm Java Spring và sắp xếp đánh giá cao nhất', 'Sắp xếp danh sách tài liệu theo đánh giá cao nhất',
        'Bấm nút Đăng nhập', 'Chia sẻ màn hình để AI quan sát trực tiếp', 'Bật chế độ tối',
        'Mở bộ nhớ cá nhân', 'Tạo cuộc trò chuyện mới', 'Open dashboard', 'Scroll top']) {
        assert.equal(skydiveIntent(input), 'plan', input);
    }
});
const plan = { ok: true, mode: 'ACT', steps: [
    { type: 'NAVIGATE', url: '/repository' }, { type: 'TYPE', value: 'Java' }
] };
const storage = () => {
    const data = new Map();
    return { getItem: key => data.get(key) ?? null,
        setItem: (key, value) => data.set(key, value), removeItem: key => data.delete(key) };
};
const pending = { plan, nextIndex: 1, log: [{ level: 'ok', text: 'Opened repository' }],
    destination: '/repository?keyword=Java+Spring' };

test('pause blocks future work until resumed, with repeatable controls', async () => {
    const changes = [];
    const run = createRunControl(paused => changes.push(paused));
    for (let i = 0; i < 2; i++) {
        run.pause(); run.pause();
        let acted = false;
        const next = run.checkpoint().then(() => { acted = true; });
        await Promise.resolve();
        assert.equal(acted, false);
        run.resume();
        await next;
        assert.equal(acted, true);
    }
    assert.deepEqual(changes, [true, false, true, false]);
});

test('stop releases paused work by rejecting, and cannot be resumed', async () => {
    const run = createRunControl();
    run.pause();
    const next = run.checkpoint();
    run.abort(); run.resume();
    await assert.rejects(next, { name: 'AbortError' });
    await assert.rejects(run.checkpoint(), { name: 'AbortError' });
});

test('stop interrupts a pending animation delay immediately', async () => {
    const run = createRunControl();
    const delay = abortableDelay(10_000, run.signal);
    run.abort();
    await assert.rejects(delay, { name: 'AbortError' });
    await assert.rejects(abortableDelay(0, run.signal), { name: 'AbortError' });
});

test('navigation handoff resumes exactly once at the next step on the right page', () => {
    const saved = storage();
    savePendingRun(saved, pending, base, 1000);
    const restored = takePendingRun(saved, 'https://edurepo.test/repository?keyword=Java+Spring', 1500);
    assert.equal(restored.nextIndex, 1);
    assert.deepEqual(restored.log, pending.log);
    assert.equal(takePendingRun(saved, 'https://edurepo.test/repository?keyword=Java+Spring', 1500), null);
});

test('handoff rejects wrong destinations, changed searches, expiry and future timestamps', () => {
    for (const [url, now] of [
        ['https://edurepo.test/profile', 1500],
        ['https://edurepo.test/repository?keyword=Other', 1500],
        ['https://edurepo.test/repository?keyword=Java+Spring', 122000],
        ['https://edurepo.test/repository?keyword=Java+Spring', 900]
    ]) {
        const saved = storage();
        savePendingRun(saved, pending, base, 1000);
        assert.equal(takePendingRun(saved, url, now), null);
        assert.equal(saved.getItem(RUN_STORAGE_KEY), null);
    }
});

test('the final navigating step retains a completion report on the destination', () => {
    const saved = storage();
    savePendingRun(saved, { ...pending, nextIndex: plan.steps.length }, base, 1000);
    assert.equal(takePendingRun(saved, 'https://edurepo.test/repository?keyword=Java+Spring', 1500).nextIndex, 2);
});

test('malformed storage, unsupported steps and fractional indices never execute', () => {
    const saved = storage();
    for (const value of ['{', 'null', '{"version":2}', JSON.stringify({ ...pending, createdAt: 1000, version: 2, nextIndex: 1.5 })]) {
        saved.setItem(RUN_STORAGE_KEY, value);
        assert.equal(takePendingRun(saved, base, 1000), null);
    }
    assert.equal(isValidPlan({ ...plan, steps: [{ type: 'EXEC_SCRIPT' }] }), false);
    assert.equal(isValidPlan({ ...plan, mode: 'INSPECT' }), false);
    assert.equal(isValidPlan({ ...plan, mode: 'INSPECT', steps: [{ type: 'AUDIT_UI' }] }), true);
});

test('handoff stays in the current origin and reports unavailable storage', () => {
    for (const url of ['https://evil.test/', '//evil.test/', '/\\evil.test/', '/\n/evil.test/', 'javascript:alert(1)']) {
        assert.equal(safeInternalUrl(url, base), null);
        assert.throws(() => savePendingRun(storage(), { ...pending, destination: url }, base));
    }
    assert.equal(safeInternalUrl('/repository?keyword=Java%20Spring', base).pathname, '/repository');
    assert.throws(() => savePendingRun({ setItem() { throw new Error('Storage blocked'); } }, pending, base), /Storage blocked/);
});

test('internal admin routes plan in-app and are not hijacked as external browser requests', () => {
    for (const phrase of [
        'Mở quản lý người dùng',
        'Quản lý người dùng',
        'Tài liệu chờ duyệt',
        'Thống kê hệ thống',
        'Báo cáo tài liệu',
        'Chỉ mục RAG',
        'Quản trị AI cache',
        'Kho học liệu',
        'Sang trang quản lý người dùng',
        'Chuyển sang trang kho học liệu',
        'Qua trang thống kê',
        'Vào quản trị AI cache',
        'Mở chỉ mục RAG',
        'Vào kiểm duyệt nội dung',
        'Mở báo cáo tài liệu',
        'Quét giao diện trang này',
        'Tìm kiếm cho tôi tài liệu đánh giá cao',
        'Tìm tài liệu có nhiều lượt xem nhất',
        'Tìm tài liệu đánh giá trung bình',
        'Tìm tài liệu đánh giá thấp',
        'Tìm tài liệu của người dùng A',
        'Tìm người dùng Nguyễn Văn A',
        '/admin/users',
        '/moderation/reports'
    ]) {
        assert.equal(skydiveIntent(phrase), 'plan', phrase);
        assert.equal(isBrowserRequest(phrase), false, `must stay in-app: ${phrase}`);
    }
});

test('waitForElement resolves asynchronously and aborts cleanly on stop', async () => {
    const run = createRunControl();
    let ready = null;
    setTimeout(() => { ready = { id: 'dynamic-btn' }; }, 25);
    const found = await waitForElement(() => ready, { signal: run.signal, checkpoint: () => run.checkpoint(), timeoutMs: 500, pollMs: 10 });
    assert.deepEqual(found, { id: 'dynamic-btn' });

    const abortRun = createRunControl();
    const pendingWait = waitForElement(() => null, { signal: abortRun.signal, checkpoint: () => abortRun.checkpoint(), timeoutMs: 2000, pollMs: 50 });
    abortRun.abort();
    await assert.rejects(pendingWait, { name: 'AbortError' });
});

test('HTTP error formatter, duration formatter and viewport clamping handle edge cases', () => {
    assert.match(formatSkydiveHttpError(500, null, 'fallback', false), /ngoại tuyến/);
    assert.match(formatSkydiveHttpError(401, null, 'fallback', true), /đăng nhập/);
    assert.match(formatSkydiveHttpError(403, null, 'fallback', true), /quyền|CSRF/);
    assert.match(formatSkydiveHttpError(429, null, 'fallback', true), /quá nhiều yêu cầu/);
    assert.match(formatSkydiveHttpError(502, null, 'fallback', true), /sự cố tạm thời/);
    assert.equal(formatSkydiveHttpError(400, { detail: 'Lỗi tùy chỉnh' }, 'fallback', true), 'Lỗi tùy chỉnh');

    assert.equal(formatDuration(450), '450ms');
    assert.equal(formatDuration(1450), '1.5s');
    assert.equal(formatDuration(72_000), '1m 12s');
    assert.equal(formatDuration(120_000), '2m');

    assert.deepEqual(clampFloatingRect(-40, 2000, 360, 56, 800, 600, 8), { left: 8, top: 520 });
    assert.deepEqual(clampFloatingRect(900, -10, 360, 56, 800, 600, 8), { left: 432, top: 8 });

    for (const stopPhrase of ['Dừng', 'Dừng lại', 'Skydive dừng đi', 'Tắt mic', 'Ngừng nghe', 'Thôi dừng đi', 'Stop']) {
        assert.equal(isStopVoiceCommand(stopPhrase), true, stopPhrase);
    }
    for (const keepPhrase of ['Mở YouTube', 'Chọn một video khác', 'Tìm tài liệu Java']) {
        assert.equal(isStopVoiceCommand(keepPhrase), false, keepPhrase);
    }
});

test('explicit control and chat modes route deterministically and support voice mode switching', () => {
    for (const docSearch of [
        'Tìm tài liệu về trí tuệ nhân tạo',
        'Tìm tài liệu Java',
        'Tìm kiếm Python',
        'Tìm kiếm cho tôi tài liệu học máy',
        'Cho tôi xem tài liệu Java',
        'Tìm học liệu Spring Boot',
        'Tìm giáo trình cấu trúc dữ liệu',
        'Kéo xuống',
        'Lướt lên',
        'Tải lại trang',
        'Quay lại trang trước',
        'Mở quản lý người dùng',
        'Mở YouTube tìm video về thuật toán'
    ]) {
        assert.equal(skydiveIntent(docSearch, { mode: 'control' }), 'plan', `control mode plans: ${docSearch}`);
    }

    for (const pureQuestion of [
        'Java là gì?',
        'Giải thích thuật toán sắp xếp',
        'Tóm tắt tài liệu này',
        'Lộ trình học AI trong 12 tháng',
        'Tìm kiếm online lộ trình Spring Boot',
        'Đừng mở trang chủ',
        'Mở tài liệu có gì hay'
    ]) {
        assert.equal(skydiveIntent(pureQuestion, { mode: 'control' }), 'ask', `control mode rejects pure Q&A: ${pureQuestion}`);
    }

    for (const anyText of [
        'Mở kho học liệu',
        'Mở YouTube tìm video Java',
        'Tìm tài liệu về trí tuệ nhân tạo',
        'Bật chế độ tối',
        'Spring Boot là gì?'
    ]) {
        assert.equal(skydiveIntent(anyText, { mode: 'chat' }), 'ask', `chat mode always asks AI: ${anyText}`);
    }
    assert.equal(skydiveIntent('   ', { mode: 'chat' }), 'empty');

    for (const toChat of [
        'Chế độ hỏi AI',
        'Chuyển sang hỏi AI',
        'Chuyển sang chế độ hỏi AI',
        'Vào chatbot',
        'Bật hỏi AI',
        'Skydive chuyển sang chatbot',
        'Chế độ hỏi đáp',
        'Chat mode'
    ]) {
        assert.equal(parseSkydiveModeCommand(toChat), 'chat', toChat);
    }
    for (const toControl of [
        'Chế độ điều khiển',
        'Chuyển sang điều khiển',
        'Chuyển sang chế độ điều khiển',
        'Quay lại điều khiển',
        'Thoát chatbot',
        'Bật chế độ điều khiển',
        'Control mode'
    ]) {
        assert.equal(parseSkydiveModeCommand(toControl), 'control', toControl);
    }
    for (const nonModeSwitch of [
        'Chatbot',
        'Trợ lý AI',
        'Hỏi AI',
        'Mở trang chatbot',
        'Mở chatbot',
        'Mở trợ lý AI',
        'Mở bảng điều khiển',
        'Chế độ hỏi AI là gì?',
        'Chế độ điều khiển hoạt động thế nào?',
        'Hỏi AI Java là gì?'
    ]) {
        assert.equal(parseSkydiveModeCommand(nonModeSwitch), null, `must not switch mode: ${nonModeSwitch}`);
    }

    assert.equal(parseOneShotAskCommand('Hỏi AI Spring Boot là gì?'), 'Spring Boot là gì?');
    assert.equal(parseOneShotAskCommand('Skydive, hỏi chatbot lộ trình học AI 12 tháng'), 'lộ trình học AI 12 tháng');
    assert.equal(parseOneShotAskCommand('Gửi vào chatbot giải thích thuật toán Dijkstra'), 'giải thích thuật toán Dijkstra');
    assert.equal(parseOneShotAskCommand('Mở kho học liệu'), null);
    assert.equal(parseOneShotAskCommand('Vào chatbot'), null);

    for (const yes of ['Ừ hỏi đi', 'Gửi vào chatbot đi', 'Hỏi AI ngay', 'Đồng ý', 'Ok gửi đi']) {
        assert.equal(parseConfirmAskCommand(yes), 'confirm', yes);
    }
    for (const no of ['Thôi', 'Bỏ qua', 'Không cần', 'Hủy']) {
        assert.equal(parseConfirmAskCommand(no), 'dismiss', no);
    }
    assert.equal(parseConfirmAskCommand('Mở kho học liệu'), null);
});
