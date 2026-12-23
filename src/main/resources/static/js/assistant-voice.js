import { cleanSpeechText, speechOpening, playSpeech, playNeuralSpeech, neuralAvailable, cancelSpeech, selectSpeechVoice } from './assistant-speech.js?v=2';
import { captureEduRepoPage, composePageQuestion } from './assistant-page-context.js?v=1';
export { cleanSpeechText, speechOpening, splitSpeechChunks, selectSpeechVoice } from './assistant-speech.js?v=2';
import {
    VOICE_STATES,
    VOICE_SETTINGS_KEY,
    DEFAULT_VOICE_SETTINGS,
    getVoiceStateMeta,
    computeVoiceControlMatrix,
    mapBackendStageToVoiceState,
    loadVoiceSettings,
    saveVoiceSettings,
    resolveVoiceTheme,
    createVoiceStateManager,
    isPreparing, isWaitingForAnswer
} from './assistant-voice-state.js?v=3.1';
import {
    browserRecognitionErrorMessage, microphoneErrorMessage, ttsErrorMessage,
    backendErrorMessage, errorGuidanceForCode, voiceIssue
} from './assistant-voice-errors.js?v=1.1';
export {
    browserRecognitionErrorMessage, microphoneErrorMessage, ttsErrorMessage,
    backendErrorMessage, errorGuidanceForCode
};
import {
    createVoiceVisualizer,
    playVoiceCue
} from './assistant-voice-visualizer.js?v=3.0';

export {
    VOICE_STATES,
    VOICE_SETTINGS_KEY,
    DEFAULT_VOICE_SETTINGS,
    getVoiceStateMeta,
    computeVoiceControlMatrix,
    mapBackendStageToVoiceState,
    loadVoiceSettings,
    saveVoiceSettings,
    resolveVoiceTheme
};

const VOICE_TECH_CORRECTIONS = [
    [/(^|[\s,.;:!?()'"“”])(?:chat|chát|trát)\s+(?:mốt|một|bốt|bót|bọt|boss|bot)(?=$|[\s,.;:!?()'"“”])/giu, '$1Chatbot'],
    [/(^|[\s,.;:!?()'"“”])(?:ê\s*đu|e\s*đu|edu)\s*(?:rê|ri|re)\s*pô(?=$|[\s,.;:!?()'"“”])/giu, '$1EduRepo'],
    [/(^|[\s,.;:!?()'"“”])edu\s+repo(?=$|[\s,.;:!?()'"“”])/giu, '$1EduRepo'],
    [/(^|[\s,.;:!?()'"“”])(?:bách|bắc)\s+en(?:d)?(?=$|[\s,.;:!?()'"“”])/giu, '$1Backend'],
    [/(^|[\s,.;:!?()'"“”])(?:phờ|phơ)\s*rôn\s+en(?:d)?(?=$|[\s,.;:!?()'"“”])/giu, '$1Frontend'],
    [/(^|[\s,.;:!?()'"“”])(?:rốt\s*máp|rốt\s*map|roadmap)\s*(?:chấm|\.)\s*sh(?=$|[\s,.;:!?()'"“”])/giu, '$1roadmap.sh'],
    [/(^|[\s,.;:!?()'"“”])(?:xì\s*p[ơờ]\s*ring|sờ\s*p[ơờ]\s*ring|spring)\s+bút(?=$|[\s,.;:!?()'"“”])/giu, '$1Spring Boot'],
    [/(^|[\s,.;:!?()'"“”])(?:đốc|đóc)\s+cơ(?=$|[\s,.;:!?()'"“”])/giu, '$1Docker'],
    [/(^|[\s,.;:!?()'"“”])(?:pai|bai|pây)\s+thân(?=$|[\s,.;:!?()'"“”])/giu, '$1Python'],
    [/(^|[\s,.;:!?()'"“”])(?:già|gia)\s+va(?=$|[\s,.;:!?()'"“”])/giu, '$1Java'],
    [/(^|[\s,.;:!?()'"“”])ai\s+(?:en\s*gi\s*ni[aơ]|en\s*g[ie]\s*n(?:ee|e)r)(?=$|[\s,.;:!?()'"“”])/giu, '$1AI Engineer'],
    [/(^|[\s,.;:!?()'"“”])(?:si|xi)\s*ét\s*(?:năm|50)(?=$|[\s,.;:!?()'"“”])/giu, '$1CS50'],
    [/(^|[\s,.;:!?()'"“”])(?:co|cô)\s*(?:sera|sê\s*ra)(?=$|[\s,.;:!?()'"“”])/giu, '$1Coursera'],
    [/(^|[\s,.;:!?()'"“”])(?:pai|pây)\s*toóc(?=$|[\s,.;:!?()'"“”])/giu, '$1PyTorch'],
    [/(^|[\s,.;:!?()'"“”])(?:diu|du|yêu|dút|dúp|diệu)\s*(?:túp|túc|túp|tu|tub|túp)(?=$|[\s,.;:!?()'"“”])/giu, '$1YouTube'],
    [/(^|[\s,.;:!?()'"“”])you\s*tu(?:be)?(?=$|[\s,.;:!?()'"“”])/giu, '$1YouTube']
];

// A recognizer can mark a prefix final even while the speaker is pausing.
export function isIncompleteVoiceTurn(value) {
    const text = String(value || '').normalize('NFC').trim().replace(/[.,…!;:]+$/u, '').trim();
    return /(?:^|\s)(?:và|hoặc|về|của|với|để|trong|tại|trên|bằng|nút|vào|rồi|sau đó|bấm|nhấn|click|nhấp chuột|kích chuột)$/iu.test(text)
        || /^(?:mở|tìm kiếm|tìm tài liệu|giải thích|tóm tắt)$/iu.test(text);
}

// Keep the configured pause for short or uncertain speech.
export function endpointSilenceMs(configured, confident) {
    const limit = Number(configured) > 0 ? Number(configured) : 2000;
    return confident ? Math.min(limit, 1600) : limit;
}

export function normalizeVoiceTranscript(raw) {
    let text = String(raw || '').normalize('NFC')
        .replace(/\[(?:blank_audio|silence|music|noise|inaudible)\]/giu, ' ').trim();
    if (!text) return '';
    if (/^(?:cảm ơn(?: các bạn)? đã (?:xem|theo dõi)|(?:thank you|thanks) for watching)[.! ]*$/iu.test(text)) return '';
    // Drop verbatim STT prompt-echo hallucinations emitted on silence or background noise
    const lowerText = text.toLowerCase();
    const promptEchoMarkers = [
        'mở trang chủ, mở kho học liệu',
        'kiểm tra giao diện, bật chế độ tối',
        'quản lý người dùng, quản trị ai cache',
        'chỉ mục rag, kiểm duyệt nội dung',
        'chatbot học liệu, java, spring boot',
        'mở google, coursera, udemy, github',
        'edurepo, edurepo ai, skydive'
    ];
    if (promptEchoMarkers.filter(m => lowerText.includes(m)).length >= 2) return '';
    if (/^(?:(?:edurepo|skydive|youtube|google|coursera|github)(?:[, .]+|$)){1,6}[.!?]*$/iu.test(text)
            && /(?:edurepo|skydive)/iu.test(text)) return '';
    for (const [pattern, replacement] of VOICE_TECH_CORRECTIONS) {
        text = text.replace(pattern, replacement);
    }
    return text.replace(/\s+/g, ' ').trim();
}

function getSpeechRecognitionClass() {
    return globalThis.SpeechRecognition || globalThis.webkitSpeechRecognition || null;
}

export async function collectVoiceDiagnostics({ statusConfig = null, phase = 'IDLE', provider = 'DISABLED', lastErrorCode = '', lastErrorMessage = '' } = {}) {
    const ua = globalThis.navigator?.userAgent || '';
    const browser = /Edg\//.test(ua) ? 'Microsoft Edge'
        : /Chrome\//.test(ua) ? 'Google Chrome'
        : /Firefox\//.test(ua) ? 'Mozilla Firefox'
        : /Safari\//.test(ua) ? 'Safari' : (ua ? 'Trình duyệt khác' : 'Không xác định');
    const secureContext = globalThis.isSecureContext !== undefined
        ? Boolean(globalThis.isSecureContext)
        : (globalThis.location?.protocol === 'https:' || /^(localhost|127\.0\.0\.1)$/i.test(globalThis.location?.hostname || ''));
    const mediaDevicesSupported = Boolean(globalThis.navigator?.mediaDevices?.getUserMedia);
    const audioWorkletSupported = Boolean((globalThis.AudioContext || globalThis.webkitAudioContext) && globalThis.AudioWorkletNode);
    const analyserSupported = Boolean(globalThis.AudioContext || globalThis.webkitAudioContext);
    const mediaRecorderSupported = Boolean(globalThis.MediaRecorder);
    const speechRecognitionSupported = Boolean(getSpeechRecognitionClass());
    const speechSynthesisSupported = Boolean(globalThis.speechSynthesis && globalThis.SpeechSynthesisUtterance);

    let microphonePermission = 'unsupported';
    if (globalThis.navigator?.permissions?.query) {
        try {
            const perm = await globalThis.navigator.permissions.query({ name: 'microphone' });
            microphonePermission = perm?.state || 'unknown';
        } catch (_) {
            microphonePermission = 'unknown';
        }
    }

    let microphoneCount = null;
    if (globalThis.navigator?.mediaDevices?.enumerateDevices) {
        try {
            const devices = await globalThis.navigator.mediaDevices.enumerateDevices();
            microphoneCount = devices.filter(d => d.kind === 'audioinput').length;
        } catch (_) {
            microphoneCount = null;
        }
    }

    const voices = speechSynthesisSupported ? (globalThis.speechSynthesis.getVoices?.() || []) : [];
    const vietnameseVoiceCount = voices.filter(v => String(v.lang || '').toLowerCase().startsWith('vi')).length;

    return {
        browser,
        secureContext,
        mediaDevicesSupported,
        audioWorkletSupported,
        analyserSupported,
        mediaRecorderSupported,
        speechRecognitionSupported,
        speechSynthesisSupported,
        outputAudioStreamSupported: false,
        microphonePermission,
        microphoneCount,
        voiceCount: voices.length,
        vietnameseVoiceCount,
        vietnameseVoicesAvailable: vietnameseVoiceCount > 0,
        backendEnabled: Boolean(statusConfig?.enabled),
        sttProvider: statusConfig?.stt?.provider || statusConfig?.provider || provider,
        whisperStatus: statusConfig?.whisperStatus || 'UNKNOWN',
        voskStatus: statusConfig?.voskStatus || 'UNKNOWN',
        ttsProvider: statusConfig?.tts?.provider || (speechSynthesisSupported ? 'BROWSER_SPEECH_SYNTHESIS' : 'DISABLED'),
        missingConfig: Array.isArray(statusConfig?.missingConfig) ? statusConfig.missingConfig : [],
        currentState: phase,
        activeProvider: provider,
        lastErrorCode: lastErrorCode || '',
        lastErrorMessage: lastErrorMessage || ''
    };
}

function stateBadgeSvg(iconName) {
    switch (iconName) {
        case 'mic-live':
        case 'mic':
            return '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z"/><path d="M19 10v2a7 7 0 0 1-14 0v-2"/><line x1="12" y1="19" x2="12" y2="22"/></svg>';
        case 'mic-off':
            return '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><line x1="2" y1="2" x2="22" y2="22"/><path d="M18.89 13.23A7.12 7.12 0 0 0 19 12v-2"/><path d="M5 10v2a7 7 0 0 0 12 5"/><path d="M15 9.34V5a3 3 0 0 0-5.68-1.33"/><path d="M9 9v3a3 3 0 0 0 5.12 2.12"/><line x1="12" y1="19" x2="12" y2="22"/></svg>';
        case 'wave':
            return '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true"><path d="M4 10v4"/><path d="M8 7v10"/><path d="M12 4v16"/><path d="M16 7v10"/><path d="M20 10v4"/></svg>';
        case 'search':
            return '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="11" cy="11" r="7"/><line x1="21" y1="21" x2="16.65" y2="16.65"/></svg>';
        case 'brain':
        case 'sparkles':
            return '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m12 3-1.9 5.8a2 2 0 0 1-1.3 1.3L3 12l5.8 1.9a2 2 0 0 1 1.3 1.3L12 21l1.9-5.8a2 2 0 0 1 1.3-1.3L21 12l-5.8-1.9a2 2 0 0 1-1.3-1.3L12 3Z"/></svg>';
        case 'volume':
            return '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"/><path d="M15.54 8.46a5 5 0 0 1 0 7.07"/><path d="M19.07 4.93a10 10 0 0 1 0 14.14"/></svg>';
        case 'pause':
            return '<svg viewBox="0 0 24 24" width="15" height="15" fill="currentColor" aria-hidden="true"><rect x="6" y="5" width="4" height="14" rx="1"/><rect x="14" y="5" width="4" height="14" rx="1"/></svg>';
        case 'shield':
            return '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/></svg>';
        case 'wifi-off':
            return '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><line x1="2" y1="2" x2="22" y2="22"/><path d="M8.5 16.5a5 5 0 0 1 7 0"/><path d="M2 8.82a15 15 0 0 1 4.17-2.65"/><path d="M10.66 5c4.01-.36 8.14.9 11.34 3.76"/><line x1="12" y1="20" x2="12.01" y2="20"/></svg>';
        case 'alert':
            return '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="10"/><line x1="12" y1="8" x2="12" y2="12"/><line x1="12" y1="16" x2="12.01" y2="16"/></svg>';
        default:
            return '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M21 12a9 9 0 1 1-6.219-8.56"/></svg>';
    }
}

export function mountAssistantVoice({
    host,
    openHost,
    trigger,
    textarea,
    form,
    scope,
    autoSubmit = true,
    onAvailabilityChange,
    canSubmit = () => true,
    getLatestAnswer,
    getConversationHistory,
    getPendingImage,
    attachImage,
    removePendingImage,
    cancelActiveRequest
}) {
    if (!host || !textarea || !form) return null;
    const panelId = `assistant-voice-panel-${scope}`;
    if (host.querySelector('[data-voice-panel]') || document.getElementById?.(panelId)) return null;

    if (!document.querySelector('link[data-assistant-voice-style]')) {
        const sheet = document.createElement('link');
        sheet.rel = 'stylesheet';
        sheet.href = '/css/components/assistant-voice.css?v=24.4';
        sheet.dataset.assistantVoiceStyle = '';
        document.head.append(sheet);
    }

    const settings = loadVoiceSettings();
    let neuralReady = false;

    // Dedicated full-screen / large modal Voice Mode root (<section> for clean semantics & test compat)
    const panel = document.createElement('section');
    panel.className = 'assistant-voice-panel edurepo-voice-modal';
    panel.dataset.voicePanel = '';
    panel.dataset.voiceScope = scope || 'workspace';
    panel.dataset.voiceTheme = resolveVoiceTheme(settings.theme);
    panel.dataset.voiceState = 'IDLE';
    panel.setAttribute('role', 'dialog');
    panel.setAttribute('aria-modal', 'true');
    panel.setAttribute('aria-labelledby', `${panelId}-title`);
    panel.hidden = true;
    panel.id = panelId;

    panel.innerHTML = `
    <div class="edurepo-voice-backdrop" data-voice-backdrop aria-hidden="true"></div>
    <div class="edurepo-voice-shell" data-voice-shell>
        <header class="edurepo-voice-header">
            <div class="edurepo-voice-brand">
                <span class="edurepo-voice-brand-mark" aria-hidden="true">
                    <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor">
                        <path d="M12 2L14.4 7.6L20 10L14.4 12.4L12 18L9.6 12.4L4 10L9.6 7.6L12 2Z"/>
                    </svg>
                </span>
                <div class="edurepo-voice-brand-copy">
                    <h2 id="${panelId}-title" class="edurepo-voice-title">EduRepo AI</h2>
                    <span class="edurepo-voice-provider-chip" data-voice-provider aria-live="polite">Đang kiểm tra nhận dạng…</span>
                </div>
                <span class="edurepo-voice-mic-live-badge" data-voice-mic-indicator hidden>
                    <i class="edurepo-voice-live-dot" aria-hidden="true"></i>
                    <span>Micro đang bật</span>
                </span>
            </div>
            <div class="edurepo-voice-header-actions">
                <button type="button" class="edurepo-voice-header-btn" data-voice-transcript-toggle
                        aria-label="Ẩn hội thoại" aria-expanded="true" aria-controls="${panelId}-transcript">Hội thoại</button>
                <button type="button" class="edurepo-voice-header-btn" data-voice-theme-toggle
                        aria-label="Chuyển giao diện Sáng / Tối" title="Chuyển giao diện Sáng / Tối">
                    <svg class="icon-sun" viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41"/></svg>
                    <svg class="icon-moon" viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"/></svg>
                </button>
                <button type="button" class="edurepo-voice-close-btn" data-voice-close
                        aria-label="Đóng chế độ giọng nói" title="Đóng (Esc)">
                    <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true"><path d="M18 6 6 18M6 6l12 12"/></svg>
                </button>
            </div>
        </header>

        <div class="edurepo-voice-body" data-voice-body>
            <div class="edurepo-voice-stage">
                <div class="edurepo-voice-orb-wrap" data-voice-orb-wrap>
                    <canvas class="edurepo-voice-orb-canvas" data-voice-orb-canvas width="360" height="360" aria-hidden="true"></canvas>
                </div>

                <div class="edurepo-voice-visualizer-wrap">
                    <canvas class="edurepo-voice-wave-canvas" data-voice-wave-canvas width="380" height="56" aria-hidden="true"></canvas>
                    <span class="edurepo-voice-visualizer-note" data-voice-visualizer-note hidden></span>
                </div>

                <div class="edurepo-voice-status-block">
                    <div class="edurepo-voice-state-pill" data-voice-state-pill>
                        <span class="edurepo-voice-state-icon" data-voice-state-icon aria-hidden="true"></span>
                        <p class="assistant-voice-status edurepo-voice-status-text" data-voice-status role="status" aria-live="polite">Sẵn sàng</p>
                    </div>
                    <p class="edurepo-voice-status-hint" data-voice-hint id="${panelId}-hint">Nói câu hỏi, mình sẽ tự gửi và đọc câu trả lời cho bạn.</p>
                    <p class="assistant-voice-transcript edurepo-voice-interim" data-voice-transcript aria-live="polite"></p>
                    <label class="edurepo-voice-status-hint"><input type="checkbox" data-voice-follow-up> Tự bật lại mic sau mỗi câu trả lời</label>
                </div>

                <label class="edurepo-voice-review" data-voice-review hidden>
                    <span>Câu hỏi của bạn</span>
                    <textarea data-voice-editor rows="4" maxlength="2000" aria-describedby="${panelId}-hint"></textarea>
                </label>
                <p data-voice-review-message role="status" aria-live="polite" hidden></p>
                <div class="edurepo-voice-context" data-voice-context hidden>
                    <label><input type="checkbox" data-voice-page-context> Dùng nội dung trang EduRepo đang mở</label>
                    <details data-voice-page-details><summary>Xem nội dung trang sẽ gửi</summary><p data-voice-page-preview></p></details>
                    <div class="edurepo-voice-image-actions">
                        <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--ghost" data-voice-attach-image>Thêm ảnh</button>
                        <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--ghost" data-voice-take-photo>Chụp ảnh</button>
                        <input type="file" accept="image/png,image/jpeg,image/webp,image/gif" data-voice-image-input hidden aria-label="Chọn ảnh cho câu hỏi">
                        <input type="file" accept="image/*" capture="environment" data-voice-camera-input hidden aria-label="Chụp ảnh cho câu hỏi">
                    </div>
                    <div data-voice-image-review hidden>
                        <span>Ảnh sẽ gửi cùng câu hỏi</span>
                        <img data-voice-image-preview alt="Ảnh đã đính kèm trong chat">
                        <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--ghost" data-voice-remove-image>Bỏ ảnh</button>
                    </div>
                </div>
                <details class="edurepo-reading" data-voice-reading>
                    <summary>Giọng đọc và tốc độ</summary>
                    <p class="edurepo-reading-disclosure">Giọng Neural do AI tạo. Nội dung câu trả lời được gửi đến OpenAI để đọc và có thể phát sinh chi phí API.</p>
                    <div class="edurepo-reading-options">
                        <label>Kiểu giọng<select data-reading-engine><option value="AUTO">Tự động</option><option value="NEURAL">Neural AI</option><option value="BROWSER">Trình duyệt</option></select></label>
                        <label>Giọng trình duyệt<select data-reading-voice></select></label>
                        <label>Tốc độ<select data-reading-rate>
                            <option value="0.9">0,9×</option>
                            <option value="1">1×</option>
                            <option value="1.1">1,1×</option>
                            <option value="1.3">1,3×</option>
                        </select></label>
                        <label>Giọng Neural<select data-reading-neural-voice><option value="marin">Marin</option><option value="coral">Coral</option><option value="shimmer">Shimmer</option><option value="cedar">Cedar</option></select></label>
                    </div>
                    <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--ghost" data-reading-sample>Nghe thử</button>
                    <span data-reading-message role="status" aria-live="polite"></span>
                </details>
                <p class="edurepo-voice-speech-note" data-voice-speech-note role="status" aria-live="polite" hidden></p>
                <div class="edurepo-voice-contextual-actions" data-voice-contextual>
                    <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--interrupt" data-voice-interrupt hidden>
                        <svg viewBox="0 0 24 24" width="15" height="15" fill="currentColor" aria-hidden="true"><rect x="6" y="6" width="12" height="12" rx="2.5"/></svg>
                        <span data-voice-interrupt-label>Ngắt lời AI</span>
                    </button>
                    <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--ghost" data-voice-finish hidden>Xong</button>
                    <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--primary" data-voice-send hidden>
                        <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M5 12h14"/><path d="m12 5 7 7-7 7"/></svg>
                        <span>Gửi câu hỏi</span>
                    </button>
                    <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--ghost" data-voice-clear-draft hidden>
                        <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 6h18"/><path d="M8 6V4h8v2"/><path d="M19 6l-1 14H6L5 6"/></svg>
                        <span>Xóa nháp</span>
                    </button>
                    <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--ghost" data-voice-speak hidden aria-label="Đọc trả lời" title="Đọc lại câu trả lời gần nhất">
                        <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"/><path d="M15.54 8.46a5 5 0 0 1 0 7.07"/></svg>
                        <span>Đọc trả lời</span>
                    </button>
                    <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--ghost" data-voice-opening hidden>Đọc phần đầu</button>
                </div>

                <div class="edurepo-voice-error-card" data-voice-error-card role="alert" aria-live="assertive" hidden>
                    <div class="edurepo-voice-error-body">
                        <strong class="edurepo-voice-error-title" data-voice-error-title>Không thể thực hiện</strong>
                        <p class="edurepo-voice-error-guidance" data-voice-error-guidance></p>
                    </div>
                    <div class="edurepo-voice-error-actions">
                        <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--primary" data-voice-retry>Thử lại</button>
                        <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--ghost" data-voice-browser-fallback hidden>Dùng nhận dạng trình duyệt</button>
                        <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--ghost" data-voice-type>Nhập bằng bàn phím</button>
                        <a class="edurepo-voice-pill-btn edurepo-voice-pill-btn--primary" data-voice-login-link href="/login" hidden>Đăng nhập lại</a>
                    </div>
                </div>
            </div>
            <aside class="edurepo-voice-transcript-pane" data-voice-transcript-pane id="${panelId}-transcript" aria-label="Hội thoại EduRepo">
                <div class="edurepo-voice-transcript-head">
                    <strong class="edurepo-voice-transcript-label">Hội thoại</strong>
                    <span class="edurepo-voice-transcript-meta" data-voice-transcript-count>0 lượt</span>
                </div>
                <div class="edurepo-voice-transcript-list" data-voice-transcript-list role="log" aria-live="polite" aria-relevant="additions">
                    <p class="edurepo-voice-transcript-empty" data-voice-transcript-empty>Câu hỏi và câu trả lời sẽ xuất hiện ở đây.</p>
                </div>
            </aside>
        </div>

        <footer class="edurepo-voice-dock" role="toolbar" aria-label="Thanh điều khiển hội thoại giọng nói">
            <button type="button" class="edurepo-voice-dock-btn edurepo-voice-dock-btn--mic" data-voice-record
                    aria-label="Bật microphone" title="Bật / tắt microphone" aria-pressed="false">
                <svg class="icon-mic-on" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z"/><path d="M19 10v2a7 7 0 0 1-14 0v-2"/><line x1="12" y1="19" x2="12" y2="22"/></svg>
                <svg class="icon-mic-off" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><line x1="2" y1="2" x2="22" y2="22"/><path d="M18.89 13.23A7.12 7.12 0 0 0 19 12v-2"/><path d="M5 10v2a7 7 0 0 0 12 5"/><path d="M15 9.34V5a3 3 0 0 0-5.68-1.33"/><path d="M9 9v3a3 3 0 0 0 5.12 2.12"/><line x1="12" y1="19" x2="12" y2="22"/></svg>
                <span class="edurepo-voice-dock-label" data-voice-mic-label>Micro</span>
            </button>

            <button type="button" class="edurepo-voice-dock-btn edurepo-voice-dock-btn--end" data-voice-end
                    aria-label="Kết thúc phiên hội thoại" title="Kết thúc phiên hội thoại">
                <svg viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M10.68 13.31a16 16 0 0 0 3.41 2.6l1.27-1.27a2 2 0 0 1 2.11-.45 12.84 12.84 0 0 0 2.81.7 2 2 0 0 1 1.72 2v3a2 2 0 0 1-2.18 2 19.79 19.79 0 0 1-8.63-3.07 19.42 19.42 0 0 1-3.33-2.67"/><path d="M14.5 2.5a19.79 19.79 0 0 0-8.63 3.07 2 2 0 0 0-.72 2.73l1.17 2.04a2 2 0 0 1-.45 2.41L4.6 14"/><line x1="2" y1="2" x2="22" y2="22"/></svg>
                <span class="edurepo-voice-dock-label">Kết thúc</span>
            </button>
        </footer>
    </div>`;

    // Launcher button inside composer (when no external trigger is supplied)
    const open = document.createElement('button');
    open.type = 'button';
    open.className = 'assistant-voice-open';
    open.title = 'Mở Voice Mode EduRepo';
    open.setAttribute('aria-label', 'Mở Voice Mode EduRepo');
    open.setAttribute('aria-controls', panel.id);
    open.setAttribute('aria-expanded', 'false');
    const micSvg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    micSvg.setAttribute('viewBox', '0 0 24 24');
    micSvg.setAttribute('width', '16');
    micSvg.setAttribute('height', '16');
    micSvg.setAttribute('fill', 'none');
    micSvg.setAttribute('stroke', 'currentColor');
    micSvg.setAttribute('stroke-width', '2');
    micSvg.setAttribute('stroke-linecap', 'round');
    micSvg.setAttribute('stroke-linejoin', 'round');
    micSvg.setAttribute('aria-hidden', 'true');
    const micPath1 = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    micPath1.setAttribute('d', 'M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z');
    const micPath2 = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    micPath2.setAttribute('d', 'M19 10v2a7 7 0 0 1-14 0v-2');
    const micLine = document.createElementNS('http://www.w3.org/2000/svg', 'line');
    micLine.setAttribute('x1', '12');
    micLine.setAttribute('y1', '19');
    micLine.setAttribute('x2', '12');
    micLine.setAttribute('y2', '22');
    micSvg.append(micPath1, micPath2, micLine);
    const openLabel = document.createElement('span');
    openLabel.textContent = 'Giọng nói';
    if (openHost || trigger) {
        open.classList.add('assistant-voice-open--icon');
        openLabel.className = 'sr-only';
    }
    open.append(micSvg, openLabel);

    // Portal Voice Mode modal directly to document.body when available so parent overflow/transform never clips it
    if (document.body?.appendChild) {
        document.body.appendChild(panel);
    } else {
        host.insertBefore(panel, form);
    }

    const notice = document.createElement('span');
    notice.className = 'assistant-voice-notice';
    notice.setAttribute('role', 'status');
    notice.setAttribute('aria-live', 'polite');
    notice.hidden = true;
    host.insertBefore(notice, form);

    if (trigger) open.remove();
    else if (openHost) openHost.prepend(open);
    else host.insertBefore(open, form);

    const el = selector => panel.querySelector(selector);
    const backdrop = el('[data-voice-backdrop]');
    const statusEl = el('[data-voice-status]');
    const hintEl = el('[data-voice-hint]');
    const stateIconEl = el('[data-voice-state-icon]');
    const providerLabel = el('[data-voice-provider]');
    const micLiveBadge = el('[data-voice-mic-indicator]');
    const visualizerNote = el('[data-voice-visualizer-note]');
    const transcriptInterim = el('[data-voice-transcript]');
    const orbCanvas = el('[data-voice-orb-canvas]');
    const waveCanvas = el('[data-voice-wave-canvas]');

    const recordBtn = el('[data-voice-record]');
    const micLabel = el('[data-voice-mic-label]');
    const endBtn = el('[data-voice-end]');
    const closeBtn = el('[data-voice-close]');
    const themeToggleBtn = el('[data-voice-theme-toggle]');

    const interruptBtn = el('[data-voice-interrupt]');
    const interruptLabel = el('[data-voice-interrupt-label]');
    const sendBtn = el('[data-voice-send]');
    const clearDraftBtn = el('[data-voice-clear-draft]');
    const speakBtn = el('[data-voice-speak]');
    const openingBtn = el('[data-voice-opening]');

    const review = el('[data-voice-review]');
    const followUp = el('[data-voice-follow-up]');
    let skydiveCommand = null;
    let skydiveInline = null;
    let resumeInlineOnVisible = false;
    const editor = el('[data-voice-editor]');
    const reviewMessage = el('[data-voice-review-message]');
    const contextBox = el('[data-voice-context]');
    const pageContextChoice = el('[data-voice-page-context]');
    const pageContextDetails = el('[data-voice-page-details]');
    const pageContextPreview = el('[data-voice-page-preview]');
    const imageReview = el('[data-voice-image-review]');
    const imagePreview = el('[data-voice-image-preview]');
    const removeImageBtn = el('[data-voice-remove-image]');
    const attachImageBtn = el('[data-voice-attach-image]');
    const takePhotoBtn = el('[data-voice-take-photo]');
    const imageInput = el('[data-voice-image-input]');
    const cameraInput = el('[data-voice-camera-input]');
    const transcriptToggle = el('[data-voice-transcript-toggle]');
    const transcriptPane = el('[data-voice-transcript-pane]');
    const transcriptList = el('[data-voice-transcript-list]');
    const transcriptEmpty = el('[data-voice-transcript-empty]');
    const transcriptCount = el('[data-voice-transcript-count]');
    let pageContext = '';
    const finishBtn = el('[data-voice-finish]');
    const reading = el('[data-voice-reading]');
    const voiceChoice = el('[data-reading-voice]');
    const engineChoice = el('[data-reading-engine]');
    engineChoice.value = settings.ttsEngine;
    const neuralVoiceChoice = el('[data-reading-neural-voice]');
    neuralVoiceChoice.value = settings.neuralVoice;
    const rateChoice = el('[data-reading-rate]');
    const sampleBtn = el('[data-reading-sample]');
    const sampleMessage = el('[data-reading-message]');
    void neuralAvailable().then(ready => {
        neuralReady = ready;
        if (!ready && settings.ttsEngine === 'NEURAL') sampleMessage.textContent = 'Neural AI chưa sẵn sàng. Đang dùng giọng trình duyệt.';
        refreshVoices(false);
    });
    const speechNote = el('[data-voice-speech-note]');
    const errorCard = el('[data-voice-error-card]');
    const errorTitle = el('[data-voice-error-title]');
    const errorGuidance = el('[data-voice-error-guidance]');
    const retryBtn = el('[data-voice-retry]');
    const browserFallbackBtn = el('[data-voice-browser-fallback]');
    const loginLink = el('[data-voice-login-link]');

    function persistSettings() {
        saveVoiceSettings(settings);
    }

    function applyTheme() {
        const resolved = resolveVoiceTheme(settings.theme);
        panel.dataset.voiceTheme = resolved;
        if (themeToggleBtn) {
            themeToggleBtn.setAttribute('aria-label', resolved === 'dark' ? 'Chuyển sang giao diện Sáng' : 'Chuyển sang giao diện Tối');
            themeToggleBtn.title = resolved === 'dark' ? 'Chuyển sang giao diện Sáng' : 'Chuyển sang giao diện Tối';
        }
    }

    // Real-time Orb & Web Audio Visualizer controller
    const visualizer = createVoiceVisualizer({
        orbCanvas,
        waveCanvas,
        onLevel: level => {
            panel.style.setProperty('--voice-level', String(Number(level.toFixed(3))));
        }
    });

    // Runtime state variables
    let provider = 'DISABLED';
    let socket = null;
    let recognition = null;
    let stream = null;
    let monitorStream = null;
    let audioContext = null;
    let worklet = null;
    let recognitionId = null;
    let finalText = '';
    let heardSpeech = false;
    let listeningStartedAt = 0;
    let speechSince = 0;
    let voicedRunMs = 0;
    let lastSpeech = 0;
    let lastSpeechEnergy = 0;
    let noiseFloor = 0.003;
    let maxTimer = null;
    let vadTimer = null;
    let browserSilenceTimer = null;
    let browserStopGuardTimer = null;
    let answerWatchdogTimer = null;
    let finalizeTimer = null;
    let continuousTimer = null;
    let micTestRaf = 0;
    let micTestTimer = null;
    let statusConfig = null;
    let captureIssue = null;
    let sample = null;
    let voiceOptionsKey = null;
    let turnTimes = {};
    let timings = {};
    let connectionTimer = null;
    let statusController = null;
    let previousFocus = null;
    let spokenText = '';
    const awaitingAnswer = () => isWaitingForAnswer(stateManager.state);
    const capturing = () => isPreparing(stateManager.state)
        || ['LISTENING', 'RECORDING', 'TRANSCRIBING'].includes(stateManager.state);
    let launchToken = 0;
    let lastErrorCode = '';
    let lastErrorMessage = '';
    let prevBodyOverflow = '';
    let settingsOpen = false;
    let activeStreamAiRow = null;
    let activeStreamAiText = '';
    const transcriptEntries = [];
    const seenTranscriptKeys = new Set();

    function isModalVisible() {
        return !panel.hidden;
    }

    function isMicStreamLive() {
        const activeTracks = [
            ...(stream?.getAudioTracks?.() || []),
            ...(monitorStream?.getAudioTracks?.() || [])
        ];
        return activeTracks.some(t => t.readyState === 'live' && t.enabled !== false);
    }

    function updateMicIndicator() {
        const live = isMicStreamLive() || Boolean(recognition);
        if (micLiveBadge) micLiveBadge.hidden = !live;
    }

    function activeLanguage() {
        const raw = settings.language || statusConfig?.language || 'vi-VN';
        if (raw === 'auto' && effectiveProvider() !== 'WHISPER_LOCAL') {
            return 'vi-VN';
        }
        return raw;
    }

    function effectiveProvider() {
        return panel.dataset.voiceEngineActive || provider;
    }

    function canUseBrowser() {
        return statusConfig?.enabled !== false && statusConfig?.browserFallbackEnabled === true
            && Boolean(getSpeechRecognitionClass());
    }

    function supportsStreaming() {
        return Boolean(globalThis.WebSocket && globalThis.AudioWorkletNode
            && (globalThis.AudioContext || globalThis.webkitAudioContext));
    }

    function selectProvider() {
        if (!statusConfig || statusConfig.enabled === false) return 'DISABLED';
        if (supportsStreaming()) {
            // Use fast OpenAI cloud STT (gpt-4o-mini-transcribe) exclusively for Skydive inline voice.
            if (skydiveInline && statusConfig.skydiveCloudSttReady) return 'OPENAI_STT';
            if (statusConfig.whisperReady || statusConfig.provider === 'WHISPER_LOCAL') return 'WHISPER_LOCAL';
            if (statusConfig.voskReady || statusConfig.provider === 'VOSK_LOCAL') return 'VOSK_LOCAL';
        }
        return canUseBrowser() ? 'BROWSER_NATIVE' : 'DISABLED';
    }

    function isTtsSupported() {
        return neuralReady || Boolean(globalThis.speechSynthesis && globalThis.SpeechSynthesisUtterance);
    }

    // Live Transcript management (with strict deduplication)
    function makeTranscriptKey(role, text, id = '') {
        if (id) return `${role}#${id}`;
        const norm = String(text || '').trim().replace(/\s+/g, ' ').slice(0, 240);
        return `${role}::${norm}`;
    }

    function isNearBottom(node) {
        if (!node) return true;
        return (node.scrollHeight - node.scrollTop - node.clientHeight) <= 72;
    }

    function updateTranscriptCount() {
        transcriptEmpty.hidden = transcriptEntries.length > 0 || Boolean(activeStreamAiRow);
        transcriptCount.textContent = `${transcriptEntries.length} lượt`;
    }

    function createTranscriptRow(role, value, streaming = false) {
        const row = document.createElement('article');
        row.className = `edurepo-voice-msg edurepo-voice-msg--${role}${streaming ? ' is-streaming' : ''}`;
        const head = document.createElement('div');
        head.className = 'edurepo-voice-msg-head';
        const label = document.createElement('strong');
        label.className = 'edurepo-voice-msg-role';
        label.textContent = role === 'user' ? 'Bạn' : 'EduRepo AI';
        head.append(label);
        const body = document.createElement('p');
        body.className = 'edurepo-voice-msg-text';
        body.textContent = value;
        row.append(head, body);
        if (!streaming) {
            const actions = document.createElement('span');
            actions.className = 'edurepo-voice-msg-actions';
            const copy = document.createElement('button');
            copy.type = 'button';
            copy.className = 'edurepo-voice-msg-btn';
            copy.textContent = 'Sao chép';
            copy.setAttribute('aria-label', `Sao chép lời ${role === 'user' ? 'của bạn' : 'của EduRepo AI'}`);
            copy.addEventListener('click', async () => {
                try {
                    if (!globalThis.navigator?.clipboard?.writeText) throw new Error('Clipboard unavailable');
                    await globalThis.navigator.clipboard.writeText(value);
                    copy.textContent = 'Đã chép';
                } catch (_) {
                    copy.textContent = 'Không chép được';
                }
            });
            actions.append(copy);
            if (role === 'ai') {
                const replay = document.createElement('button');
                replay.type = 'button';
                replay.className = 'edurepo-voice-msg-btn';
                replay.textContent = 'Đọc';
                replay.setAttribute('aria-label', 'Đọc lại câu trả lời này');
                replay.addEventListener('click', () => speak(value, { force: true }));
                actions.append(replay);
            }
            head.append(actions);
        }
        return { row, body };
    }

    function appendTranscriptEntry(role, value, { id = '', dedupe = true } = {}) {
        const text = String(value || '').trim();
        if (!text || !transcriptList) return false;
        const key = makeTranscriptKey(role, text, id);
        const last = transcriptEntries.at(-1);
        if (dedupe && (seenTranscriptKeys.has(key)
                || (last?.role === role && last.text === text))) return false;
        const stickToBottom = isNearBottom(transcriptList);
        const { row } = createTranscriptRow(role, text);
        transcriptList.append(row);
        transcriptEntries.push({ role, text, key, row });
        seenTranscriptKeys.add(key);
        while (transcriptEntries.length > 30) {
            const removed = transcriptEntries.shift();
            seenTranscriptKeys.delete(removed.key);
            removed.row.remove?.();
        }
        updateTranscriptCount();
        if (stickToBottom) transcriptList.scrollTop = transcriptList.scrollHeight;
        return true;
    }

    function updateStreamingAiTranscript(delta) {
        if (!delta || !transcriptList) return;
        const stickToBottom = isNearBottom(transcriptList);
        if (!activeStreamAiRow) {
            activeStreamAiRow = createTranscriptRow('ai', '', true);
            transcriptList.append(activeStreamAiRow.row);
        }
        activeStreamAiText = (activeStreamAiText + delta).slice(0, 20000);
        activeStreamAiRow.body.textContent = activeStreamAiText;
        updateTranscriptCount();
        if (stickToBottom) transcriptList.scrollTop = transcriptList.scrollHeight;
    }

    function clearStreamingAiRow() {
        activeStreamAiRow?.row.remove?.();
        activeStreamAiRow = null;
        activeStreamAiText = '';
        updateTranscriptCount();
    }

    function syncHistoryFromChatbot() {
        if (!transcriptList || typeof getConversationHistory !== 'function') return;
        let history;
        try { history = getConversationHistory(); } catch (_) { return; }
        if (!Array.isArray(history)) return;
        clearStreamingAiRow();
        transcriptEntries.length = 0;
        seenTranscriptKeys.clear();
        transcriptList.replaceChildren?.(transcriptEmpty);
        for (const item of history.slice(-30)) {
            const role = /^(USER|user)$/u.test(String(item?.role || '')) ? 'user' : 'ai';
            appendTranscriptEntry(role, item?.content, { id: String(item?.id || '') });
        }
        updateTranscriptCount();
    }

    // Centralized state machine wiring
    const stateManager = createVoiceStateManager(({ state, meta, message, hint, error, options }) => {
        if (state === 'LISTENING' && turnTimes.opening != null) {
            listeningStartedAt = performance.now();
            timings.openToListenMs = Math.round(listeningStartedAt - turnTimes.opening);
        }
        if (state === 'ERROR' || state === 'DISCONNECTED') {
            lastErrorCode = options.errorCode || state;
            lastErrorMessage = message;
        }
        panel.dataset.voiceState = state;
        panel.dataset.voiceTone = meta.tone;
        skydiveInline?.onState?.({ state, message: error ? error.message : message });
        visualizer.setState(state);

        if (statusEl) statusEl.textContent = error ? meta.label : message;
        if (hintEl) {
            hintEl.hidden = Boolean(error);
            hintEl.textContent = hint;
        }
        if (stateIconEl) stateIconEl.innerHTML = stateBadgeSvg(meta.icon);

        if (notice) {
            notice.textContent = captureIssue ? captureIssue.message + ' ' + captureIssue.guidance : message;
            notice.hidden = !captureIssue || !panel.hidden;
        }
        const reviewing = state === 'REVIEW';
        const readingError = state === 'ERROR' && options.errorCode?.startsWith('TTS_');
        reading.hidden = !isTtsSupported() || (!readingError && !['IDLE', 'REVIEW', 'MUTED', 'SPEAKING'].includes(state));
        sampleBtn.hidden = state === 'SPEAKING';
        if (reading.hidden) reading.open = false;
        review.hidden = !reviewing;
        reviewMessage.hidden = !reviewing || !reviewMessage.textContent;
        contextBox.hidden = !reviewing;
        transcriptInterim.hidden = reviewing;
        finishBtn.hidden = !['LISTENING', 'RECORDING'].includes(state);

        // Honest visualizer caption for Web Speech TTS limitation
        if (visualizerNote) {
            if (state === 'SPEAKING' && !visualizer.hasRealAudioSource()) {
                visualizerNote.textContent = 'Đang phát giọng đọc';
                visualizerNote.hidden = false;
            } else {
                visualizerNote.textContent = '';
                visualizerNote.hidden = true;
            }
        }

        // Control Matrix (single source of truth — zero contradictory controls)
        const matrix = computeVoiceControlMatrix(state, {
            providerAvailable: provider !== 'DISABLED',
            hasDraft: Boolean(editor.value.trim()),
            hasSpokenText: Boolean(spokenText || (typeof getLatestAnswer === 'function' && getLatestAnswer())),
            speakerEnabled: settings.speakerEnabled,
            ttsSupported: isTtsSupported()
        });

        if (recordBtn) {
            recordBtn.hidden = Boolean(captureIssue);
            recordBtn.disabled = matrix.micDisabled;
            recordBtn.setAttribute('aria-busy', String(matrix.micBusy));
            recordBtn.dataset.micActive = String(matrix.micActive);
            recordBtn.dataset.micMuted = String(matrix.micMuted);
            recordBtn.setAttribute('aria-pressed', String(matrix.micActive));
            const label = isPreparing(state) ? 'Hủy kết nối micro'
                : reviewing ? 'Nói lại câu hỏi'
                : matrix.micActive ? 'Tắt microphone'
                : state === 'SPEAKING' || state === 'PAUSED' ? 'Ngắt lời AI và nói'
                : state === 'MUTED' ? 'Bật lại microphone'
                : state === 'ERROR' || state === 'DISCONNECTED' ? 'Thử lại microphone'
                : 'Bật microphone';
            recordBtn.title = label;
            recordBtn.setAttribute('aria-label', label);
            if (micLabel) {
                micLabel.textContent = isPreparing(state) ? 'Hủy' : reviewing ? 'Nói lại' : matrix.micActive ? 'Tắt mic'
                    : matrix.micMuted ? 'Đã tắt mic' : 'Micro';
            }
        }

        if (interruptBtn) {
            interruptBtn.hidden = !matrix.interruptVisible;
            if (interruptLabel) interruptLabel.textContent = matrix.interruptLabel;
        }
        sendBtn.hidden = !reviewing;
        sendBtn.disabled = !matrix.sendVisible;
        clearDraftBtn.hidden = !reviewing;
        if (speakBtn) {
            speakBtn.hidden = matrix.replayDisabled || state === 'SPEAKING' || state === 'PAUSED';
        }
        if (openingBtn) openingBtn.hidden = matrix.replayDisabled || state === 'SPEAKING' || state === 'PAUSED'
            || cleanSpeechText(spokenText).length <= 620;

        // Error card
        if (errorCard) {
            const showErr = Boolean(error);
            errorCard.hidden = !showErr;
            if (showErr) {
                if (errorTitle) errorTitle.textContent = error.message;
                if (errorGuidance) errorGuidance.textContent = error.guidance || errorGuidanceForCode(error.code);
                if (retryBtn) retryBtn.hidden = !error.canRetry || error.requiresLogin;
                const canUseBrowserFallback = error.canFallback && canUseBrowser();
                if (browserFallbackBtn) browserFallbackBtn.hidden = !canUseBrowserFallback;
                if (loginLink) loginLink.hidden = !error.requiresLogin;
            }
        }

        updateMicIndicator();

        // Sync launcher trigger appearance
        const active = capturing();
        for (const button of [open, trigger].filter(Boolean)) {
            button.dataset.voiceActive = active ? 'true' : 'false';
            button.setAttribute('aria-pressed', String(active));
            if (button === trigger && !button.classList?.contains?.('mode-voice')) {
                button.removeAttribute?.('aria-pressed');
                continue;
            }
            const label = ['LISTENING', 'RECORDING'].includes(state) ? 'Đang nghe · mở Voice Mode'
                : active ? 'Voice Mode đang hoạt động' : 'Mở Voice Mode EduRepo';
            button.title = label;
            button.setAttribute('aria-label', label);
        }
    });

    function transition(next, message = '', options = {}) {
        if ((next === 'ERROR' || next === 'DISCONNECTED') && !options.guidance) {
            options = { ...options, guidance: errorGuidanceForCode(options.errorCode) };
        }
        return stateManager.transition(next, message, options);
    }

    function canContinueConversation() {
        const allowBg = Boolean(skydiveInline?.keepListeningInBackground?.());
        return followUp.checked && (!document.hidden || allowBg) && isModalVisible() && provider !== 'DISABLED'
            && stateManager.state === 'IDLE' && !sample && globalThis.navigator?.onLine !== false;
    }

    function continueConversation() {
        clearTimeout(continuousTimer);
        if (canContinueConversation()) {
            continuousTimer = setTimeout(() => {
                const skydiveLive = Boolean(skydiveInline?.isContinuous?.());
                if (canContinueConversation() && (skydiveLive || (canSubmit() && !textarea.value.trim() && !getPendingImage?.()))) {
                    startRecognition();
                }
            }, 420);
        }
    }

    function setCaptureIssue(code) {
        captureIssue = code ? voiceIssue(code) : null;
        open.hidden = Boolean(code);
        onAvailabilityChange?.(!code);
        if (code) {
            transition('ERROR', captureIssue.message, { errorCode: code, canRetry: false });
        }
    }

    function preflight() {
        if (globalThis.isSecureContext !== true) return 'INSECURE_CONTEXT';
        if (typeof globalThis.navigator?.mediaDevices?.getUserMedia !== 'function') return 'MEDIA_DEVICES_UNSUPPORTED';
        if (!supportsStreaming() && !getSpeechRecognitionClass()) return 'SPEECH_RECOGNITION_UNSUPPORTED';
        return null;
    }

    function refreshVoices(loaded = true) {
        const voices = globalThis.speechSynthesis?.getVoices?.() || [];
        const lang = activeLanguage();
        const usingNeural = neuralReady && settings.ttsEngine !== 'BROWSER';
        const missing = (lang === 'auto' || /^vi/i.test(lang))
            && !voices.some(voice => /^vi(?:-|$)/i.test(voice.lang));
        const code = !isTtsSupported() ? 'TTS_UNSUPPORTED'
            : !usingNeural && missing && (voices.length || loaded) ? 'NO_VI_VOICE' : null;
        const speechIssue = code ? voiceIssue(code) : null;
        speechNote.hidden = !speechIssue;
        speechNote.textContent = speechIssue ? speechIssue.message + ' ' + speechIssue.guidance : '';
        const matching = voices.filter(v => v.lang?.toLowerCase().split('-')[0] === (lang === 'auto' ? 'vi' : lang.toLowerCase().split('-')[0]));
        const best = selectSpeechVoice(matching, '', lang).voice;
        const key = JSON.stringify(matching.map(v => [v.voiceURI, v.name]));
        if (key === voiceOptionsKey) return;
        voiceOptionsKey = key;
        const option = (label, value) => {
            const node = document.createElement('option');
            node.value = value;
            node.textContent = label;
            return node;
        };
        voiceChoice.replaceChildren(
            option(best ? 'Tự động · ' + best.name : 'Mặc định của thiết bị', ''),
            ...matching.map(v => option(v.localService ? v.name + ' · trên máy' : v.name, v.voiceURI))
        );
        voiceChoice.value = matching.some(v => v.voiceURI === settings.voiceUri) ? settings.voiceUri : '';
        if (rateChoice.options && !Array.from(rateChoice.options).some(item => Number(item.value) === settings.rate)) {
            rateChoice.append(option(settings.rate.toLocaleString('vi-VN') + '×', String(settings.rate)));
        }
        rateChoice.value = String(settings.rate);
    }

    async function loadStatus() {
        const controller = new AbortController();
        statusController = controller;
        const timer = setTimeout(() => controller.abort(), 12000);
        try {
            const response = await fetch('/api/assistant/voice/status', {
                credentials: 'same-origin', cache: 'no-store', signal: controller.signal
            });
            if (statusController !== controller) return;
            if (response.status === 401 || response.status === 403 || response.redirected) {
                providerLabel.textContent = 'Cần đăng nhập';
                transition('ERROR', 'Phiên đăng nhập đã hết hạn. Hãy đăng nhập lại.', {
                    errorCode: 'SESSION_EXPIRED', requiresLogin: true, canRetry: false
                });
                return;
            }
            if (!response.ok) throw new Error('status');
            const config = await response.json();
            if (statusController !== controller) return;
            statusConfig = config;
            provider = selectProvider();
            if (provider === 'DISABLED') {
                providerLabel.textContent = 'Nhận dạng chưa sẵn sàng';
                if (config.enabled === false) {
                    transition('ERROR', voiceIssue('DISABLED').message, { errorCode: 'DISABLED' });
                } else if (config.whisperReady || config.voskReady || config.provider === 'BROWSER_NATIVE') {
                    setCaptureIssue(config.provider === 'BROWSER_NATIVE' ? 'SPEECH_RECOGNITION_UNSUPPORTED' : 'AUDIO_INIT_FAILED');
                } else {
                    const code = config.whisperStatus || config.voskStatus || 'NOT_LOADED';
                    transition('ERROR', voiceIssue(code).message, { errorCode: code });
                }
                return;
            }
            updateProviderChip();
        } catch {
            if (statusController !== controller) return;
            const offline = globalThis.navigator?.onLine === false;
            const code = offline ? 'OFFLINE' : 'STATUS_FETCH_FAILED';
            providerLabel.textContent = 'Không kết nối được';
            transition(offline ? 'DISCONNECTED' : 'ERROR', voiceIssue(code).message, { errorCode: code });
        } finally {
            clearTimeout(timer);
            if (statusController === controller) statusController = null;
        }
    }

    function updateProviderChip() {
        providerLabel.textContent = 'Trò chuyện bằng giọng nói';
    }

    function releaseAudio({ keepWarm = false } = {}) {
        clearTimeout(connectionTimer);
        clearTimeout(maxTimer);
        maxTimer = null;
        clearInterval(vadTimer);
        vadTimer = null;
        clearTimeout(browserSilenceTimer);
        browserSilenceTimer = null;
        clearTimeout(browserStopGuardTimer);
        browserStopGuardTimer = null;
        clearTimeout(finalizeTimer);
        finalizeTimer = null;
        clearTimeout(continuousTimer);
        continuousTimer = null;
        if (recognition) {
            const activeRec = recognition;
            recognition = null;
            activeRec.onstart = activeRec.onresult = activeRec.onerror = activeRec.onend = null;
            try { activeRec.abort(); } catch (_) {}
        }
        const canKeepWarm = Boolean(
            keepWarm
            && skydiveInline?.isContinuous?.()
            && stream?.getAudioTracks?.().some(t => t.readyState === 'live' && t.enabled !== false)
            && audioContext && audioContext.state !== 'closed'
            && worklet
        );
        if (canKeepWarm) {
            panel.style.setProperty('--voice-level', '0');
            updateMicIndicator();
            return;
        }
        visualizer.detachInputStream();
        if (worklet) {
            try { worklet.port.onmessage = null; worklet.disconnect(); } catch (_) {}
            worklet = null;
        }
        stream?.getTracks?.().forEach(track => { try { track.stop(); } catch (_) {} });
        stream = null;
        monitorStream?.getTracks?.().forEach(track => { try { track.stop(); } catch (_) {} });
        monitorStream = null;
        audioContext?.close?.().catch(() => {});
        audioContext = null;
        panel.style.setProperty('--voice-level', '0');
        updateMicIndicator();
    }

    function closeSocket() {
        if (socket) {
            const activeSock = socket;
            socket = null;
            activeSock.onopen = activeSock.onmessage = activeSock.onerror = activeSock.onclose = null;
            try { activeSock.close(); } catch (_) {}
        }
    }

    function handleAudioLevel(rms) {
        visualizer.pushExternalRms(rms);
        const now = performance.now();
        if (!heardSpeech) {
            // Fast downward tracking so an initial mic click never poisons the noise floor
            const alpha = rms < noiseFloor ? 0.14 : 0.015;
            noiseFloor = Math.min(0.022, noiseFloor * (1 - alpha) + rms * alpha);
        }
        const startThreshold = Math.max(0.0055, noiseFloor * 2.0);
        const sustainThreshold = Math.max(0.0038, noiseFloor * 1.45);
        const isSpeaking = (heardSpeech || speechSince > 0) ? rms > sustainThreshold : rms > startThreshold;
        if (isSpeaking) {
            if (!speechSince) speechSince = now;
            lastSpeechEnergy = now;
            voicedRunMs = now - speechSince;
            if (now - speechSince >= 120) {
                heardSpeech = true;
                if (stateManager.state === 'LISTENING') {
                    transition('RECORDING', 'Đang ghi âm giọng nói của bạn…');
                }
            }
            lastSpeech = now;
        } else if (speechSince && now - lastSpeechEnergy > 220) {
            // Hangover window bridges natural short pauses between Vietnamese syllables
            speechSince = 0;
        }
        if (pauseComplete(now)) {
            stopRecording();
        } else if (!heardSpeech && !skydiveInline?.isContinuous?.() && listeningStartedAt && now - listeningStartedAt > 9000
                && stateManager.state === 'LISTENING') {
            cancelRecording();
            transition('IDLE', 'Không phát hiện giọng nói. Nhấn Micro để nói lại.');
        }
    }

    function buildAudioConstraints() {
        const base = {
            channelCount: 1,
            echoCancellation: true,
            noiseSuppression: true,
            autoGainControl: true
        };
        if (settings.deviceId) {
            base.deviceId = { ideal: settings.deviceId };
        }
        return { audio: base };
    }

    async function beginAudio(activeSock) {
        if (globalThis.isSecureContext === false) {
            const err = new Error('Insecure context');
            err.code = 'INSECURE_CONTEXT';
            throw err;
        }
        if (!globalThis.navigator?.mediaDevices?.getUserMedia) {
            const err = new Error('mediaDevices unavailable');
            err.code = 'MEDIA_DEVICES_UNSUPPORTED';
            throw err;
        }
        const hasWarmAudio = Boolean(
            skydiveInline?.isContinuous?.()
            && stream?.getAudioTracks?.().some(t => t.readyState === 'live' && t.enabled !== false)
            && audioContext && audioContext.state !== 'closed'
            && worklet
        );
        if (hasWarmAudio) {
            transition('REQUESTING_PERMISSION', 'Đang tiếp tục lắng nghe…');
        } else {
            releaseAudio({ keepWarm: false });
            transition('REQUESTING_PERMISSION', 'Đang yêu cầu quyền microphone…');
            const acquired = await globalThis.navigator.mediaDevices.getUserMedia(buildAudioConstraints());
            if (socket !== activeSock || stateManager.state !== 'REQUESTING_PERMISSION') {
                acquired.getTracks().forEach(track => track.stop());
                return;
            }
            stream = acquired;

            const AudioCtx = globalThis.AudioContext || globalThis.webkitAudioContext;
            if (!AudioCtx) throw new Error('AudioContext unavailable');
            audioContext = new AudioCtx();
            if (!audioContext.audioWorklet) throw new Error('AudioWorklet unavailable');
            await audioContext.audioWorklet.addModule('/js/voice-worklet.js?v=2');
            if (socket !== activeSock || !stream) return;

            const source = audioContext.createMediaStreamSource(stream);
            worklet = new AudioWorkletNode(audioContext, 'edurepo-pcm');
            worklet.port.postMessage({ targetRate: statusConfig?.sampleRate || 16000 });
            const silent = audioContext.createGain();
            silent.gain.value = 0;
            source.connect(worklet).connect(silent).connect(audioContext.destination);

            // Connect real AnalyserNode on the exact same AudioContext & MediaStream
            visualizer.attachInputStream(stream, audioContext);

            worklet.port.onmessage = event => {
                if (!['LISTENING', 'RECORDING'].includes(stateManager.state)) return;
                const { pcm, rms } = event.data;
                if (Number.isFinite(rms)) handleAudioLevel(rms);
                if (pcm && socket?.readyState === WebSocket.OPEN) {
                    if (socket.bufferedAmount > 128 * 1024) {
                        serverFailure('AUDIO_BACKPRESSURE');
                    } else {
                        socket.send(pcm);
                    }
                }
            };
        }
        if (audioContext.state !== 'running') {
            const resumePromise = Promise.resolve(audioContext.resume()).catch(() => {});
            if (document.hidden) {
                await Promise.race([resumePromise, new Promise(resolve => setTimeout(resolve, 400))]);
            } else {
                await resumePromise;
            }
        }
        if (socket !== activeSock || !stream) return;
        if (!document.hidden) playVoiceCue('start', settings.soundEffects);
        transition('LISTENING', 'Đang lắng nghe…');
        updateMicIndicator();

        maxTimer = setTimeout(() => {
            if (skydiveInline?.isContinuous?.() && !heardSpeech && isModalVisible()) {
                cancelRecording({ targetState: 'IDLE', message: 'Đang lắng nghe liên tục…', keepWarm: true });
                continueConversation();
            } else {
                stopRecording();
            }
        }, Math.max(10, (statusConfig?.maxRecordingSeconds || 120) - 5) * 1000);
        vadTimer = setInterval(() => {
            if (pauseComplete(performance.now())) stopRecording();
        }, 150);
    }

    function pauseComplete(now) {
        const transcript = transcriptInterim?.textContent || '';
        const silenceBudget = skydiveInline && effectiveProvider() === 'OPENAI_STT' && statusConfig?.skydiveSilenceTimeoutMs
            ? statusConfig.skydiveSilenceTimeoutMs
            : statusConfig?.silenceTimeoutMs;
        return heardSpeech && lastSpeech && ['LISTENING', 'RECORDING'].includes(stateManager.state)
            && now - lastSpeech >= endpointSilenceMs(silenceBudget,
                voicedRunMs >= 1200 && Boolean(transcript.trim()) && !isIncompleteVoiceTurn(transcript));
    }

    function notifyFallbackUsed() {
        const token = document.querySelector('meta[name="csrf-token"]')?.content
            || document.querySelector('[data-assistant-popover]')?.dataset.csrfToken;
        const header = document.querySelector('meta[name="csrf-header"]')?.content
            || document.querySelector('[data-assistant-popover]')?.dataset.csrfHeader || 'X-CSRF-TOKEN';
        if (token) void fetch('/api/assistant/voice/fallback', {
            method: 'POST', credentials: 'same-origin', headers: { [header]: token }
        }).catch(() => {});
    }

    async function attachBrowserMonitorStream(activeRec) {
        if (!globalThis.navigator?.mediaDevices?.getUserMedia || globalThis.isSecureContext === false) return;
        try {
            const mon = await globalThis.navigator.mediaDevices.getUserMedia(buildAudioConstraints());
            if (recognition !== activeRec) {
                mon.getTracks?.().forEach(t => { try { t.stop(); } catch (_) {} });
                return;
            }
            monitorStream = mon;
            visualizer.attachInputStream(mon);
            updateMicIndicator();
        } catch (_) {
            // Optional real-time monitor stream: never block Web Speech if browser denies dual capture
        }
    }

    function beginBrowser() {
        if (!canUseBrowser()) {
            setCaptureIssue('SPEECH_RECOGNITION_UNSUPPORTED');
            return;
        }
        const RecognitionCtor = getSpeechRecognitionClass();
        if (globalThis.isSecureContext === false) {
            transition('ERROR', microphoneErrorMessage({ code: 'INSECURE_CONTEXT' }), {
                errorCode: 'INSECURE_CONTEXT'
            });
            return;
        }
        if (globalThis.navigator?.onLine === false) {
            transition('DISCONNECTED', 'Web Speech của trình duyệt cần kết nối mạng. Hãy kiểm tra mạng hoặc chọn Whisper/Vosk Local.', {
                errorCode: 'OFFLINE'
            });
            return;
        }
        releaseAudio();
        closeSocket();
        notifyFallbackUsed();
        panel.dataset.voiceEngineActive = 'BROWSER_NATIVE';
        const lang = activeLanguage();
        providerLabel.textContent = 'Đã chuyển sang nhận dạng bằng trình duyệt';
        transition('REQUESTING_PERMISSION', 'Đang chờ quyền micro của trình duyệt…');
        let activeRec;
        try { activeRec = new RecognitionCtor(); }
        catch (error) {
            const issue = voiceIssue(error.name || 'SPEECH_RECOGNITION_UNSUPPORTED');
            transition('ERROR', issue.message, { errorCode: issue.code });
            return;
        }
        recognition = activeRec;
        activeRec.lang = lang;
        activeRec.interimResults = true;
        activeRec.continuous = true;
        activeRec.maxAlternatives = 1;

        activeRec.onstart = () => {
            if (recognition !== activeRec) return;
            playVoiceCue('start', settings.soundEffects);
            transition('LISTENING', 'Đang nghe qua trình duyệt. Hãy nói lại câu hỏi.');
            updateMicIndicator();
        };
        let uncertainFinal = false;
        activeRec.onresult = event => {
            if (recognition !== activeRec) return;
            let interim = '';
            let completed = '';
            uncertainFinal = false;
            for (let i = 0; i < event.results.length; i++) {
                if (event.results[i].isFinal) {
                    const result = event.results[i][0];
                    completed += result.transcript + ' ';
                    // Some engines report zero when confidence is unavailable.
                    if (result.confidence > 0 && result.confidence < 0.45) uncertainFinal = true;
                }
                else interim += event.results[i][0].transcript + ' ';
            }
            finalText = normalizeVoiceTranscript(completed);
            const combined = normalizeVoiceTranscript(completed + interim);
            if (transcriptInterim) transcriptInterim.textContent = combined;
            if (combined) {
                if (stateManager.state === 'LISTENING') {
                    transition('RECORDING', 'Đang ghi âm và nhận diện…');
                }
                clearTimeout(browserSilenceTimer);
                const browserSilenceMs = endpointSilenceMs(statusConfig?.silenceTimeoutMs,
                    finalText && !uncertainFinal && !interim.trim() && !isIncompleteVoiceTurn(combined));
                browserSilenceTimer = setTimeout(() => {
                    if (recognition === activeRec) stopRecording();
                }, browserSilenceMs);
            }
        };
        activeRec.onerror = event => {
            if (recognition !== activeRec) return;
            clearTimeout(browserSilenceTimer);
            browserSilenceTimer = null;
            const code = event?.error || 'unknown';
            releaseAudio();
            if (code === 'no-speech') {
                if (skydiveInline?.isContinuous?.() && isModalVisible()) {
                    transition('IDLE', 'Đang lắng nghe liên tục…');
                    continueConversation();
                    return;
                }
                transition('IDLE', browserRecognitionErrorMessage('no-speech'));
                return;
            }
            playVoiceCue('error', settings.soundEffects);
            transition(code === 'network' ? 'DISCONNECTED' : 'ERROR', browserRecognitionErrorMessage(code), {
                errorCode: code,
                guidance: errorGuidanceForCode(code)
            });
        };
        activeRec.onend = () => {
            if (recognition !== activeRec) return;
            clearTimeout(browserSilenceTimer);
            browserSilenceTimer = null;
            clearTimeout(browserStopGuardTimer);
            browserStopGuardTimer = null;
            recognition = null;
            const captured = transcriptInterim?.textContent || finalText || '';
            if (!['ERROR', 'DISCONNECTED', 'IDLE', 'MUTED'].includes(stateManager.state)) {
                finishTranscript(captured, uncertainFinal || !finalText || captured !== finalText);
            }
        };
        try {
            activeRec.start();
        } catch (error) {
            releaseAudio();
            const code = error?.name === 'NotAllowedError' ? 'not-allowed' : (error?.name || 'start-failed');
            transition('ERROR', browserRecognitionErrorMessage(code), {
                errorCode: code,
                guidance: errorGuidanceForCode(code)
            });
            return;
        }
        maxTimer = setTimeout(() => {
            if (skydiveInline?.isContinuous?.() && !(transcriptInterim?.textContent || finalText) && isModalVisible()) {
                cancelRecording({ targetState: 'IDLE', message: 'Đang lắng nghe liên tục…' });
                continueConversation();
            } else {
                stopRecording();
            }
        }, (statusConfig?.maxRecordingSeconds || 120) * 1000);
    }

    function serverFailure(code) {
        releaseAudio();
        closeSocket();
        const eligible = ['WS_ERROR', 'WS_CLOSED', 'NATIVE_UNAVAILABLE', 'RECOGNITION_FAILED',
            'WHISPER_UNAVAILABLE', 'VOICE_BUSY', 'AUDIO_BACKPRESSURE', 'AUDIO_INIT_FAILED', 'TIMEOUT'];
        if (eligible.includes(code) && canUseBrowser() && effectiveProvider() !== 'BROWSER_NATIVE'
                && globalThis.navigator?.onLine !== false && isModalVisible()) {
            finalText = '';
            transcriptInterim.textContent = '';
            beginBrowser();
            return;
        }
        playVoiceCue('error', settings.soundEffects);
        const auth = code === 'SESSION_EXPIRED';
        transition('ERROR', voiceIssue(code).message, {
            errorCode: code, requiresLogin: auth, canRetry: !auth,
            showFallback: code === 'AUDIO_IDLE_TIMEOUT' && canUseBrowser()
        });
    }

    function beginServerStt(serverProvider = 'VOSK_LOCAL') {
        releaseAudio({ keepWarm: Boolean(skydiveInline?.isContinuous?.()) });
        closeSocket();
        if (globalThis.navigator?.onLine === false) {
            transition('DISCONNECTED', 'Mất kết nối mạng tới máy chủ EduRepo.', {
                errorCode: 'OFFLINE',
                guidance: errorGuidanceForCode('OFFLINE')
            });
            return;
        }
        const activeServerProvider = ['OPENAI_STT', 'WHISPER_LOCAL'].includes(serverProvider)
            ? serverProvider
            : 'VOSK_LOCAL';
        panel.dataset.voiceEngineActive = activeServerProvider;
        const lang = activeLanguage();
        updateProviderChip();
        transition('CONNECTING', 'Đang kết nối máy chủ nhận dạng…');

        const scheme = location.protocol === 'https:' ? 'wss:' : 'ws:';
        let activeSock;
        try { activeSock = new WebSocket(`${scheme}//${location.host}/ws/assistant/voice`); }
        catch { serverFailure('WS_ERROR'); return; }
        connectionTimer = setTimeout(() => {
            if (socket === activeSock) serverFailure('TIMEOUT');
        }, 12000);
        socket = activeSock;
        activeSock.binaryType = 'arraybuffer';
        activeSock.onopen = () => {
            if (socket !== activeSock) return;
            activeSock.send(JSON.stringify({
                type: 'START',
                recognitionId,
                provider: activeServerProvider,
                language: lang
            }));
        };
        activeSock.onmessage = async event => {
            if (socket !== activeSock) return;
            let message;
            try { message = JSON.parse(event.data); } catch (_) { return; }
            if (message.recognitionId && message.recognitionId !== recognitionId) return;

            if (message.type === 'RECOGNITION_STARTED') {
                if (stateManager.state !== 'CONNECTING') return;
                clearTimeout(connectionTimer);
                if (message.provider) {
                    panel.dataset.voiceEngineActive = message.provider;
                    updateProviderChip();
                }
                try {
                    await beginAudio(activeSock);
                } catch (error) {
                    if (socket !== activeSock) return;
                    releaseAudio();
                    closeSocket();
                    const microphoneIssue = microphoneErrorMessage(error);
                    playVoiceCue('error', settings.soundEffects);
                    if (microphoneIssue) {
                        const errCode = error.name === 'Error' ? error.code : error.name;
                        transition('ERROR', microphoneIssue, {
                            errorCode: errCode,
                            guidance: errorGuidanceForCode(errCode)
                        });
                    } else {
                        serverFailure('AUDIO_INIT_FAILED');
                    }
                }
            } else if (message.type === 'PARTIAL_TRANSCRIPT') {
                const text = String(message.text || '').trim();
                if (text) {
                    if (transcriptInterim) transcriptInterim.textContent = text;
                    if (stateManager.state === 'LISTENING') {
                        transition('RECORDING', 'Đang ghi âm và nhận diện…');
                    }
                }
            } else if (message.type === 'FINAL_TRANSCRIPT') {
                if (message.provider && message.provider !== effectiveProvider()) {
                    panel.dataset.voiceEngineActive = message.provider;
                    updateProviderChip();
                    providerLabel.textContent += ' (đã chuyển dự phòng)';
                }
                closeSocket();
                if (message.requiresReview && skydiveInline) {
                    if (skydiveInline.isContinuous?.() && isModalVisible()) {
                        releaseAudio({ keepWarm: true });
                        transition('IDLE', 'Đang lắng nghe liên tục…');
                        continueConversation();
                    } else {
                        const inline = skydiveInline;
                        closePanel();
                        inline.onDraft?.('', 'Chưa nghe rõ tiếng nói. Nhấn mic và nói lại gần micro hơn.');
                    }
                } else finishTranscript(message.text || '', Boolean(message.requiresReview));
            } else if (message.type === 'ERROR') {
                serverFailure(message.code || 'ERROR');
            }
        };
        activeSock.onclose = () => {
            if (socket === activeSock) serverFailure('WS_CLOSED');
        };
        activeSock.onerror = () => {
            if (socket === activeSock) serverFailure('WS_ERROR');
        };
    }

    function syncReview() {
        textarea.value = composePageQuestion(editor.value, pageContextChoice.checked ? pageContext : '');
        textarea.dispatchEvent(new Event('input', { bubbles: true }));
        const pendingImage = getPendingImage?.();
        contextBox.hidden = stateManager.state !== 'REVIEW';
        pageContextChoice.disabled = !pageContext;
        attachImageBtn.hidden = typeof attachImage !== 'function';
        takePhotoBtn.hidden = typeof attachImage !== 'function';
        imageReview.hidden = !pendingImage;
        if (pendingImage) imagePreview.src = pendingImage;
        else imagePreview.removeAttribute?.('src');
        pageContextDetails.hidden = !pageContext || !pageContextChoice.checked;
        pageContextDetails.open = !pageContextDetails.hidden;
        pageContextPreview.textContent = pageContextDetails.hidden ? '' : pageContext;
        const label = 'Gửi câu hỏi';
        sendBtn.querySelector('span').textContent = label;
        sendBtn.setAttribute('aria-label', label);
        sendBtn.disabled = !editor.value.trim();
    }

    function finishTranscript(value, partial = false) {
        if (!capturing()) return;
        releaseAudio({ keepWarm: Boolean(skydiveInline?.isContinuous?.()) });
        transition('TRANSCRIBING');
        const text = normalizeVoiceTranscript(value);
        partial ||= isIncompleteVoiceTurn(text);
        finalText = '';
        transcriptInterim.textContent = '';
        const continuous = Boolean(skydiveInline?.isContinuous?.());
        const allowBg = Boolean(skydiveInline?.keepListeningInBackground?.());
        if (!text) {
            if (continuous && isModalVisible()) {
                transition('IDLE', 'Đang lắng nghe liên tục…');
                continueConversation();
                return;
            }
            transition('IDLE', browserRecognitionErrorMessage('no-speech'));
            return;
        }
        if (partial && skydiveInline) {
            if (continuous && isModalVisible()) {
                transition('IDLE', 'Đang lắng nghe liên tục…');
                continueConversation();
                return;
            }
            const inline = skydiveInline;
            closePanel();
            inline.onDraft?.('', 'Chưa nghe rõ trọn câu. Nhấn mic để nói lại.');
            return;
        }
        const reviewed = performance.now();
        if (turnTimes.stop != null) timings.stopToReviewMs = Math.round(reviewed - turnTimes.stop);
        if (lastSpeech && effectiveProvider() !== 'BROWSER_NATIVE') {
            timings.speechEndToReviewMs = Math.round(reviewed - lastSpeech);
        }
        const controlOnly = Boolean(skydiveInline?.isControlOnly?.());
        // Only the Skydive launcher can hand off a complete, visible command (or background command in Admin live mode).
        // Regular voice chat and uncertain transcripts stay in the Q&A flow.
        if (skydiveCommand && !partial && text.length <= 1200 && (!document.hidden || allowBg) && !panel.hidden) {
            const handled = skydiveCommand(text);
            if (handled === 'keep-alive') {
                transition('IDLE', 'Đang thực thi…');
                return;
            }
            if (handled) {
                closePanel();
                return;
            }
        }
        // Ironclad guard: when Skydive is in Control mode, never silently fall through into Chatbot.
        if (controlOnly && skydiveInline) {
            if (continuous && isModalVisible()) {
                transition('IDLE', 'Đang lắng nghe liên tục…');
                continueConversation();
                return;
            }
            const inline = skydiveInline;
            closePanel();
            inline.onDraft?.(text, 'Đang ở chế độ Điều khiển · Chuyển sang Hỏi AI để gửi vào Chatbot.');
            return;
        }
        editor.value = text.slice(0, 2000);
        pageContext = captureEduRepoPage(document);
        pageContextChoice.checked = Boolean(pageContext && /(?:trang (?:này|hiện tại)|nội dung (?:trang|màn hình))/iu.test(editor.value));
        reviewMessage.textContent = '';
        syncReview();
        playVoiceCue('stop', settings.soundEffects);
        const notice = text.length > 2000 ? 'Chỉ giữ 2.000 ký tự đầu. Hãy kiểm tra câu hỏi.'
            : partial ? 'Bản ghi tạm. Hãy kiểm tra trước khi gửi.' : '';
        transition('REVIEW', notice);
        if (autoSubmit && !notice && !document.hidden && !panel.hidden) submitTranscript();
        else if (skydiveInline) {
            const inline = skydiveInline;
            const draft = editor.value;
            closePanel();
            inline.onDraft?.(draft, notice || 'Kiểm tra lời nhận dạng rồi nhấn gửi.');
        } else editor.focus?.();
    }

    function stopRecording() {
        if (!['LISTENING', 'RECORDING'].includes(stateManager.state)) return;
        turnTimes.stop = performance.now();
        if (socket?.readyState === WebSocket.OPEN) {
            const activeEngine = panel.dataset.voiceEngineActive;
            const isWhisper = activeEngine === 'WHISPER_LOCAL';
            const isCloudStt = activeEngine === 'OPENAI_STT';
            releaseAudio({ keepWarm: Boolean(skydiveInline?.isContinuous?.()) });
            transition('TRANSCRIBING', isWhisper && statusConfig?.whisperWarm === false
                ? 'Đang chuẩn bị mô hình Whisper và nhận dạng…' : 'Đang chuyển lời nói thành văn bản…');
            socket.send(JSON.stringify({ type: 'STOP', recognitionId }));
            finalizeTimer = setTimeout(() => {
                if (stateManager.state === 'TRANSCRIBING') {
                    const fallbackText = transcriptInterim?.textContent || '';
                    closeSocket();
                    if (fallbackText) finishTranscript(fallbackText, true);
                    else serverFailure('TIMEOUT');
                }
            }, isWhisper ? 48000 : (isCloudStt ? 15000 : 5000));
        } else if (recognition) {
            const current = recognition;
            transition('TRANSCRIBING');
            clearTimeout(browserSilenceTimer);
            browserStopGuardTimer = setTimeout(() => {
                if (recognition === current) finishTranscript(transcriptInterim.textContent, true);
            }, 1000);
            try { current.stop(); } catch { finishTranscript(transcriptInterim.textContent, true); }
        } else {
            finishTranscript(transcriptInterim.textContent, true);
        }
    }

    function muteMicrophone() {
        if (socket && socket.readyState === WebSocket.OPEN && recognitionId) {
            try { socket.send(JSON.stringify({ type: 'CANCEL', recognitionId })); } catch (_) {}
        }
        releaseAudio();
        closeSocket();
        recognitionId = null;
        playVoiceCue('stop', settings.soundEffects);
        transition('MUTED', 'Đã tắt microphone');
    }

    function cancelRecording({ targetState = 'IDLE', message = 'Đã hủy nhận diện.', keepWarm = false } = {}) {
        if (socket && socket.readyState === WebSocket.OPEN && recognitionId) {
            try { socket.send(JSON.stringify({ type: 'CANCEL', recognitionId })); } catch (_) {}
        }
        releaseAudio({ keepWarm });
        closeSocket();
        recognitionId = null;
        finalText = '';
        if (transcriptInterim) transcriptInterim.textContent = '';
        launchToken++;
        statusController?.abort();
        statusController = null;
        if (stateManager.state !== targetState) {
            transition(targetState, message);
        }
    }

    function armAnswerWatchdog() {
        clearTimeout(answerWatchdogTimer);
        answerWatchdogTimer = setTimeout(() => {
            if (!awaitingAnswer()) return;
            clearStreamingAiRow();
            playVoiceCue('error', settings.soundEffects);
            transition('ERROR', 'Không nhận được phản hồi từ EduRepo AI. Hãy thử nói lại.', {
                errorCode: 'TIMEOUT',
                guidance: errorGuidanceForCode('TIMEOUT'),
                canRetry: true
            });
        // The chat transport allows 155 seconds for retrieval and generation.
        // Give it time to emit its own error instead of dropping a valid late answer.
        }, 160000);
    }

    function clearAnswerWatchdog() {
        clearTimeout(answerWatchdogTimer);
        answerWatchdogTimer = null;
    }

    function submitTranscript() {
        if (stateManager.state !== 'REVIEW' || !editor.value.trim()) return;
        const textToSend = editor.value.trim();
        if (!canSubmit() || globalThis.navigator?.onLine === false) {
            transition('REVIEW', globalThis.navigator?.onLine === false
                ? 'Bạn đang ngoại tuyến. Kết nối lại rồi bấm Gửi câu hỏi.'
                : 'Chưa thể gửi. Kiểm tra cuộc trò chuyện và thử lại.');
            return;
        }
        sample?.stop();
        syncReview();
        // A corrected spoken command can still return to Skydive's preview.
        // Questions with attachments or explicit page context stay in chat.
        if (skydiveCommand && textToSend.length <= 1200 && !isIncompleteVoiceTurn(textToSend)
                && !getPendingImage?.() && !pageContextChoice.checked) {
            const handled = skydiveCommand(textToSend);
            if (handled === 'keep-alive') {
                textarea.value = '';
                textarea.dispatchEvent(new Event('input', { bubbles: true }));
                transition('IDLE', 'Đang thực thi…');
                return;
            }
            if (handled) {
                textarea.value = '';
                textarea.dispatchEvent(new Event('input', { bubbles: true }));
                closePanel();
                return;
            }
        }
        if (textarea.checkValidity?.() === false) return;
        clearStreamingAiRow();
        appendTranscriptEntry('user', textToSend, { dedupe: false });
        turnTimes.submit = performance.now();
        delete timings.submitToFirstTextMs;
        transition('SENDING');
        armAnswerWatchdog();
        if (typeof form.requestSubmit === 'function') form.requestSubmit();
        else form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
        if (stateManager.state === 'SENDING') transition('THINKING');
    }

    function stopSpeaking({ nextState = 'IDLE', message = 'Đã dừng phát âm thanh.' } = {}) {
        clearTimeout(continuousTimer);
        continuousTimer = null;
        cancelSpeech();
        if (nextState && (stateManager.state === 'SPEAKING' || stateManager.state === 'PAUSED')) {
            transition(nextState, message);
        }
    }

    /**
     * Interrupt AI (Section VII):
     * - If AI is speaking/paused: immediately halt TTS, invalidate queued chunks so old speech
     *   never replays, and switch straight into LISTENING so the user can speak right away.
     * - If AI is retrieving/thinking: abort active network request cleanly and return to IDLE.
     */
    function interruptAi({ resumeListening = true } = {}) {
        if (awaitingAnswer()) {
            clearAnswerWatchdog();
            clearStreamingAiRow();
            try { cancelActiveRequest?.(); } catch (_) {}
            transition('IDLE', 'Đã dừng xử lý câu hỏi.');
            if (resumeListening && provider !== 'DISABLED') {
                startRecognition();
            }
            return;
        }
        stopSpeaking({ nextState: null });
        if (resumeListening && provider !== 'DISABLED' && isModalVisible()) {
            startRecognition();
        } else {
            transition('IDLE', 'Đã ngắt lời AI.');
        }
    }

    function playbackOptions() {
        return { language: activeLanguage(), voiceUri: voiceChoice.value, rate: settings.rate, volume: settings.volume };
    }

    function speak(value, { force = false } = {}) {
        if ((!force && !settings.speakerEnabled) || !isTtsSupported()) {
            refreshVoices();
            transition('IDLE', 'Câu trả lời đã có trong cuộc trò chuyện.');
            continueConversation();
            return;
        }
        const candidate = value || spokenText || getLatestAnswer?.();
        if (!candidate) {
            transition('IDLE', 'Chưa có câu trả lời nào để đọc.');
            return;
        }
        if (capturing() || awaitingAnswer() || stateManager.state === 'REVIEW') return;
        stopSpeaking({ nextState: null });
        transition('SPEAKING', 'Đang chuẩn bị giọng đọc…');
        const useNeural = neuralReady && settings.ttsEngine !== 'BROWSER';
        (useNeural ? playNeuralSpeech : playSpeech)(candidate, {
            ...playbackOptions(),
            preferences: playbackOptions,
            neuralVoice: settings.neuralVoice,
            onFallback: fallback => {
                speechNote.hidden = false;
                speechNote.textContent = useNeural ? 'Giọng Neural gặp lỗi. Đã chuyển sang giọng trình duyệt.'
                    : 'Đã chuyển sang giọng trên thiết bị · ' + fallback.name;
            },
            onWait: () => transition('SPEAKING', 'Đang tải giọng đọc…'),
            onStart: (phrase, index, count, fallback) => {
                if (index === 0 && !force && turnTimes.answer != null) {
                    const now = performance.now();
                    timings.answerToAudioMs = Math.round(now - turnTimes.answer);
                    timings.submitToAudioMs = Math.round(now - turnTimes.submit);
                }
                if (index === 0) {
                    refreshVoices(true);
                    transition('SPEAKING', 'Đang đọc câu trả lời…');
                }
                if (fallback) {
                    speechNote.hidden = false;
                    speechNote.textContent = 'Đã chuyển sang giọng trên thiết bị · ' + fallback.name;
                }
                if (visualizerNote) visualizerNote.textContent = 'Đoạn ' + (index + 1) + ' / ' + count;
            },
            onCancel: () => {
                if (stateManager.state === 'SPEAKING') transition('IDLE', 'Đã dừng đọc.');
            },
            onEnd: () => {
                transition('IDLE', 'Đã đọc xong.');
                if (!force) continueConversation();
            },
            onError: code => {
                if (code === 'empty') transition('IDLE', 'Không có nội dung văn bản để đọc.');
                else transition('ERROR', ttsErrorMessage(code), { errorCode: 'TTS_' + code });
            }
        });
    }

    async function startRecognition({ reload = false } = {}) {
        if (panel.hidden || capturing() || awaitingAnswer() || socket || recognition) return;
        stopSpeaking({ nextState: null });
        turnTimes = { opening: performance.now() };
        timings = {};
        const token = ++launchToken;
        transition('CHECKING');
        const issue = preflight();
        if (issue) {
            setCaptureIssue(issue);
            return;
        }
        refreshVoices(false);
        delete panel.dataset.voiceEngineActive;
        if (reload || !statusConfig || provider === 'DISABLED') {
            provider = 'DISABLED';
            statusConfig = null;
            providerLabel.textContent = 'Đang kiểm tra máy chủ…';
            transition('MODEL_LOADING', 'Đang kiểm tra và tải mô hình nhận dạng…');
            await loadStatus();
            if (token !== launchToken || panel.hidden || provider === 'DISABLED') return;
        } else {
            provider = selectProvider();
            if (provider === 'DISABLED') return;
        }
        finalText = '';
        transcriptInterim.textContent = '';
        heardSpeech = false;
        listeningStartedAt = performance.now();
        speechSince = 0;
        lastSpeech = 0;
        voicedRunMs = 0;
        recognitionId = crypto.randomUUID();
        if (provider === 'BROWSER_NATIVE') beginBrowser();
        else beginServerStt(provider);
    }

    function lockBodyScroll() {
        if (!document.body?.style) return;
        if (!panel.dataset.scrollLocked) {
            prevBodyOverflow = document.body.style.overflow || '';
            document.body.style.overflow = 'hidden';
            panel.dataset.scrollLocked = 'true';
        }
    }

    function unlockBodyScroll() {
        if (!document.body?.style) return;
        if (panel.dataset.scrollLocked === 'true') {
            document.body.style.overflow = prevBodyOverflow;
            delete panel.dataset.scrollLocked;
        }
    }

    function openPanel() {
        if (captureIssue) return;
        if (panel.hidden) {
            statusConfig = null;
            previousFocus = document.activeElement;
            panel.hidden = false;
            open.setAttribute('aria-expanded', 'true');
            if (panel.dataset.voiceSurface !== 'skydive') lockBodyScroll();
            if (!skydiveInline) {
                visualizer.start();
                syncHistoryFromChatbot();
                closeBtn?.focus?.();
            }
        }
        if (isPreparing(stateManager.state)) {
            cancelRecording();
            return;
        }
        if (['LISTENING', 'RECORDING'].includes(stateManager.state)) {
            stopRecording();
            return;
        }
        return startRecognition();
    }

    function stopAll() {
        clearAnswerWatchdog();
        clearTimeout(micTestTimer);
        if (micTestRaf && typeof cancelAnimationFrame === 'function') cancelAnimationFrame(micTestRaf);
        micTestRaf = 0;
        cancelRecording({ targetState: 'IDLE', message: 'Sẵn sàng' });
        stopSpeaking({ nextState: 'IDLE', message: 'Sẵn sàng' });
        clearStreamingAiRow();
    }

    function closePanel({ focusKeyboard = false } = {}) {
        const inline = skydiveInline;
        skydiveInline = null;
        resumeInlineOnVisible = false;
        skydiveCommand = null;
        followUp.checked = false;
        const draft = (stateManager.state === 'REVIEW' ? editor.value : transcriptInterim.textContent).trim();
        stopAll();
        visualizer.stop();
        panel.hidden = true;
        panel.style.display = '';
        delete panel.dataset.voiceSurface;
        panel.removeAttribute?.('aria-hidden');
        panel.setAttribute('aria-modal', 'true');
        el('.edurepo-voice-title').textContent = 'EduRepo AI';
        open.setAttribute('aria-expanded', 'false');
        unlockBodyScroll();
        editor.value = '';
        if (captureIssue) setCaptureIssue(captureIssue.code);
        if (!focusKeyboard && previousFocus?.isConnected) previousFocus.focus?.();
        previousFocus = null;
        inline?.onState?.({ state: 'CLOSED', message: '' });
        if (focusKeyboard) {
            if (draft && !textarea.value.trim()) {
                textarea.value = draft;
                textarea.dispatchEvent(new Event('input', { bubbles: true }));
            }
            textarea.focus?.();
        }
    }

    function endSession() {
        if (awaitingAnswer()) {
            try { cancelActiveRequest?.(); } catch (_) {}
        }
        playVoiceCue('stop', settings.soundEffects);
        closePanel({ focusKeyboard: false });
    }

    // Event bindings — Dock controls
    open.addEventListener('click', openPanel);
    closeBtn?.addEventListener('click', () => closePanel({ focusKeyboard: false }));
    backdrop?.addEventListener('click', () => closePanel({ focusKeyboard: false }));
    endBtn?.addEventListener('click', endSession);

    recordBtn?.addEventListener('click', () => {
        const current = stateManager.state;
        if (current === 'LISTENING' || current === 'RECORDING') {
            muteMicrophone();
        } else if (current === 'SPEAKING' || current === 'PAUSED') {
            interruptAi({ resumeListening: true });
        } else if (isPreparing(current)) {
            cancelRecording();
        } else {
            startRecognition();
        }
    });

    themeToggleBtn?.addEventListener('click', () => {
        const currentTheme = resolveVoiceTheme(settings.theme);
        settings.theme = currentTheme === 'dark' ? 'light' : 'dark';
        persistSettings();
        applyTheme();
    });

    function changeReading() {
        sample?.stop();
        settings.ttsEngine = engineChoice.value;
        settings.neuralVoice = neuralVoiceChoice.value;
        settings.voiceUri = voiceChoice.value || '';
        settings.rate = Number(rateChoice.value) || 1;
        persistSettings();
        sampleMessage.textContent = stateManager.state === 'SPEAKING'
            ? 'Áp dụng từ đoạn tiếp theo.' : '';
    }
    voiceChoice.addEventListener('change', changeReading);
    engineChoice.addEventListener('change', changeReading);
    neuralVoiceChoice.addEventListener('change', changeReading);
    rateChoice.addEventListener('change', changeReading);
    sampleBtn.addEventListener('click', () => {
        if (sample) { sample.stop(); return; }
        if (capturing() || awaitingAnswer() || stateManager.state === 'SPEAKING') return;
        const reset = () => {
            sample = null;
            sampleBtn.textContent = 'Nghe thử';
        };
        sampleBtn.textContent = 'Dừng nghe thử';
        sampleMessage.textContent = '';
        sample = (neuralReady && settings.ttsEngine !== 'BROWSER' ? playNeuralSpeech : playSpeech)('Chào bạn. Hôm nay, mình cùng học cách xây dựng một dự án AI nhé!', {
            ...playbackOptions(), onEnd: reset, onCancel: reset,
            onFallback: fallback => { sampleMessage.textContent = neuralReady && settings.ttsEngine !== 'BROWSER'
                ? 'Giọng Neural gặp lỗi. Đang dùng giọng trình duyệt.'
                : 'Đang dùng giọng trên máy · ' + fallback.name; },
            onError: code => { reset(); sampleMessage.textContent = ttsErrorMessage(code); }
        });
    });

    // Contextual action bindings
    interruptBtn?.addEventListener('click', () => interruptAi({ resumeListening: true }));
    finishBtn.addEventListener('click', stopRecording);
    editor.addEventListener('input', () => {
        if (stateManager.state !== 'REVIEW') return;
        syncReview();
    });
    pageContextChoice.addEventListener('change', () => {
        syncReview();
    });
    removeImageBtn.addEventListener('click', () => {
        removePendingImage?.();
        syncReview();
    });
    transcriptToggle.addEventListener('click', () => {
        transcriptPane.hidden = !transcriptPane.hidden;
        const expanded = !transcriptPane.hidden;
        transcriptToggle.setAttribute('aria-expanded', String(expanded));
        transcriptToggle.setAttribute('aria-label', expanded ? 'Ẩn hội thoại' : 'Hiện hội thoại');
    });
    attachImageBtn.addEventListener('click', () => imageInput.click());
    takePhotoBtn.addEventListener('click', () => cameraInput.click());
    for (const picker of [imageInput, cameraInput]) {
        picker.addEventListener('change', () => {
            const file = picker.files?.[0];
            picker.value = '';
            if (!file) return;
            if (!/^image\/(?:png|jpeg|webp|gif)$/iu.test(file.type) || file.size > 10 * 1024 * 1024) {
                reviewMessage.textContent = 'Hãy chọn ảnh PNG, JPEG, WebP hoặc GIF nhỏ hơn 10 MB.';
                reviewMessage.hidden = false;
                return;
            }
            if (attachImage?.(file) === false) {
                reviewMessage.textContent = 'Không thể đính kèm ảnh này. Hãy chọn ảnh khác.';
                reviewMessage.hidden = false;
                return;
            }
            syncReview();
        });
    }
    editor.addEventListener('keydown', event => {
        if (event.key === 'Enter' && (event.ctrlKey || event.metaKey) && !event.isComposing && event.keyCode !== 229) {
            event.preventDefault();
            submitTranscript();
        }
    });
    el('[data-voice-type]').addEventListener('click', () => closePanel({ focusKeyboard: true }));
    sendBtn?.addEventListener('click', submitTranscript);
    clearDraftBtn?.addEventListener('click', () => {
        finalText = '';
        if (transcriptInterim) transcriptInterim.textContent = '';
        editor.value = '';
        syncReview();
        transition('IDLE', 'Sẵn sàng');
    });
    speakBtn?.addEventListener('click', () => {
        if (stateManager.state === 'SPEAKING' || stateManager.state === 'PAUSED') {
            stopSpeaking();
            return;
        }
        speak(spokenText, { force: true });
    });
    openingBtn?.addEventListener('click', () => speak(speechOpening(spokenText), { force: true }));
    retryBtn?.addEventListener('click', () => {
        if (stateManager.error?.code.startsWith('TTS_')) {
            speak(spokenText, { force: true });
        } else if (editor.value.trim()) {
            transition('REVIEW');
            editor.focus?.();
        } else {
            startRecognition({ reload: true });
        }
    });
    browserFallbackBtn?.addEventListener('click', () => {
        if (!canUseBrowser() || captureIssue || !stateManager.error?.canFallback) return;
        transition('CHECKING');
        beginBrowser();
    });

    const onVoiceStage = event => {
        if (event.detail?.scope !== scope) return;
        if (!awaitingAnswer()) return;
        armAnswerWatchdog();
        const mapped = mapBackendStageToVoiceState(event.detail.stage, event.detail.message);
        transition(mapped.state, mapped.message);
    };

    const onVoiceDelta = event => {
        if (event.detail?.scope !== scope) return;
        if (!awaitingAnswer()) return;
        armAnswerWatchdog();
        if (event.detail.delta?.trim()) {
            timings.submitToFirstTextMs ??= Math.round(performance.now() - turnTimes.submit);
        }
        updateStreamingAiTranscript(event.detail.delta || '');
    };

    const onVoiceAnswer = event => {
        if (event.detail?.scope !== scope) return;
        clearAnswerWatchdog();
        const answerText = String(event.detail.text || '');
        const messageId = event.detail.messageId ? String(event.detail.messageId) : '';
        clearStreamingAiRow();
        if (answerText) {
            spokenText = answerText;
            appendTranscriptEntry('ai', answerText, { id: messageId, dedupe: true });
        }
        if (!awaitingAnswer()) return;
        turnTimes.answer = performance.now();
        timings.submitToAnswerMs = Math.round(turnTimes.answer - turnTimes.submit);
        editor.value = '';
        transition('IDLE', 'EduRepo AI đã trả lời.');
        if (settings.autoSpeak && answerText) {
            speak(spokenText);
        } else {
            continueConversation();
        }
    };

    const onVoiceError = event => {
        if (event.detail?.scope !== scope) return;
        clearAnswerWatchdog();
        clearStreamingAiRow();
        if (panel.hidden || (!awaitingAnswer() && !event.detail?.isAuth)) return;
        if (capturing()) cancelRecording();
        const code = event.detail?.code || 'AI_ERROR';
        const isAuth = Boolean(event.detail?.isAuth || code === 'SESSION_EXPIRED' || code === 'HTTP_401');
        const isOffline = Boolean(event.detail?.isOffline || code === 'OFFLINE');
        const msg = String(event.detail?.message || 'Không nhận được phản hồi từ EduRepo AI. Hãy thử lại.');
        playVoiceCue('error', settings.soundEffects);
        transition(isOffline ? 'DISCONNECTED' : 'ERROR', msg, {
            errorCode: code,
            guidance: errorGuidanceForCode(isAuth ? 'SESSION_EXPIRED' : (isOffline ? 'OFFLINE' : code)),
            requiresLogin: isAuth,
            canRetry: !isAuth
        });
    };

    const onVoiceCancelled = event => {
        if (event.detail?.scope !== scope) return;
        clearAnswerWatchdog();
        clearStreamingAiRow();
        if (!awaitingAnswer()) return;
        transition('IDLE', 'Đã dừng tạo câu trả lời.');
    };

    const onVisibilityChange = () => {
        if (document.hidden) {
            if (skydiveInline?.keepListeningInBackground?.()) {
                visualizer.stop();
                return;
            }
            clearTimeout(continuousTimer);
            if (skydiveInline) {
                resumeInlineOnVisible = capturing() && stateManager.state !== 'TRANSCRIBING';
            } else followUp.checked = false;
            visualizer.stop();
            if (capturing() && stateManager.state !== 'TRANSCRIBING') {
                cancelRecording({ targetState: 'IDLE', message: 'Đã tạm ngắt micro khi chuyển tab.' });
            }
        } else if (isModalVisible()) {
            if (skydiveInline) {
                if (resumeInlineOnVisible && stateManager.state === 'IDLE') {
                    resumeInlineOnVisible = false;
                    startRecognition();
                } else if (stateManager.state === 'IDLE') continueConversation();
            } else {
                visualizer.start();
                visualizer.resumeIfVisible();
            }
        }
    };

    const onPageHide = () => {
        cancelRecording({ targetState: 'IDLE', message: 'Sẵn sàng' });
        stopSpeaking({ nextState: null });
        visualizer.dispose();
    };

    const onOffline = () => {
        if (isModalVisible() && (capturing() || awaitingAnswer())) {
            clearAnswerWatchdog();
            cancelRecording();
            transition('DISCONNECTED', 'Mất kết nối mạng trong phiên hội thoại.', {
                errorCode: 'OFFLINE',
                guidance: errorGuidanceForCode('OFFLINE')
            });
        }
    };

    const onOnline = () => {
        if (stateManager.state === 'DISCONNECTED') {
            transition(editor.value.trim() ? 'REVIEW' : 'IDLE', 'Đã khôi phục kết nối mạng.');
        }
    };

    const onKeyDown = event => {
        if (!isModalVisible()) return;
        if (event.key === 'Tab' && panel.dataset.voiceSurface !== 'skydive') {
            const focusable = [...panel.querySelectorAll('button:not(:disabled), textarea, input, summary, select, a[href]')]
                .filter(node => node.getClientRects().length);
            const first = focusable[0], last = focusable.at(-1);
            if (!panel.contains(document.activeElement) || document.activeElement === (event.shiftKey ? first : last)) {
                event.preventDefault();
                (event.shiftKey ? last : first)?.focus();
            }
        }
        if (event.key === 'Escape' && !event.isComposing) {
            closePanel({ focusKeyboard: false });
        }
    };


    document.addEventListener('edurepo:voice-stage', onVoiceStage);
    document.addEventListener('edurepo:voice-delta', onVoiceDelta);
    document.addEventListener('edurepo:voice-answer', onVoiceAnswer);
    document.addEventListener('edurepo:voice-error', onVoiceError);
    document.addEventListener('edurepo:voice-cancelled', onVoiceCancelled);
    document.addEventListener('visibilitychange', onVisibilityChange);
    document.addEventListener('keydown', onKeyDown);
    window.addEventListener('pagehide', onPageHide);
    window.addEventListener('offline', onOffline);
    window.addEventListener('online', onOnline);
    globalThis.speechSynthesis?.addEventListener?.('voiceschanged', refreshVoices);

    applyTheme();
    refreshVoices(false);
    const initialIssue = preflight();
    if (initialIssue) setCaptureIssue(initialIssue);

    function destroy() {
        closePanel({ focusKeyboard: false });
        visualizer.dispose();
        document.removeEventListener?.('edurepo:voice-stage', onVoiceStage);
        document.removeEventListener?.('edurepo:voice-delta', onVoiceDelta);
        document.removeEventListener?.('edurepo:voice-answer', onVoiceAnswer);
        document.removeEventListener?.('edurepo:voice-error', onVoiceError);
        document.removeEventListener?.('edurepo:voice-cancelled', onVoiceCancelled);
        document.removeEventListener?.('visibilitychange', onVisibilityChange);
        document.removeEventListener?.('keydown', onKeyDown);
        window.removeEventListener?.('pagehide', onPageHide);
        window.removeEventListener?.('offline', onOffline);
        window.removeEventListener?.('online', onOnline);
        globalThis.speechSynthesis?.removeEventListener?.('voiceschanged', refreshVoices);
        panel.remove?.();
        notice.remove?.();
        open.remove?.();
    }

    return {
        open: openPanel,
        isVisible: isModalVisible,
        openSkydive(onCommand, inline = {}) {
            if (captureIssue) return captureIssue.message;
            if (isModalVisible()) {
                if (!skydiveInline) return 'Phiên giọng nói đang mở.';
                if (awaitingAnswer()) return 'AI đang trả lời câu trước.';
                skydiveCommand = onCommand;
                skydiveInline = inline;
                resumeInlineOnVisible = false;
                followUp.checked = true;
                startRecognition({ reload: ['ERROR', 'DISCONNECTED'].includes(stateManager.state) });
                return '';
            }
            skydiveCommand = onCommand;
            skydiveInline = inline;
            panel.dataset.voiceSurface = 'skydive';
            panel.style.display = 'none';
            panel.setAttribute('aria-hidden', 'true');
            panel.setAttribute('aria-modal', 'false');
            el('.edurepo-voice-title').textContent = 'EduRepo Skydive';
            transcriptPane.hidden = true;
            transcriptToggle.setAttribute('aria-expanded', 'false');
            transcriptToggle.setAttribute('aria-label', 'Hiện hội thoại');
            followUp.checked = true;
            openPanel();
            return '';
        },
        resumeSkydive() {
            if (!skydiveInline || !isModalVisible()) return false;
            if (capturing() || awaitingAnswer()) return true;
            const needReload = ['ERROR', 'DISCONNECTED'].includes(stateManager.state);
            if (stateManager.state !== 'IDLE') transition('IDLE', 'Đang lắng nghe liên tục…');
            startRecognition({ reload: needReload });
            return true;
        },
        close: () => closePanel({ focusKeyboard: false }),
        stop: stopAll,
        end: endSession,
        interrupt: () => interruptAi({ resumeListening: true }),
        destroy,
        getState: () => stateManager.state,
        diagnostics: async () => ({ ...await collectVoiceDiagnostics({
            statusConfig,
            phase: stateManager.state,
            provider,
            lastErrorCode,
            lastErrorMessage
        }), timings: { ...timings } }),
        isOpen: capturing
    };
}
