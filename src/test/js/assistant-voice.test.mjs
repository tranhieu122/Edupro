import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import {
    browserRecognitionErrorMessage,
    microphoneErrorMessage,
    ttsErrorMessage,
    cleanSpeechText,
    splitSpeechChunks,
    selectSpeechVoice,
    collectVoiceDiagnostics,
    mountAssistantVoice
} from '../../main/resources/static/js/assistant-voice.js';

test('browser recognition errors give distinct messages for every error code', () => {
    assert.match(browserRecognitionErrorMessage('not-allowed'), /chặn quyền micro/);
    assert.match(browserRecognitionErrorMessage('service-not-allowed'), /tắt hoặc bị hạn chế/);
    assert.match(browserRecognitionErrorMessage('network'), /mạng/);
    assert.match(browserRecognitionErrorMessage('audio-capture'), /micro/);
    assert.match(browserRecognitionErrorMessage('no-speech'), /Chưa nghe thấy giọng nói/);
    assert.match(browserRecognitionErrorMessage('aborted'), /bị ngắt/);
    assert.match(browserRecognitionErrorMessage('language-not-supported'), /không hỗ trợ ngôn ngữ/);
});

test('microphone permission, hardware, security and abort errors are mapped distinctly', () => {
    assert.match(microphoneErrorMessage({ name: 'NotAllowedError' }), /cấp quyền micro/);
    assert.match(microphoneErrorMessage({ name: 'NotFoundError' }), /Không tìm thấy micro/);
    assert.match(microphoneErrorMessage({ name: 'NotReadableError' }), /ứng dụng khác chiếm dụng/);
    assert.match(microphoneErrorMessage({ name: 'AbortError' }), /gián đoạn/);
    assert.match(microphoneErrorMessage({ name: 'SecurityError' }), /ngữ cảnh không an toàn/);
    assert.match(microphoneErrorMessage({ code: 'INSECURE_CONTEXT' }), /HTTPS hoặc http:\/\/localhost/);
    assert.match(microphoneErrorMessage({ code: 'MEDIA_DEVICES_UNSUPPORTED' }), /mediaDevices/);
    assert.equal(microphoneErrorMessage(new Error('AudioWorklet unavailable')), null);
});

test('tts error messages explain user action clearly', () => {
    assert.match(ttsErrorMessage('not-allowed'), /Đọc trả lời/);
    assert.match(ttsErrorMessage('audio-busy'), /đang bận/);
    assert.match(ttsErrorMessage('language-unavailable'), /giọng đọc/);
});

test('speech output removes links, citations, markdown, html and code blocks', () => {
    const spoken = cleanSpeechText('**Java** <em>Spring</em> [tài liệu](https://example.com/a) [1] ```java\nfoo();\n```');
    assert.equal(spoken, 'Java Spring tài liệu');
});

test('long speech output is split into safe chunks under 180 chars for Chrome/Edge TTS', () => {
    const longText = 'Spring Boot là framework giúp xây dựng ứng dụng Java nhanh chóng, tự động cấu hình nhiều thành phần phổ biến, hỗ trợ bảo mật Spring Security, truy cập dữ liệu JPA, và triển khai linh hoạt trên nhiều môi trường sản xuất khác nhau. Ngoài ra hệ sinh thái còn có Actuator để giám sát hiệu năng.';
    const chunks = splitSpeechChunks(longText, 120);
    assert.ok(chunks.length >= 2);
    for (const chunk of chunks) {
        assert.ok(chunk.length <= 120, `Chunk exceeded max length: ${chunk.length}`);
    }
});

test('selectSpeechVoice picks Vietnamese voice when available and reports cleanly when absent', () => {
    const voices = [
        { name: 'Microsoft David', lang: 'en-US', voiceURI: 'david' },
        { name: 'Microsoft HoaiMy Online (Natural)', lang: 'vi-VN', voiceURI: 'hoaimy' }
    ];
    const vi = selectSpeechVoice(voices, '', 'vi-VN');
    assert.equal(vi.hasLanguageVoice, true);
    assert.equal(vi.voice.voiceURI, 'hoaimy');

    const missingVi = selectSpeechVoice([voices[0]], '', 'vi-VN');
    assert.equal(missingVi.hasLanguageVoice, false);
    assert.equal(missingVi.voice, null);

    const explicit = selectSpeechVoice(voices, 'david', 'vi-VN');
    assert.equal(explicit.voice.voiceURI, 'david');
});

function createMockDom() {
    class Node {
        constructor() {
            this.dataset = {};
            this.hidden = false;
            this.value = '';
            this.textContent = '';
            this.style = { setProperty() {} };
            this.classList = { add() {}, contains() { return false; } };
            this.listeners = {};
            this.children = new Map();
            this.options = [];
        }
        querySelector(selector) {
            if (selector === '[data-voice-panel]') return null;
            if (!this.children.has(selector)) {
                const child = new Node();
                if (selector === '[data-voice-auto-send]' || selector === '[data-voice-auto-speak]' || selector === '[data-voice-captions]') {
                    child.checked = (this.innerHTML || '').includes(selector.slice(1, -1) + ' checked');
                }
                if (selector === '[data-voice-rate]' || selector === '[data-voice-volume]') {
                    child.value = '1';
                }
                if (selector === '[data-voice-lang]') child.value = 'vi-VN';
                if (selector === '[data-voice-engine]') child.value = 'AUTO';
                this.children.set(selector, child);
            }
            return this.children.get(selector);
        }
        setAttribute(name, value) { this[name] = value; }
        addEventListener(name, callback) { this.listeners[name] = callback; }
        dispatchEvent() {}
        requestSubmit() { this.submissions = (this.submissions || 0) + 1; }
        click() { this.listeners.click?.(); }
        add(opt) { this.options.push(opt); }
        append() {}
        replaceChildren() { this.options = []; }
        prepend(node) { this.child = node; }
        insertBefore() {}
        remove() {}
    }
    return Node;
}

test('mic opens voice panel, puts transcript into input without auto-sending by default, and reads answers aloud', async () => {
    const originals = Object.fromEntries(['document', 'window', 'fetch', 'WebSocket', 'location',
        'speechSynthesis', 'SpeechSynthesisUtterance', 'Option', 'isSecureContext']
        .map(key => [key, globalThis[key]]));
    const Node = createMockDom();
    const host = new Node();
    const openHost = new Node();
    const form = new Node();
    const textarea = new Node();
    const panel = new Node();
    let socketCount = 0;
    let closed = false;
    let socket;
    const documentListeners = {};
    const spoken = [];
    try {
        globalThis.isSecureContext = true;
        globalThis.document = {
            head: new Node(),
            querySelector() { return null; },
            createElement(tag) { return tag === 'section' ? panel : new Node(); },
            createElementNS() { return new Node(); },
            addEventListener(name, listener) { documentListeners[name] = listener; }
        };
        globalThis.window = { addEventListener() {} };
        globalThis.speechSynthesis = {
            speaking: false, pending: false,
            cancel() {}, getVoices() { return [{ name: 'Google Tiếng Việt', lang: 'vi-VN', voiceURI: 'gvi' }]; },
            speak(utterance) { spoken.push(utterance.text); utterance.onend?.(); }
        };
        globalThis.SpeechSynthesisUtterance = class {
            constructor(text) { this.text = text; }
        };
        globalThis.Option = class { constructor(label, value) { this.label = label; this.value = value; } };
        globalThis.location = { protocol: 'https:', host: 'example.test', hostname: 'example.test' };
        globalThis.fetch = async () => ({
            ok: true, status: 200, redirected: false,
            json: async () => ({ enabled: true, provider: 'VOSK_LOCAL', voskStatus: 'READY', browserFallbackEnabled: true, language: 'vi-VN' })
        });
        globalThis.WebSocket = class {
            constructor() { socketCount++; this.readyState = 0; socket = this; }
            close() { closed = true; }
            send() {}
        };
        const voice = mountAssistantVoice({ host, openHost, textarea, form, scope: 'workspace' });
        await Promise.resolve();
        await Promise.resolve();

        // First click opens panel and connects
        openHost.child.click();
        await Promise.resolve();
        assert.equal(socketCount, 1);
        assert.equal(panel.hidden, false);
        assert.equal(voice.isOpen(), true);

        // Second click while connecting cancels cleanly
        openHost.child.click();
        assert.equal(closed, true);
        assert.equal(voice.isOpen(), false);
        assert.equal(panel.hidden, false);

        // Third click starts new recognition and puts final transcript into textarea WITHOUT auto-sending
        openHost.child.click();
        await Promise.resolve();
        socket.onmessage({ data: JSON.stringify({ type: 'FINAL_TRANSCRIPT', text: 'Học Java' }) });
        assert.equal(textarea.value, 'Học Java');
        assert.equal(form.submissions || 0, 0, 'must not auto-send before user confirmation by default');
        assert.equal(voice.isOpen(), false);

        // Clicking manual Send submits and arms TTS for answer
        panel.querySelector('[data-voice-send]').click();
        assert.equal(form.submissions, 1);

        // Answer arrives -> auto-speaks because auto-speak is checked
        documentListeners['edurepo:voice-answer']({
            detail: { scope: 'workspace', text: 'Bắt đầu với Java Core.' }
        });
        assert.deepEqual(spoken, ['Bắt đầu với Java Core.']);

        // Typed question answer (awaitingAnswer=false) still updates spokenText so "Đọc trả lời" works!
        spoken.length = 0;
        documentListeners['edurepo:voice-answer']({
            detail: { scope: 'workspace', text: 'Spring Boot là framework Java.' }
        });
        assert.deepEqual(spoken, [], 'should not auto-speak when user did not send via voice');
        panel.querySelector('[data-voice-speak]').click();
        assert.deepEqual(spoken, ['Spring Boot là framework Java.'], 'manual Đọc trả lời must read latest answer');

        // Diagnostics returns structured report without secrets
        const diag = await voice.diagnostics();
        assert.equal(diag.sttProvider, 'VOSK_LOCAL');
        assert.equal(diag.vietnameseVoicesAvailable, true);

        voice.close();
        assert.equal(panel.hidden, true);
    } finally {
        for (const [key, value] of Object.entries(originals)) {
            if (value === undefined) delete globalThis[key];
            else globalThis[key] = value;
        }
    }
});

test('browser recognition handles no-speech without getting stuck in ERROR and supports language selection', async () => {
    const originals = Object.fromEntries(['document', 'window', 'fetch', 'location',
        'speechSynthesis', 'SpeechSynthesisUtterance', 'Option', 'SpeechRecognition', 'isSecureContext']
        .map(key => [key, globalThis[key]]));
    const Node = createMockDom();
    const host = new Node();
    const openHost = new Node();
    const form = new Node();
    const textarea = new Node();
    const panel = new Node();
    let recInstance = null;
    try {
        globalThis.isSecureContext = true;
        globalThis.document = {
            head: new Node(),
            querySelector() { return null; },
            createElement(tag) { return tag === 'section' ? panel : new Node(); },
            createElementNS() { return new Node(); },
            addEventListener() {}
        };
        globalThis.window = { addEventListener() {} };
        globalThis.speechSynthesis = { cancel() {}, getVoices() { return []; }, speak() {} };
        globalThis.SpeechSynthesisUtterance = class { constructor(text) { this.text = text; } };
        globalThis.Option = class {};
        globalThis.location = { protocol: 'http:', host: 'localhost:8080', hostname: 'localhost' };
        globalThis.SpeechRecognition = class {
            start() { recInstance = this; this.onstart?.(); }
            abort() { this.aborted = true; }
        };
        globalThis.fetch = async () => ({
            ok: true, status: 200, redirected: false,
            json: async () => ({ enabled: true, provider: 'BROWSER_NATIVE', voskStatus: 'MODEL_MISSING', browserFallbackEnabled: true, language: 'vi-VN' })
        });
        mountAssistantVoice({ host, openHost, textarea, form, scope: 'workspace' });
        await Promise.resolve();
        await Promise.resolve();

        panel.querySelector('[data-voice-lang]').value = 'en-US';
        openHost.child.click();
        await Promise.resolve();
        assert.ok(recInstance);
        assert.equal(recInstance.lang, 'en-US');

        // no-speech resets cleanly to IDLE (not stuck in ERROR)
        recInstance.onerror({ error: 'no-speech' });
        assert.equal(panel.dataset.voiceState, 'IDLE');
        assert.match(panel.querySelector('[data-voice-status]').textContent, /Chưa nghe thấy giọng nói/);
    } finally {
        for (const [key, value] of Object.entries(originals)) {
            if (value === undefined) delete globalThis[key];
            else globalThis[key] = value;
        }
    }
});

test('collectVoiceDiagnostics detects insecure context and missing APIs safely', async () => {
    const diag = await collectVoiceDiagnostics({
        statusConfig: { enabled: true, provider: 'VOSK_LOCAL', voskStatus: 'READY', missingConfig: [] },
        phase: 'IDLE',
        provider: 'VOSK_LOCAL',
        lastErrorCode: 'NotAllowedError',
        lastErrorMessage: 'Denied'
    });
    assert.equal(diag.sttProvider, 'VOSK_LOCAL');
    assert.equal(diag.lastErrorCode, 'NotAllowedError');
    assert.equal(typeof diag.secureContext, 'boolean');
    assert.equal(typeof diag.speechSynthesisSupported, 'boolean');
});

test('AudioWorklet downsamples microphone audio and emits signed little-endian PCM16', () => {
    let Processor;
    class AudioWorkletProcessor {
        constructor() { this.port = { postMessage(value) { frames.push(value); }, onmessage: null }; }
    }
    const frames = [];
    const context = vm.createContext({ AudioWorkletProcessor, sampleRate: 48000,
        registerProcessor(_name, type) { Processor = type; }, Math, ArrayBuffer, DataView, Number });
    vm.runInContext(readFileSync(new URL('../../main/resources/static/js/voice-worklet.js', import.meta.url), 'utf8'), context);
    const processor = new Processor();
    for (let i = 0; i < 35; i++) processor.process([[new Float32Array(128).fill(0.5)]], [[new Float32Array(128)]]);
    const pcm = frames.find(frame => frame.pcm)?.pcm;
    assert.ok(pcm);
    const view = new DataView(pcm);
    assert.ok(view.byteLength > 640);
    assert.equal(view.getInt16(0, true), 16384);
});
