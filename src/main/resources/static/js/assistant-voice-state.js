/**
 * EduRepo Voice 2.0 — Centralized State Machine, Settings Persistence & Stage Mapping.
 * Single source of truth for Voice Mode states, control availability, error UX, and preferences.
 * Never stores audio recordings, transcripts, tokens, or sensitive user data in localStorage.
 */

export const VOICE_SETTINGS_KEY = 'edurepo.voice.settings.v2';

export const DEFAULT_VOICE_SETTINGS = Object.freeze({
    language: 'vi-VN',
    engine: 'AUTO',
    deviceId: '',
    voiceUri: '',
    ttsEngine: 'AUTO',
    neuralVoice: 'marin',
    rate: 1.0,
    volume: 1.0,
    captions: true,
    soundEffects: true,
    speakerEnabled: true,
    autoSend: false,
    autoSpeak: true,
    continuous: false,
    theme: 'auto'
});

/**
 * All 13 required Voice Mode states with authoritative Vietnamese labels,
 * icons, color tones, animation modes, and button availability rules.
 */
export const VOICE_STATES = Object.freeze({
    IDLE: Object.freeze({
        id: 'IDLE',
        label: 'Sẵn sàng',
        hint: 'Nhấn micro để bắt đầu trò chuyện bằng giọng nói',
        icon: 'mic',
        tone: 'neutral',
        orbMode: 'breathing',
        isRecording: false,
        isBusy: false,
        isError: false
    }),
    CHECKING: Object.freeze({
        id: 'CHECKING', label: 'Đang kiểm tra micro…', hint: 'Đang kiểm tra khả năng nhận dạng trên thiết bị.',
        icon: 'loader', tone: 'info', orbMode: 'breathing', isBusy: true, isRecording: false, isError: false
    }),
    MODEL_LOADING: Object.freeze({
        id: 'MODEL_LOADING', label: 'Đang tải mô hình nhận dạng…', hint: 'Bạn có thể hủy và nhập bằng bàn phím.',
        icon: 'loader', tone: 'info', orbMode: 'breathing', isBusy: true, isRecording: false, isError: false
    }),
    REVIEW: Object.freeze({
        id: 'REVIEW', label: 'Kiểm tra câu hỏi', hint: 'Sửa nội dung nếu cần, sau đó bấm Gửi câu hỏi.',
        icon: 'mic', tone: 'info', orbMode: 'breathing', isBusy: false, isRecording: false, isError: false
    }),
    SENDING: Object.freeze({
        id: 'SENDING', label: 'Đang gửi câu hỏi…', hint: 'Bạn có thể dừng xử lý bất cứ lúc nào.',
        icon: 'loader', tone: 'info', orbMode: 'breathing', isBusy: true, isRecording: false, isError: false
    }),
    CONNECTING: Object.freeze({
        id: 'CONNECTING',
        label: 'Đang kết nối…',
        hint: 'Đang thiết lập kênh nhận diện giọng nói',
        icon: 'loader',
        tone: 'info',
        orbMode: 'connecting',
        isRecording: true,
        isBusy: true,
        isError: false
    }),
    REQUESTING_PERMISSION: Object.freeze({
        id: 'REQUESTING_PERMISSION',
        label: 'Đang yêu cầu quyền microphone…',
        hint: 'Vui lòng chọn Cho phép (Allow) trên trình duyệt',
        icon: 'shield',
        tone: 'warning',
        orbMode: 'connecting',
        isRecording: true,
        isBusy: true,
        isError: false
    }),
    LISTENING: Object.freeze({
        id: 'LISTENING',
        label: 'Đang lắng nghe…',
        hint: 'Hãy nói câu hỏi của bạn, hệ thống sẽ tự nhận diện',
        icon: 'mic-live',
        tone: 'listening',
        orbMode: 'pulse',
        isRecording: true,
        isBusy: false,
        isError: false
    }),
    RECORDING: Object.freeze({
        id: 'RECORDING',
        label: 'Đang ghi âm…',
        hint: 'Đang thu giọng nói của bạn rõ ràng',
        icon: 'wave',
        tone: 'recording',
        orbMode: 'pulse',
        isRecording: true,
        isBusy: false,
        isError: false
    }),
    TRANSCRIBING: Object.freeze({
        id: 'TRANSCRIBING',
        label: 'Đang nhận diện giọng nói…',
        hint: 'Đang chuyển lời nói thành văn bản',
        icon: 'sparkles',
        tone: 'info',
        orbMode: 'thinking',
        isRecording: false,
        isBusy: true,
        isError: false
    }),
    RETRIEVING: Object.freeze({
        id: 'RETRIEVING',
        label: 'Đang tìm kiếm học liệu…',
        hint: 'Đang tra cứu nguồn tài liệu phù hợp trong EduRepo',
        icon: 'search',
        tone: 'retrieving',
        orbMode: 'thinking',
        isRecording: false,
        isBusy: true,
        isError: false
    }),
    THINKING: Object.freeze({
        id: 'THINKING',
        label: 'Đang xử lý câu hỏi…',
        hint: 'EduRepo AI đang tổng hợp câu trả lời',
        icon: 'brain',
        tone: 'thinking',
        orbMode: 'thinking',
        isRecording: false,
        isBusy: true,
        isError: false
    }),
    SPEAKING: Object.freeze({
        id: 'SPEAKING',
        label: 'AI đang trả lời…',
        hint: 'Nhấn Ngắt lời AI hoặc nút micro để nói tiếp ngay',
        icon: 'volume',
        tone: 'speaking',
        orbMode: 'speaking',
        isRecording: false,
        isBusy: false,
        isError: false
    }),
    MUTED: Object.freeze({
        id: 'MUTED',
        label: 'Đã tắt microphone',
        hint: 'Nhấn nút micro để bật lại và tiếp tục nói',
        icon: 'mic-off',
        tone: 'muted',
        orbMode: 'muted',
        isRecording: false,
        isBusy: false,
        isError: false
    }),
    PAUSED: Object.freeze({
        id: 'PAUSED',
        label: 'Đã tạm dừng',
        hint: 'Nhấn Tiếp tục để nghe nốt câu trả lời hoặc Ngắt lời để hỏi tiếp',
        icon: 'pause',
        tone: 'warning',
        orbMode: 'paused',
        isRecording: false,
        isBusy: false,
        isError: false
    }),
    ERROR: Object.freeze({
        id: 'ERROR',
        label: 'Có lỗi xảy ra',
        hint: 'Vui lòng kiểm tra hướng dẫn bên dưới và thử lại',
        icon: 'alert',
        tone: 'error',
        orbMode: 'error',
        isRecording: false,
        isBusy: false,
        isError: true
    }),
    DISCONNECTED: Object.freeze({
        id: 'DISCONNECTED',
        label: 'Đã ngắt kết nối',
        hint: 'Kiểm tra kết nối mạng hoặc thử kết nối lại',
        icon: 'wifi-off',
        tone: 'error',
        orbMode: 'error',
        isRecording: false,
        isBusy: false,
        isError: true
    })
});

export function isValidVoiceState(stateId) {
    return Boolean(stateId && Object.prototype.hasOwnProperty.call(VOICE_STATES, stateId));
}

export function getVoiceStateMeta(stateId) {
    return VOICE_STATES[stateId] || VOICE_STATES.IDLE;
}

/**
 * Compute exact control states (enabled/disabled/active) for a given Voice Mode state.
 * Prevents contradictory button states across the dock.
 */
export function computeVoiceControlMatrix(stateId, {
    providerAvailable = true,
    hasDraft = false,
    hasSpokenText = false,
    speakerEnabled = true,
    ttsSupported = true
} = {}) {
    const id = isValidVoiceState(stateId) ? stateId : 'IDLE';
    const isMicLive = id === 'LISTENING' || id === 'RECORDING';
    const isConnecting = isPreparing(id);
    const isProcessing = id === 'TRANSCRIBING' || isWaitingForAnswer(id);
    const isSpeaking = id === 'SPEAKING';
    const isPaused = id === 'PAUSED';
    const isError = id === 'ERROR' || id === 'DISCONNECTED';

    return {
        micDisabled: isProcessing || (!providerAvailable && !isMicLive && !isConnecting),
        micActive: isMicLive,
        micMuted: id === 'MUTED',
        micBusy: isConnecting || id === 'TRANSCRIBING',
        speakerDisabled: !ttsSupported,
        speakerMuted: !speakerEnabled,
        pauseDisabled: !(isSpeaking || isPaused),
        pauseIsResume: isPaused,
        interruptVisible: isSpeaking || isPaused || isWaitingForAnswer(id),
        interruptLabel: (isSpeaking || isPaused) ? 'Ngắt lời AI' : 'Dừng xử lý',
        sendVisible: Boolean(hasDraft) && id === 'REVIEW',
        replayDisabled: !ttsSupported || !hasSpokenText || id === 'REVIEW' || isMicLive || isConnecting || isProcessing,
        retryVisible: isError,
        keyboardDisabled: false,
        captionsDisabled: false,
        settingsDisabled: false,
        endDisabled: false
    };
}

/**
 * Maps real backend SSE stage names to authoritative Voice Mode states.
 * Never fabricates retrieval or web-search states without real backend signals.
 */
export function mapBackendStageToVoiceState(stage, rawMessage = '') {
    const normalized = String(stage || '').trim().toUpperCase();
    const message = String(rawMessage || '').trim();
    if (!normalized) {
        return { state: 'THINKING', message: message || VOICE_STATES.THINKING.label };
    }
    if ([
        'RETRIEVING',
        'RETRIEVAL_STARTED',
        'RETRIEVAL_COMPLETED',
        'SEARCHING',
        'VALIDATING',
        'SOURCES_FOUND',
        'MEMORY',
        'MEMORY_LOADED'
    ].includes(normalized)) {
        return {
            state: 'RETRIEVING',
            message: message || VOICE_STATES.RETRIEVING.label
        };
    }
    if (['ROUTING', 'PLANNING', 'SYNTHESIZING', 'GENERATING', 'PENDING'].includes(normalized)) {
        return {
            state: 'THINKING',
            message: message || VOICE_STATES.THINKING.label
        };
    }
    return {
        state: 'THINKING',
        message: message || VOICE_STATES.THINKING.label
    };
}

/**
 * Sanitizes and loads UI voice preferences from localStorage safely.
 */
export function loadVoiceSettings(storage = globalThis.localStorage) {
    const result = { ...DEFAULT_VOICE_SETTINGS };
    if (!storage || typeof storage.getItem !== 'function') return result;
    try {
        const raw = storage.getItem(VOICE_SETTINGS_KEY);
        if (!raw) return result;
        const parsed = JSON.parse(raw);
        if (!parsed || typeof parsed !== 'object') return result;

        if (['vi-VN', 'en-US', 'auto'].includes(parsed.language)) result.language = parsed.language;
        if (['AUTO', 'WHISPER_LOCAL', 'VOSK_LOCAL', 'BROWSER_NATIVE'].includes(parsed.engine)) result.engine = parsed.engine;
        if (typeof parsed.deviceId === 'string' && parsed.deviceId.length <= 256) result.deviceId = parsed.deviceId;
        if (typeof parsed.voiceUri === 'string' && parsed.voiceUri.length <= 256) result.voiceUri = parsed.voiceUri;
        if (['AUTO', 'NEURAL', 'BROWSER'].includes(parsed.ttsEngine)) result.ttsEngine = parsed.ttsEngine;
        if (['marin', 'coral', 'shimmer', 'cedar'].includes(parsed.neuralVoice)) result.neuralVoice = parsed.neuralVoice;

        const rate = Number(parsed.rate);
        if (Number.isFinite(rate) && rate >= 0.7 && rate <= 1.5) result.rate = Math.round(rate * 10) / 10;
        const volume = Number(parsed.volume);
        if (Number.isFinite(volume) && volume >= 0 && volume <= 1) result.volume = Math.round(volume * 10) / 10;

        for (const boolKey of ['captions', 'soundEffects', 'speakerEnabled', 'autoSend', 'autoSpeak', 'continuous']) {
            if (typeof parsed[boolKey] === 'boolean') result[boolKey] = parsed[boolKey];
        }
        if (['auto', 'light', 'dark'].includes(parsed.theme)) result.theme = parsed.theme;
    } catch (_) {
        // Ignore corrupted preference payloads gracefully.
    }
    return result;
}

/**
 * Saves ONLY safe UI preferences to localStorage (never transcripts/audio/secrets).
 */
export function saveVoiceSettings(settings, storage = globalThis.localStorage) {
    if (!storage || typeof storage.setItem !== 'function') return false;
    try {
        const safe = {};
        for (const key of Object.keys(DEFAULT_VOICE_SETTINGS)) {
            if (key in settings) safe[key] = settings[key];
            else safe[key] = DEFAULT_VOICE_SETTINGS[key];
        }
        storage.setItem(VOICE_SETTINGS_KEY, JSON.stringify(safe));
        return true;
    } catch (_) {
        return false;
    }
}

/**
 * Resolves effective theme ('light' | 'dark') based on user preference and OS preference.
 */
export function resolveVoiceTheme(pref = 'auto') {
    if (pref === 'light' || pref === 'dark') return pref;
    try {
        if (globalThis.matchMedia?.('(prefers-color-scheme: dark)').matches) return 'dark';
    } catch (_) { /* ignore */ }
    return 'light';
}

export function isWaitingForAnswer(state) {
    return ['SENDING', 'RETRIEVING', 'THINKING'].includes(state);
}

export function isPreparing(state) {
    return ['CHECKING', 'MODEL_LOADING', 'CONNECTING', 'REQUESTING_PERMISSION'].includes(state);
}

const allowedNext = {
    IDLE: ['CHECKING', 'SPEAKING'],
    CHECKING: ['MODEL_LOADING', 'CONNECTING', 'REQUESTING_PERMISSION'],
    MODEL_LOADING: ['CONNECTING', 'REQUESTING_PERMISSION', 'TRANSCRIBING'],
    CONNECTING: ['REQUESTING_PERMISSION', 'TRANSCRIBING'],
    REQUESTING_PERMISSION: ['LISTENING', 'TRANSCRIBING'],
    LISTENING: ['RECORDING', 'TRANSCRIBING', 'MUTED', 'REQUESTING_PERMISSION'],
    RECORDING: ['TRANSCRIBING', 'MUTED', 'REQUESTING_PERMISSION'],
    TRANSCRIBING: ['REVIEW', 'REQUESTING_PERMISSION'],
    REVIEW: ['CHECKING', 'SENDING'],
    SENDING: ['THINKING', 'RETRIEVING', 'REVIEW'],
    RETRIEVING: ['THINKING', 'REVIEW'],
    THINKING: ['RETRIEVING', 'REVIEW'],
    SPEAKING: ['PAUSED', 'CHECKING'],
    PAUSED: ['SPEAKING', 'CHECKING'],
    MUTED: ['CHECKING', 'SPEAKING'],
    ERROR: ['CHECKING', 'REVIEW', 'SPEAKING'],
    DISCONNECTED: ['CHECKING', 'REVIEW', 'SPEAKING']
};

// Repeated states update live messages. Cancellation and errors can occur at any stage.
export function transition(current, next) {
    if (!isValidVoiceState(current) || !isValidVoiceState(next)) return current;
    if (['IDLE', 'ERROR', 'DISCONNECTED'].includes(next) || allowedNext[current].includes(next)) return next;
    return current;
}

/**
 * Centralized state manager ensuring atomic, non-contradictory transitions.
 */
export function createVoiceStateManager(onTransition) {
    let current = VOICE_STATES.IDLE.id;
    let detailMessage = VOICE_STATES.IDLE.label;
    let detailHint = VOICE_STATES.IDLE.hint;
    let errorInfo = null;

    return {
        get state() { return current; },
        get message() { return detailMessage; },
        get hint() { return detailHint; },
        get error() { return errorInfo; },
        get meta() { return getVoiceStateMeta(current); },
        transition(nextState, customMessage = '', options = {}) {
            const safeState = transition(current, nextState);
            if (safeState !== nextState) return current;
            const meta = getVoiceStateMeta(safeState);
            const prev = current;
            current = safeState;
            detailMessage = String(customMessage || '').trim() || meta.label;
            detailHint = String(options.hint || '').trim() || meta.hint;
            errorInfo = meta.isError ? {
                code: options.errorCode || safeState,
                message: detailMessage,
                guidance: options.guidance || detailHint,
                canRetry: options.canRetry !== false,
                canFallback: Boolean(options.showFallback),
                requiresLogin: Boolean(options.requiresLogin)
            } : null;
            if (typeof onTransition === 'function') {
                onTransition({
                    prev,
                    state: current,
                    meta,
                    message: detailMessage,
                    hint: detailHint,
                    error: errorInfo,
                    options
                });
            }
            return current;
        }
    };
}
