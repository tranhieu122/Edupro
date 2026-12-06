function getSpeechRecognitionClass() {
    return globalThis.SpeechRecognition || globalThis.webkitSpeechRecognition || null;
}

export function browserRecognitionErrorMessage(code) {
    switch (code) {
        case 'not-allowed':
            return 'Trình duyệt đã chặn quyền micro. Hãy bấm biểu tượng ổ khóa trên thanh địa chỉ, cho phép micro và thử lại.';
        case 'service-not-allowed':
            return 'Dịch vụ nhận dạng giọng nói của trình duyệt đang bị tắt hoặc bị hạn chế (ví dụ trình duyệt nhúng). Hãy thử Chrome/Edge hoặc dùng Vosk Local.';
        case 'audio-capture':
            return 'Không thu được âm thanh từ micro. Hãy kiểm tra thiết bị micro mặc định trên Windows và quyền truy cập của trình duyệt.';
        case 'network':
            return 'Dịch vụ nhận dạng của trình duyệt không kết nối được mạng. Hãy kiểm tra kết nối mạng hoặc chuyển sang Vosk Local.';
        case 'no-speech':
            return 'Chưa nghe thấy giọng nói. Hãy nói rõ gần micro rồi bấm "Bắt đầu nói" để thử lại.';
        case 'aborted':
            return 'Phiên nhận dạng giọng nói đã bị ngắt. Hãy bấm "Bắt đầu nói" để thử lại.';
        case 'language-not-supported':
            return 'Trình duyệt không hỗ trợ ngôn ngữ đã chọn trên thiết bị này.';
        default:
            return 'Nhận dạng giọng nói trên trình duyệt chưa hoàn tất. Hãy thử lại hoặc dùng Vosk Local.';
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
            return 'Yêu cầu khởi động micro bị gián đoạn. Hãy thử bấm "Bắt đầu nói" lại.';
        case 'OverconstrainedError':
            return 'Cấu hình thu âm không tương thích với micro hiện tại. Hãy thử lại.';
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
    const langLower = String(language || 'vi-VN').toLowerCase();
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
        mediaRecorderSupported,
        speechRecognitionSupported,
        speechSynthesisSupported,
        microphonePermission,
        microphoneCount,
        voiceCount: voices.length,
        vietnameseVoiceCount,
        vietnameseVoicesAvailable: vietnameseVoiceCount > 0,
        backendEnabled: Boolean(statusConfig?.enabled),
        sttProvider: statusConfig?.stt?.provider || statusConfig?.provider || provider,
        voskStatus: statusConfig?.voskStatus || 'UNKNOWN',
        ttsProvider: statusConfig?.tts?.provider || (speechSynthesisSupported ? 'BROWSER_SPEECH_SYNTHESIS' : 'DISABLED'),
        missingConfig: Array.isArray(statusConfig?.missingConfig) ? statusConfig.missingConfig : [],
        currentState: phase,
        activeProvider: provider,
        lastErrorCode: lastErrorCode || '',
        lastErrorMessage: lastErrorMessage || ''
    };
}

function backendErrorMessage(code) {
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
        case 'VOICE_BUSY':
            return 'Máy chủ nhận dạng giọng nói đang bận. Hãy thử lại sau giây lát hoặc chuyển sang nhận dạng trình duyệt.';
        case 'NATIVE_UNAVAILABLE':
        case 'RECOGNITION_FAILED':
            return 'Vosk Local tạm thời không xử lý được âm thanh. Bạn có thể thử lại hoặc chuyển sang nhận dạng trình duyệt.';
        default:
            return `Nhận dạng chưa hoàn tất (${code || 'ERROR'}). Hãy thử lại.`;
    }
}

export function mountAssistantVoice({ host, openHost, trigger, textarea, form, scope, getLatestAnswer }) {
    if (!host || !textarea || !form || host.querySelector('[data-voice-panel]')) return null;
    if (!document.querySelector('link[data-assistant-voice-style]')) {
        const sheet = document.createElement('link');
        sheet.rel = 'stylesheet';
        sheet.href = '/css/components/assistant-voice.css?v=7';
        sheet.dataset.assistantVoiceStyle = '';
        document.head.append(sheet);
    }
    const panel = document.createElement('section');
    panel.className = 'assistant-voice-panel';
    panel.dataset.voicePanel = '';
    panel.hidden = true;
    panel.id = `assistant-voice-panel-${scope}`;
    const WAVE_BARS = 44;
    const waveSpans = Array.from({ length: WAVE_BARS }, () => '<span></span>').join('');
    panel.innerHTML = `<div class="assistant-voice-bar">
        <div class="assistant-voice-wave" data-voice-wave aria-hidden="true">${waveSpans}</div>
        <div class="assistant-voice-controls">
            <button type="button" class="assistant-voice-icon-btn assistant-voice-icon-btn--primary" data-voice-record aria-label="Bắt đầu nói" title="Bắt đầu nói">
                <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z"/><path d="M19 10v2a7 7 0 0 1-14 0v-2"/><line x1="12" y1="19" x2="12" y2="22"/></svg>
            </button>
            <button type="button" class="assistant-voice-icon-btn assistant-voice-icon-btn--stop" data-voice-stop hidden aria-label="Dừng thu" title="Dừng thu">
                <span class="assistant-voice-stop-square" aria-hidden="true"></span>
            </button>
            <button type="button" class="assistant-voice-icon-btn assistant-voice-icon-btn--send" data-voice-send hidden aria-label="Gửi câu hỏi" title="Gửi câu hỏi">
                <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M5 12h14"/><path d="m12 5 7 7-7 7"/></svg>
            </button>
            <button type="button" class="assistant-voice-icon-btn" data-voice-speak aria-label="Đọc trả lời" title="Đọc trả lời">
                <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"/><path d="M15.54 8.46a5 5 0 0 1 0 7.07"/><path d="M19.07 4.93a10 10 0 0 1 0 14.14"/></svg>
            </button>
            <button type="button" class="assistant-voice-icon-btn" data-voice-pause hidden aria-label="Tạm dừng đọc" title="Tạm dừng">
                <svg viewBox="0 0 24 24" width="15" height="15" fill="currentColor" aria-hidden="true"><rect x="6" y="5" width="4" height="14" rx="1"/><rect x="14" y="5" width="4" height="14" rx="1"/></svg>
            </button>
            <button type="button" class="assistant-voice-icon-btn" data-voice-interrupt hidden aria-label="Ngắt lời" title="Ngắt lời">
                <span class="assistant-voice-stop-square" aria-hidden="true"></span>
            </button>
            <button type="button" class="assistant-voice-icon-btn assistant-voice-icon-btn--ghost" data-voice-cancel hidden aria-label="Hủy" title="Hủy">
                <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true"><path d="M18 6 6 18M6 6l12 12"/></svg>
            </button>
            <button type="button" class="assistant-voice-icon-btn assistant-voice-icon-btn--ghost" data-voice-close aria-label="Kết thúc chế độ giọng nói" title="Đóng">
                <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true"><path d="M18 6 6 18M6 6l12 12"/></svg>
            </button>
            <details class="assistant-voice-settings">
                <summary class="assistant-voice-icon-btn assistant-voice-icon-btn--ghost" aria-label="Cài đặt giọng nói" title="Cài đặt">
                    <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1Z"/></svg>
                </summary>
                <div class="assistant-voice-settings-popover">
                    <label>Ngôn ngữ <select data-voice-lang aria-label="Ngôn ngữ nhận dạng"><option value="vi-VN">Tiếng Việt (vi-VN)</option><option value="en-US">English (en-US)</option></select></label>
                    <label>Nguồn nhận dạng <select data-voice-engine aria-label="Nguồn nhận dạng"><option value="AUTO">Tự động (Whisper large-v3-turbo)</option><option value="WHISPER_LOCAL">Whisper large-v3-turbo (offline)</option><option value="BROWSER_NATIVE">Trình duyệt (Web Speech)</option><option value="VOSK_LOCAL">Vosk Local (offline nhẹ)</option></select></label>
                    <label><input type="checkbox" data-voice-auto-send> Tự động gửi sau khi nhận dạng</label>
                    <label><input type="checkbox" data-voice-auto-speak checked> Tự động đọc câu trả lời</label>
                    <label><input type="checkbox" data-voice-continuous> Tiếp tục lắng nghe sau câu trả lời</label>
                    <label><input type="checkbox" data-voice-captions checked> Hiện phụ đề</label>
                    <label>Tốc độ đọc <input type="range" data-voice-rate min="0.7" max="1.5" step="0.1" value="1"></label>
                    <label>Âm lượng <input type="range" data-voice-volume min="0" max="1" step="0.1" value="1"></label>
                    <label>Giọng đọc <select data-voice-voice aria-label="Giọng đọc"><option value="">Mặc định</option></select></label>
                    <div class="assistant-voice-diag-actions">
                        <button type="button" data-voice-test-mic>Kiểm tra micro</button>
                        <button type="button" data-voice-test-tts>Thử đọc tiếng Việt</button>
                    </div>
                    <p class="assistant-voice-diag-output" data-voice-diag-output hidden></p>
                </div>
            </details>
        </div>
    </div>
    <small class="sr-only" data-voice-provider>Đang kiểm tra nhận dạng</small>
    <div class="assistant-voice-meta">
        <p class="assistant-voice-status" data-voice-status role="status" aria-live="polite">Sẵn sàng</p>
        <button type="button" class="assistant-voice-fallback-btn" data-voice-browser-fallback hidden>Dùng nhận dạng trình duyệt</button>
    </div>
    <p class="assistant-voice-transcript" data-voice-transcript aria-live="polite"></p>`;
    const open = document.createElement('button');
    open.type = 'button';
    open.className = 'assistant-voice-open';
    open.title = 'Bắt đầu nói';
    open.setAttribute('aria-label', 'Bắt đầu nói');
    open.setAttribute('aria-controls', panel.id);
    open.setAttribute('aria-expanded', 'false');
    const micSvg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    micSvg.setAttribute('viewBox', '0 0 24 24');
    micSvg.setAttribute('width', '15');
    micSvg.setAttribute('height', '15');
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
    host.insertBefore(panel, form);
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
    const status = el('[data-voice-status]');
    const transcript = el('[data-voice-transcript]');
    const providerLabel = el('[data-voice-provider]');
    const record = el('[data-voice-record]');
    const stop = el('[data-voice-stop]');
    const cancel = el('[data-voice-cancel]');
    const closeBtn = el('[data-voice-close]');
    const send = el('[data-voice-send]');
    const browserFallbackBtn = el('[data-voice-browser-fallback]');
    const speakButton = el('[data-voice-speak]');
    const pause = el('[data-voice-pause]');
    const interrupt = el('[data-voice-interrupt]');
    const voiceSelect = el('[data-voice-voice]');
    const langSelect = el('[data-voice-lang]');
    const engineSelect = el('[data-voice-engine]');
    const testMicBtn = el('[data-voice-test-mic]');
    const testTtsBtn = el('[data-voice-test-tts]');
    const diagOutput = el('[data-voice-diag-output]');
    const waveContainer = el('[data-voice-wave]');
    const waveBars = waveContainer?.querySelectorAll ? [...waveContainer.querySelectorAll('span')] : [];
    const waveHistory = new Array(waveBars.length || WAVE_BARS).fill(0);

    function renderWaveform(rmsValue = 0) {
        if (!waveBars.length) return;
        const normalized = Math.min(1, Math.max(0, rmsValue * 9));
        waveHistory.shift();
        waveHistory.push(normalized);
        for (let i = 0; i < waveBars.length; i++) {
            const v = waveHistory[i];
            const prev = waveHistory[Math.max(0, i - 1)];
            const next = waveHistory[Math.min(waveHistory.length - 1, i + 1)];
            const smooth = v * 0.6 + (prev + next) * 0.2;
            const px = Math.round(4 + smooth * 22);
            waveBars[i].style.height = `${px}px`;
            waveBars[i].style.opacity = String((0.45 + smooth * 0.55).toFixed(2));
        }
    }

    function resetWaveform() {
        waveHistory.fill(0);
        for (let i = 0; i < waveBars.length; i++) {
            waveBars[i].style.height = '4px';
            waveBars[i].style.opacity = '0.45';
        }
    }

    let phase = 'IDLE';
    let provider = 'DISABLED';
    let socket = null;
    let recognition = null;
    let stream = null;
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
    let browserFallbackAvailable = false;

    function activeLanguage() {
        return langSelect?.value || statusConfig?.language || 'vi-VN';
    }

    function effectiveProvider() {
        const chosen = engineSelect?.value || 'AUTO';
        const hasBrowser = Boolean(getSpeechRecognitionClass());
        const canBrowser = hasBrowser && statusConfig?.browserFallbackEnabled !== false;
        const canWhisper = Boolean(statusConfig?.whisperReady || statusConfig?.provider === 'WHISPER_LOCAL');
        const canVosk = Boolean(statusConfig?.voskReady || statusConfig?.provider === 'VOSK_LOCAL');
        if (chosen === 'WHISPER_LOCAL') return canWhisper ? 'WHISPER_LOCAL' : provider;
        if (chosen === 'BROWSER_NATIVE') return canBrowser ? 'BROWSER_NATIVE' : provider;
        if (chosen === 'VOSK_LOCAL') return canVosk ? 'VOSK_LOCAL' : provider;
        if (canWhisper) return 'WHISPER_LOCAL';
        if (canBrowser) return 'BROWSER_NATIVE';
        return provider;
    }

    function continueConversation() {
        if (el('[data-voice-continuous]').checked && provider !== 'DISABLED'
                && phase === 'IDLE' && !awaitingAnswer) setTimeout(() => {
            if (phase === 'IDLE' && el('[data-voice-continuous]').checked) record.click();
        }, 350);
    }

    function recordError(code, message) {
        lastErrorCode = code || 'ERROR';
        lastErrorMessage = message || '';
    }

    function transition(next, message, { showFallback = false, errorCode = '' } = {}) {
        phase = next;
        if (next === 'ERROR' || next === 'DISCONNECTED') {
            recordError(errorCode || next, message);
        } else if (next === 'LISTENING' || next === 'RECOGNIZING' || next === 'SPEAKING') {
            browserFallbackAvailable = false;
        }
        browserFallbackAvailable = Boolean(showFallback && getSpeechRecognitionClass() && statusConfig?.browserFallbackEnabled !== false);
        panel.dataset.voiceState = next;
        status.textContent = message;
        notice.textContent = message;
        notice.hidden = !attempted || (!['ERROR', 'DISCONNECTED'].includes(next)
            && !(next === 'IDLE' && provider === 'DISABLED'));
        const recording = ['CONNECTING', 'REQUESTING_PERMISSION', 'LISTENING', 'RECOGNIZING', 'FINALIZING'].includes(next);
        record.hidden = recording || next === 'WAITING_FOR_AI';
        record.title = next === 'ERROR' || next === 'DISCONNECTED' ? 'Thử lại' : 'Bắt đầu nói';
        record.setAttribute('aria-label', record.title);
        stop.hidden = !['LISTENING', 'RECOGNIZING'].includes(next);
        cancel.hidden = !recording;
        if (closeBtn) closeBtn.hidden = recording;
        send.hidden = !finalText || recording;
        speakButton.hidden = recording || next === 'SPEAKING' || next === 'PAUSED';
        if (browserFallbackBtn) browserFallbackBtn.hidden = !browserFallbackAvailable || recording;
        pause.hidden = next !== 'SPEAKING' && next !== 'PAUSED';
        pause.title = next === 'PAUSED' ? 'Tiếp tục' : 'Tạm dừng';
        pause.setAttribute('aria-label', pause.title);
        interrupt.hidden = next !== 'SPEAKING' && next !== 'PAUSED';
        const active = recording || starting;
        for (const button of [open, trigger].filter(Boolean)) {
            button.dataset.voiceActive = active ? 'true' : 'false';
            button.setAttribute('aria-pressed', String(active));
            if (button === trigger && !button.classList.contains('mode-voice')) continue;
            const label = ['LISTENING', 'RECOGNIZING'].includes(next) ? 'Dừng nói'
                : active ? 'Hủy ghi âm' : 'Bắt đầu nói';
            button.title = label;
            button.setAttribute('aria-label', label);
        }
    }

    async function loadStatus() {
        try {
            const response = await fetch('/api/assistant/voice/status', { credentials: 'same-origin', cache: 'no-store' });
            if (response.status === 401 || response.status === 403 || response.redirected) {
                provider = 'DISABLED';
                providerLabel.textContent = 'Cần đăng nhập';
                record.disabled = true;
                transition('ERROR', 'Bạn cần đăng nhập để sử dụng tính năng giọng nói.', { errorCode: `HTTP_${response.status}` });
                return;
            }
            if (!response.ok) throw new Error(`HTTP_${response.status}`);
            statusConfig = await response.json();
            provider = statusConfig.provider || 'DISABLED';
            const hasBrowser = Boolean(getSpeechRecognitionClass());
            if (provider === 'BROWSER_NATIVE' && !hasBrowser) provider = 'DISABLED';
            if (statusConfig.language && langSelect) {
                langSelect.value = statusConfig.language === 'en-US' ? 'en-US' : 'vi-VN';
            }
            providerLabel.textContent = provider === 'WHISPER_LOCAL' ? 'Whisper large-v3-turbo · offline'
                : provider === 'VOSK_LOCAL' ? 'Vosk Local · trên máy chủ'
                : provider === 'BROWSER_NATIVE' ? 'Browser Recognition · trình duyệt' : 'Không khả dụng';
            transition('IDLE', provider === 'DISABLED' ? 'Nhận dạng giọng nói chưa khả dụng trên trình duyệt này.' : 'Sẵn sàng');
            record.disabled = provider === 'DISABLED';
        } catch (err) {
            provider = 'DISABLED';
            providerLabel.textContent = 'Không khả dụng';
            record.disabled = true;
            transition('ERROR', 'Không thể kiểm tra dịch vụ giọng nói. Hãy tải lại trang hoặc kiểm tra kết nối.', {
                errorCode: err?.message || 'STATUS_FETCH_FAILED'
            });
        }
    }

    function releaseAudio() {
        clearTimeout(maxTimer);
        maxTimer = null;
        clearInterval(vadTimer);
        vadTimer = null;
        clearTimeout(finalizeTimer);
        finalizeTimer = null;
        if (worklet) {
            try { worklet.port.onmessage = null; worklet.disconnect(); } catch (_) {}
            worklet = null;
        }
        stream?.getTracks().forEach(track => { try { track.stop(); } catch (_) {} });
        stream = null;
        audioContext?.close?.().catch(() => {});
        audioContext = null;
        if (recognition) {
            const activeRec = recognition;
            recognition = null;
            activeRec.onstart = activeRec.onresult = activeRec.onerror = activeRec.onend = null;
            try { activeRec.abort(); } catch (_) {}
        }
        panel.style.setProperty('--voice-level', '0');
        resetWaveform();
    }

    function closeSocket() {
        if (socket) {
            const activeSock = socket;
            socket = null;
            activeSock.onopen = activeSock.onmessage = activeSock.onerror = activeSock.onclose = null;
            try { activeSock.close(); } catch (_) {}
        }
    }

    function level(rms) {
        panel.style.setProperty('--voice-level', String(Math.min(1, Math.max(0, rms * 8))));
        renderWaveform(rms);
        const now = performance.now();
        if (!heardSpeech) noiseFloor = noiseFloor * 0.98 + rms * 0.02;
        const speech = rms > Math.max(0.012, noiseFloor * 2.8);
        if (speech) {
            if (!speechSince) speechSince = now;
            if (now - speechSince >= 220) heardSpeech = true;
            lastSpeech = now;
        } else speechSince = 0;
        if (heardSpeech && lastSpeech && now - lastSpeech > (statusConfig?.silenceTimeoutMs || 2000)
                && ['LISTENING', 'RECOGNIZING'].includes(phase)) stopRecording();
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
        transition('REQUESTING_PERMISSION', 'Đang xin quyền micro…');
        stream = await globalThis.navigator.mediaDevices.getUserMedia({ audio: {
            channelCount: 1, echoCancellation: true, noiseSuppression: true, autoGainControl: true
        } });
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
        worklet.port.onmessage = event => {
            if (!['LISTENING', 'RECOGNIZING'].includes(phase)) return;
            const { pcm, rms } = event.data;
            if (Number.isFinite(rms)) level(rms);
            if (pcm && socket?.readyState === WebSocket.OPEN) {
                if (socket.bufferedAmount > 128 * 1024) {
                    transition('ERROR', 'Âm thanh gửi chậm. Hãy thử lại.', { errorCode: 'AUDIO_BACKPRESSURE', showFallback: true });
                    releaseAudio();
                    closeSocket();
                } else socket.send(pcm);
            }
        };
        await audioContext.resume();
        transition('LISTENING', 'Đang lắng nghe…');
        maxTimer = setTimeout(stopRecording, (statusConfig?.maxRecordingSeconds || 120) * 1000);
        vadTimer = setInterval(() => {
            if (heardSpeech && lastSpeech && performance.now() - lastSpeech > (statusConfig?.silenceTimeoutMs || 2000)
                    && ['LISTENING', 'RECOGNIZING'].includes(phase)) stopRecording();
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

    function beginBrowser() {
        const RecognitionCtor = getSpeechRecognitionClass();
        if (!RecognitionCtor) {
            transition('ERROR', 'Trình duyệt không hỗ trợ Web Speech API. Hãy dùng Chrome/Edge hoặc Vosk Local.', { errorCode: 'SPEECH_RECOGNITION_UNSUPPORTED' });
            return;
        }
        if (globalThis.isSecureContext === false) {
            transition('ERROR', microphoneErrorMessage({ code: 'INSECURE_CONTEXT' }), { errorCode: 'INSECURE_CONTEXT' });
            return;
        }
        releaseAudio();
        closeSocket();
        notifyFallbackUsed();
        panel.dataset.voiceEngineActive = 'BROWSER_NATIVE';
        providerLabel.textContent = `Browser Recognition · ${activeLanguage()}`;
        const activeRec = new RecognitionCtor();
        recognition = activeRec;
        activeRec.lang = activeLanguage();
        activeRec.interimResults = true;
        activeRec.continuous = true;
        activeRec.maxAlternatives = 1;
        activeRec.onstart = () => {
            if (recognition !== activeRec) return;
            transition('LISTENING', 'Đang lắng nghe…');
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
            transcript.textContent = combined;
            if (combined) {
                textarea.value = combined.slice(0, 2000);
                textarea.dispatchEvent(new Event('input', { bubbles: true }));
                if (phase === 'LISTENING') transition('RECOGNIZING', 'Đang nhận dạng…');
            }
        };
        activeRec.onerror = event => {
            if (recognition !== activeRec) return;
            const code = event?.error || 'unknown';
            releaseAudio();
            if ((code === 'network' || code === 'service-not-allowed')
                    && statusConfig?.provider === 'VOSK_LOCAL'
                    && (engineSelect?.value || 'AUTO') === 'AUTO') {
                recognitionId = crypto.randomUUID();
                void beginVosk();
                return;
            }
            if (code === 'no-speech') {
                transition('IDLE', browserRecognitionErrorMessage('no-speech'));
                return;
            }
            transition('ERROR', browserRecognitionErrorMessage(code), { errorCode: code });
        };
        activeRec.onend = () => {
            if (recognition !== activeRec) return;
            recognition = null;
            const captured = finalText || transcript.textContent;
            if (phase !== 'ERROR' && phase !== 'IDLE') finishTranscript(captured);
        };
        try {
            transition('CONNECTING', 'Đang khởi động nhận dạng trình duyệt…');
            activeRec.start();
        } catch (error) {
            releaseAudio();
            const code = error?.name === 'NotAllowedError' ? 'not-allowed' : (error?.name || 'start-failed');
            transition('ERROR', browserRecognitionErrorMessage(code), { errorCode: code });
            return;
        }
        maxTimer = setTimeout(stopRecording, (statusConfig?.maxRecordingSeconds || 120) * 1000);
    }

    async function beginVosk(serverProvider = 'VOSK_LOCAL') {
        releaseAudio();
        closeSocket();
        const activeServerProvider = serverProvider === 'WHISPER_LOCAL' ? 'WHISPER_LOCAL' : 'VOSK_LOCAL';
        panel.dataset.voiceEngineActive = activeServerProvider;
        providerLabel.textContent = activeServerProvider === 'WHISPER_LOCAL'
            ? 'Whisper large-v3-turbo · offline'
            : 'Vosk Local · trên máy chủ';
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
                language: activeLanguage()
            }));
        };
        activeSock.onmessage = async event => {
            if (socket !== activeSock) return;
            let message;
            try { message = JSON.parse(event.data); } catch (_) { return; }
            if (message.recognitionId && message.recognitionId !== recognitionId) return;
            if (message.type === 'RECOGNITION_STARTED') {
                try { await beginAudio(); }
                catch (error) {
                    releaseAudio(); closeSocket();
                    const microphoneIssue = microphoneErrorMessage(error);
                    if (microphoneIssue) {
                        transition('ERROR', microphoneIssue, { errorCode: error?.name || error?.code || 'MIC_ERROR' });
                    } else {
                        transition('ERROR', 'Không thể khởi tạo âm thanh Vosk trên trình duyệt này.', {
                            errorCode: error?.name || 'AUDIO_INIT_FAILED',
                            showFallback: true
                        });
                    }
                }
            } else if (message.type === 'PARTIAL_TRANSCRIPT') {
                const text = String(message.text || '').trim();
                if (text) {
                    transcript.textContent = text;
                    if (phase === 'LISTENING') transition('RECOGNIZING', 'Đang nhận dạng…');
                }
            } else if (message.type === 'FINAL_TRANSCRIPT') {
                finishTranscript(message.text || '');
                closeSocket();
            } else if (message.type === 'ERROR') {
                releaseAudio(); closeSocket();
                const code = message.code || 'ERROR';
                const canFallback = ['NATIVE_UNAVAILABLE', 'RECOGNITION_FAILED', 'VOICE_BUSY', 'AUDIO_BACKPRESSURE'].includes(code);
                transition('ERROR', backendErrorMessage(code), { errorCode: code, showFallback: canFallback });
            }
        };
        activeSock.onclose = () => {
            if (socket !== activeSock) return;
            socket = null;
            if (['CONNECTING', 'REQUESTING_PERMISSION', 'LISTENING', 'RECOGNIZING', 'FINALIZING'].includes(phase)) {
                releaseAudio();
                transition('DISCONNECTED', 'Mất kết nối nhận dạng. Hãy thử lại hoặc dùng nhận dạng trình duyệt.', {
                    errorCode: 'WS_CLOSED',
                    showFallback: true
                });
            }
        };
        activeSock.onerror = () => {
            if (socket !== activeSock) return;
            releaseAudio(); closeSocket();
            transition('ERROR', 'Không kết nối được Voice Local. Hãy thử lại hoặc dùng nhận dạng trình duyệt.', {
                errorCode: 'WS_ERROR',
                showFallback: true
            });
        };
    }

    function finishTranscript(value) {
        releaseAudio();
        finalText = String(value || '').trim().slice(0, 2000);
        transcript.textContent = finalText;
        if (!finalText) { transition('IDLE', 'Chưa nghe rõ lời nói. Hãy thử lại.'); return; }
        textarea.value = finalText;
        textarea.dispatchEvent(new Event('input', { bubbles: true }));
        transition('IDLE', 'Đã nhận dạng. Kiểm tra câu hỏi rồi bấm Gửi.');
        if (el('[data-voice-auto-send]').checked) submitTranscript();
    }

    function stopRecording() {
        if (!['LISTENING', 'RECOGNIZING'].includes(phase)) return;
        if (socket?.readyState === WebSocket.OPEN) {
            const isWhisper = panel.dataset.voiceEngineActive === 'WHISPER_LOCAL';
            releaseAudio();
            transition('FINALIZING', isWhisper ? 'Đang phiên âm bằng Whisper…' : 'Đang hoàn tất nhận dạng…');
            socket.send(JSON.stringify({ type: 'STOP', recognitionId }));
            finalizeTimer = setTimeout(() => {
                if (phase === 'FINALIZING') {
                    const fallbackText = transcript.textContent;
                    closeSocket();
                    finishTranscript(fallbackText);
                }
            }, isWhisper ? 35000 : 5000);
        } else {
            const captured = finalText || transcript.textContent;
            releaseAudio();
            finishTranscript(captured);
        }
    }

    function cancelRecording() {
        if (socket && socket.readyState === WebSocket.OPEN && recognitionId) {
            try { socket.send(JSON.stringify({ type: 'CANCEL', recognitionId })); } catch (_) {}
        }
        releaseAudio(); closeSocket();
        recognitionId = null;
        finalText = '';
        transcript.textContent = '';
        if (phase !== 'IDLE') transition('IDLE', 'Đã hủy nhận dạng.');
    }

    function submitTranscript() {
        const textToSend = (textarea.value || finalText || '').trim();
        if (!textToSend) return;
        textarea.value = textToSend;
        textarea.dispatchEvent(new Event('input', { bubbles: true }));
        awaitingAnswer = true;
        transition('WAITING_FOR_AI', 'Đang chờ EduRepo AI trả lời…');
        form.requestSubmit();
        finalText = '';
    }

    function stopSpeaking() {
        speakingToken++;
        clearTimeout(speakTimer);
        speakTimer = null;
        try { globalThis.speechSynthesis?.cancel(); } catch (_) {}
        if (phase === 'SPEAKING' || phase === 'PAUSED') transition('IDLE', 'Đã dừng đọc.');
    }

    function speak(value) {
        if (!globalThis.speechSynthesis || !globalThis.SpeechSynthesisUtterance) {
            transition('ERROR', 'Trình duyệt không hỗ trợ đọc câu trả lời (SpeechSynthesis).', { errorCode: 'TTS_UNSUPPORTED' });
            return;
        }
        const candidate = value || spokenText || (typeof getLatestAnswer === 'function' ? getLatestAnswer() : '');
        const cleaned = cleanSpeechText(candidate);
        if (!cleaned) {
            transition('IDLE', 'Chưa có câu trả lời nào để đọc.');
            return;
        }
        // Ngăn chatbot tự nghe lại giọng đọc TTS của chính mình thành câu hỏi mới
        if (phase === 'LISTENING' || phase === 'RECOGNIZING') {
            stopRecording();
        }
        const wasBusy = Boolean(globalThis.speechSynthesis.speaking || globalThis.speechSynthesis.pending);
        stopSpeaking();
        spokenText = cleaned;
        const token = ++speakingToken;
        const pieces = splitSpeechChunks(spokenText, 180);
        if (!pieces.length) return;
        const lang = activeLanguage();
        const voices = globalThis.speechSynthesis.getVoices?.() || [];
        const { voice, hasLanguageVoice } = selectSpeechVoice(voices, voiceSelect.value, lang);
        let index = 0;

        const next = () => {
            if (token !== speakingToken) return;
            if (index >= pieces.length) {
                transition('IDLE', 'Đã đọc xong.');
                continueConversation();
                return;
            }
            const utterance = new SpeechSynthesisUtterance(pieces[index++]);
            utterance.lang = voice?.lang || lang;
            utterance.rate = Number(el('[data-voice-rate]').value) || 1;
            utterance.volume = Number(el('[data-voice-volume]').value) ?? 1;
            if (voice) utterance.voice = voice;
            utterance.onend = next;
            utterance.onerror = event => {
                if (token !== speakingToken) return;
                const code = event?.error || 'synthesis-failed';
                if (code === 'canceled' || code === 'interrupted') return;
                transition('ERROR', ttsErrorMessage(code), { errorCode: `TTS_${code}` });
            };
            globalThis.speechSynthesis.speak(utterance);
        };

        const note = !hasLanguageVoice && lang.toLowerCase().startsWith('vi')
            ? 'Đang đọc câu trả lời… (trình duyệt chưa có giọng tiếng Việt riêng, dùng giọng mặc định)'
            : 'Đang đọc câu trả lời…';
        transition('SPEAKING', note);
        if (wasBusy) {
            speakTimer = setTimeout(next, 60);
        } else {
            next();
        }
    }

    function refreshVoices() {
        if (!globalThis.speechSynthesis) return;
        const selected = voiceSelect.value;
        voiceSelect.replaceChildren(new Option('Mặc định', ''));
        (globalThis.speechSynthesis.getVoices?.() || []).forEach(voice => {
            voiceSelect.add(new Option(`${voice.name} (${voice.lang})`, voice.voiceURI));
        });
        voiceSelect.value = selected;
    }

    async function runMicSelfTest() {
        if (!diagOutput) return;
        diagOutput.hidden = false;
        diagOutput.textContent = 'Đang kiểm tra micro và cấu hình trình duyệt…';
        const diag = await collectVoiceDiagnostics({ statusConfig, phase, provider, lastErrorCode, lastErrorMessage });
        if (!diag.secureContext) {
            diagOutput.textContent = 'Lỗi: Trang không chạy trên HTTPS/localhost nên trình duyệt chặn micro.';
            return;
        }
        if (!diag.mediaDevicesSupported) {
            diagOutput.textContent = 'Lỗi: Trình duyệt không hỗ trợ navigator.mediaDevices.getUserMedia.';
            return;
        }
        let testStream = null;
        try {
            testStream = await globalThis.navigator.mediaDevices.getUserMedia({ audio: true });
            const track = testStream.getAudioTracks()[0];
            const active = Boolean(track && track.readyState === 'live' && !track.muted);
            diagOutput.textContent = `Micro OK (${diag.browser}, quyền: ${diag.microphonePermission}, thiết bị: ${diag.microphoneCount ?? '?'}, trạng thái track: ${active ? 'đang hoạt động' : 'im lặng/tắt tiếng'}). STT: ${diag.sttProvider}, Giọng đọc VN: ${diag.vietnameseVoiceCount}.`;
        } catch (err) {
            diagOutput.textContent = microphoneErrorMessage(err) || `Không mở được micro (${err?.name || 'ERROR'}).`;
        } finally {
            testStream?.getTracks().forEach(t => { try { t.stop(); } catch (_) {} });
        }
    }

    function startRecognition() {
        if (['REQUESTING_PERMISSION', 'LISTENING', 'RECOGNIZING', 'FINALIZING'].includes(phase)
                || socket || recognition) return;
        attempted = true;
        stopSpeaking();
        finalText = ''; transcript.textContent = '';
        heardSpeech = false; speechSince = 0; lastSpeech = 0;
        recognitionId = crypto.randomUUID();
        const chosen = effectiveProvider();
        if (chosen === 'WHISPER_LOCAL' || chosen === 'VOSK_LOCAL') void beginVosk(chosen);
        else beginBrowser();
    }

    async function openPanel() {
        panel.hidden = false;
        open.setAttribute('aria-expanded', 'true');
        if (starting) {
            launchToken++;
            starting = false;
            transition('IDLE', 'Đã hủy nhận dạng.');
            return;
        }
        if (['LISTENING', 'RECOGNIZING'].includes(phase)) { stopRecording(); return; }
        if (['CONNECTING', 'REQUESTING_PERMISSION'].includes(phase)) { cancelRecording(); return; }
        if (phase === 'FINALIZING') return;
        starting = true;
        attempted = true;
        const token = ++launchToken;
        transition('CONNECTING', 'Đang chuẩn bị micro…');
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
        cancelRecording();
        stopSpeaking();
        awaitingAnswer = false;
    }

    function closePanel() {
        stopAll();
        panel.hidden = true;
        open.setAttribute('aria-expanded', 'false');
    }

    open.addEventListener('click', openPanel);
    el('[data-voice-close]').addEventListener('click', closePanel);
    record.addEventListener('click', startRecognition);
    browserFallbackBtn?.addEventListener('click', () => {
        attempted = true;
        stopSpeaking();
        finalText = ''; transcript.textContent = '';
        recognitionId = crypto.randomUUID();
        beginBrowser();
    });
    stop.addEventListener('click', stopRecording);
    cancel.addEventListener('click', cancelRecording);
    send.addEventListener('click', submitTranscript);
    speakButton.addEventListener('click', () => {
        if (phase === 'SPEAKING' || phase === 'PAUSED') { stopSpeaking(); return; }
        speak(spokenText);
    });
    pause.addEventListener('click', () => {
        if (phase === 'SPEAKING') { globalThis.speechSynthesis?.pause(); transition('PAUSED', 'Đã tạm dừng đọc.'); }
        else if (phase === 'PAUSED') { globalThis.speechSynthesis?.resume(); transition('SPEAKING', 'Đang đọc câu trả lời…'); }
    });
    interrupt.addEventListener('click', stopSpeaking);
    testMicBtn?.addEventListener('click', () => { void runMicSelfTest(); });
    testTtsBtn?.addEventListener('click', () => {
        speak('Xin chào, đây là kiểm tra giọng nói tiếng Việt của EduRepo.');
    });
    form.addEventListener('submit', () => {
        if (!panel.hidden && (finalText || textarea.value.trim())) awaitingAnswer = true;
    });
    document.addEventListener('edurepo:voice-answer', event => {
        if (event.detail?.scope !== scope) return;
        const answerText = event.detail.text || '';
        if (answerText) spokenText = answerText;
        if (!awaitingAnswer) return;
        awaitingAnswer = false;
        transition('IDLE', 'EduRepo AI đã trả lời.');
        if (el('[data-voice-auto-speak]').checked && spokenText) speak(spokenText);
        else continueConversation();
    });
    el('[data-voice-captions]').addEventListener('change', event => {
        transcript.hidden = !event.target.checked;
    });
    document.addEventListener('visibilitychange', () => { if (document.hidden) cancelRecording(); });
    window.addEventListener('pagehide', () => { cancelRecording(); stopSpeaking(); });
    globalThis.speechSynthesis?.addEventListener?.('voiceschanged', refreshVoices);
    refreshVoices();
    statusReady = loadStatus();
    return {
        open: openPanel,
        close: closePanel,
        stop: stopAll,
        diagnostics: () => collectVoiceDiagnostics({ statusConfig, phase, provider, lastErrorCode, lastErrorMessage }),
        isOpen: () => starting || ['CONNECTING', 'REQUESTING_PERMISSION', 'LISTENING', 'RECOGNIZING', 'FINALIZING'].includes(phase)
    };
}
