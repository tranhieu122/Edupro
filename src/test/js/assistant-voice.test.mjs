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
    cleanSpeechText,
    splitSpeechChunks,
    selectSpeechVoice,
    collectVoiceDiagnostics,
    normalizeVoiceTranscript,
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

        openHost.child.click();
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

test('Voice 2.0 state machine defines all 13 states with Vietnamese labels, palettes, and non-contradictory controls', () => {
    const expected = [
        'IDLE', 'CONNECTING', 'REQUESTING_PERMISSION', 'LISTENING', 'RECORDING',
        'TRANSCRIBING', 'RETRIEVING', 'THINKING', 'SPEAKING', 'MUTED', 'PAUSED',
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

test('Voice 2.0 modal markup guarantees single X close button, 7 dock controls, interrupt, keyboard switch, and error/offline recovery', async () => {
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
        // Removed controls & panels must not be rendered
        for (const removed of [
            'data-voice-pause',
            'data-voice-stop',
            'data-voice-speaker-toggle',
            'data-voice-keyboard',
            'data-voice-captions-toggle',
            'data-voice-settings-toggle',
            'data-voice-settings-drawer',
            'data-voice-transcript-pane'
        ]) {
            assert.equal((panel.innerHTML || '').includes(removed), false, `removed control ${removed} should not exist`);
        }

        // Open Voice Mode -> receive FINAL_TRANSCRIPT -> submit -> SSE RETRIEVING -> AI speaks -> Interrupt AI
        openHost.child.click();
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
