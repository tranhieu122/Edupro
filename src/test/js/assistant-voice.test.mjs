import { transition, createVoiceStateManager } from '../../main/resources/static/js/assistant-voice-state.js';
import { voiceIssue } from '../../main/resources/static/js/assistant-voice-errors.js';
import { playNeuralSpeech, cancelSpeech } from '../../main/resources/static/js/assistant-speech.js';
import { detectSiteVoiceAction, runSiteVoiceAction } from '../../main/resources/static/js/assistant-site-voice-actions.js';
import { captureEduRepoPage, composePageQuestion } from '../../main/resources/static/js/assistant-page-context.js';
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import {
    VOICE_STATES,
    VOICE_SETTINGS_KEY,
    computeVoiceControlMatrix,
    mapBackendStageToVoiceState,
    loadVoiceSettings,
    saveVoiceSettings,
    browserRecognitionErrorMessage,
    microphoneErrorMessage,
    ttsErrorMessage,
    backendErrorMessage,
    endpointSilenceMs,
    cleanSpeechText,
    splitSpeechChunks,
    selectSpeechVoice,
    collectVoiceDiagnostics,
    normalizeVoiceTranscript,
    isIncompleteVoiceTurn,
    mountAssistantVoice
} from '../../main/resources/static/js/assistant-voice.js';
import {
    computeAnalyserRms,
    extractSymmetricSpectrum,
    getOrbPalette
} from '../../main/resources/static/js/assistant-voice-visualizer.js';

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

function mockCapture(t) {
    const media = { getUserMedia() { throw new Error('Unexpected permission request'); } };
    for (const [object, key, value] of [
        [globalThis.navigator, 'mediaDevices', media],
        [globalThis, 'AudioContext', class {}],
        [globalThis, 'AudioWorkletNode', class {}]
    ]) {
        const original = Object.getOwnPropertyDescriptor(object, key);
        Object.defineProperty(object, key, { configurable: true, value });
        t.after(() => {
            if (original) Object.defineProperty(object, key, original);
            else delete object[key];
        });
    }
    return media;
}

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
        click() { return this.listeners.click?.(); }
        add(opt) { this.options.push(opt); }
        append() {}
        replaceChildren() { this.options = []; }
        prepend(node) { this.child = node; }
        insertBefore() {}
        remove() {}
    }
    return Node;
}

test('explicit manual mode preserves editable drafts, single submission and spoken answers', async t => {
    mockCapture(t);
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
        const voice = mountAssistantVoice({ host, openHost, textarea, form, scope: 'workspace', autoSubmit: false });
        await Promise.resolve();
        await Promise.resolve();

        // First click opens panel and connects
        await openHost.child.click();
        await Promise.resolve();
        assert.equal(socketCount, 1);
        assert.equal(panel.hidden, false);
        assert.equal(voice.isOpen(), true);

        // Second click while connecting cancels cleanly
        await openHost.child.click();
        assert.equal(closed, true);
        assert.equal(voice.isOpen(), false);
        assert.equal(panel.hidden, false);

        // Third click starts new recognition and puts final transcript into textarea WITHOUT auto-sending
        await openHost.child.click();
        await Promise.resolve();
        socket.onmessage({ data: JSON.stringify({ type: 'FINAL_TRANSCRIPT', text: 'Học Java' }) });
        assert.equal(textarea.value, 'Học Java');
        assert.equal(form.submissions || 0, 0, 'explicit manual mode waits for confirmation');
        assert.equal(voice.isOpen(), false);

        assert.equal(voice.getState(), 'REVIEW');
        const editor = panel.querySelector('[data-voice-editor]');
        assert.equal(editor.value, 'Học Java');
        editor.value = '';
        editor.listeners.input();
        panel.querySelector('[data-voice-send]').click();
        assert.equal(form.submissions || 0, 0);
        editor.value = 'Học Java từ đầu';
        editor.listeners.input();
        assert.equal(textarea.value, editor.value);

        // Clicking manual Send submits and arms TTS for answer
        panel.querySelector('[data-voice-send]').click();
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

test('browser recognition handles no-speech without getting stuck in ERROR and supports language selection', async t => {
    mockCapture(t);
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

        await openHost.child.click();
        await Promise.resolve();
        assert.ok(recInstance);
        assert.equal(recInstance.lang, 'vi-VN');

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

test('Voice state machine defines capture, review and sending states with Vietnamese labels, palettes, and non-contradictory controls', () => {
    const expected = [
        'IDLE', 'CONNECTING', 'REQUESTING_PERMISSION', 'LISTENING', 'RECORDING',
        'TRANSCRIBING', 'RETRIEVING', 'THINKING', 'SPEAKING', 'MUTED', 'PAUSED',
        'CHECKING', 'MODEL_LOADING', 'REVIEW', 'SENDING',
        'ERROR', 'DISCONNECTED'
    ];
    for (const id of expected) {
        assert.ok(VOICE_STATES[id], `Missing state: ${id}`);
        assert.ok(VOICE_STATES[id].label.length > 0, `Missing Vietnamese label for ${id}`);
        assert.ok(VOICE_STATES[id].icon.length > 0, `Missing icon for ${id}`);
        assert.ok(getOrbPalette(id).core.length === 3, `Missing orb gradient palette for ${id}`);
    }

    const idleControls = computeVoiceControlMatrix('IDLE', { providerAvailable: true, hasDraft: false });
    assert.equal(idleControls.pauseDisabled, true);
    assert.equal(idleControls.interruptVisible, false);

    const speakingControls = computeVoiceControlMatrix('SPEAKING', { providerAvailable: true, speakerEnabled: true });
    assert.equal(speakingControls.pauseDisabled, false);
    assert.equal(speakingControls.interruptVisible, true);
    assert.equal(speakingControls.interruptLabel, 'Ngắt lời AI');

    const mutedControls = computeVoiceControlMatrix('MUTED', { providerAvailable: true });
    assert.equal(mutedControls.micMuted, true);
    assert.equal(mutedControls.micActive, false);
});

test('Voice 2.0 backend SSE stage mapping reflects real retrieval and thinking events without fabricating', () => {
    assert.equal(mapBackendStageToVoiceState('RETRIEVING', 'Đang tìm kiếm trong kho EduRepo…').state, 'RETRIEVING');
    assert.equal(mapBackendStageToVoiceState('SEARCHING', 'Đang tìm kiếm trên Internet…').state, 'RETRIEVING');
    assert.equal(mapBackendStageToVoiceState('SOURCES_FOUND', 'Đã tìm được 4 nguồn').state, 'RETRIEVING');
    assert.equal(mapBackendStageToVoiceState('GENERATING', 'Đang tổng hợp câu trả lời…').state, 'THINKING');
    assert.equal(mapBackendStageToVoiceState('SYNTHESIZING', 'Đang tổng hợp…').state, 'THINKING');
});

test('Voice 2.0 settings persistence saves only safe UI prefs and sanitizes corrupt values', () => {
    const store = new Map();
    const mockStorage = {
        getItem: k => (store.has(k) ? store.get(k) : null),
        setItem: (k, v) => store.set(k, String(v))
    };
    saveVoiceSettings({
        language: 'en-US',
        rate: 1.3,
        volume: 0.7,
        captions: false,
        soundEffects: false,
        theme: 'dark',
        secretAudioBlob: 'MUST_NOT_PERSIST',
        transcript: 'MUST_NOT_PERSIST'
    }, mockStorage);

    const rawSaved = store.get(VOICE_SETTINGS_KEY);
    assert.ok(rawSaved);
    assert.equal(rawSaved.includes('MUST_NOT_PERSIST'), false, 'never persist audio or transcript');

    const loaded = loadVoiceSettings(mockStorage);
    assert.equal(loaded.language, 'en-US');
    assert.equal(loaded.rate, 1.3);
    assert.equal(loaded.volume, 0.7);
    assert.equal(loaded.captions, false);
    assert.equal(loaded.soundEffects, false);
    assert.equal(loaded.theme, 'dark');

    // Corrupt localStorage falls back safely
    store.set(VOICE_SETTINGS_KEY, '{not-json');
    const fallback = loadVoiceSettings(mockStorage);
    assert.equal(fallback.language, 'vi-VN');
});

test('Voice 2.0 real-time audio analyser scales strictly with input amplitude and rests on silence', () => {
    const silentTime = new Uint8Array(256).fill(128);
    assert.equal(computeAnalyserRms(silentTime), 0);

    const quietTime = new Uint8Array(256).map((_, i) => 128 + (i % 2 === 0 ? 10 : -10));
    const loudTime = new Uint8Array(256).map((_, i) => 128 + (i % 2 === 0 ? 96 : -96));
    assert.ok(computeAnalyserRms(quietTime) > 0);
    assert.ok(computeAnalyserRms(loudTime) > computeAnalyserRms(quietTime) * 5);

    const silentFreq = new Uint8Array(128).fill(0);
    const silentBars = extractSymmetricSpectrum(silentFreq, 32, 8);
    assert.equal(Math.max(...silentBars), 0);

    const quietFreq = new Uint8Array(128).fill(40);
    const loudFreq = new Uint8Array(128).fill(210);
    const quietBars = extractSymmetricSpectrum(quietFreq, 32, 8);
    const loudBars = extractSymmetricSpectrum(loudFreq, 32, 8);
    assert.ok(Math.max(...loudBars) > Math.max(...quietBars));
    // Deterministic check: calling twice with same input yields identical bars (no random noise)
    assert.deepEqual([...extractSymmetricSpectrum(loudFreq, 32, 8)], [...loudBars]);
});

test('Voice modal preserves the compact dock, interrupt and error/offline recovery', async t => {
    mockCapture(t);
    const originals = Object.fromEntries([
        'document', 'window', 'fetch', 'WebSocket', 'location',
        'speechSynthesis', 'SpeechSynthesisUtterance', 'Option', 'isSecureContext', 'localStorage'
    ].map(key => [key, globalThis[key]]));

    const Node = createMockDom();
    const host = new Node();
    const openHost = new Node();
    const form = new Node();
    const textarea = new Node();
    textarea.focus = () => { textarea.focused = true; };
    const panel = new Node();
    const documentListeners = {};
    const windowListeners = {};
    let cancelCount = 0;
    let cancelledAiCount = 0;
    let socketCount = 0;
    let closedSockets = 0;
    let activeSocket = null;
    const spoken = [];

    try {
        globalThis.isSecureContext = true;
        globalThis.localStorage = { getItem() { return null; }, setItem() {} };
        globalThis.document = {
            head: new Node(),
            querySelector() { return null; },
            getElementById() { return null; },
            createElement(tag) { return tag === 'section' ? panel : new Node(); },
            createElementNS() { return new Node(); },
            addEventListener(name, listener) { documentListeners[name] = listener; },
            removeEventListener() {}
        };
        globalThis.window = {
            addEventListener(name, listener) { windowListeners[name] = listener; },
            removeEventListener() {}
        };
        globalThis.speechSynthesis = {
            speaking: false, pending: false,
            cancel() { cancelCount++; this.speaking = false; },
            pause() {}, resume() {},
            getVoices() { return [{ name: 'Microsoft HoaiMy Online', lang: 'vi-VN', voiceURI: 'hoaimy' }]; },
            speak(utterance) { this.speaking = true; spoken.push(utterance.text); }
        };
        globalThis.SpeechSynthesisUtterance = class { constructor(text) { this.text = text; } };
        globalThis.Option = class { constructor(label, value) { this.label = label; this.value = value; } };
        globalThis.location = { protocol: 'https:', host: 'edurepo.test', hostname: 'edurepo.test' };
        globalThis.fetch = async () => ({
            ok: true, status: 200, redirected: false,
            json: async () => ({ enabled: true, provider: 'WHISPER_LOCAL', whisperReady: true, voskReady: true, browserFallbackEnabled: true, language: 'vi-VN' })
        });
        globalThis.WebSocket = class {
            constructor() { socketCount++; this.readyState = 1; activeSocket = this; }
            close() { closedSockets++; }
            send() {}
        };

        const voice = mountAssistantVoice({
            host,
            openHost,
            textarea,
            form,
            scope: 'workspace',
            getConversationHistory: () => [{ id: 'm1', role: 'USER', content: 'Xin chào' }],
            cancelActiveRequest: () => { cancelledAiCount++; }
        });
        await Promise.resolve();
        await Promise.resolve();

        // Single close X button guarantee
        const closeBtnMatches = (panel.innerHTML || '').match(/data-voice-close/g) || [];
        assert.equal(closeBtnMatches.length, 1, 'must have exactly one close button');
        const xPathMatches = (panel.innerHTML || '').match(/M18 6 6 18M6 6l12 12/g) || [];
        assert.equal(xPathMatches.length, 1, 'must have strictly one X icon in Voice Mode');

        // Streamlined 2 bottom dock controls present
        for (const attr of [
            'data-voice-record',
            'data-voice-end'
        ]) {
            assert.ok((panel.innerHTML || '').includes(attr), `missing dock control ${attr}`);
        }
        // Obsolete controls are absent; the conversation pane is available in Voice Mode.
        assert.match(panel.innerHTML, /data-voice-transcript-pane/);
        assert.match(panel.innerHTML, /data-voice-transcript-toggle/);
        for (const removed of [
            'data-voice-pause',
            'data-voice-stop',
            'data-voice-speaker-toggle',
            'data-voice-keyboard',
            'data-voice-captions-toggle',
            'data-voice-settings-toggle',
            'data-voice-settings-drawer'
        ]) {
            assert.equal((panel.innerHTML || '').includes(removed), false, `removed control ${removed} should not exist`);
        }

        // Open Voice Mode -> receive FINAL_TRANSCRIPT -> submit -> SSE RETRIEVING -> AI speaks -> Interrupt AI
        await openHost.child.click();
        await Promise.resolve();
        assert.equal(panel.hidden, false);
        activeSocket.onmessage({ data: JSON.stringify({ type: 'FINAL_TRANSCRIPT', text: 'Tóm tắt chương 1' }) });
        panel.querySelector('[data-voice-send]').click();
        assert.equal(voice.getState(), 'THINKING');

        documentListeners['edurepo:voice-stage']({
            detail: { scope: 'workspace', stage: 'RETRIEVING', message: 'Đang tìm kiếm trong kho EduRepo…' }
        });
        assert.equal(voice.getState(), 'RETRIEVING');
        assert.equal(panel.querySelector('[data-voice-status]').textContent, 'Đang tìm kiếm trong kho EduRepo…');

        // Answer arrives -> starts SPEAKING
        documentListeners['edurepo:voice-answer']({
            detail: { scope: 'workspace', text: 'Chương 1 giới thiệu kiến trúc Spring Boot.', messageId: 'ans-1' }
        });
        assert.equal(voice.getState(), 'SPEAKING');
        assert.equal(spoken.length, 1);

        // Interrupt AI stops speech and starts listening immediately
        const socketsBeforeInterrupt = socketCount;
        panel.querySelector('[data-voice-interrupt]').click();
        assert.ok(cancelCount >= 1);
        assert.equal(socketCount, socketsBeforeInterrupt + 1);

        // Offline event during active session transitions cleanly to DISCONNECTED
        windowListeners['offline']();
        assert.equal(voice.getState(), 'DISCONNECTED');

        // AI auth error unlocks state and reveals re-login CTA
        documentListeners['edurepo:voice-error']({
            detail: { scope: 'workspace', code: 'HTTP_401', isAuth: true, message: 'Phiên đăng nhập đã hết hạn.' }
        });
        assert.equal(voice.getState(), 'ERROR');
        assert.equal(panel.querySelector('[data-voice-login-link]').hidden, false);

        // End button closes modal and releases resources
        panel.querySelector('[data-voice-end]').click();
        assert.equal(panel.hidden, true);
        assert.ok(closedSockets >= 1);

        // Backend error mapper never leaks raw unknown codes
        assert.equal(backendErrorMessage('UNKNOWN_STACK_CODE').includes('UNKNOWN_STACK_CODE'), false);

        voice.destroy();
    } finally {
        for (const [key, value] of Object.entries(originals)) {
            if (value === undefined) delete globalThis[key];
            else globalThis[key] = value;
        }
    }
});

test('normalizeVoiceTranscript fixes Vietnamese phonetic STT mishearings for Chatbot, EduRepo, Backend, roadmap.sh', () => {
    assert.equal(normalizeVoiceTranscript('Chat mốt học liệu.'), 'Chatbot học liệu.');
    assert.equal(normalizeVoiceTranscript('chát bốt ơi'), 'Chatbot ơi');
    assert.equal(normalizeVoiceTranscript('tìm tài liệu bách en theo rốt máp chấm sh'), 'tìm tài liệu Backend theo roadmap.sh');
    assert.equal(normalizeVoiceTranscript('học xì pơ ring bút với đốc cơ trên ê đu rê pô'), 'học Spring Boot với Docker trên EduRepo');
    assert.equal(normalizeVoiceTranscript('tìm tài liệu AI en gi nia'), 'tìm tài liệu AI Engineer');
});

test('voice permits only defined transitions, including cancellation, recovery and interrupt', () => {
    // Check incoming edges so an extra outgoing edge cannot bypass review.
    const incoming = {
        IDLE: '*', ERROR: '*', DISCONNECTED: '*',
        CHECKING: 'IDLE REVIEW MUTED PAUSED SPEAKING ERROR DISCONNECTED',
        MODEL_LOADING: 'CHECKING',
        CONNECTING: 'CHECKING MODEL_LOADING',
        REQUESTING_PERMISSION: 'CHECKING MODEL_LOADING CONNECTING LISTENING RECORDING TRANSCRIBING',
        LISTENING: 'REQUESTING_PERMISSION',
        RECORDING: 'LISTENING',
        TRANSCRIBING: 'MODEL_LOADING CONNECTING REQUESTING_PERMISSION LISTENING RECORDING',
        MUTED: 'LISTENING RECORDING',
        REVIEW: 'TRANSCRIBING SENDING RETRIEVING THINKING ERROR DISCONNECTED',
        SENDING: 'REVIEW',
        RETRIEVING: 'SENDING THINKING',
        THINKING: 'SENDING RETRIEVING',
        SPEAKING: 'IDLE PAUSED MUTED ERROR DISCONNECTED',
        PAUSED: 'SPEAKING'
    };
    assert.deepEqual(Object.keys(VOICE_STATES).sort(), Object.keys(incoming).sort());
    for (const from of Object.keys(VOICE_STATES)) {
        for (const [to, sources] of Object.entries(incoming)) {
            const ok = sources === '*' || sources.split(' ').includes(from);
            assert.equal(transition(from, to), ok ? to : from, from + ' → ' + to);
        }
        assert.equal(transition(from, 'UNKNOWN'), from);
    }
    const seen = [];
    const manager = createVoiceStateManager(e => seen.push(e.state));
    manager.transition('SENDING');
    manager.transition('REVIEW');
    assert.deepEqual(seen, []);
    const path = ['CHECKING', 'MODEL_LOADING', 'CONNECTING', 'REQUESTING_PERMISSION',
        'LISTENING', 'RECORDING', 'TRANSCRIBING', 'REVIEW', 'SENDING', 'THINKING', 'IDLE', 'SPEAKING', 'IDLE'];
    for (const state of path) manager.transition(state);
    assert.deepEqual(seen, path);
});

test('voice errors identify the problem and recommend an action in Vietnamese', () => {
    const cases = [
        ['NotAllowedError', /quyền micro/, /thanh địa chỉ/],
        ['NotFoundError', /Không tìm thấy micro/, /đầu vào/],
        ['NotReadableError', /ứng dụng khác/, /Đóng/],
        ['SecurityError', /HTTPS/, /localhost/],
        ['not-allowed', /chặn quyền/, /Bật Micro/],
        ['service-not-allowed', /hạn chế/, /Bật Micro/],
        ['no-speech', /Chưa nghe/, /nói lại/],
        ['audio-capture', /Không tìm thấy micro/, /đầu vào/],
        ['network', /Chrome cần kết nối mạng/, /thử lại/],
        ['language-not-supported', /tiếng Việt/, /máy chủ/],
        ['NO_VI_VOICE', /giọng mặc định/, /Cài giọng/],
        ['TTS_UNSUPPORTED', /không hỗ trợ đọc/, /Cài giọng|trình duyệt/],
        ['INSECURE_CONTEXT', /HTTPS/, /localhost/],
        ['MEDIA_DEVICES_UNSUPPORTED', /micro/, /bàn phím/],
        ['SPEECH_RECOGNITION_UNSUPPORTED', /nhận dạng/, /bàn phím/],
        ['MODEL_MISSING', /chưa cài/, /quản trị viên/],
        ['MODEL_LOAD_FAILED', /không tải/, /quản trị viên/],
        ['BINARY_MISSING', /thiếu/, /quản trị viên/]
    ];
    for (const [code, problem, action] of cases) {
        const issue = voiceIssue(code);
        assert.match(issue.message, problem, code);
        assert.match(issue.guidance, action, code);
    }
    assert.doesNotMatch(voiceIssue('INTERNAL_TRACE').message, /INTERNAL_TRACE/);
});

function voiceFixture(t, overrides = {}, voiceOptions = {}) {
    const media = mockCapture(t);
    const Node = createMockDom();
    const panel = new Node(), host = new Node(), launcher = new Node(), form = new Node(), textarea = new Node();
    const sockets = [], recognizers = [], events = {}, voices = [];
    const status = { enabled: true, provider: 'WHISPER_LOCAL', whisperReady: true, voskReady: true,
        browserFallbackEnabled: true };
    const globals = {
        document: { head: new Node(), querySelector() { return null; },
            createElement(tag) { return tag === 'section' ? panel : new Node(); },
            createElementNS() { return new Node(); },
            addEventListener(key, fn) { events[key] = fn; } },
        window: { addEventListener(key, fn) { events[key] = fn; } },
        isSecureContext: true,
        location: { protocol: 'https:', host: 'edurepo.test' },
        fetch: async () => ({ ok: true, json: async () => status }),
        WebSocket: class {
            static OPEN = 1;
            constructor() { sockets.push(this); }
            send() {}
            close() {}
            emit(type, fields) { return this.onmessage({ data: JSON.stringify({ type, ...fields }) }); }
        },
        SpeechRecognition: class {
            start() { recognizers.push(this); this.onstart(); }
            abort() {}
        },
        speechSynthesis: { cancel() {}, getVoices() { return voices; },
            addEventListener(key, fn) { events[key] = fn; } },
        SpeechSynthesisUtterance: class {},
        ...overrides
    };
    const originals = Object.getOwnPropertyDescriptors(globalThis);
    for (const [key, value] of Object.entries(globals)) {
        Object.defineProperty(globalThis, key, { value, configurable: true });
    }
    t.after(() => {
        voice.destroy();
        for (const key of Object.keys(globals)) {
            if (originals[key]) Object.defineProperty(globalThis, key, originals[key]);
            else delete globalThis[key];
        }
    });
    // Manual mode isolates the editable recovery UI; automatic conversation is
    // covered separately with the production default below.
    const voice = mountAssistantVoice({ host, openHost: launcher, form, textarea, scope: 'widget', autoSubmit: false, ...voiceOptions });
    const item = name => panel.querySelector('[data-voice-' + name + ']');
    return { voice, sockets, recognizers, item, events, media, voices, status, launcher, form, textarea, panel };
}

test('permission granted after closing stops every late track and cannot reopen the dialog', async t => {
    const { voice, sockets, media } = voiceFixture(t);
    let grant, stopped = 0;
    media.getUserMedia = () => new Promise(resolve => { grant = resolve; });
    await voice.open();
    const pending = sockets[0].emit('RECOGNITION_STARTED');
    assert.equal(voice.getState(), 'REQUESTING_PERMISSION');
    voice.close();
    grant({ getTracks: () => [{ stop() { stopped++; } }] });
    await pending;
    assert.equal(stopped, 1);
    assert.equal(voice.getState(), 'IDLE');
});

test('prefer server, switch once, ignore late socket data and do not retry browser failure', async t => {
    const { voice, sockets, recognizers, item, form } = voiceFixture(t);
    const opening = voice.open();
    assert.equal(voice.getState(), 'MODEL_LOADING');
    await opening;
    assert.equal((await voice.diagnostics()).sttProvider, 'WHISPER_LOCAL');
    assert.equal(recognizers.length, 0);
    const stale = sockets[0].onmessage;
    await sockets[0].emit('ERROR', { code: 'VOICE_BUSY' });
    assert.match(item('provider').textContent, /chuyển.*trình duyệt/);
    assert.equal(voice.getState(), 'LISTENING');
    await stale({ data: JSON.stringify({ type: 'FINAL_TRANSCRIPT', text: 'stale' }) });
    assert.equal(voice.getState(), 'LISTENING');
    recognizers[0].onerror({ error: 'network' });
    assert.equal(voice.getState(), 'DISCONNECTED');
    assert.equal(sockets.length, 1);
    assert.equal(recognizers.length, 1);
    assert.equal(form.submissions, undefined);
});

test('permission denial and status configuration block automatic fallback', async t => {
    const { voice, sockets, recognizers, item, media, status } = voiceFixture(t);
    media.getUserMedia = async () => { throw new DOMException('blocked', 'NotAllowedError'); };
    await voice.open();
    await sockets[0].emit('RECOGNITION_STARTED');
    assert.equal(voice.getState(), 'ERROR');
    assert.match(item('error-guidance').textContent, /thanh địa chỉ/);
    assert.equal(recognizers.length, 0);
    status.browserFallbackEnabled = false;
    await voice.open();
    await sockets[1].emit('ERROR', { code: 'VOICE_BUSY' });
    assert.equal(voice.getState(), 'ERROR');
    assert.equal(recognizers.length, 0);
});

test('insecure origin hides the mic and leaves keyboard entry available without calling recognition', async t => {
    const { voice, launcher, sockets, recognizers, textarea } = voiceFixture(t, { isSecureContext: false });
    await voice.open();
    assert.equal(voice.getState(), 'ERROR');
    assert.equal(launcher.child.hidden, true);
    assert.equal(sockets.length + recognizers.length, 0);
    assert.ok(!textarea.disabled);
});

test('voiceschanged clears the fallback notice when a Vietnamese voice arrives', t => {
    const { item, voices, events } = voiceFixture(t);
    assert.equal(item('speech-note').hidden, true);
    voices.push({ lang: 'en-US', default: true });
    events.voiceschanged();
    assert.match(item('speech-note').textContent, /giọng mặc định/);
    voices.push({ lang: 'vi-VN' });
    events.voiceschanged();
    assert.equal(item('speech-note').hidden, true);
});

test('a complete spoken question submits immediately once without a review click or countdown', async t => {
    const { voice, sockets, form, panel, textarea } = voiceFixture(t, { speechSynthesis: undefined }, { autoSubmit: undefined });
    await voice.open();
    const lateFinal = sockets[0].onmessage;
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Câu đầu' });
    assert.equal(form.submissions, 1);
    assert.equal(textarea.value, 'Câu đầu');
    assert.equal(voice.getState(), 'THINKING');
    await lateFinal({ data: JSON.stringify({ type: 'FINAL_TRANSCRIPT', text: 'Duplicate final' }) });
    assert.equal(form.submissions, 1);
    assert.doesNotMatch(panel.innerHTML, /data-voice-action|data-voice-auto-send|Tự gửi sau 5/);
});

test('automatic voice sends the question, follows retrieval and reads the final answer aloud', async t => {
    const { voice, sockets, form, events, voices, item } = voiceFixture(t, {
        SpeechSynthesisUtterance: class { constructor(text) { this.text = text; } }
    }, { autoSubmit: undefined });
    voices.push({ lang: 'vi-VN', voiceURI: 'vietnamese', name: 'Vietnamese' });
    const spoken = [];
    globalThis.speechSynthesis.speak = utterance => {
        spoken.push(utterance.text);
        utterance.onstart?.();
        utterance.onend?.();
    };
    await voice.open();
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Tìm khóa học Java cho người mới' });
    assert.equal(form.submissions, 1);
    events['edurepo:voice-stage']({ detail: { scope: 'widget', stage: 'RETRIEVING', message: 'Đang tìm học liệu…' } });
    assert.equal(voice.getState(), 'RETRIEVING');
    assert.equal(item('status').textContent, 'Đang tìm học liệu…');
    events['edurepo:voice-answer']({ detail: { scope: 'widget', text: 'Bạn có thể bắt đầu với Java Core.' } });
    assert.deepEqual(spoken, ['Bạn có thể bắt đầu với Java Core.']);
    assert.equal(voice.getState(), 'IDLE');
});

test('voice waits for slow retrieval within the existing chat budget and still times out if silent', async t => {
    t.mock.timers.enable({ apis: ['setTimeout'] });
    const { voice, sockets } = voiceFixture(t, {}, { autoSubmit: undefined });
    await voice.open();
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Tìm tài liệu Java' });
    t.mock.timers.tick(155000);
    assert.equal(voice.getState(), 'THINKING');
    t.mock.timers.tick(5000);
    assert.equal(voice.getState(), 'ERROR');
});

test('an incomplete or overlong transcript stays editable without automatic submission', async t => {
    const { voice, sockets, form, item } = voiceFixture(t, {}, { autoSubmit: undefined });
    await voice.open();
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Java '.repeat(500) });
    assert.equal(voice.getState(), 'REVIEW');
    assert.equal(form.submissions, undefined);
    assert.equal(item('editor').value.length, 2000);
    item('editor').value = 'Java cơ bản';
    item('editor').listeners.input();
    item('send').click();
    assert.equal(form.submissions, 1);
});

test('closing voice before a late final never submits a question', async t => {
    const { voice, sockets, form } = voiceFixture(t, {}, { autoSubmit: undefined });
    await voice.open();
    const lateFinal = sockets[0].onmessage;
    voice.close();
    await lateFinal({ data: JSON.stringify({ type: 'FINAL_TRANSCRIPT', text: 'Không được gửi' }) });
    assert.equal(form.submissions, undefined);
    assert.equal(voice.getState(), 'IDLE');
});

test('an unavailable chat preserves the recognized question for retry instead of losing it', async t => {
    const { voice, sockets, form, textarea, item } = voiceFixture(t, {}, { autoSubmit: undefined, canSubmit: () => false });
    await voice.open();
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Giải thích Spring Boot' });
    assert.equal(form.submissions, undefined);
    assert.equal(voice.getState(), 'REVIEW');
    assert.equal(textarea.value, 'Giải thích Spring Boot');
    assert.equal(item('editor').value, 'Giải thích Spring Boot');
    assert.match(item('status').textContent, /Chưa thể gửi/);
});

test('the default Vietnamese voice can arrive asynchronously during playback initialization', async t => {
    const { voice, events, item, sockets, voices } = voiceFixture(t);
    const played = [];
    globalThis.speechSynthesis.speak = utterance => played.push(utterance.voice.lang);
    await voice.open();
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Hỏi thử' });
    item('send').click();
    events['edurepo:voice-answer']({ detail: { scope: 'widget', text: 'Đây là câu trả lời.' } });
    assert.deepEqual(played, []);
    voices.push({ lang: 'vi-VN', default: true });
    events.voiceschanged();
    events.voiceschanged();
    assert.deepEqual(played, ['vi-VN']);
});

test('Vosk sends a complete question automatically without Web Speech', async t => {
    const { voice, form, sockets, status } = voiceFixture(t,
        { SpeechRecognition: undefined, webkitSpeechRecognition: undefined }, { autoSubmit: undefined });
    Object.assign(status, { provider: 'VOSK_LOCAL', whisperReady: false });
    await voice.open();
    assert.equal((await voice.diagnostics()).sttProvider, 'VOSK_LOCAL');
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Thử lại' });
    assert.equal(form.submissions, 1);
    assert.equal(voice.getState(), 'THINKING');
});

test('spoken Vietnamese preserves prose, numbers and the tail of a long Markdown answer', () => {
    const source = '## Học AI\n- [Node.js](https://nodejs.org) chiếm 3.14% [D2, W3]\n'
        + '~~~js\nignoreCode();\n~~~\n' + 'Một câu có dấu chấm. '.repeat(300) + 'Tháng 1–2 học CS50P.';
    const pieces = splitSpeechChunks(source, 180, 'vi-VN');
    assert.ok(pieces.every(part => part.length <= 180 && part.trim()));
    assert.ok(pieces[0].startsWith('Học ây ai. Node.js chiếm 3.14 phần trăm.'));
    assert.doesNotMatch(pieces.join(' '), /https|D2|W3|ignoreCode/);
    assert.equal(pieces.join(' ').match(/Một câu/g).length, 300);
    assert.match(pieces.at(-1), /Tháng 1 đến 2 học xi ét năm mươi pi\.$/);
    assert.deepEqual(splitSpeechChunks('AI API CS50', 180, 'en-US'), ['AI API CS50']);
});

test('a natural Vietnamese voice wins automatically but a manual selection takes precedence', () => {
    const basic = { lang: 'vi-VN', name: 'Basic', voiceURI: 'basic', default: true };
    const better = { lang: 'vi-VN', name: 'Vietnamese Natural', voiceURI: 'natural' };
    const voices = [{ lang: 'en-US', name: 'Natural' }, basic, better];
    assert.equal(selectSpeechVoice(voices).voice, better);
    assert.equal(selectSpeechVoice(voices, 'basic').voice, basic);
    assert.equal(selectSpeechVoice(voices, 'removed').voice, better);
});

test('short speech keeps a grace period and a shorter configured timeout always wins', () => {
    assert.equal(endpointSilenceMs(1250, false), 1250);
    assert.equal(endpointSilenceMs(1250, true), 1250);
    assert.equal(endpointSilenceMs(650, true), 650);
    assert.equal(endpointSilenceMs(undefined, false), 2000);
    assert.equal(endpointSilenceMs(3500, false), 3500);
    assert.equal(endpointSilenceMs(3500, true), 1600);
});

test('browser silence timer restarts with new words and shortens only for final text', async t => {
    t.mock.timers.enable({ apis: ['setTimeout'] });
    const { voice, status, recognizers, form, item } = voiceFixture(t, {}, { autoSubmit: undefined });
    Object.assign(status, { provider: 'BROWSER_NATIVE', whisperReady: false, voskReady: false });
    await voice.open();
    const rec = recognizers[0];
    rec.stop = () => rec.onend();
    const result = (transcript, isFinal) => Object.assign([{ transcript }], { isFinal });
    rec.onresult({ results: [result('Tôi muốn', false)] });
    t.mock.timers.tick(1000);
    assert.equal(voice.getState(), 'RECORDING');
    rec.onresult({ results: [result('Tôi muốn học AI', true)] });
    t.mock.timers.tick(1599);
    assert.equal(voice.getState(), 'RECORDING');
    t.mock.timers.tick(1);
    assert.equal(voice.getState(), 'THINKING');
    assert.equal(item('editor').value, 'Tôi muốn học AI');
    assert.equal(form.submissions, 1);
    const { timings } = await voice.diagnostics();
    assert.ok(timings.openToListenMs >= 0 && timings.stopToReviewMs >= 0);
});

test('a final prefix and an interim suffix must not auto-send or trigger a command', async t => {
    const { voice, status, recognizers, form, item } = voiceFixture(t, {}, { autoSubmit: undefined });
    Object.assign(status, { provider: 'BROWSER_NATIVE', whisperReady: false, voskReady: false });
    await voice.open();
    const rec = recognizers[0];
    rec.onresult({ results: [
        Object.assign([{ transcript: 'Mở trang' }], { isFinal: true }),
        Object.assign([{ transcript: 'này như thế nào' }], { isFinal: false })
    ] });
    rec.onend();
    assert.equal(voice.getState(), 'REVIEW');
    assert.equal(item('editor').value, 'Mở trang này như thế nào');
    assert.equal(form.submissions ?? 0, 0);
});

test('incomplete final voice command stays in review and keeps legitimate annotations', async t => {
    assert.equal(normalizeVoiceTranscript('Giải thích JVM (Java) [1] [BLANK_AUDIO]'), 'Giải thích JVM (Java) [1]');
    assert.equal(normalizeVoiceTranscript('Cảm ơn các bạn đã theo dõi.'), '');
    assert.equal(isIncompleteVoiceTurn('Nhấn vào nút.'), true);
    assert.equal(isIncompleteVoiceTurn('Nhấn vào nút Lưu'), false);
    const { voice, sockets, form } = voiceFixture(t, {}, { autoSubmit: undefined });
    await voice.open();
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Nhấn vào nút' });
    assert.equal(voice.getState(), 'REVIEW');
    assert.equal(form.submissions ?? 0, 0);
});

test('low confidence browser recognition never auto-submits a click command', async t => {
    const { voice, status, recognizers, form } = voiceFixture(t, {}, { autoSubmit: undefined });
    Object.assign(status, { provider: 'BROWSER_NATIVE', whisperReady: false, voskReady: false });
    await voice.open();
    const rec = recognizers[0];
    rec.onresult({ results: [Object.assign([{ transcript: 'Nhấn nút Lưu', confidence: 0.25 }], { isFinal: true })] });
    rec.onend();
    assert.equal(voice.getState(), 'REVIEW');
    assert.equal(form.submissions ?? 0, 0);
});

test('browser interim-only speech stays in review instead of sending an uncertain question', async t => {
    t.mock.timers.enable({ apis: ['setTimeout'] });
    const { voice, status, recognizers, form, item } = voiceFixture(t, {}, { autoSubmit: undefined });
    Object.assign(status, { provider: 'BROWSER_NATIVE', whisperReady: false, voskReady: false });
    await voice.open();
    const rec = recognizers[0];
    rec.stop = () => rec.onend();
    rec.onresult({ results: [Object.assign([{ transcript: 'Tôi muốn học' }], { isFinal: false })] });
    t.mock.timers.tick(1999);
    assert.equal(voice.getState(), 'RECORDING');
    t.mock.timers.tick(1);
    assert.equal(voice.getState(), 'REVIEW');
    assert.equal(form.submissions, undefined);
    assert.equal(item('editor').value, 'Tôi muốn học');
});

test('voice speaks only the final answer, applies new preferences at a boundary and drops stale callbacks', async t => {
    const { voice, events, item, sockets, voices, panel } = voiceFixture(t);
    const played = [];
    voices.push({ lang: 'vi-VN', voiceURI: 'a', name: 'A' }, { lang: 'vi-VN', voiceURI: 'b', name: 'B' });
    globalThis.speechSynthesis.speak = part => { played.push(part); part.onstart(); };
    await voice.open();
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Câu hỏi' });
    item('send').click();
    events['edurepo:voice-delta']({ detail: { scope: 'widget', delta: 'Bản nháp' } });
    assert.equal(played.length, 0);
    events['edurepo:voice-answer']({ detail: { scope: 'widget', text: 'Đây là đáp án. '.repeat(80) } });
    assert.equal(played.length, 1);
    assert.equal(played[0].voice.voiceURI, 'a');
    const choice = panel.querySelector('[data-reading-voice]');
    choice.value = 'b';
    panel.querySelector('[data-reading-rate]').value = '1.1';
    choice.listeners.change();
    played[0].onend();
    assert.equal(played[1].voice.voiceURI, 'b');
    assert.equal(played[1].rate, 1.1);
    const { timings } = await voice.diagnostics();
    assert.ok(timings.submitToAudioMs >= timings.submitToAnswerMs);
    assert.ok(timings.submitToAnswerMs >= timings.submitToFirstTextMs);
    assert.ok(timings.answerToAudioMs >= 0);
    const lateEnd = played[1].onend;
    voice.close();
    lateEnd();
    assert.equal(played.length, 2);
});

test('an unavailable online voice retries once locally without replaying completed phrases', async t => {
    const { voice, events, item, sockets, voices } = voiceFixture(t);
    const played = [];
    voices.push({ lang: 'vi-VN', voiceURI: 'online', name: 'Natural', localService: false },
        { lang: 'vi-VN', voiceURI: 'offline', name: 'An', localService: true });
    globalThis.speechSynthesis.speak = part => played.push(part);
    await voice.open();
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Hỏi thử' });
    item('send').click();
    events['edurepo:voice-answer']({ detail: { scope: 'widget', text: 'Câu số một. '.repeat(30) } });
    played[0].onstart();
    played[0].onend();
    played[1].onerror({ error: 'network' });
    assert.deepEqual(played.map(p => p.voice.voiceURI), ['online', 'online', 'offline']);
    played[2].onstart();
    assert.match(item('speech-note').textContent, /trên thiết bị · An/);
    played[2].onerror({ error: 'network' });
    assert.equal(voice.getState(), 'ERROR');
    assert.equal(played.length, 3);
    assert.equal(item('reading').hidden, false);
});

test('sample times out visibly when the speech engine never starts and never submits the draft', async t => {
    t.mock.timers.enable({ apis: ['setTimeout'] });
    const { voice, form, sockets, panel, voices } = voiceFixture(t);
    voices.push({ lang: 'vi-VN', voiceURI: 'offline', name: 'An', localService: true });
    globalThis.speechSynthesis.speak = () => {};
    await voice.open();
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Chờ sửa' });
    const button = panel.querySelector('[data-reading-sample]');
    button.click();
    assert.equal(button.textContent, 'Dừng nghe thử');
    t.mock.timers.tick(5000);
    assert.equal(button.textContent, 'Nghe thử');
    assert.match(panel.querySelector('[data-reading-message]').textContent, /chọn giọng khác/);
    assert.equal(voice.getState(), 'REVIEW');
    assert.equal(form.submissions, undefined);
});

test('Neural PCM starts on the first streamed record and joins split sample bytes', async t => {
    const old = { AudioContext: globalThis.AudioContext, fetch: globalThis.fetch, document: globalThis.document };
    const played = [];
    const volumes = [];
    let time = 0;
    globalThis.AudioContext = class {
        get currentTime() { return ++time; }
        get destination() { return {}; }
        resume() { return Promise.resolve(); }
        close() { return Promise.resolve(); }
        createBuffer(_channels, count) { return {
            duration: count / 24000, copyToChannel(samples) { played.push([...samples]); }
        }; }
        createGain() { const gain = { gain: { value: 1 }, connect() { volumes.push(this.gain.value); return this; }, disconnect() {} }; return gain; }
        createBufferSource() { return { playbackRate: {}, connect(target) { return target; }, disconnect() {}, start() {}, stop() {} }; }
    };
    globalThis.document = { querySelector: () => null };
    const lines = [
        JSON.stringify({ type: 'audio', pcm: Buffer.from([1]).toString('base64') }) + '\n',
        JSON.stringify({ type: 'audio', pcm: Buffer.from([0, 2, 0]).toString('base64') }) + '\n',
        '{"type":"done"}\n'
    ];
    globalThis.fetch = async (_url, options) => {
        assert.equal(options.method, 'POST');
        assert.equal(JSON.parse(options.body).voice, 'marin');
        const reader = { read: async () => lines.length
            ? { value: new TextEncoder().encode(lines.shift()), done: false } : { done: true } };
        return { ok: true, body: { getReader: () => reader } };
    };
    t.after(() => {
        cancelSpeech();
        for (const [key, value] of Object.entries(old)) {
            if (value === undefined) delete globalThis[key]; else globalThis[key] = value;
        }
    });
    let starts = 0;
    const finished = new Promise(resolve => playNeuralSpeech('Xin chào.', {
        neuralVoice: 'marin', volume: 0.4, onStart: () => starts++, onEnd: resolve,
        onFallback: code => assert.fail(`unexpected fallback ${code}`)
    }));
    await finished;
    assert.equal(starts, 1);
    assert.deepEqual(played, [[1 / 32768, 2 / 32768]]);
    assert.deepEqual(volumes, [0.4]);
});

test('site voice commands distinguish search, upload, form fields and ordinary questions', () => {
    assert.deepEqual(detectSiteVoiceAction('Tìm tài liệu về Spring Boot'), { type: 'SEARCH', query: 'Spring Boot' });
    assert.deepEqual(detectSiteVoiceAction('Mở trang nộp tài liệu'), { type: 'UPLOAD' });
    assert.deepEqual(detectSiteVoiceAction('Mở biểu mẫu đăng tải tài liệu.'), { type: 'UPLOAD' });
    assert.deepEqual(detectSiteVoiceAction('Tiêu đề là Giáo trình Java', true),
        { type: 'FIELD', field: 'title', value: 'Giáo trình Java' });
    assert.deepEqual(detectSiteVoiceAction('Tôi muốn tìm hiểu Machine Learning'),
        { type: 'ASK', text: 'Tôi muốn tìm hiểu Machine Learning' });
    assert.equal(detectSiteVoiceAction('Tiêu đề là Giáo trình Java').type, 'ASK');
});

test('site voice fills document fields locally and never submits the document form', () => {
    const events = [];
    const input = { maxLength: 255, value: '', dispatchEvent: event => events.push(event.type), focus() {} };
    const form = { querySelector: selector => selector === '[name="title"]' ? input : null, requestSubmit() { assert.fail('unexpected submit'); } };
    const doc = { querySelector: selector => selector === '[data-document-submission]' ? form : null };
    assert.equal(runSiteVoiceAction({ type: 'FIELD', field: 'title', value: 'Sách Java' }, { document: doc }), true);
    assert.equal(input.value, 'Sách Java');
    assert.deepEqual(events, ['input', 'change']);
});

test('spoken search requests go to the chatbot instead of navigating away', async t => {
    const { voice, sockets, form, textarea } = voiceFixture(t, {}, { autoSubmit: undefined });
    const destinations = [];
    globalThis.location.assign = url => destinations.push(url);
    await voice.open();
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Tìm tài liệu về Python' });
    assert.equal(voice.getState(), 'THINKING');
    assert.equal(textarea.value, 'Tìm tài liệu về Python');
    assert.deepEqual(destinations, []);
    assert.equal(form.submissions, 1);
    assert.equal(runSiteVoiceAction({ type: 'UPLOAD' }, { location: globalThis.location }), true);
    assert.equal(destinations[0], '/documents/new');
    assert.equal(runSiteVoiceAction({ type: 'UPLOAD', allowed: false }, { location: globalThis.location }), true);
    assert.equal(destinations[1], '/submitter-request');
});

test('page context is included only after review and the attached image remains visible', async t => {
    const { voice, sockets, item, form, textarea } = voiceFixture(t, {}, { getPendingImage: () => 'blob:edu-image' });
    globalThis.document.title = 'Bài học AI | EduRepo';
    globalThis.document.querySelector = selector => selector === 'main' ? {
        cloneNode: () => ({ textContent: 'Khái niệm học máy và ví dụ minh họa.', querySelectorAll: () => [] })
    } : null;
    await voice.open();
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Giải thích trang này' });
    assert.equal(voice.getState(), 'REVIEW');
    assert.equal(item('page-context').checked, true);
    assert.equal(item('image-review').hidden, false);
    assert.equal(item('image-preview').src, 'blob:edu-image');
    assert.match(textarea.value, /Khái niệm học máy/);
    item('page-context').checked = false;
    item('page-context').listeners.change();
    assert.equal(textarea.value, 'Giải thích trang này');
    assert.equal(form.submissions, undefined);
    item('send').click();
    assert.equal(form.submissions, 1);
});

test('Voice shows conversation turns and lets an image be attached without sending', async t => {
    let pendingImage = null;
    let attachedFile = null;
    const history = [{ id: 'first', role: 'USER', content: 'Câu hỏi trước' }];
    const { voice, sockets, item, events, form } = voiceFixture(t, {}, {
        getConversationHistory: () => history,
        getPendingImage: () => pendingImage,
        attachImage: file => { attachedFile = file; pendingImage = 'blob:new-image'; return true; }
    });
    await voice.open();
    assert.equal(item('transcript-count').textContent, '1 lượt');
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Ảnh này nói gì?' });
    const file = { type: 'image/png', size: 1024, name: 'lesson.png' };
    item('image-input').files = [file];
    item('image-input').listeners.change();
    assert.equal(attachedFile, file);
    assert.equal(item('image-preview').src, 'blob:new-image');
    assert.equal(form.submissions, undefined);
    item('send').click();
    assert.equal(item('transcript-count').textContent, '2 lượt');
    events['edurepo:voice-delta']({ detail: { scope: 'widget', delta: 'Đang trả lời' } });
    events['edurepo:voice-answer']({ detail: { scope: 'widget', text: 'Đây là nội dung của ảnh.' } });
    assert.equal(item('transcript-count').textContent, '3 lượt');
    item('transcript-toggle').click();
    assert.equal(item('transcript-pane').hidden, true);
    assert.equal(item('transcript-toggle')['aria-expanded'], 'false');
});

test('page context stays bounded and never includes form fields', () => {
    const removed = [];
    const doc = { title: 'Trang EduRepo', querySelector: () => ({ cloneNode: () => ({
        textContent: 'Nội dung học liệu '.repeat(200),
        querySelectorAll: selector => {
            assert.match(selector, /form/);
            return [{ remove: () => removed.push('form') }];
        }
    }) }) };
    const context = captureEduRepoPage(doc);
    assert.deepEqual(removed, ['form']);
    assert.ok(context.length <= 1421);
    assert.equal(composePageQuestion('Giải thích', ''), 'Giải thích');
    assert.match(composePageQuestion('Giải thích', context), /Câu hỏi: Giải thích$/);
    assert.ok(composePageQuestion('Giải thích', context).length <= 2000);
});

test('continuous Skydive control mode never falls through to chatbot across multiple turns and partial utterances', async t => {
    const { voice, sockets, form } = voiceFixture(t, {}, { autoSubmit: undefined });
    const received = [];
    const err = voice.openSkydive(text => {
        received.push(text);
        return text.startsWith('Mở ') ? 'keep-alive' : false;
    }, {
        isContinuous: () => true,
        isControlOnly: () => true,
        keepListeningInBackground: () => true
    });
    assert.equal(err, '');
    await new Promise(resolve => setTimeout(resolve, 10));
    assert.equal(sockets.length, 1);

    // Turn 1: explicit command keeps Skydive voice alive without submitting to Chatbot
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Mở kho học liệu' });
    assert.deepEqual(received, ['Mở kho học liệu']);
    assert.equal(form.submissions, undefined);
    assert.equal(voice.isVisible(), true);

    // Resume for Turn 2: incomplete/partial phrase stays alive in continuous mode
    assert.equal(voice.resumeSkydive(), true);
    await new Promise(resolve => setTimeout(resolve, 10));
    assert.equal(sockets.length, 2);
    await sockets[1].emit('FINAL_TRANSCRIPT', { text: 'tìm tài liệu về' });
    assert.equal(form.submissions, undefined);
    assert.equal(voice.isVisible(), true);

    // Turn 3: non-command question when isControlOnly=true still NEVER submits to Chatbot
    assert.equal(voice.resumeSkydive(), true);
    await new Promise(resolve => setTimeout(resolve, 10));
    assert.equal(sockets.length, 3);
    await sockets[2].emit('FINAL_TRANSCRIPT', { text: 'Java là gì?' });
    assert.equal(form.submissions, undefined);
    assert.equal(voice.isVisible(), true);
});

test('continuous Skydive voice keeps mic and AudioContext warm across background tabs without re-prompting', async t => {
    let gumCalls = 0;
    let workletLoads = 0;
    let trackStops = 0;
    let ctxCloses = 0;
    const { voice, sockets, form, media } = voiceFixture(t, {
        AudioWorkletNode: class {
            constructor() { this.port = { postMessage() {}, onmessage: null }; }
            connect(next) { return next; }
            disconnect() {}
        },
        AudioContext: class {
            constructor() {
                this.state = 'running';
                this.isCapture = false;
                this.audioWorklet = { addModule: async () => { this.isCapture = true; workletLoads++; } };
                this.destination = {};
            }
            createMediaStreamSource() { return { connect(next) { return next; } }; }
            createGain() { return { gain: { value: 1 }, connect(next) { return next; } }; }
            createAnalyser() { return { fftSize: 256, smoothingTimeConstant: 0.8, getByteTimeDomainData() {}, disconnect() {} }; }
            resume() {
                if (globalThis.document.hidden) return new Promise(() => {}); // simulates Chromium background tab hang
                this.state = 'running';
                return Promise.resolve();
            }
            close() { if (this.isCapture) ctxCloses++; this.state = 'closed'; return Promise.resolve(); }
        }
    }, { autoSubmit: undefined });
    media.getUserMedia = async () => {
        gumCalls++;
        const track = { readyState: 'live', enabled: true, stop() { trackStops++; this.readyState = 'ended'; } };
        return { getTracks: () => [track], getAudioTracks: () => [track] };
    };
    const received = [];
    assert.equal(voice.openSkydive(text => {
        received.push(text);
        return 'keep-alive';
    }, {
        isContinuous: () => true,
        isControlOnly: () => true,
        keepListeningInBackground: () => true
    }), '');
    await new Promise(resolve => setTimeout(resolve, 10));
    await sockets[0].emit('RECOGNITION_STARTED', { provider: 'OPENAI_STT' });
    await new Promise(resolve => setTimeout(resolve, 10));
    assert.equal(voice.getState(), 'LISTENING');
    assert.equal(gumCalls, 1);
    assert.equal(workletLoads, 1);

    // Turn 1 opens YouTube; EduRepo tab moves to the background (document.hidden = true)
    await sockets[0].emit('FINAL_TRANSCRIPT', { text: 'Mở YouTube tìm video thuật toán' });
    assert.equal(trackStops, 0, 'warm mic stream must stay live between continuous turns');
    assert.equal(ctxCloses, 0, 'warm AudioContext must stay open between continuous turns');

    globalThis.document.hidden = true;
    assert.equal(voice.resumeSkydive(), true);
    await new Promise(resolve => setTimeout(resolve, 10));
    await sockets[1].emit('RECOGNITION_STARTED', { provider: 'OPENAI_STT' });
    await new Promise(resolve => setTimeout(resolve, 10));
    assert.equal(voice.getState(), 'LISTENING', 'background tab must reuse warm audio and resume LISTENING immediately');
    assert.equal(gumCalls, 1, 'must not call getUserMedia again while warm mic is live');
    assert.equal(workletLoads, 1, 'must not create a new AudioWorklet/AudioContext in background tab');

    // Turn 2 spoken while watching YouTube reaches Skydive control without touching Chatbot
    await sockets[1].emit('FINAL_TRANSCRIPT', { text: 'Mở video thứ 2' });
    assert.deepEqual(received, ['Mở YouTube tìm video thuật toán', 'Mở video thứ 2']);
    assert.equal(form.submissions, undefined);

    // Explicitly stopping Skydive fully releases mic & AudioContext
    voice.close();
    assert.equal(trackStops, 1);
    assert.equal(ctxCloses, 1);
});
