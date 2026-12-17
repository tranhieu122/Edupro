import { collectVoiceDiagnostics, microphoneErrorMessage, selectSpeechVoice, ttsErrorMessage } from '../assistant-voice.js?v=22.1';

const root = document.querySelector('[data-voice-admin]');
if (root) {
    const metric = name => root.querySelector(`[data-voice-metric="${name}"]`);
    const diagEl = name => root.querySelector(`[data-voice-diag="${name}"]`);
    const diagResult = root.querySelector('[data-voice-diag-result]');
    const state = root.querySelector('[data-voice-admin-state]');
    const trend = root.querySelector('[data-voice-admin-trend]');
    const providers = root.querySelector('[data-voice-admin-providers]');
    const errors = root.querySelector('[data-voice-admin-errors]');
    const latency = root.querySelector('[data-voice-admin-latency]');
    const number = new Intl.NumberFormat('vi-VN');
    let latestVoiceStatus = null;
    let diagState = 'IDLE';
    let lastErrorCode = '';
    let lastErrorMessage = '';
    const modelNames = {
        READY: 'Vosk Local sẵn sàng',
        NOT_LOADED: 'Chưa khởi tạo',
        MODEL_MISSING: 'Thiếu model',
        MODEL_LOAD_FAILED: 'Không tải được model',
        NATIVE_UNAVAILABLE: 'Thiếu native library',
        DISABLED: 'Đã tắt'
    };

    function render(data) {
        state.textContent = modelNames[data.modelStatus] || data.modelStatus || 'Không rõ';
        state.dataset.ready = String(data.modelStatus === 'READY');
        metric('activeSessions').textContent = number.format(data.activeSessions || 0);
        metric('completed').textContent = number.format((data.completed || 0) + (data.failed || 0));
        metric('completionRate').textContent = `${data.completionRate || 0}%`;
        metric('failed').textContent = number.format(data.failed || 0);
        metric('errorRate').textContent = `${data.errorRate || 0}%`;
        metric('fallback').textContent = number.format(data.fallback || 0);
        metric('fallbackRate').textContent = `${data.fallbackRate || 0}%`;
        metric('latency').textContent = data.averageLatencyMillis === '' ? 'Chưa có dữ liệu'
            : `${number.format(data.averageLatencyMillis)} / ${number.format(data.p95LatencyMillis)} ms`;
        metric('modelStatus').textContent = modelNames[data.modelStatus] || data.modelStatus || 'Không rõ';
        metric('modelLoadMillis').textContent = data.modelLoadMillis ? `${number.format(data.modelLoadMillis)} ms` : 'Chưa tải';
        metric('audioSeconds').textContent = `${number.format(data.audioSeconds || 0)} giây`;
        metric('heapUsedBytes').textContent = `${number.format(Math.round((data.heapUsedBytes || 0) / 1048576))} MB`;
        metric('processCpuPercent').textContent = data.processCpuPercent == null ? 'Chưa có dữ liệu' : `${data.processCpuPercent}%`;
        metric('voiceApiCostUsd').textContent = '$0';
        renderBreakdown(providers, [
            ['Vosk Local', data.voskStarts || 0],
            ['Browser Recognition', data.fallback || 0]
        ]);
        renderBreakdown(errors, Object.entries(data.errorGroups || {}), 'Chưa có lỗi.');
        renderBreakdown(latency, Object.entries(data.latencyBuckets || {}), 'Chưa có kết quả nhận dạng.');
        const hourly = Array.isArray(data.trend) ? data.trend : [];
        trend.replaceChildren();
        if (!hourly.some(value => value > 0)) {
            trend.textContent = 'Chưa có lượt sử dụng Voice hôm nay.';
            return;
        }
        const max = Math.max(1, ...hourly);
        hourly.forEach((value, hour) => {
            const bar = document.createElement('span');
            bar.className = 'voice-admin-hour';
            bar.style.setProperty('--hour-height', `${Math.max(3, value / max * 100)}%`);
            bar.title = `${hour}:00 · ${number.format(value)} lượt`;
            bar.setAttribute('aria-label', bar.title);
            bar.tabIndex = 0;
            const fill = document.createElement('span');
            fill.className = 'voice-admin-hour-fill';
            const label = document.createElement('small');
            label.textContent = hour % 3 === 0 ? `${hour}h` : '';
            bar.append(fill, label);
            trend.append(bar);
        });
    }

    function renderBreakdown(target, entries, emptyText = 'Chưa có lượt sử dụng.') {
        target.replaceChildren();
        const total = entries.reduce((sum, [, value]) => sum + value, 0);
        if (!total) { target.textContent = emptyText; return; }
        for (const [label, value] of entries) {
            const row = document.createElement('div');
            row.className = 'voice-admin-breakdown-row';
            const title = document.createElement('span');
            title.textContent = label;
            const count = document.createElement('strong');
            count.textContent = number.format(value);
            const track = document.createElement('span');
            track.className = 'voice-admin-breakdown-track';
            const fill = document.createElement('span');
            fill.style.width = `${value / total * 100}%`;
            track.append(fill);
            row.append(title, count, track);
            target.append(row);
        }
    }

    async function refreshDiagnostics() {
        if (!diagEl('browser')) return;
        try {
            const voiceResp = await fetch('/api/assistant/voice/status', { credentials: 'same-origin', cache: 'no-store' });
            if (voiceResp.ok && !voiceResp.redirected) latestVoiceStatus = await voiceResp.json();
        } catch (_) {
            latestVoiceStatus = null;
        }
        const diag = await collectVoiceDiagnostics({
            statusConfig: latestVoiceStatus,
            phase: diagState,
            provider: latestVoiceStatus?.provider || 'DISABLED',
            lastErrorCode,
            lastErrorMessage
        });
        const setDiag = (key, text) => {
            const node = diagEl(key);
            if (node) node.textContent = text;
        };
        setDiag('browser', diag.browser);
        setDiag('secureContext', diag.secureContext ? 'Có (HTTPS / localhost)' : 'Không (trình duyệt sẽ chặn micro)');
        setDiag('microphonePermission', diag.microphonePermission);
        setDiag('microphoneCount', diag.microphoneCount == null ? 'Không rõ' : `${diag.microphoneCount} thiết bị`);
        setDiag('audioApis', `${diag.mediaRecorderSupported ? 'MediaRecorder ✓' : 'MediaRecorder ✗'} / ${diag.audioWorkletSupported ? 'AudioWorklet ✓' : 'AudioWorklet ✗'}`);
        setDiag('speechRecognition', diag.speechRecognitionSupported ? 'Có hỗ trợ' : 'Không hỗ trợ');
        setDiag('speechSynthesis', diag.speechSynthesisSupported ? `Có (${diag.voiceCount} giọng)` : 'Không hỗ trợ');
        setDiag('vietnameseVoices', diag.vietnameseVoicesAvailable ? `Có (${diag.vietnameseVoiceCount} giọng vi)` : 'Chưa cài giọng vi riêng');
        setDiag('backendProviders', `STT: ${diag.sttProvider} (${diag.voskStatus}) · TTS: ${diag.ttsProvider}`);
        setDiag('missingConfig', diag.missingConfig.length ? diag.missingConfig.join(', ') : 'Không có');
        setDiag('currentState', diag.currentState);
        setDiag('lastError', diag.lastErrorCode ? `${diag.lastErrorCode}: ${diag.lastErrorMessage}` : 'Không có');
    }

    async function testMicrophone() {
        if (!diagResult) return;
        diagState = 'TESTING_MIC';
        diagResult.textContent = 'Đang kiểm tra quyền và luồng âm thanh micro…';
        await refreshDiagnostics();
        if (globalThis.isSecureContext === false) {
            lastErrorCode = 'INSECURE_CONTEXT';
            lastErrorMessage = microphoneErrorMessage({ code: 'INSECURE_CONTEXT' });
            diagState = 'ERROR';
            diagResult.textContent = lastErrorMessage;
            await refreshDiagnostics();
            return;
        }
        if (!navigator?.mediaDevices?.getUserMedia) {
            lastErrorCode = 'MEDIA_DEVICES_UNSUPPORTED';
            lastErrorMessage = microphoneErrorMessage({ code: 'MEDIA_DEVICES_UNSUPPORTED' });
            diagState = 'ERROR';
            diagResult.textContent = lastErrorMessage;
            await refreshDiagnostics();
            return;
        }
        let stream = null;
        try {
            stream = await navigator.mediaDevices.getUserMedia({ audio: true });
            const track = stream.getAudioTracks()[0];
            const ok = Boolean(track && track.readyState === 'live');
            lastErrorCode = '';
            lastErrorMessage = '';
            diagState = 'IDLE';
            diagResult.textContent = ok
                ? `Kiểm tra Micro thành công: track đang hoạt động (${track.muted ? 'đang bị mute' : 'sẵn sàng thu âm'}).`
                : 'Đã cấp quyền nhưng không nhận được audio track hoạt động từ micro.';
        } catch (err) {
            lastErrorCode = err?.name || 'MIC_ERROR';
            lastErrorMessage = microphoneErrorMessage(err) || `Không truy cập được micro (${lastErrorCode}).`;
            diagState = 'ERROR';
            diagResult.textContent = lastErrorMessage;
        } finally {
            stream?.getTracks().forEach(t => { try { t.stop(); } catch (_) {} });
            await refreshDiagnostics();
        }
    }

    function testVietnameseTts() {
        if (!diagResult) return;
        if (!globalThis.speechSynthesis || !globalThis.SpeechSynthesisUtterance) {
            lastErrorCode = 'TTS_UNSUPPORTED';
            lastErrorMessage = 'Trình duyệt không hỗ trợ Web Speech Synthesis.';
            diagState = 'ERROR';
            diagResult.textContent = lastErrorMessage;
            void refreshDiagnostics();
            return;
        }
        try { globalThis.speechSynthesis.cancel(); } catch (_) {}
        const sample = 'Xin chào, đây là bài kiểm tra giọng nói tiếng Việt trên EduRepo.';
        const utterance = new SpeechSynthesisUtterance(sample);
        const voices = globalThis.speechSynthesis.getVoices?.() || [];
        const { voice, hasLanguageVoice } = selectSpeechVoice(voices, '', 'vi-VN');
        utterance.lang = voice?.lang || 'vi-VN';
        if (voice) utterance.voice = voice;
        diagState = 'SPEAKING';
        diagResult.textContent = hasLanguageVoice
            ? `Đang đọc thử tiếng Việt bằng giọng: ${voice.name} (${voice.lang}).`
            : 'Đang đọc thử bằng giọng mặc định hệ thống (chưa có giọng vi-VN riêng trên máy).';
        utterance.onend = () => {
            diagState = 'IDLE';
            lastErrorCode = '';
            lastErrorMessage = '';
            diagResult.textContent = 'Đọc thử tiếng Việt hoàn tất.';
            void refreshDiagnostics();
        };
        utterance.onerror = event => {
            const code = event?.error || 'synthesis-failed';
            if (code === 'canceled' || code === 'interrupted') return;
            diagState = 'ERROR';
            lastErrorCode = `TTS_${code}`;
            lastErrorMessage = ttsErrorMessage(code);
            diagResult.textContent = lastErrorMessage;
            void refreshDiagnostics();
        };
        setTimeout(() => globalThis.speechSynthesis.speak(utterance), 60);
        void refreshDiagnostics();
    }

    root.querySelector('[data-voice-diag-refresh]')?.addEventListener('click', () => { void refreshDiagnostics(); });
    root.querySelector('[data-voice-diag-mic]')?.addEventListener('click', () => { void testMicrophone(); });
    root.querySelector('[data-voice-diag-tts]')?.addEventListener('click', () => { testVietnameseTts(); });
    globalThis.speechSynthesis?.addEventListener?.('voiceschanged', () => { void refreshDiagnostics(); });

    async function refresh() {
        if (document.hidden) return;
        try {
            const response = await fetch('/api/admin/voice/status', { credentials: 'same-origin', cache: 'no-store' });
            if (!response.ok || response.redirected) throw new Error('Voice status unavailable');
            render(await response.json());
        } catch (_) {
            state.textContent = 'Không tải được trạng thái Voice';
            state.dataset.ready = 'false';
        }
        await refreshDiagnostics();
    }
    void refresh();
    const timer = setInterval(refresh, 30000);
    window.addEventListener('pagehide', () => clearInterval(timer), { once: true });
}
