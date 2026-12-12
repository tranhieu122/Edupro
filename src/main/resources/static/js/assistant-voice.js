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
    createVoiceStateManager
} from './assistant-voice-state.js?v=2.0';
import {
    createVoiceVisualizer,
    playVoiceCue
} from './assistant-voice-visualizer.js?v=2.1';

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

function getSpeechRecognitionClass() {
    return globalThis.SpeechRecognition || globalThis.webkitSpeechRecognition || null;
}

export function browserRecognitionErrorMessage(code) {
    switch (code) {
        case 'not-allowed':
            return 'Trình duyệt đã chặn quyền micro. Hãy bấm biểu tượng ổ khóa trên thanh địa chỉ, cho phép micro và thử lại.';
        case 'service-not-allowed':
            return 'Dịch vụ nhận dạng giọng nói của trình duyệt đang bị tắt hoặc bị hạn chế (ví dụ trình duyệt nhúng). Hãy thử Chrome/Edge hoặc dùng Whisper/Vosk Local.';
        case 'audio-capture':
            return 'Không thu được âm thanh từ micro. Hãy kiểm tra thiết bị micro mặc định trên hệ thống và quyền truy cập của trình duyệt.';
        case 'network':
            return 'Dịch vụ nhận dạng của trình duyệt không kết nối được mạng. Hãy kiểm tra kết nối mạng hoặc chuyển sang nhận dạng cục bộ.';
        case 'no-speech':
            return 'Chưa nghe thấy giọng nói. Hãy nói rõ gần micro rồi bấm micro để thử lại.';
        case 'aborted':
            return 'Phiên nhận dạng giọng nói đã bị ngắt. Hãy bấm micro để thử lại.';
        case 'language-not-supported':
            return 'Trình duyệt không hỗ trợ ngôn ngữ đã chọn trên thiết bị này.';
        default:
            return 'Nhận dạng giọng nói trên trình duyệt chưa hoàn tất. Hãy thử lại hoặc chuyển nguồn nhận dạng trong Cài đặt.';
    }
}

export function microphoneErrorMessage(error) {
    if (!error) return null;
    switch (error.name) {
        case 'NotAllowedError':
        case 'PermissionDeniedError':
            return 'Trang chưa được phép dùng micro. Hãy cấp quyền micro cho trình duyệt (và kiểm tra quyền Microphone trong Windows Privacy) rồi thử lại.';
        case 'SecurityError':
            return 'Trình duyệt chặn micro do ngữ cảnh không an toàn (cần HTTPS hoặc http://localhost) hoặc chính sách Permissions-Policy.';
        case 'NotFoundError':
        case 'DevicesNotFoundError':
            return 'Không tìm thấy micro. Hãy cắm hoặc bật thiết bị thu âm mặc định rồi thử lại.';
        case 'NotReadableError':
        case 'TrackStartError':
            return 'Micro đang bị ứng dụng khác chiếm dụng hoặc không khởi động được. Hãy đóng ứng dụng đang dùng micro rồi thử lại.';
        case 'AbortError':
            return 'Yêu cầu khởi động micro bị gián đoạn. Hãy thử bấm micro lại.';
        case 'OverconstrainedError':
            return 'Thiết bị micro đã chọn không tương thích hoặc vừa bị ngắt kết nối. Hãy chọn lại micro mặc định trong Cài đặt.';
        default:
            if (error.code === 'INSECURE_CONTEXT') {
                return 'Micro chỉ hoạt động trên HTTPS hoặc http://localhost. Hãy mở EduRepo bằng localhost hoặc HTTPS.';
            }
            if (error.code === 'MEDIA_DEVICES_UNSUPPORTED') {
                return 'Trình duyệt hiện tại không hỗ trợ truy cập micro (navigator.mediaDevices). Hãy dùng Chrome hoặc Microsoft Edge.';
            }
            return null;
    }
}

export function ttsErrorMessage(code) {
    switch (code) {
        case 'not-allowed':
            return 'Trình duyệt chặn tự động phát âm thanh. Hãy bấm nút "Đọc trả lời" để nghe.';
        case 'audio-busy':
            return 'Thiết bị phát âm thanh đang bận. Hãy thử lại sau giây lát.';
        case 'language-unavailable':
        case 'voice-unavailable':
            return 'Trình duyệt chưa có giọng đọc cho ngôn ngữ này. Hãy chọn giọng đọc khác trong Cài đặt.';
        case 'network':
            return 'Không tải được giọng đọc trực tuyến của trình duyệt. Hãy chọn giọng đọc cục bộ trong Cài đặt.';
        default:
            return 'Không đọc được câu trả lời trên thiết bị này.';
    }
}

export function backendErrorMessage(code) {
    switch (code) {
        case 'USER_BUSY':
            return 'Tài khoản đang có một phiên thu âm khác đang chạy (tab hoặc khung chat khác). Hãy dừng phiên kia rồi thử lại.';
        case 'SESSION_EXPIRED':
            return 'Phiên đăng nhập đã hết hạn. Hãy tải lại trang và đăng nhập lại để dùng Voice.';
        case 'RECORDING_TIMEOUT':
            return 'Đã đạt thời lượng thu âm tối đa. Hãy gửi câu hỏi hoặc bắt đầu lượt mới.';
        case 'AUDIO_IDLE_TIMEOUT':
            return 'Không nhận được dữ liệu âm thanh từ micro trong thời gian chờ. Hãy kiểm tra micro và thử lại.';
        case 'AUDIO_BACKPRESSURE':
            return 'Máy chủ đang xử lý âm thanh hơi chậm. Hãy thử lại hoặc chuyển sang nhận dạng trình duyệt.';
        case 'AUDIO_RATE_LIMIT':
            return 'Tốc độ gửi dữ liệu âm thanh vượt mức cho phép. Hãy thử lại sau giây lát.';
        case 'VOICE_BUSY':
            return 'Máy chủ nhận dạng giọng nói đang bận. Hãy thử lại sau giây lát hoặc chuyển sang nhận dạng trình duyệt.';
        case 'WHISPER_UNAVAILABLE':
            return 'Whisper Local tạm thời chưa sẵn sàng. Bạn có thể chuyển sang Vosk Local hoặc nhận dạng trình duyệt.';
        case 'NATIVE_UNAVAILABLE':
        case 'RECOGNITION_FAILED':
            return 'Bộ nhận dạng cục bộ tạm thời chưa xử lý được âm thanh. Bạn có thể thử lại hoặc chuyển sang nhận dạng trình duyệt.';
        case 'ALREADY_RECORDING':
            return 'Phiên thu âm đang chạy. Hãy dừng lượt hiện tại trước khi bắt đầu lượt mới.';
        default:
            return 'Nhận dạng giọng nói chưa hoàn tất. Hãy kiểm tra micro hoặc thử lại.';
    }
}

export function errorGuidanceForCode(code) {
    switch (code) {
        case 'NotAllowedError':
        case 'PermissionDeniedError':
        case 'not-allowed':
            return 'Mở biểu tượng ổ khóa trên thanh địa chỉ → Quyền trang web → Bật Micro, sau đó nhấn Thử lại.';
        case 'NotFoundError':
        case 'DevicesNotFoundError':
        case 'audio-capture':
            return 'Kiểm tra tai nghe/micro đã cắm chắc và được chọn làm thiết bị đầu vào mặc định trong hệ điều hành.';
        case 'NotReadableError':
        case 'TrackStartError':
            return 'Đóng các ứng dụng họp trực tuyến hoặc ghi âm khác (Zoom, Teams, Discord, OBS) rồi thử lại.';
        case 'SESSION_EXPIRED':
        case 'HTTP_401':
        case 'HTTP_403':
            return 'Phiên đăng nhập không còn hiệu lực. Vui lòng đăng nhập lại để tiếp tục hỏi đáp cùng EduRepo AI.';
        case 'OFFLINE':
        case 'network':
        case 'WS_CLOSED':
        case 'WS_ERROR':
            return 'Kiểm tra kết nối Wi-Fi/mạng của bạn. Bạn cũng có thể chuyển sang nhận dạng trình duyệt hoặc nhập bằng bàn phím.';
        case 'TIMEOUT':
        case 'HTTP_504':
            return 'Hệ thống AI phản hồi chậm hơn dự kiến. Bạn có thể nhấn Thử lại hoặc rút gọn câu hỏi.';
        case 'INSECURE_CONTEXT':
            return 'Truy cập EduRepo qua https:// hoặc http://localhost để trình duyệt cho phép truy cập micro.';
        default:
            return 'Nhấn Thử lại, kiểm tra micro trong Cài đặt giọng nói, hoặc chuyển sang nhập bằng bàn phím.';
    }
}

export function cleanSpeechText(value) {
    return String(value || '')
        .replace(/```[\s\S]*?```/g, ' ')
        .replace(/<[^>]+>/g, ' ')
        .replace(/\[([^\]]+)\]\(https?:\/\/[^)]+\)/g, '$1')
        .replace(/https?:\/\/\S+/g, ' ')
        .replace(/\[\d+(?:,\s*\d+)*\]/g, ' ')
        .replace(/[`*_#>|~]/g, ' ')
        .replace(/\s+/g, ' ')
        .trim()
        .slice(0, 5000);
}

export function splitSpeechChunks(text, maxLength = 180) {
    const cleaned = cleanSpeechText(text);
    if (!cleaned) return [];
    const sentences = cleaned.match(/[^.!?;:\n]+[.!?;:]?/g)?.map(part => part.trim()).filter(Boolean) || [cleaned];
    const chunks = [];
    for (const sentence of sentences) {
        if (sentence.length <= maxLength) {
            chunks.push(sentence);
            continue;
        }
        const clauses = sentence.split(/(?<=,|،)\s+/);
        let current = '';
        for (const clause of clauses) {
            if (!clause) continue;
            if ((current ? `${current} ${clause}` : clause).length <= maxLength) {
                current = current ? `${current} ${clause}` : clause;
                continue;
            }
            if (current) {
                chunks.push(current);
                current = '';
            }
            if (clause.length <= maxLength) {
                current = clause;
            } else {
                const words = clause.split(/\s+/);
                for (const word of words) {
                    if ((current ? `${current} ${word}` : word).length <= maxLength) {
                        current = current ? `${current} ${word}` : word;
                    } else {
                        if (current) chunks.push(current);
                        current = word;
                    }
                }
            }
        }
        if (current) chunks.push(current);
    }
    return chunks;
}

export function selectSpeechVoice(voices, preferredUri = '', language = 'vi-VN') {
    const list = Array.isArray(voices) ? voices : [];
    const langLower = String(language === 'auto' ? 'vi-VN' : (language || 'vi-VN')).toLowerCase();
    const langPrefix = langLower.split('-')[0];
    if (preferredUri) {
        const chosen = list.find(voice => voice.voiceURI === preferredUri);
        if (chosen) return { voice: chosen, hasLanguageVoice: true };
    }
    const matching = list.filter(voice => String(voice.lang || '').toLowerCase().startsWith(langPrefix));
    if (!matching.length) return { voice: null, hasLanguageVoice: false };
    const preferred = matching.find(voice => String(voice.lang || '').toLowerCase() === langLower && /google|microsoft|natural|online/i.test(voice.name || ''))
        || matching.find(voice => String(voice.lang || '').toLowerCase() === langLower)
        || matching[0];
    return { voice: preferred, hasLanguageVoice: true };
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
    getLatestAnswer,
    getConversationHistory,
    cancelActiveRequest
}) {
    if (!host || !textarea || !form) return null;
    const panelId = `assistant-voice-panel-${scope}`;
    if (host.querySelector('[data-voice-panel]') || document.getElementById?.(panelId)) return null;

    if (!document.querySelector('link[data-assistant-voice-style]')) {
        const sheet = document.createElement('link');
        sheet.rel = 'stylesheet';
        sheet.href = '/css/components/assistant-voice.css?v=21.0';
        sheet.dataset.assistantVoiceStyle = '';
        document.head.append(sheet);
    }

    const settings = loadVoiceSettings();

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
                    <h2 id="${panelId}-title" class="edurepo-voice-title">EduRepo Voice</h2>
                    <span class="edurepo-voice-provider-chip" data-voice-provider>Đang kiểm tra nhận dạng…</span>
                </div>
                <span class="edurepo-voice-mic-live-badge" data-voice-mic-indicator hidden>
                    <i class="edurepo-voice-live-dot" aria-hidden="true"></i>
                    <span>Micro đang bật</span>
                </span>
            </div>
            <div class="edurepo-voice-header-actions">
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
                    <p class="edurepo-voice-status-hint" data-voice-hint>Nhấn micro để bắt đầu trò chuyện bằng giọng nói</p>
                </div>

                <div class="edurepo-voice-contextual-actions" data-voice-contextual>
                    <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--interrupt" data-voice-interrupt hidden>
                        <svg viewBox="0 0 24 24" width="15" height="15" fill="currentColor" aria-hidden="true"><rect x="6" y="6" width="12" height="12" rx="2.5"/></svg>
                        <span data-voice-interrupt-label>Ngắt lời AI</span>
                    </button>
                    <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--stop" data-voice-stop hidden>
                        <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="20 6 9 17 4 12"/></svg>
                        <span>Xong câu hỏi</span>
                    </button>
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
                </div>

                <div class="edurepo-voice-error-card" data-voice-error-card role="alert" hidden>
                    <div class="edurepo-voice-error-body">
                        <strong class="edurepo-voice-error-title" data-voice-error-title>Không thể thực hiện</strong>
                        <p class="edurepo-voice-error-guidance" data-voice-error-guidance></p>
                    </div>
                    <div class="edurepo-voice-error-actions">
                        <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--primary" data-voice-retry>Thử lại</button>
                        <button type="button" class="edurepo-voice-pill-btn edurepo-voice-pill-btn--ghost" data-voice-browser-fallback hidden>Dùng nhận dạng trình duyệt</button>
                        <a class="edurepo-voice-pill-btn edurepo-voice-pill-btn--primary" data-voice-login-link href="/login" hidden>Đăng nhập lại</a>
                    </div>
                </div>
            </div>

            <aside class="edurepo-voice-transcript-pane" data-voice-transcript-pane aria-label="Phụ đề hội thoại">
                <div class="edurepo-voice-transcript-head">
                    <span class="edurepo-voice-transcript-label">Phụ đề trực tiếp</span>
                    <span class="edurepo-voice-transcript-meta" data-voice-transcript-meta>Đồng bộ Chatbot</span>
                </div>
                <div class="edurepo-voice-transcript-list" data-voice-transcript-list role="log" aria-live="polite" aria-relevant="additions text"></div>
                <p class="assistant-voice-transcript edurepo-voice-interim" data-voice-transcript aria-live="polite"></p>
            </aside>
        </div>

        <div class="edurepo-voice-settings-drawer" data-voice-settings-drawer hidden role="region" aria-label="Cài đặt giọng nói">
            <div class="edurepo-voice-settings-head">
                <h3>Cài đặt giọng nói</h3>
                <button type="button" class="edurepo-voice-settings-done" data-voice-settings-done>Xong</button>
            </div>
            <div class="edurepo-voice-settings-grid">
                <label class="edurepo-voice-field">
                    <span>Ngôn ngữ nhận diện</span>
                    <select data-voice-lang aria-label="Ngôn ngữ nhận diện">
                        <option value="vi-VN">Tiếng Việt (vi-VN)</option>
                        <option value="en-US">English (en-US)</option>
                        <option value="auto">Tự động (Whisper Local)</option>
                    </select>
                </label>
                <label class="edurepo-voice-field">
                    <span>Nguồn nhận diện</span>
                    <select data-voice-engine aria-label="Nguồn nhận diện">
                        <option value="AUTO">Tự động (ưu tiên Whisper)</option>
                        <option value="WHISPER_LOCAL">Whisper Local (offline)</option>
                        <option value="VOSK_LOCAL">Vosk Local (offline nhẹ)</option>
                        <option value="BROWSER_NATIVE">Trình duyệt (Web Speech)</option>
                    </select>
                </label>
                <label class="edurepo-voice-field">
                    <span>Microphone đầu vào</span>
                    <select data-voice-mic-device aria-label="Lựa chọn microphone">
                        <option value="">Micro mặc định hệ thống</option>
                    </select>
                </label>
                <label class="edurepo-voice-field">
                    <span>Giọng đọc AI</span>
                    <select data-voice-voice aria-label="Lựa chọn giọng đọc">
                        <option value="">Giọng đọc mặc định</option>
                    </select>
                </label>
                <label class="edurepo-voice-field">
                    <span>Tốc độ đọc <strong data-voice-rate-val>1.0x</strong></span>
                    <input type="range" data-voice-rate min="0.7" max="1.5" step="0.1" value="1">
                </label>
                <label class="edurepo-voice-field">
                    <span>Âm lượng <strong data-voice-volume-val>100%</strong></span>
                    <input type="range" data-voice-volume min="0" max="1" step="0.1" value="1">
                </label>
                <label class="edurepo-voice-field">
                    <span>Giao diện Voice Mode</span>
                    <select data-voice-theme aria-label="Giao diện Voice Mode">
                        <option value="auto">Tự động theo hệ thống</option>
                        <option value="light">Sáng (Light Mode)</option>
                        <option value="dark">Tối (Dark Mode)</option>
                    </select>
                </label>
                <div class="edurepo-voice-toggles">
                    <label class="edurepo-voice-check"><input type="checkbox" data-voice-captions checked> <span>Hiển thị phụ đề hội thoại</span></label>
                    <label class="edurepo-voice-check"><input type="checkbox" data-voice-sound-effects checked> <span>Hiệu ứng âm thanh phản hồi</span></label>
                    <label class="edurepo-voice-check"><input type="checkbox" data-voice-auto-speak checked> <span>Tự động đọc câu trả lời AI</span></label>
                    <label class="edurepo-voice-check"><input type="checkbox" data-voice-auto-send> <span>Tự động gửi ngay sau khi nói xong</span></label>
                    <label class="edurepo-voice-check"><input type="checkbox" data-voice-continuous> <span>Tự lắng nghe tiếp sau khi AI đọc xong</span></label>
                </div>
            </div>
            <div class="edurepo-voice-diag-bar">
                <button type="button" class="edurepo-voice-diag-btn" data-voice-test-mic>Kiểm tra microphone</button>
                <button type="button" class="edurepo-voice-diag-btn" data-voice-test-tts>Nghe thử giọng đọc</button>
            </div>
            <div class="edurepo-voice-mic-meter" data-voice-mic-meter hidden>
                <div class="edurepo-voice-mic-meter-track"><div class="edurepo-voice-mic-meter-fill" data-voice-mic-meter-fill></div></div>
            </div>
            <p class="assistant-voice-diag-output edurepo-voice-diag-output" data-voice-diag-output hidden></p>
            <p class="edurepo-voice-limit-note">Lưu ý: Giọng đọc sử dụng Web Speech Synthesis của trình duyệt (không cung cấp luồng sóng âm đầu ra, nên hiệu ứng khi AI nói là chỉ báo trạng thái). Bản ghi âm không được lưu vào bộ nhớ cục bộ.</p>
        </div>

        <footer class="edurepo-voice-dock" role="toolbar" aria-label="Thanh điều khiển hội thoại giọng nói">
            <button type="button" class="edurepo-voice-dock-btn edurepo-voice-dock-btn--mic" data-voice-record
                    aria-label="Bật microphone" title="Bật / tắt microphone" aria-pressed="false">
                <svg class="icon-mic-on" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z"/><path d="M19 10v2a7 7 0 0 1-14 0v-2"/><line x1="12" y1="19" x2="12" y2="22"/></svg>
                <svg class="icon-mic-off" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><line x1="2" y1="2" x2="22" y2="22"/><path d="M18.89 13.23A7.12 7.12 0 0 0 19 12v-2"/><path d="M5 10v2a7 7 0 0 0 12 5"/><path d="M15 9.34V5a3 3 0 0 0-5.68-1.33"/><path d="M9 9v3a3 3 0 0 0 5.12 2.12"/><line x1="12" y1="19" x2="12" y2="22"/></svg>
                <span class="edurepo-voice-dock-label" data-voice-mic-label>Micro</span>
            </button>

            <button type="button" class="edurepo-voice-dock-btn" data-voice-speaker-toggle
                    aria-label="Tắt âm thanh AI" title="Bật / tắt âm thanh AI" aria-pressed="true">
                <svg class="icon-vol-on" viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"/><path d="M15.54 8.46a5 5 0 0 1 0 7.07"/><path d="M19.07 4.93a10 10 0 0 1 0 14.14"/></svg>
                <svg class="icon-vol-off" viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"/><line x1="22" y1="9" x2="16" y2="15"/><line x1="16" y1="9" x2="22" y2="15"/></svg>
                <span class="edurepo-voice-dock-label">Loa AI</span>
            </button>

            <button type="button" class="edurepo-voice-dock-btn" data-voice-pause disabled
                    aria-label="Tạm dừng phát âm thanh" title="Tạm dừng / tiếp tục phát âm thanh">
                <svg class="icon-pause" viewBox="0 0 24 24" width="18" height="18" fill="currentColor" aria-hidden="true"><rect x="6" y="5" width="4" height="14" rx="1.2"/><rect x="14" y="5" width="4" height="14" rx="1.2"/></svg>
                <svg class="icon-play" viewBox="0 0 24 24" width="18" height="18" fill="currentColor" aria-hidden="true"><polygon points="7 4 20 12 7 20 7 4"/></svg>
                <span class="edurepo-voice-dock-label" data-voice-pause-label>Tạm dừng</span>
            </button>

            <button type="button" class="edurepo-voice-dock-btn" data-voice-keyboard
                    aria-label="Chuyển sang nhập bằng bàn phím" title="Chuyển sang nhập bằng bàn phím">
                <svg viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="2" y="5" width="20" height="14" rx="2.5"/><path d="M6 9h.01M10 9h.01M14 9h.01M18 9h.01M6 13h.01M10 13h.01M14 13h.01M18 13h.01M8 16h8"/></svg>
                <span class="edurepo-voice-dock-label">Bàn phím</span>
            </button>

            <button type="button" class="edurepo-voice-dock-btn" data-voice-captions-toggle
                    aria-label="Ẩn phụ đề" title="Hiển thị hoặc ẩn phụ đề" aria-pressed="true">
                <svg viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="2" y="5" width="20" height="14" rx="2.5"/><path d="M7 11h4M7 15h6M15 11h2M15 15h2"/></svg>
                <span class="edurepo-voice-dock-label">Phụ đề</span>
            </button>

            <button type="button" class="edurepo-voice-dock-btn" data-voice-settings-toggle
                    aria-label="Cài đặt giọng nói" title="Cài đặt giọng nói" aria-expanded="false">
                <svg viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1Z"/></svg>
                <span class="edurepo-voice-dock-label">Cài đặt</span>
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
    const transcriptPane = el('[data-voice-transcript-pane]');
    const transcriptList = el('[data-voice-transcript-list]');
    const orbCanvas = el('[data-voice-orb-canvas]');
    const waveCanvas = el('[data-voice-wave-canvas]');

    const recordBtn = el('[data-voice-record]');
    const micLabel = el('[data-voice-mic-label]');
    const speakerBtn = el('[data-voice-speaker-toggle]');
    const pauseBtn = el('[data-voice-pause]');
    const pauseLabel = el('[data-voice-pause-label]');
    const keyboardBtn = el('[data-voice-keyboard]');
    const captionsBtn = el('[data-voice-captions-toggle]');
    const settingsBtn = el('[data-voice-settings-toggle]');
    const endBtn = el('[data-voice-end]');
    const closeBtn = el('[data-voice-close]');
    const themeToggleBtn = el('[data-voice-theme-toggle]');

    const interruptBtn = el('[data-voice-interrupt]');
    const interruptLabel = el('[data-voice-interrupt-label]');
    const stopBtn = el('[data-voice-stop]');
    const sendBtn = el('[data-voice-send]');
    const clearDraftBtn = el('[data-voice-clear-draft]');
    const speakBtn = el('[data-voice-speak]');

    const errorCard = el('[data-voice-error-card]');
    const errorTitle = el('[data-voice-error-title]');
    const errorGuidance = el('[data-voice-error-guidance]');
    const retryBtn = el('[data-voice-retry]');
    const browserFallbackBtn = el('[data-voice-browser-fallback]');
    const loginLink = el('[data-voice-login-link]');

    const settingsDrawer = el('[data-voice-settings-drawer]');
    const settingsDoneBtn = el('[data-voice-settings-done]');
    const langSelect = el('[data-voice-lang]');
    const engineSelect = el('[data-voice-engine]');
    const micDeviceSelect = el('[data-voice-mic-device]');
    const voiceSelect = el('[data-voice-voice]');
    const rateInput = el('[data-voice-rate]');
    const rateVal = el('[data-voice-rate-val]');
    const volumeInput = el('[data-voice-volume]');
    const volumeVal = el('[data-voice-volume-val]');
    const themeSelect = el('[data-voice-theme]');
    const captionsCheck = el('[data-voice-captions]');
    const soundEffectsCheck = el('[data-voice-sound-effects]');
    const autoSpeakCheck = el('[data-voice-auto-speak]');
    const autoSendCheck = el('[data-voice-auto-send]');
    const continuousCheck = el('[data-voice-continuous]');
    const testMicBtn = el('[data-voice-test-mic]');
    const testTtsBtn = el('[data-voice-test-tts]');
    const micMeter = el('[data-voice-mic-meter]');
    const micMeterFill = el('[data-voice-mic-meter-fill]');
    const diagOutput = el('[data-voice-diag-output]');

    // Apply saved preferences to controls
    function syncControlsFromSettings() {
        if (langSelect) langSelect.value = settings.language;
        if (engineSelect) engineSelect.value = settings.engine;
        if (micDeviceSelect) micDeviceSelect.value = settings.deviceId;
        if (voiceSelect) voiceSelect.value = settings.voiceUri;
        if (rateInput) rateInput.value = String(settings.rate);
        if (rateVal) rateVal.textContent = `${Number(settings.rate).toFixed(1)}x`;
        if (volumeInput) volumeInput.value = String(settings.volume);
        if (volumeVal) volumeVal.textContent = `${Math.round(Number(settings.volume) * 100)}%`;
        if (themeSelect) themeSelect.value = settings.theme;
        if (captionsCheck) captionsCheck.checked = Boolean(settings.captions);
        if (soundEffectsCheck) soundEffectsCheck.checked = Boolean(settings.soundEffects);
        if (autoSpeakCheck) autoSpeakCheck.checked = Boolean(settings.autoSpeak);
        if (autoSendCheck) autoSendCheck.checked = Boolean(settings.autoSend);
        if (continuousCheck) continuousCheck.checked = Boolean(settings.continuous);
        applyCaptionsVisibility();
        applyTheme();
        applySpeakerVisual();
    }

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

    function applyCaptionsVisibility() {
        const show = Boolean(settings.captions);
        if (transcriptPane) transcriptPane.hidden = !show;
        if (transcriptInterim) transcriptInterim.hidden = !show;
        if (captionsBtn) {
            captionsBtn.setAttribute('aria-pressed', String(show));
            captionsBtn.dataset.active = String(show);
            captionsBtn.title = show ? 'Ẩn phụ đề' : 'Hiển thị phụ đề';
            captionsBtn.setAttribute('aria-label', captionsBtn.title);
        }
    }

    function applySpeakerVisual() {
        const on = Boolean(settings.speakerEnabled);
        if (speakerBtn) {
            speakerBtn.setAttribute('aria-pressed', String(on));
            speakerBtn.dataset.muted = String(!on);
            speakerBtn.title = on ? 'Tắt âm thanh AI' : 'Bật âm thanh AI';
            speakerBtn.setAttribute('aria-label', speakerBtn.title);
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
    let speechSince = 0;
    let lastSpeech = 0;
    let noiseFloor = 0.004;
    let maxTimer = null;
    let vadTimer = null;
    let finalizeTimer = null;
    let speakTimer = null;
    let continuousTimer = null;
    let micTestRaf = 0;
    let micTestTimer = null;
    let statusConfig = null;
    let awaitingAnswer = false;
    let speakingToken = 0;
    let spokenText = '';
    let starting = false;
    let attempted = false;
    let launchToken = 0;
    let statusReady = null;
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
        const raw = langSelect?.value || settings.language || statusConfig?.language || 'vi-VN';
        if (raw === 'auto' && effectiveProvider() !== 'WHISPER_LOCAL') {
            return 'vi-VN';
        }
        return raw;
    }

    function effectiveProvider() {
        const chosen = engineSelect?.value || settings.engine || 'AUTO';
        const hasBrowser = Boolean(getSpeechRecognitionClass());
        const canBrowser = hasBrowser && statusConfig?.browserFallbackEnabled !== false;
        const canWhisper = Boolean(statusConfig?.whisperReady || statusConfig?.provider === 'WHISPER_LOCAL');
        const canVosk = Boolean(statusConfig?.voskReady || statusConfig?.provider === 'VOSK_LOCAL');
        if (chosen === 'WHISPER_LOCAL') return canWhisper ? 'WHISPER_LOCAL' : provider;
        if (chosen === 'BROWSER_NATIVE') return canBrowser ? 'BROWSER_NATIVE' : provider;
        if (chosen === 'VOSK_LOCAL') return canVosk ? 'VOSK_LOCAL' : provider;
        if (canWhisper) return 'WHISPER_LOCAL';
        if (canVosk) return 'VOSK_LOCAL';
        if (canBrowser) return 'BROWSER_NATIVE';
        return provider;
    }

    function isTtsSupported() {
        return Boolean(globalThis.speechSynthesis && globalThis.SpeechSynthesisUtterance);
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

    function scrollTranscriptToBottom(force = false) {
        if (!transcriptList) return;
        if (force || isNearBottom(transcriptList)) {
            transcriptList.scrollTop = transcriptList.scrollHeight;
        }
    }

    function buildTranscriptRow(entry) {
        const row = document.createElement('article');
        row.className = `edurepo-voice-msg edurepo-voice-msg--${entry.role === 'user' ? 'user' : 'ai'}`;
        if (entry.streaming) row.classList.add('is-streaming');
        row.dataset.voiceMsgId = entry.id || '';

        const header = document.createElement('div');
        header.className = 'edurepo-voice-msg-head';

        const sender = document.createElement('span');
        sender.className = 'edurepo-voice-msg-role';
        sender.textContent = entry.role === 'user' ? 'Bạn' : 'EduRepo AI';
        header.append(sender);

        const actions = document.createElement('div');
        actions.className = 'edurepo-voice-msg-actions';

        if (!entry.streaming) {
            if (entry.role === 'ai' && isTtsSupported()) {
                const replayBtn = document.createElement('button');
                replayBtn.type = 'button';
                replayBtn.className = 'edurepo-voice-msg-btn';
                replayBtn.title = 'Nghe lại câu trả lời này';
                replayBtn.setAttribute('aria-label', 'Nghe lại câu trả lời này');
                replayBtn.textContent = 'Nghe';
                replayBtn.addEventListener('click', () => speak(entry.text));
                actions.append(replayBtn);
            }
            const copyBtn = document.createElement('button');
            copyBtn.type = 'button';
            copyBtn.className = 'edurepo-voice-msg-btn';
            copyBtn.title = 'Sao chép nội dung';
            copyBtn.setAttribute('aria-label', 'Sao chép nội dung');
            copyBtn.textContent = 'Sao chép';
            copyBtn.addEventListener('click', async () => {
                try {
                    await globalThis.navigator?.clipboard?.writeText?.(entry.text);
                    copyBtn.textContent = 'Đã chép';
                    setTimeout(() => { copyBtn.textContent = 'Sao chép'; }, 1600);
                } catch (_) {
                    copyBtn.textContent = 'Lỗi chép';
                    setTimeout(() => { copyBtn.textContent = 'Sao chép'; }, 1600);
                }
            });
            actions.append(copyBtn);
        }
        header.append(actions);

        const body = document.createElement('p');
        body.className = 'edurepo-voice-msg-text';
        body.textContent = entry.text;

        row.append(header, body);
        return row;
    }

    function renderTranscriptEmptyIfNeeded() {
        if (!transcriptList) return;
        if (transcriptEntries.length === 0 && !activeStreamAiRow) {
            transcriptList.innerHTML = '<p class="edurepo-voice-transcript-empty">Hội thoại giọng nói sẽ hiển thị tại đây và tự động lưu vào lịch sử Chatbot.</p>';
        } else {
            transcriptList.querySelector?.('.edurepo-voice-transcript-empty')?.remove?.();
        }
    }

    function appendTranscriptEntry(role, rawText, { id = '', dedupe = true } = {}) {
        const text = String(rawText || '').trim();
        if (!text) return false;
        const key = makeTranscriptKey(role, text, id);
        if (dedupe && seenTranscriptKeys.has(key)) return false;
        seenTranscriptKeys.add(key);
        const entry = { id: id || key, role, text, streaming: false };
        transcriptEntries.push(entry);
        if (transcriptList && typeof transcriptList.append === 'function') {
            renderTranscriptEmptyIfNeeded();
            const shouldScroll = isNearBottom(transcriptList);
            transcriptList.append(buildTranscriptRow(entry));
            if (shouldScroll) scrollTranscriptToBottom(true);
        }
        return true;
    }

    function updateStreamingAiTranscript(chunkText) {
        if (!chunkText) return;
        activeStreamAiText += chunkText;
        const display = cleanSpeechText(activeStreamAiText) || activeStreamAiText.trim();
        if (!display || !transcriptList) return;
        renderTranscriptEmptyIfNeeded();
        if (!activeStreamAiRow) {
            activeStreamAiRow = buildTranscriptRow({ id: 'streaming-ai', role: 'ai', text: display, streaming: true });
            transcriptList.append?.(activeStreamAiRow);
        } else {
            const p = activeStreamAiRow.querySelector?.('.edurepo-voice-msg-text');
            if (p) p.textContent = display;
        }
        scrollTranscriptToBottom(false);
    }

    function clearStreamingAiRow() {
        if (activeStreamAiRow) {
            try { activeStreamAiRow.remove?.(); } catch (_) {}
            activeStreamAiRow = null;
        }
        activeStreamAiText = '';
    }

    function syncHistoryFromChatbot() {
        if (typeof getConversationHistory !== 'function') {
            renderTranscriptEmptyIfNeeded();
            return;
        }
        try {
            const items = getConversationHistory() || [];
            if (!Array.isArray(items)) return;
            for (const item of items.slice(-16)) {
                const roleRaw = String(item?.role || '').toUpperCase();
                const role = roleRaw === 'USER' ? 'user' : 'ai';
                const content = String(item?.content || item?.text || '').trim();
                if (!content) continue;
                appendTranscriptEntry(role, role === 'ai' ? cleanSpeechText(content) || content : content, {
                    id: item?.id ? String(item.id) : '',
                    dedupe: true
                });
            }
        } catch (_) {
            // Keep existing transcript intact if host history reader throws
        }
        renderTranscriptEmptyIfNeeded();
    }

    // Centralized state machine wiring
    const stateManager = createVoiceStateManager(({ state, meta, message, hint, error, options }) => {
        if (state === 'ERROR' || state === 'DISCONNECTED') {
            lastErrorCode = options.errorCode || state;
            lastErrorMessage = message;
        }
        panel.dataset.voiceState = state;
        panel.dataset.voiceTone = meta.tone;
        visualizer.setState(state);

        if (statusEl) statusEl.textContent = message;
        if (hintEl) hintEl.textContent = hint;
        if (stateIconEl) stateIconEl.innerHTML = stateBadgeSvg(meta.icon);

        if (notice) {
            notice.textContent = message;
            notice.hidden = !attempted || (!['ERROR', 'DISCONNECTED'].includes(state)
                && !(state === 'IDLE' && provider === 'DISABLED'));
        }

        // Honest visualizer caption for Web Speech TTS limitation
        if (visualizerNote) {
            if (state === 'SPEAKING' && !visualizer.hasRealAudioSource()) {
                visualizerNote.textContent = 'AI đang phát giọng nói (Web Speech API)';
                visualizerNote.hidden = false;
            } else {
                visualizerNote.textContent = '';
                visualizerNote.hidden = true;
            }
        }

        // Control Matrix (single source of truth — zero contradictory controls)
        const matrix = computeVoiceControlMatrix(state, {
            providerAvailable: provider !== 'DISABLED',
            hasDraft: Boolean(finalText),
            hasSpokenText: Boolean(spokenText || (typeof getLatestAnswer === 'function' && getLatestAnswer())),
            speakerEnabled: settings.speakerEnabled,
            ttsSupported: isTtsSupported()
        });

        if (recordBtn) {
            recordBtn.disabled = matrix.micDisabled;
            recordBtn.dataset.micActive = String(matrix.micActive);
            recordBtn.dataset.micMuted = String(matrix.micMuted);
            recordBtn.setAttribute('aria-pressed', String(matrix.micActive));
            const label = matrix.micActive ? 'Tắt microphone'
                : state === 'SPEAKING' || state === 'PAUSED' ? 'Ngắt lời AI và nói'
                : state === 'MUTED' ? 'Bật lại microphone'
                : state === 'ERROR' || state === 'DISCONNECTED' ? 'Thử lại microphone'
                : 'Bật microphone';
            recordBtn.title = label;
            recordBtn.setAttribute('aria-label', label);
            if (micLabel) {
                micLabel.textContent = matrix.micActive ? 'Đang nghe'
                    : matrix.micMuted ? 'Đã tắt mic' : 'Micro';
            }
        }

        if (speakerBtn) {
            speakerBtn.disabled = matrix.speakerDisabled;
            applySpeakerVisual();
        }

        if (pauseBtn) {
            pauseBtn.disabled = matrix.pauseDisabled;
            pauseBtn.dataset.paused = String(matrix.pauseIsResume);
            const pLabel = matrix.pauseIsResume ? 'Tiếp tục phát âm thanh' : 'Tạm dừng phát âm thanh';
            pauseBtn.title = pLabel;
            pauseBtn.setAttribute('aria-label', pLabel);
            if (pauseLabel) pauseLabel.textContent = matrix.pauseIsResume ? 'Tiếp tục' : 'Tạm dừng';
        }

        if (interruptBtn) {
            interruptBtn.hidden = !matrix.interruptVisible;
            if (interruptLabel) interruptLabel.textContent = matrix.interruptLabel;
        }
        if (stopBtn) stopBtn.hidden = !['LISTENING', 'RECORDING'].includes(state);
        if (sendBtn) sendBtn.hidden = !matrix.sendVisible;
        if (clearDraftBtn) clearDraftBtn.hidden = !matrix.sendVisible;
        if (speakBtn) {
            speakBtn.hidden = matrix.replayDisabled || state === 'SPEAKING' || state === 'PAUSED';
        }

        // Error card
        if (errorCard) {
            const showErr = Boolean(error);
            errorCard.hidden = !showErr;
            if (showErr) {
                if (errorTitle) errorTitle.textContent = error.message;
                if (errorGuidance) errorGuidance.textContent = error.guidance || errorGuidanceForCode(error.code);
                if (retryBtn) retryBtn.hidden = !error.canRetry || error.requiresLogin;
                const canUseBrowserFallback = Boolean(error.canFallback && getSpeechRecognitionClass() && statusConfig?.browserFallbackEnabled !== false);
                if (browserFallbackBtn) browserFallbackBtn.hidden = !canUseBrowserFallback;
                if (loginLink) loginLink.hidden = !error.requiresLogin;
            }
        }

        updateMicIndicator();

        // Sync launcher trigger appearance
        const active = ['CONNECTING', 'REQUESTING_PERMISSION', 'LISTENING', 'RECORDING', 'TRANSCRIBING'].includes(state) || starting;
        for (const button of [open, trigger].filter(Boolean)) {
            button.dataset.voiceActive = active ? 'true' : 'false';
            button.setAttribute('aria-pressed', String(active));
            if (button === trigger && !button.classList?.contains?.('mode-voice')) continue;
            const label = ['LISTENING', 'RECORDING'].includes(state) ? 'Đang nghe · mở Voice Mode'
                : active ? 'Voice Mode đang hoạt động' : 'Mở Voice Mode EduRepo';
            button.title = label;
            button.setAttribute('aria-label', label);
        }
    });

    function transition(next, message = '', options = {}) {
        return stateManager.transition(next, message, options);
    }

    function continueConversation() {
        clearTimeout(continuousTimer);
        if (settings.continuous && isModalVisible() && provider !== 'DISABLED'
                && stateManager.state === 'IDLE' && !awaitingAnswer) {
            continuousTimer = setTimeout(() => {
                if (stateManager.state === 'IDLE' && isModalVisible() && settings.continuous) {
                    startRecognition();
                }
            }, 420);
        }
    }

    async function refreshMicrophones() {
        if (!micDeviceSelect || !globalThis.navigator?.mediaDevices?.enumerateDevices) return;
        try {
            const devices = await globalThis.navigator.mediaDevices.enumerateDevices();
            const inputs = devices.filter(d => d.kind === 'audioinput');
            const selected = settings.deviceId || micDeviceSelect.value || '';
            micDeviceSelect.replaceChildren(new Option('Micro mặc định hệ thống', ''));
            inputs.forEach((dev, idx) => {
                const label = dev.label || `Microphone ${idx + 1}`;
                micDeviceSelect.add(new Option(label, dev.deviceId));
            });
            micDeviceSelect.value = inputs.some(d => d.deviceId === selected) ? selected : '';
        } catch (_) {
            // Device enumeration may be restricted before permission
        }
    }

    function refreshVoices() {
        if (!globalThis.speechSynthesis || !voiceSelect) return;
        const selected = settings.voiceUri || voiceSelect.value || '';
        voiceSelect.replaceChildren(new Option('Giọng đọc mặc định', ''));
        const voices = [...(globalThis.speechSynthesis.getVoices?.() || [])];
        voices.sort((a, b) => {
            const aVi = String(a.lang || '').toLowerCase().startsWith('vi') ? 0 : 1;
            const bVi = String(b.lang || '').toLowerCase().startsWith('vi') ? 0 : 1;
            if (aVi !== bVi) return aVi - bVi;
            return String(a.name || '').localeCompare(String(b.name || ''));
        });
        voices.forEach(voice => {
            voiceSelect.add(new Option(`${voice.name} (${voice.lang})`, voice.voiceURI));
        });
        voiceSelect.value = selected;
    }

    async function loadStatus() {
        try {
            const response = await fetch('/api/assistant/voice/status', { credentials: 'same-origin', cache: 'no-store' });
            if (response.status === 401 || response.status === 403 || response.redirected) {
                provider = 'DISABLED';
                if (providerLabel) providerLabel.textContent = 'Cần đăng nhập';
                transition('ERROR', 'Phiên đăng nhập đã hết hạn hoặc bạn chưa đăng nhập.', {
                    errorCode: `HTTP_${response.status}`,
                    guidance: errorGuidanceForCode('SESSION_EXPIRED'),
                    requiresLogin: true,
                    canRetry: false
                });
                return;
            }
            if (!response.ok) throw new Error(`HTTP_${response.status}`);
            statusConfig = await response.json();
            provider = statusConfig.provider || 'DISABLED';
            const hasBrowser = Boolean(getSpeechRecognitionClass());
            if (provider === 'BROWSER_NATIVE' && !hasBrowser) provider = 'DISABLED';
            updateProviderChip();
            transition('IDLE', provider === 'DISABLED'
                ? 'Nhận dạng giọng nói chưa khả dụng trên trình duyệt này.'
                : 'Sẵn sàng');
        } catch (err) {
            provider = 'DISABLED';
            if (providerLabel) providerLabel.textContent = 'Không kết nối được';
            const offline = globalThis.navigator?.onLine === false;
            transition(offline ? 'DISCONNECTED' : 'ERROR',
                offline
                    ? 'Thiết bị đang ngoại tuyến. Hãy kiểm tra kết nối mạng.'
                    : 'Không thể kiểm tra dịch vụ giọng nói từ máy chủ. Hãy thử lại.',
                {
                    errorCode: offline ? 'OFFLINE' : (err?.message || 'STATUS_FETCH_FAILED'),
                    guidance: errorGuidanceForCode(offline ? 'OFFLINE' : 'WS_ERROR'),
                    showFallback: Boolean(getSpeechRecognitionClass())
                });
        }
    }

    function updateProviderChip() {
        if (!providerLabel) return;
        const active = effectiveProvider();
        const lang = activeLanguage();
        const engineName = active === 'WHISPER_LOCAL' ? 'Whisper Local'
            : active === 'VOSK_LOCAL' ? 'Vosk Local'
            : active === 'BROWSER_NATIVE' ? 'Web Speech'
            : 'Chưa khả dụng';
        providerLabel.textContent = active === 'DISABLED' ? engineName : `${engineName} · ${lang}`;
    }

    function releaseAudio() {
        clearTimeout(maxTimer);
        maxTimer = null;
        clearInterval(vadTimer);
        vadTimer = null;
        clearTimeout(finalizeTimer);
        finalizeTimer = null;
        clearTimeout(continuousTimer);
        continuousTimer = null;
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
        if (recognition) {
            const activeRec = recognition;
            recognition = null;
            activeRec.onstart = activeRec.onresult = activeRec.onerror = activeRec.onend = null;
            try { activeRec.abort(); } catch (_) {}
        }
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
        if (!heardSpeech) noiseFloor = noiseFloor * 0.98 + rms * 0.02;
        const speech = rms > Math.max(0.012, noiseFloor * 2.8);
        if (speech) {
            if (!speechSince) speechSince = now;
            if (now - speechSince >= 200) {
                heardSpeech = true;
                if (stateManager.state === 'LISTENING') {
                    transition('RECORDING', 'Đang ghi âm giọng nói của bạn…');
                }
            }
            lastSpeech = now;
        } else {
            speechSince = 0;
        }
        if (heardSpeech && lastSpeech && now - lastSpeech > (statusConfig?.silenceTimeoutMs || 2000)
                && ['LISTENING', 'RECORDING'].includes(stateManager.state)) {
            stopRecording();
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

    async function beginAudio() {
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
        transition('REQUESTING_PERMISSION', 'Đang yêu cầu quyền microphone…');
        stream = await globalThis.navigator.mediaDevices.getUserMedia(buildAudioConstraints());
        void refreshMicrophones();

        const AudioCtx = globalThis.AudioContext || globalThis.webkitAudioContext;
        if (!AudioCtx) throw new Error('AudioContext unavailable');
        audioContext = new AudioCtx();
        if (!audioContext.audioWorklet) throw new Error('AudioWorklet unavailable');
        await audioContext.audioWorklet.addModule('/js/voice-worklet.js?v=2');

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
                    releaseAudio();
                    closeSocket();
                    transition('ERROR', backendErrorMessage('AUDIO_BACKPRESSURE'), {
                        errorCode: 'AUDIO_BACKPRESSURE',
                        showFallback: true
                    });
                } else {
                    socket.send(pcm);
                }
            }
        };
        await audioContext.resume();
        playVoiceCue('start', settings.soundEffects);
        transition('LISTENING', 'Đang lắng nghe…');
        updateMicIndicator();

        maxTimer = setTimeout(stopRecording, (statusConfig?.maxRecordingSeconds || 120) * 1000);
        vadTimer = setInterval(() => {
            if (heardSpeech && lastSpeech && performance.now() - lastSpeech > (statusConfig?.silenceTimeoutMs || 2000)
                    && ['LISTENING', 'RECORDING'].includes(stateManager.state)) {
                stopRecording();
            }
        }, 250);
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
            void refreshMicrophones();
        } catch (_) {
            // Optional real-time monitor stream: never block Web Speech if browser denies dual capture
        }
    }

    function beginBrowser() {
        const RecognitionCtor = getSpeechRecognitionClass();
        if (!RecognitionCtor) {
            transition('ERROR', 'Trình duyệt không hỗ trợ Web Speech API. Hãy dùng Chrome/Edge hoặc bộ nhận dạng cục bộ.', {
                errorCode: 'SPEECH_RECOGNITION_UNSUPPORTED'
            });
            return;
        }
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
        if (providerLabel) providerLabel.textContent = `Web Speech · ${lang}`;

        const activeRec = new RecognitionCtor();
        recognition = activeRec;
        activeRec.lang = lang;
        activeRec.interimResults = true;
        activeRec.continuous = true;
        activeRec.maxAlternatives = 1;

        activeRec.onstart = () => {
            if (recognition !== activeRec) return;
            playVoiceCue('start', settings.soundEffects);
            transition('LISTENING', 'Đang lắng nghe…');
            updateMicIndicator();
            void attachBrowserMonitorStream(activeRec);
        };
        activeRec.onresult = event => {
            if (recognition !== activeRec) return;
            let interim = '';
            let completed = '';
            for (let i = 0; i < event.results.length; i++) {
                if (event.results[i].isFinal) completed += event.results[i][0].transcript + ' ';
                else interim += event.results[i][0].transcript + ' ';
            }
            finalText = completed.trim();
            const combined = (completed + interim).trim();
            if (transcriptInterim) transcriptInterim.textContent = combined;
            if (combined) {
                textarea.value = combined.slice(0, 2000);
                textarea.dispatchEvent(new Event('input', { bubbles: true }));
                if (stateManager.state === 'LISTENING') {
                    transition('RECORDING', 'Đang ghi âm và nhận diện…');
                }
            }
        };
        activeRec.onerror = event => {
            if (recognition !== activeRec) return;
            const code = event?.error || 'unknown';
            releaseAudio();
            if ((code === 'network' || code === 'service-not-allowed')
                    && (statusConfig?.whisperReady || statusConfig?.voskReady)
                    && (engineSelect?.value || settings.engine || 'AUTO') === 'AUTO') {
                recognitionId = crypto.randomUUID();
                void beginServerStt(statusConfig?.whisperReady ? 'WHISPER_LOCAL' : 'VOSK_LOCAL');
                return;
            }
            if (code === 'no-speech') {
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
            recognition = null;
            const captured = finalText || transcriptInterim?.textContent || '';
            if (!['ERROR', 'DISCONNECTED', 'IDLE', 'MUTED'].includes(stateManager.state)) {
                finishTranscript(captured);
            }
        };
        try {
            transition('CONNECTING', 'Đang khởi động nhận diện trình duyệt…');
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
        maxTimer = setTimeout(stopRecording, (statusConfig?.maxRecordingSeconds || 120) * 1000);
    }

    async function beginServerStt(serverProvider = 'VOSK_LOCAL') {
        releaseAudio();
        closeSocket();
        if (globalThis.navigator?.onLine === false) {
            transition('DISCONNECTED', 'Mất kết nối mạng tới máy chủ EduRepo.', {
                errorCode: 'OFFLINE',
                guidance: errorGuidanceForCode('OFFLINE')
            });
            return;
        }
        const activeServerProvider = serverProvider === 'WHISPER_LOCAL' ? 'WHISPER_LOCAL' : 'VOSK_LOCAL';
        panel.dataset.voiceEngineActive = activeServerProvider;
        const lang = activeLanguage();
        if (providerLabel) {
            providerLabel.textContent = activeServerProvider === 'WHISPER_LOCAL'
                ? `Whisper Local · ${lang}`
                : `Vosk Local · ${lang}`;
        }
        transition('CONNECTING', activeServerProvider === 'WHISPER_LOCAL'
            ? 'Đang kết nối Whisper Local…'
            : 'Đang kết nối Vosk Local…');

        const scheme = location.protocol === 'https:' ? 'wss:' : 'ws:';
        const activeSock = new WebSocket(`${scheme}//${location.host}/ws/assistant/voice`);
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
                try {
                    await beginAudio();
                } catch (error) {
                    releaseAudio();
                    closeSocket();
                    const microphoneIssue = microphoneErrorMessage(error);
                    playVoiceCue('error', settings.soundEffects);
                    if (microphoneIssue) {
                        const errCode = error?.name || error?.code || 'MIC_ERROR';
                        transition('ERROR', microphoneIssue, {
                            errorCode: errCode,
                            guidance: errorGuidanceForCode(errCode)
                        });
                    } else {
                        transition('ERROR', 'Không thể khởi tạo thu âm trên trình duyệt này.', {
                            errorCode: error?.name || 'AUDIO_INIT_FAILED',
                            showFallback: true
                        });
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
                finishTranscript(message.text || '');
                closeSocket();
            } else if (message.type === 'ERROR') {
                releaseAudio();
                closeSocket();
                const code = message.code || 'ERROR';
                const canFallback = ['NATIVE_UNAVAILABLE', 'RECOGNITION_FAILED', 'WHISPER_UNAVAILABLE', 'VOICE_BUSY', 'AUDIO_BACKPRESSURE'].includes(code);
                playVoiceCue('error', settings.soundEffects);
                transition('ERROR', backendErrorMessage(code), {
                    errorCode: code,
                    guidance: errorGuidanceForCode(code),
                    showFallback: canFallback,
                    requiresLogin: code === 'SESSION_EXPIRED',
                    canRetry: code !== 'SESSION_EXPIRED'
                });
            }
        };
        activeSock.onclose = () => {
            if (socket !== activeSock) return;
            socket = null;
            if (['CONNECTING', 'REQUESTING_PERMISSION', 'LISTENING', 'RECORDING', 'TRANSCRIBING'].includes(stateManager.state)) {
                releaseAudio();
                transition('DISCONNECTED', 'Mất kết nối nhận dạng giọng nói. Hãy thử lại hoặc dùng nhận dạng trình duyệt.', {
                    errorCode: 'WS_CLOSED',
                    guidance: errorGuidanceForCode('WS_CLOSED'),
                    showFallback: true
                });
            }
        };
        activeSock.onerror = () => {
            if (socket !== activeSock) return;
            releaseAudio();
            closeSocket();
            playVoiceCue('error', settings.soundEffects);
            transition('ERROR', 'Không kết nối được dịch vụ Voice Local. Hãy thử lại hoặc dùng nhận dạng trình duyệt.', {
                errorCode: 'WS_ERROR',
                guidance: errorGuidanceForCode('WS_ERROR'),
                showFallback: true
            });
        };
    }

    function finishTranscript(value) {
        releaseAudio();
        finalText = String(value || '').trim().slice(0, 2000);
        if (transcriptInterim) transcriptInterim.textContent = finalText;
        if (!finalText) {
            transition('IDLE', 'Chưa nghe rõ lời nói. Hãy nói gần micro và thử lại.');
            return;
        }
        textarea.value = finalText;
        textarea.dispatchEvent(new Event('input', { bubbles: true }));
        playVoiceCue('stop', settings.soundEffects);
        transition('IDLE', 'Đã nhận diện giọng nói. Kiểm tra nội dung rồi bấm Gửi.');
        if (autoSendCheck?.checked || settings.autoSend) {
            submitTranscript();
        }
    }

    function stopRecording() {
        if (!['LISTENING', 'RECORDING'].includes(stateManager.state)) return;
        if (socket?.readyState === WebSocket.OPEN) {
            const isWhisper = panel.dataset.voiceEngineActive === 'WHISPER_LOCAL';
            releaseAudio();
            transition('TRANSCRIBING', isWhisper ? 'Đang nhận diện bằng Whisper Local…' : 'Đang hoàn tất nhận diện giọng nói…');
            socket.send(JSON.stringify({ type: 'STOP', recognitionId }));
            finalizeTimer = setTimeout(() => {
                if (stateManager.state === 'TRANSCRIBING') {
                    const fallbackText = transcriptInterim?.textContent || '';
                    closeSocket();
                    finishTranscript(fallbackText);
                }
            }, isWhisper ? 35000 : 5000);
        } else {
            const captured = finalText || transcriptInterim?.textContent || '';
            releaseAudio();
            finishTranscript(captured);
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

    function cancelRecording({ targetState = 'IDLE', message = 'Đã hủy nhận diện.' } = {}) {
        if (socket && socket.readyState === WebSocket.OPEN && recognitionId) {
            try { socket.send(JSON.stringify({ type: 'CANCEL', recognitionId })); } catch (_) {}
        }
        releaseAudio();
        closeSocket();
        recognitionId = null;
        finalText = '';
        if (transcriptInterim) transcriptInterim.textContent = '';
        if (stateManager.state !== targetState) {
            transition(targetState, message);
        }
    }

    function submitTranscript() {
        const textToSend = (textarea.value || finalText || '').trim();
        if (!textToSend) return;
        if (globalThis.navigator?.onLine === false) {
            transition('DISCONNECTED', 'Không có kết nối mạng để gửi câu hỏi.', {
                errorCode: 'OFFLINE',
                guidance: errorGuidanceForCode('OFFLINE')
            });
            return;
        }
        textarea.value = textToSend;
        textarea.dispatchEvent(new Event('input', { bubbles: true }));
        clearStreamingAiRow();
        appendTranscriptEntry('user', textToSend, { dedupe: false });
        if (transcriptInterim) transcriptInterim.textContent = '';
        finalText = '';
        awaitingAnswer = true;
        transition('THINKING', 'Đang gửi câu hỏi tới EduRepo AI…');
        form.requestSubmit();
    }

    function stopSpeaking({ nextState = 'IDLE', message = 'Đã dừng phát âm thanh.' } = {}) {
        speakingToken++;
        clearTimeout(speakTimer);
        speakTimer = null;
        clearTimeout(continuousTimer);
        continuousTimer = null;
        try { globalThis.speechSynthesis?.cancel(); } catch (_) {}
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
        if (stateManager.state === 'RETRIEVING' || stateManager.state === 'THINKING') {
            awaitingAnswer = false;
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

    function speak(value, { force = false } = {}) {
        if (!force && !settings.speakerEnabled) {
            transition('IDLE', 'Đã nhận câu trả lời (Loa AI đang tắt).');
            return;
        }
        if (!isTtsSupported()) {
            transition('ERROR', 'Trình duyệt không hỗ trợ đọc câu trả lời (SpeechSynthesis).', {
                errorCode: 'TTS_UNSUPPORTED',
                canRetry: false
            });
            return;
        }
        const candidate = value || spokenText || (typeof getLatestAnswer === 'function' ? getLatestAnswer() : '');
        const cleaned = cleanSpeechText(candidate);
        if (!cleaned) {
            transition('IDLE', 'Chưa có câu trả lời nào để đọc.');
            return;
        }

        // Strict echo-prevention: never keep microphone open while AI speaks
        if (['LISTENING', 'RECORDING', 'CONNECTING', 'REQUESTING_PERMISSION'].includes(stateManager.state) || stream || recognition) {
            releaseAudio();
            closeSocket();
        }

        const wasBusy = Boolean(globalThis.speechSynthesis.speaking || globalThis.speechSynthesis.pending);
        stopSpeaking({ nextState: null });
        spokenText = cleaned;
        const token = ++speakingToken;
        const pieces = splitSpeechChunks(spokenText, 180);
        if (!pieces.length) return;

        const lang = activeLanguage();
        const voices = globalThis.speechSynthesis.getVoices?.() || [];
        const { voice, hasLanguageVoice } = selectSpeechVoice(voices, voiceSelect?.value || settings.voiceUri, lang);
        let index = 0;

        const next = () => {
            if (token !== speakingToken) return;
            if (!force && !settings.speakerEnabled) {
                stopSpeaking({ nextState: 'IDLE', message: 'Đã tắt âm thanh AI.' });
                return;
            }
            if (index >= pieces.length) {
                transition('IDLE', 'AI đã trả lời xong.');
                continueConversation();
                return;
            }
            const utterance = new SpeechSynthesisUtterance(pieces[index++]);
            utterance.lang = voice?.lang || (lang === 'auto' ? 'vi-VN' : lang);
            utterance.rate = Number(rateInput?.value || settings.rate) || 1;
            const vol = Number(volumeInput?.value ?? settings.volume);
            utterance.volume = Number.isFinite(vol) ? vol : 1;
            if (voice) {
                try { utterance.voice = voice; } catch (_) { /* Fallback to browser default voice */ }
            }
            utterance.onend = next;
            utterance.onerror = event => {
                if (token !== speakingToken) return;
                const code = event?.error || 'synthesis-failed';
                if (code === 'canceled' || code === 'interrupted') return;
                transition('ERROR', ttsErrorMessage(code), { errorCode: `TTS_${code}` });
            };
            globalThis.speechSynthesis.speak(utterance);
        };

        const note = !hasLanguageVoice && String(lang).toLowerCase().startsWith('vi')
            ? 'AI đang trả lời… (dùng giọng đọc mặc định của trình duyệt)'
            : 'AI đang trả lời…';
        transition('SPEAKING', note);
        if (wasBusy) {
            speakTimer = setTimeout(next, 60);
        } else {
            next();
        }
    }

    async function runMicSelfTest() {
        if (!diagOutput) return;
        clearTimeout(micTestTimer);
        if (micTestRaf) cancelAnimationFrame(micTestRaf);
        diagOutput.hidden = false;
        diagOutput.textContent = 'Đang kiểm tra microphone và cấu hình trình duyệt…';
        const diag = await collectVoiceDiagnostics({
            statusConfig,
            phase: stateManager.state,
            provider,
            lastErrorCode,
            lastErrorMessage
        });
        if (!diag.secureContext) {
            diagOutput.textContent = 'Lỗi: Trang không chạy trên HTTPS hoặc http://localhost nên trình duyệt chặn micro.';
            return;
        }
        if (!diag.mediaDevicesSupported) {
            diagOutput.textContent = 'Lỗi: Trình duyệt không hỗ trợ truy cập microphone (navigator.mediaDevices).';
            return;
        }
        let testStream = null;
        let testCtx = null;
        try {
            testStream = await globalThis.navigator.mediaDevices.getUserMedia(buildAudioConstraints());
            void refreshMicrophones();
            const track = testStream.getAudioTracks()[0];
            const active = Boolean(track && track.readyState === 'live' && !track.muted);
            diagOutput.textContent = `Microphone hoạt động tốt (${track?.label || 'Thiết bị mặc định'} · ${diag.browser}, STT: ${diag.sttProvider}, Giọng VN: ${diag.vietnameseVoiceCount}). Hãy thử nói nhẹ trong 2 giây…`;

            const AudioCtx = globalThis.AudioContext || globalThis.webkitAudioContext;
            if (AudioCtx && micMeter && micMeterFill) {
                testCtx = new AudioCtx();
                const src = testCtx.createMediaStreamSource(testStream);
                const analyser = testCtx.createAnalyser();
                analyser.fftSize = 256;
                src.connect(analyser);
                const data = new Uint8Array(analyser.fftSize);
                micMeter.hidden = false;
                let peak = 0;
                const sampleMeter = () => {
                    analyser.getByteTimeDomainData(data);
                    let sumSq = 0;
                    for (let i = 0; i < data.length; i++) {
                        const v = (data[i] - 128) / 128;
                        sumSq += v * v;
                    }
                    const rms = Math.sqrt(sumSq / data.length);
                    if (rms > peak) peak = rms;
                    const pct = Math.min(100, Math.round(rms * 420));
                    micMeterFill.style.width = `${pct}%`;
                    micTestRaf = requestAnimationFrame(sampleMeter);
                };
                micTestRaf = requestAnimationFrame(sampleMeter);
                await new Promise(resolve => {
                    micTestTimer = setTimeout(resolve, 2200);
                });
                if (micTestRaf) cancelAnimationFrame(micTestRaf);
                micTestRaf = 0;
                micMeterFill.style.width = '0%';
                micMeter.hidden = true;
                diagOutput.textContent = `Kiểm tra hoàn tất: Micro ${active ? 'OK' : 'im lặng'} · Đỉnh tín hiệu ${Math.min(100, Math.round(peak * 420))}% · STT: ${diag.sttProvider} · Giọng đọc VN: ${diag.vietnameseVoiceCount}.`;
            }
        } catch (err) {
            diagOutput.textContent = microphoneErrorMessage(err) || 'Không mở được microphone. Hãy kiểm tra quyền truy cập và thiết bị đầu vào.';
        } finally {
            testStream?.getTracks?.().forEach(t => { try { t.stop(); } catch (_) {} });
            testCtx?.close?.().catch(() => {});
        }
    }

    function startRecognition() {
        if (['REQUESTING_PERMISSION', 'LISTENING', 'RECORDING', 'TRANSCRIBING'].includes(stateManager.state)
                || socket || recognition) return;
        attempted = true;
        stopSpeaking({ nextState: null });
        finalText = '';
        if (transcriptInterim) transcriptInterim.textContent = '';
        heardSpeech = false;
        speechSince = 0;
        lastSpeech = 0;
        recognitionId = crypto.randomUUID();
        const chosen = effectiveProvider();
        if (chosen === 'WHISPER_LOCAL' || chosen === 'VOSK_LOCAL') {
            void beginServerStt(chosen);
        } else {
            beginBrowser();
        }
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

    async function openPanel() {
        const wasHidden = panel.hidden;
        panel.hidden = false;
        open.setAttribute('aria-expanded', 'true');
        lockBodyScroll();
        visualizer.start();
        if (wasHidden) {
            syncHistoryFromChatbot();
            void refreshMicrophones();
        }

        if (starting) {
            launchToken++;
            starting = false;
            transition('IDLE', 'Đã hủy kết nối.');
            return;
        }
        if (['LISTENING', 'RECORDING'].includes(stateManager.state)) {
            stopRecording();
            return;
        }
        if (['CONNECTING', 'REQUESTING_PERMISSION'].includes(stateManager.state)) {
            cancelRecording();
            return;
        }
        if (stateManager.state === 'TRANSCRIBING') return;

        starting = true;
        attempted = true;
        const token = ++launchToken;
        transition('CONNECTING', 'Đang chuẩn bị phiên giọng nói…');
        if (!statusConfig || provider === 'DISABLED') {
            statusReady ||= loadStatus();
            await statusReady;
            statusReady = null;
        }
        if (token !== launchToken) return;
        starting = false;
        if (provider === 'DISABLED') return;
        startRecognition();
    }

    function stopAll() {
        launchToken++;
        starting = false;
        clearTimeout(micTestTimer);
        if (micTestRaf && typeof cancelAnimationFrame === 'function') cancelAnimationFrame(micTestRaf);
        micTestRaf = 0;
        cancelRecording({ targetState: 'IDLE', message: 'Sẵn sàng' });
        stopSpeaking({ nextState: 'IDLE', message: 'Sẵn sàng' });
        clearStreamingAiRow();
        awaitingAnswer = false;
    }

    function setSettingsDrawerOpen(isOpen) {
        settingsOpen = Boolean(isOpen);
        if (settingsDrawer) settingsDrawer.hidden = !settingsOpen;
        if (settingsBtn) settingsBtn.setAttribute('aria-expanded', String(settingsOpen));
        if (settingsOpen) {
            refreshVoices();
            void refreshMicrophones();
        }
    }

    function closePanel({ focusKeyboard = false } = {}) {
        const draft = (finalText || transcriptInterim?.textContent || '').trim();
        stopAll();
        setSettingsDrawerOpen(false);
        visualizer.stop();
        panel.hidden = true;
        open.setAttribute('aria-expanded', 'false');
        unlockBodyScroll();
        if (focusKeyboard) {
            if (draft && !textarea.value.trim()) {
                textarea.value = draft;
                textarea.dispatchEvent(new Event('input', { bubbles: true }));
            }
            textarea.focus?.();
        }
    }

    function endSession() {
        if (awaitingAnswer) {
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
        } else if (current === 'CONNECTING' || current === 'REQUESTING_PERMISSION') {
            cancelRecording();
        } else {
            startRecognition();
        }
    });

    speakerBtn?.addEventListener('click', () => {
        settings.speakerEnabled = !settings.speakerEnabled;
        persistSettings();
        applySpeakerVisual();
        if (!settings.speakerEnabled && (stateManager.state === 'SPEAKING' || stateManager.state === 'PAUSED')) {
            stopSpeaking({ nextState: 'IDLE', message: 'Đã tắt âm thanh AI.' });
        }
    });

    pauseBtn?.addEventListener('click', () => {
        if (stateManager.state === 'SPEAKING') {
            globalThis.speechSynthesis?.pause();
            transition('PAUSED', 'Đã tạm dừng');
        } else if (stateManager.state === 'PAUSED') {
            globalThis.speechSynthesis?.resume();
            transition('SPEAKING', 'AI đang trả lời…');
        }
    });

    keyboardBtn?.addEventListener('click', () => closePanel({ focusKeyboard: true }));

    captionsBtn?.addEventListener('click', () => {
        settings.captions = !settings.captions;
        if (captionsCheck) captionsCheck.checked = settings.captions;
        persistSettings();
        applyCaptionsVisibility();
    });

    settingsBtn?.addEventListener('click', () => setSettingsDrawerOpen(!settingsOpen));
    settingsDoneBtn?.addEventListener('click', () => setSettingsDrawerOpen(false));

    themeToggleBtn?.addEventListener('click', () => {
        const currentTheme = resolveVoiceTheme(settings.theme);
        settings.theme = currentTheme === 'dark' ? 'light' : 'dark';
        if (themeSelect) themeSelect.value = settings.theme;
        persistSettings();
        applyTheme();
    });

    // Contextual action bindings
    interruptBtn?.addEventListener('click', () => interruptAi({ resumeListening: true }));
    stopBtn?.addEventListener('click', stopRecording);
    sendBtn?.addEventListener('click', submitTranscript);
    clearDraftBtn?.addEventListener('click', () => {
        finalText = '';
        if (transcriptInterim) transcriptInterim.textContent = '';
        textarea.value = '';
        textarea.dispatchEvent(new Event('input', { bubbles: true }));
        transition('IDLE', 'Sẵn sàng');
    });
    speakBtn?.addEventListener('click', () => {
        if (stateManager.state === 'SPEAKING' || stateManager.state === 'PAUSED') {
            stopSpeaking();
            return;
        }
        speak(spokenText, { force: true });
    });
    retryBtn?.addEventListener('click', () => {
        if (provider === 'DISABLED') {
            void loadStatus().then(() => {
                if (provider !== 'DISABLED') startRecognition();
            });
        } else {
            startRecognition();
        }
    });
    browserFallbackBtn?.addEventListener('click', () => {
        attempted = true;
        stopSpeaking({ nextState: null });
        finalText = '';
        if (transcriptInterim) transcriptInterim.textContent = '';
        recognitionId = crypto.randomUUID();
        beginBrowser();
    });

    // Settings persistence bindings
    langSelect?.addEventListener('change', () => {
        settings.language = langSelect.value;
        persistSettings();
        updateProviderChip();
    });
    engineSelect?.addEventListener('change', () => {
        settings.engine = engineSelect.value;
        persistSettings();
        updateProviderChip();
    });
    micDeviceSelect?.addEventListener('change', () => {
        settings.deviceId = micDeviceSelect.value;
        persistSettings();
    });
    voiceSelect?.addEventListener('change', () => {
        settings.voiceUri = voiceSelect.value;
        persistSettings();
    });
    rateInput?.addEventListener('input', () => {
        settings.rate = Number(rateInput.value) || 1;
        if (rateVal) rateVal.textContent = `${settings.rate.toFixed(1)}x`;
        persistSettings();
    });
    volumeInput?.addEventListener('input', () => {
        settings.volume = Number(volumeInput.value);
        if (volumeVal) volumeVal.textContent = `${Math.round(settings.volume * 100)}%`;
        persistSettings();
    });
    themeSelect?.addEventListener('change', () => {
        settings.theme = themeSelect.value;
        persistSettings();
        applyTheme();
    });
    captionsCheck?.addEventListener('change', () => {
        settings.captions = Boolean(captionsCheck.checked);
        persistSettings();
        applyCaptionsVisibility();
    });
    soundEffectsCheck?.addEventListener('change', () => {
        settings.soundEffects = Boolean(soundEffectsCheck.checked);
        persistSettings();
    });
    autoSpeakCheck?.addEventListener('change', () => {
        settings.autoSpeak = Boolean(autoSpeakCheck.checked);
        persistSettings();
    });
    autoSendCheck?.addEventListener('change', () => {
        settings.autoSend = Boolean(autoSendCheck.checked);
        persistSettings();
    });
    continuousCheck?.addEventListener('change', () => {
        settings.continuous = Boolean(continuousCheck.checked);
        persistSettings();
    });
    testMicBtn?.addEventListener('click', () => { void runMicSelfTest(); });
    testTtsBtn?.addEventListener('click', () => {
        const sample = activeLanguage().startsWith('en')
            ? 'Hello, this is a voice playback test for EduRepo AI.'
            : 'Xin chào, đây là bài nghe thử giọng đọc tiếng Việt của EduRepo AI.';
        speak(sample, { force: true });
    });

    // Bridge with host Chatbot form & real RAG SSE events
    const onFormSubmit = () => {
        if (!panel.hidden && (finalText || textarea.value.trim())) {
            awaitingAnswer = true;
            if (!['RETRIEVING', 'THINKING'].includes(stateManager.state)) {
                transition('THINKING', 'Đang xử lý câu hỏi…');
            }
        }
    };

    const onVoiceStage = event => {
        if (event.detail?.scope !== scope) return;
        if (!awaitingAnswer && panel.hidden) return;
        const mapped = mapBackendStageToVoiceState(event.detail.stage, event.detail.message);
        transition(mapped.state, mapped.message);
    };

    const onVoiceDelta = event => {
        if (event.detail?.scope !== scope) return;
        if (panel.hidden && !awaitingAnswer) return;
        updateStreamingAiTranscript(event.detail.delta || '');
    };

    const onVoiceAnswer = event => {
        if (event.detail?.scope !== scope) return;
        const answerText = String(event.detail.text || '');
        const messageId = event.detail.messageId ? String(event.detail.messageId) : '';
        clearStreamingAiRow();
        if (answerText) {
            spokenText = answerText;
            appendTranscriptEntry('ai', cleanSpeechText(answerText) || answerText, { id: messageId, dedupe: true });
        }
        if (!awaitingAnswer) return;
        awaitingAnswer = false;
        transition('IDLE', 'EduRepo AI đã trả lời.');
        if ((autoSpeakCheck?.checked || settings.autoSpeak) && settings.speakerEnabled && spokenText) {
            speak(spokenText);
        } else {
            continueConversation();
        }
    };

    const onVoiceError = event => {
        if (event.detail?.scope !== scope) return;
        clearStreamingAiRow();
        if (!awaitingAnswer && panel.hidden) return;
        awaitingAnswer = false;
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
        clearStreamingAiRow();
        if (!awaitingAnswer) return;
        awaitingAnswer = false;
        transition('IDLE', 'Đã dừng tạo câu trả lời.');
    };

    const onVisibilityChange = () => {
        if (document.hidden) {
            visualizer.stop();
            if (['CONNECTING', 'REQUESTING_PERMISSION', 'LISTENING', 'RECORDING'].includes(stateManager.state)) {
                cancelRecording({ targetState: 'IDLE', message: 'Đã tạm ngắt micro khi chuyển tab.' });
            }
        } else if (isModalVisible()) {
            visualizer.start();
            visualizer.resumeIfVisible();
        }
    };

    const onPageHide = () => {
        cancelRecording({ targetState: 'IDLE', message: 'Sẵn sàng' });
        stopSpeaking({ nextState: null });
        visualizer.dispose();
    };

    const onOffline = () => {
        if (isModalVisible() && ['CONNECTING', 'LISTENING', 'RECORDING', 'TRANSCRIBING', 'RETRIEVING', 'THINKING'].includes(stateManager.state)) {
            releaseAudio();
            closeSocket();
            awaitingAnswer = false;
            transition('DISCONNECTED', 'Mất kết nối mạng trong phiên hội thoại.', {
                errorCode: 'OFFLINE',
                guidance: errorGuidanceForCode('OFFLINE')
            });
        }
    };

    const onOnline = () => {
        if (stateManager.state === 'DISCONNECTED') {
            transition('IDLE', 'Đã khôi phục kết nối mạng. Bạn có thể nói tiếp.');
        }
    };

    const onKeyDown = event => {
        if (!isModalVisible()) return;
        if (event.key === 'Escape') {
            if (settingsOpen) {
                setSettingsDrawerOpen(false);
            } else {
                closePanel({ focusKeyboard: false });
            }
        }
    };

    form.addEventListener('submit', onFormSubmit);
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

    syncControlsFromSettings();
    refreshVoices();
    renderTranscriptEmptyIfNeeded();
    statusReady = loadStatus();

    function destroy() {
        closePanel({ focusKeyboard: false });
        visualizer.dispose();
        form.removeEventListener?.('submit', onFormSubmit);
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
        close: () => closePanel({ focusKeyboard: false }),
        stop: stopAll,
        end: endSession,
        interrupt: () => interruptAi({ resumeListening: true }),
        destroy,
        getState: () => stateManager.state,
        diagnostics: () => collectVoiceDiagnostics({
            statusConfig,
            phase: stateManager.state,
            provider,
            lastErrorCode,
            lastErrorMessage
        }),
        isOpen: () => starting || ['CONNECTING', 'REQUESTING_PERMISSION', 'LISTENING', 'RECORDING', 'TRANSCRIBING'].includes(stateManager.state)
    };
}
