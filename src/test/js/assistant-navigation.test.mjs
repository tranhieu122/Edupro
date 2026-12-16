import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import { CHAT_SCOPES, requiresDocumentSession, resolveChatScope } from '../../main/resources/static/js/assistant-scope.js';

const source = readFileSync(new URL('../../main/resources/static/js/assistant.js', import.meta.url), 'utf8')
    .replace(/^import .*;\r?\n/gm, '')
    .replace('init().catch(showError);', '');

function workspace(href, selected = { id: 'spring-chat', scopeType: 'GLOBAL_CORPUS', accessible: true }) {
    const elements = new Map();
    const element = id => {
        if (!elements.has(id)) elements.set(id, {
            dataset: { base: '' }, content: 'csrf', value: '', style: {}, children: [],
            classList: { toggle() {}, remove() {}, add() {} }, handlers: {},
            addEventListener(event, handler) { this.handlers[event] = handler; },
            replaceChildren(...nodes) { this.children = nodes; }, setAttribute() {}, removeAttribute() {}, focus() {},
            append(...nodes) { this.children.push(...nodes); }, prepend(...nodes) { this.children.unshift(...nodes); },
            remove() {}, dispatchEvent() {}, querySelectorAll() { return []; },
            showModal() { this.open = true; }, close() { this.open = false; }
        });
        return elements.get(id);
    };
    const context = vm.createContext({
        URL, URLSearchParams, location: new URL(href), clearTimeout, AbortController, FormData, performance, Event, navigator,
        CHAT_SCOPES, requiresDocumentSession, resolveChatScope, Toast: { info() {} },
        document: {
            getElementById: element, querySelector: () => element('meta'),
            querySelectorAll: () => [], addEventListener() {},
            createElement: () => element(Symbol()), createDocumentFragment: () => element(Symbol())
        },
        numericDocumentId: value => Number(value) > 0 ? Number(value) : null,
        isDocumentScope: session => session?.scopeType === 'SINGLE_DOCUMENT',
        calls: [], selected,
    });
    context.history = {
        state: null,
        replaceState(_state, _title, url) { context.location = new URL(url); }
    };
    vm.runInContext(source + `
        globalThis.original = { api, loadSessions, loadMessages };
        api = async path => {
            calls.push(path);
            if (path === '/api/assistant/client-status') return { enabled: true, configured: true };
            if (selected.error) throw Object.assign(new Error('Unavailable'), { status: selected.error });
            return selected;
        };
        loadSessions = documents = async () => {};
        loadMessages = async () => { $('messages').children = ['saved message']; calls.push('messages'); };
        indexStatus = async () => { calls.push('index'); };
        globalThis.navigation = { init, selectSession, openSource, sourceTranslation, preloadSourceTranslations,
            requestReindex };
    `, context);
    return { context, element };
}

test('an older search cannot replace the current session list or its pagination', async () => {
    const { context, element } = workspace('https://example.test/assistant');
    const slow = Promise.withResolvers();
    context.api = path => path.endsWith('q=old') ? slow.promise : Promise.resolve({
        items: [{ id: 'recent', title: 'New' }], hasNext: true
    });
    element('history-search').value = 'old';
    const stale = context.original.loadSessions();
    element('history-search').value = 'new';
    await context.original.loadSessions();
    slow.resolve({ items: [], hasNext: false });
    await stale;
    assert.equal(element('session-list').children.at(-1).dataset.sessionId, 'recent');
    assert.equal(element('more-sessions').hidden, false);
});

for (const button of ['more-sessions', 'older-messages']) {
    test(button + ' ignores repeated clicks and retries the same page after failure', async () => {
        const { context, element } = workspace('https://example.test/assistant');
        vm.runInContext('session = selected; loadSessions = original.loadSessions; loadMessages = original.loadMessages;', context);
        const request = Promise.withResolvers();
        const pages = [];
        context.api = path => {
            pages.push(new URL(path, context.location).searchParams.get('page'));
            return pages.length === 1 ? request.promise : Promise.resolve({ items: [], hasNext: true });
        };
        const click = element(button).handlers.click;
        const first = click();
        const repeated = click();
        request.reject(new Error('offline'));
        await Promise.all([first, repeated]);
        assert.deepEqual(pages, ['1']);
        assert.equal(element(button).disabled, false);
        await click();
        await click();
        assert.deepEqual(pages, ['1', '1', '2']);
    });
}

function fileWorkspace() {
    const { context, element } = workspace('https://example.test/assistant');
    const input = element('local-file-input');
    element('meta').style.removeProperty = () => {};
    context.document.dispatchEvent = () => {};
    context.CustomEvent = class {};
    const uploads = [];
    context.fetch = (_url, options) => {
        const request = Promise.withResolvers();
        uploads.push({ ...request, signal: options.signal });
        return request.promise;
    };
    function upload(name) {
        input.files = [new File(['sample'], name, { type: 'text/plain' })];
        const done = input.handlers.change();
        return { done, ...uploads.at(-1) };
    }
    return { context, element, upload };
}

test('a late private upload cannot reattach after removal or navigation', async () => {
    for (const action of ['remove-selected-file-btn', 'new-session', 'clear-scope-btn', 'select']) {
        const { context, element, upload } = fileWorkspace();
        const pending = upload('notes.txt');
        if (action === 'select') await context.navigation.selectSession('spring-chat');
        else element(action).handlers.click();
        pending.resolve(Response.json({ token: crypto.randomUUID() }));
        await pending.done;
        assert.equal(vm.runInContext('activePrivateFileToken', context), null, action);
        assert.equal(pending.signal.aborted, true);
        assert.equal(element('selected-file-chip').hidden, true);
    }
});

test('only the last selected file can supply the question scope, even after a late failure', async () => {
    const { context, element, upload } = fileWorkspace();
    const first = upload('a.txt');
    const second = upload('b.txt');
    const token = crypto.randomUUID();
    second.resolve(Response.json({ token }));
    await second.done;
    first.reject(new Error('late failure'));
    await first.done;
    assert.equal(vm.runInContext('activePrivateFileToken', context), token);
    assert.equal(element('selected-file-name').textContent, 'b.txt');
    assert.match(element('selected-file-status').textContent, /sẵn sàng/);
});

test('a replacement upload blocks sending to the old file or global scope until ready or removed', async () => {
    const { context, element, upload } = fileWorkspace();
    element('question').value = 'Tóm tắt';
    const first = upload('a.txt');
    first.resolve(Response.json({ token: crypto.randomUUID() }));
    await first.done;
    const next = upload('b.txt');
    vm.runInContext('sendQuestion = async () => calls.push("sent"); startLiveProcess = () => {};', context);
    assert.equal(element('send-question').disabled, true);
    await vm.runInContext('send("Tóm tắt", "q1")', context);
    next.resolve(Response.json({}));
    await next.done;
    await vm.runInContext('send("Tóm tắt", "q2")', context);
    assert.equal(context.calls.length, 0);
    assert.equal(element('question').value, 'Tóm tắt');
    assert.match(element('selected-file-status').textContent, /Thất bại/);
    element('remove-selected-file-btn').handlers.click();
    await vm.runInContext('send("Tóm tắt", "q3")', context);
    assert.deepEqual(context.calls, ['sent']);
});

test('a late expiry error for a previous question cannot remove a newly selected file', async () => {
    const { context, upload } = fileWorkspace();
    const first = upload('a.txt');
    first.resolve(Response.json({ token: crypto.randomUUID() }));
    await first.done;
    const answer = Promise.withResolvers();
    context.api = () => answer.promise;
    context.renderMessage = () => {};
    const pending = vm.runInContext('sendQuestion("Tóm tắt", "q1")', context);
    const second = upload('b.txt');
    const token = crypto.randomUUID();
    second.resolve(Response.json({ token }));
    await second.done;
    answer.reject(Object.assign(new Error('Expired'), { code: 'PRIVATE_FILE_EXPIRED' }));
    await pending;
    assert.equal(vm.runInContext('activePrivateFileToken', context), token);
});

test('stopping a private answer while reading JSON cancels the body and displays one stop notice', async () => {
    const { context, upload } = fileWorkspace();
    const file = upload('a.txt');
    file.resolve(Response.json({ token: crypto.randomUUID() }));
    await file.done;
    const reading = Promise.withResolvers();
    const body = Promise.withResolvers();
    context.fetch = (_url, { signal }) => Promise.resolve({
        ok: true, headers: new Headers({ 'Content-Type': 'application/json' }),
        json() { reading.resolve(signal); return body.promise; }
    });
    vm.runInContext(`
        api = original.api;
        renderMessage = message => calls.push(message.status);
        busy = true;
    `, context);
    const pending = vm.runInContext('sendQuestion("Tóm tắt", "q1")', context);
    const signal = await reading.promise;
    vm.runInContext('stopActiveGeneration()', context);
    body.reject(new DOMException('Stopped', 'AbortError'));
    await pending;
    assert.equal(signal.aborted, true);
    assert.deepEqual(context.calls, ['COMPLETED', 'INCOMPLETE']);
});

test('direct reindex sends POST to document and batch admin endpoints and reports accurate status', async () => {
    const { context, element } = workspace('https://example.test/assistant');
    element('main-content').dataset.admin = 'true';
    const posted = [];
    context.api = async (path, method) => {
        posted.push([path, method]);
        if (path === '/api/admin/assistant/documents/10/reindex') {
            return { status: 'QUEUED', code: null, chunks: 0, partial: false, retrieval: 'KEYWORD_FALLBACK' };
        }
        if (path === '/api/admin/assistant/reindex/stale') {
            return { scope: 'STALE_OR_FAILED', totalPublished: 5, enqueued: 2, alreadyActive: 0, skipped: 3 };
        }
        return {};
    };

    await context.navigation.requestReindex('DOCUMENT', 10);
    assert.deepEqual(posted[0], ['/api/admin/assistant/documents/10/reindex', 'POST']);
    assert.match(element('assistant-status').textContent, /Đã đưa tài liệu vào hàng đợi lập lại chỉ mục/);
    assert.ok(context.calls.includes('index'));
    assert.equal(element('reindex').disabled, false);

    await context.navigation.requestReindex('STALE');
    assert.deepEqual(posted[1], ['/api/admin/assistant/reindex/stale', 'POST']);
    assert.match(element('assistant-status').textContent, /Đã đưa 2 tài liệu vào hàng đợi/);
    assert.equal(element('assistant-reindex-stale').disabled, false);
});

test('citation opens its original quote, translation and authenticated document viewer', async () => {
    const { context, element } = workspace('https://example.test/assistant');
    context.api = async (path, method) => {
        context.calls.push([path, method]);
        if (path.endsWith('/translation')) return { translation: 'Spring Boot là framework.' };
        return { number: 2, documentTitle: 'Spring Reference', version: 3, page: 17,
            section: 'Auto-configuration', quote: 'Spring Boot is a framework.', language: 'en',
            documentLanguage: 'en', chunkId: 'chunk17', url: '/api/assistant/messages/m1/sources/2/file#page=17' };
    };
    await context.navigation.openSource(null, 2, [{ number: 2, url: '/api/assistant/messages/m1/sources/2/file#page=17' }]);
    assert.equal(element('source-dialog').open, true);
    assert.equal(element('source-quote').textContent, 'Spring Boot is a framework.');
    assert.match(element('source-location').textContent, /Trang 17/);
    assert.match(element('source-translation').textContent, /^Bản dịch tự động:\nSpring Boot là framework\.$/);
    assert.equal(element('source-link').href, '/api/assistant/messages/m1/sources/2/viewer#chunk-chunk17');
    assert.equal(context.calls.at(-1)[1], 'POST');
});

test('translation failure preserves original source quote and shows concise fallback notice', async () => {
    const { context, element } = workspace('https://example.test/assistant');
    context.api = async path => {
        if (path.endsWith('/translation')) {
            throw new Error('Hiện chưa dịch được đoạn trích này do dịch vụ dịch tự động chưa được cấu hình. Bạn vẫn có thể đọc nguyên văn bên trên.');
        }
        return { number: 1, documentTitle: 'Spring Reference', version: 1, page: 5,
            section: 'Overview', quote: 'Original English excerpt.', language: 'en',
            documentLanguage: 'en', chunkId: 'chunk5', url: '/api/assistant/messages/m1/sources/1/file#page=5' };
    };
    await context.navigation.openSource('m1', 1);
    assert.equal(element('source-dialog').open, true);
    assert.equal(element('source-quote').textContent, 'Original English excerpt.');
    assert.equal(element('source-translation').hidden, false);
    assert.match(element('source-translation').textContent, /Hiện chưa dịch được đoạn trích này/);
});

test('citation refuses a source URL for a different page or message', async () => {
    const { context, element } = workspace('https://example.test/assistant');
    context.api = async () => ({ page: 7, url: '/api/assistant/messages/m2/sources/1/file#page=7' });
    await assert.rejects(context.navigation.openSource('m1', 1), /Nguồn không hợp lệ/);
    assert.notEqual(element('source-dialog').open, true);
});

test('a slower translation cannot overwrite a newer citation', async () => {
    const { context, element } = workspace('https://example.test/assistant');
    let finishFirst;
    context.api = async path => {
        if (path.endsWith('/translation')) return new Promise(resolve => { finishFirst = resolve; });
        const second = path.endsWith('/2');
        return { version: 1, page: 7, language: second ? 'vi' : 'en', quote: second ? 'Nguồn mới' : 'Old source',
            url: `/api/assistant/messages/m1/sources/${second ? 2 : 1}/file#page=7` };
    };
    const first = context.navigation.openSource('m1', 1);
    await new Promise(resolve => setImmediate(resolve));
    await context.navigation.openSource('m1', 2);
    finishFirst({ translation: 'Bản dịch cũ' }); await first;
    assert.equal(element('source-quote').textContent, 'Nguồn mới');
    assert.equal(element('source-translation').textContent, '');
});

test('source excerpts are translated once in advance and reused on hover or detail', async () => {
    const { context } = workspace('https://example.test/assistant');
    let translationCalls = 0;
    let activeTranslations = 0;
    let maxActiveTranslations = 0;
    context.api = async (path, method) => {
        if (!path.endsWith('/translation')) throw new Error('Unexpected request');
        translationCalls++;
        activeTranslations++;
        maxActiveTranslations = Math.max(maxActiveTranslations, activeTranslations);
        assert.equal(method, 'POST');
        await new Promise(resolve => setImmediate(resolve));
        activeTranslations--;
        return { translation: path.endsWith('/1/translation')
            ? 'Spring Boot là một framework.' : 'Maven là một công cụ xây dựng.' };
    };
    const sources = [
        { number: 1, language: 'en', quote: 'Spring Boot is a framework.' },
        { number: 2, language: 'en', quote: 'Maven is a build tool.' },
        { number: 3, language: 'vi', quote: 'Đây là nội dung tiếng Việt.' }
    ];

    await context.navigation.preloadSourceTranslations('m1', sources);
    const first = await context.navigation.sourceTranslation('m1', 1);
    const second = await context.navigation.sourceTranslation('m1', 1);

    assert.equal(first, 'Spring Boot là một framework.');
    assert.equal(second, first);
    assert.equal(translationCalls, 2);
    assert.equal(maxActiveTranslations, 1);
});

test('selecting history writes a reloadable URL and restores its messages after F5', async () => {
    const { context } = workspace('https://example.test/assistant?documentId=15&lang=vi#chat');
    await context.navigation.selectSession('spring-chat');
    assert.equal(context.location.searchParams.get('sessionId'), 'spring-chat');
    assert.equal(context.location.searchParams.has('documentId'), false);
    assert.equal(context.location.searchParams.get('lang'), 'vi');
    assert.equal(context.location.hash, '#chat');
    const refreshed = workspace(context.location.href);
    await refreshed.context.navigation.init();
    assert.ok(refreshed.context.calls.includes('/api/assistant/sessions/spring-chat'));
    assert.ok(refreshed.context.calls.includes('messages'));
    assert.equal(refreshed.element('welcome').hidden, true);
});

test('document session is restored before any documentId entry link creates another chat', async () => {
    const { context } = workspace('https://example.test/assistant?sessionId=doc-chat&documentId=15',
        { id: 'doc-chat', documentId: 15, scopeType: 'SINGLE_DOCUMENT', accessible: true });
    await context.navigation.init();
    assert.ok(context.calls.includes('/api/assistant/sessions/doc-chat'));
    assert.ok(context.calls.includes('index'));
    assert.equal(context.calls.includes('/api/assistant/sessions'), false);
});

test('New chat clears the remembered conversation so refresh stays on New chat', async () => {
    const { context, element } = workspace('https://example.test/assistant?sessionId=spring-chat');
    await context.navigation.init();
    element('new-session').handlers.click();
    assert.equal(context.location.searchParams.has('sessionId'), false);
    assert.equal(element('welcome').hidden, false);
    const refreshed = workspace(context.location.href);
    await refreshed.context.navigation.init();
    assert.equal(refreshed.context.calls.some(path => path.includes('/sessions/')), false);
});

test('clearing document scope clears the conversation URL', () => {
    const { context, element } = workspace('https://example.test/assistant?sessionId=doc-chat&documentId=15');
    element('clear-scope-btn').handlers.click();
    assert.equal(context.location.search, '');
});

test('unavailable history reports the API failure instead of creating another conversation', async () => {
    const { context } = workspace('https://example.test/assistant?sessionId=removed', { error: 404 });
    await assert.rejects(context.navigation.init(), { status: 404 });
    assert.equal(context.calls.includes('/api/assistant/sessions'), false);
});

test('a late history response cannot reopen a chat after New chat is clicked', async () => {
    const { context, element } = workspace('https://example.test/assistant');
    let finishRequest;
    context.deferred = new Promise(resolve => { finishRequest = resolve; });
    vm.runInContext(`api = async () => deferred;`, context);

    const pending = context.navigation.selectSession('spring-chat');
    element('new-session').handlers.click();
    finishRequest({ id: 'spring-chat', scopeType: 'GLOBAL_CORPUS', accessible: true });
    await pending;

    assert.equal(context.location.searchParams.has('sessionId'), false);
    assert.equal(element('welcome').hidden, false);
    assert.equal(context.calls.includes('messages'), false);
});

test('a late history response cannot reopen a chat after its scope is cleared', async () => {
    const { context, element } = workspace('https://example.test/assistant');
    let finishRequest;
    context.deferred = new Promise(resolve => { finishRequest = resolve; });
    vm.runInContext(`api = async () => deferred;`, context);

    const pending = context.navigation.selectSession('spring-chat');
    element('clear-scope-btn').handlers.click();
    finishRequest({ id: 'spring-chat', scopeType: 'GLOBAL_CORPUS', accessible: true });
    await pending;

    assert.equal(context.location.searchParams.has('sessionId'), false);
    assert.equal(context.calls.includes('messages'), false);
});
