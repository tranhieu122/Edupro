import { loadVoiceSettings } from './assistant-voice-state.js?v=3.1';

// Speech is derived only from the final answer. The stored Markdown stays intact.
export function cleanSpeechText(value) {
    const lines = String(value ?? '')
        .replace(/(?:```|~~~)[\s\S]*?(?:```|~~~|$)/g, '\n')
        .replace(/<\/?[a-z][^<>\n]*>/gi, ' ')
        .replace(/!\[[^\]\n]*\]\([^)\n]*\)/g, '')
        .replace(/\[([^\]\n]+)\]\([^)\n]+\)/g, '$1')
        .replace(/(?:https?:\/\/|www\.)\S+/gi, '')
        .replace(/\[(?:[DW]?\d+(?:\s*[,;]\s*[DW]?\d+)*)\]/gi, '')
        .replace(/&nbsp;/gi, ' ').replace(/&amp;/gi, '&')
        .split(/\r?\n/);
    const result = [];
    for (let line of lines) {
        line = line.trim();
        if (!line || /^[-_*:|\s]{3,}$/.test(line)) continue;
        line = line.replace(/^(?:#{1,6}|>+|[-*+]|\d+[.)])\s+/, '')
            .replace(/^\[[ xX]\]\s*/, '')
            .replace(/^\||\|$/g, '').replace(/\s*\|\s*/g, ', ')
            .replace(/[`*_~]/g, '').replace(/\s+([,;:.!?])/g, '$1')
            .replace(/\s+/g, ' ').trim();
        if (line) result.push(line);
    }
    return result.map((line, index) =>
        index < result.length - 1 && !/[.!?,;:…]$/.test(line) ? line + '.' : line).join(' ');
}

export function speechOpening(value, maxLength = 620) {
    const text = cleanSpeechText(value);
    if (text.length <= maxLength) return text;
    const head = text.slice(0, maxLength);
    const end = Math.max(head.lastIndexOf('. '), head.lastIndexOf('! '), head.lastIndexOf('? '));
    if (end >= maxLength / 2) return head.slice(0, end + 1);
    const space = head.lastIndexOf(' ');
    return head.slice(0, space > 0 ? space : maxLength).trim();
}

function vietnameseSpeech(text) {
    return text
        .replace(/(\d+)\s*%/g, '$1 phần trăm')
        .replace(/(\d+)\s*[–—]\s*(\d+)/g, '$1 đến $2')
        .replace(/\bAI\b/g, 'ây ai')
        .replace(/\bAPI\b/g, 'ây pi ai')
        .replace(/\bLLM\b/g, 'eo eo em')
        .replace(/\bCS50\b/gi, 'xi ét năm mươi')
        .replace(/\bCS50P\b/gi, 'xi ét năm mươi pi');
}

// Pack adjacent sentences to avoid an engine restart at every short pause.
// Only punctuation followed by whitespace is a boundary (3.14, Node.js).
export function splitSpeechChunks(value, maxLength = 180, language = '') {
    const clean = cleanSpeechText(value);
    const text = /^vi/i.test(language) ? vietnameseSpeech(clean) : clean;
    const limit = Number.isFinite(maxLength) ? Math.max(2, Math.floor(maxLength)) : 180;
    const pieces = [];
    let offset = 0;
    while (offset < text.length) {
        let end = Math.min(text.length, offset + limit);
        if (end < text.length) {
            const windowText = text.slice(offset, end + 1);
            const stops = [...windowText.matchAll(/[.!?…]["”)]?(?=\s)/g)];
            const clauses = [...windowText.matchAll(/[,;:](?=\s)/g)];
            const pause = stops.at(-1) || clauses.at(-1);
            const split = pause ? pause.index + pause[0].length : windowText.lastIndexOf(' ');
            if (split > 0) end = offset + split;
            else if (/[\uD800-\uDBFF]/.test(text[end - 1])) end--;
        }
        const phrase = text.slice(offset, end).trim();
        if (phrase) pieces.push(phrase);
        offset = end;
        while (text[offset] === ' ') offset++;
    }
    return pieces;
}

export function selectSpeechVoice(voices, preferredUri = '', language = 'vi-VN') {
    const list = Array.isArray(voices) ? voices : [];
    const locale = (language === 'auto' ? 'vi-VN' : language || 'vi-VN').toLowerCase();
    const prefix = locale.split('-')[0];
    const matches = list.filter(v => v.lang?.toLowerCase().split('-')[0] === prefix);
    const preferred = preferredUri && list.find(v => v.voiceURI === preferredUri);
    const score = v => (v.lang.toLowerCase() === locale ? 10 : 0)
        + (/natural|neural|enhanced|premium/i.test(v.name) ? 5 : 0)
        + (v.default ? 1 : 0);
    const voice = preferred || matches.sort((a, b) => score(b) - score(a))[0] || null;
    return { voice, hasLanguageVoice: matches.length > 0 };
}

let active = null;
let neuralActive = null;
let launchSequence = 0;

export function cancelSpeech() {
    launchSequence++;
    neuralActive?.stop();
    active?.stop();
}

let neuralStatusPromise;
let neuralStatusAt = 0;
export function neuralAvailable() {
    if (neuralStatusPromise && Date.now() - neuralStatusAt < 15000) return neuralStatusPromise;
    neuralStatusAt = Date.now();
    neuralStatusPromise = fetch('/api/assistant/voice/neural/status', { credentials: 'same-origin', cache: 'no-store' })
        .then(async response => response.ok && (await response.json()).available === true)
        .catch(() => false);
    return neuralStatusPromise;
}

// PCM16 arrives as small NDJSON records. Schedule each record immediately on Web Audio.
export function playNeuralSpeech(value, options = {}) {
    cancelSpeech();
    const controller = new AbortController();
    const job = { stop() {
        if (neuralActive !== job) return;
        neuralActive = null;
        controller.abort();
        for (const source of sources) { try { source.stop(); } catch {} }
        context?.close().catch(() => {});
        options.onCancel?.();
    } };
    neuralActive = job;
    const sources = new Set();
    let context;
    let started = false;
    let position = 0;
    let pieceIndex = 0;
    let pendingByte = null;
    const pieces = splitSpeechChunks(value, 900).reduce((result, part) => {
        if (!result.length || result.at(-1).length + part.length + 1 > 1100) result.push(part);
        else result[result.length - 1] += ' ' + part;
        return result;
    }, []);
    const fallback = code => {
        if (neuralActive !== job) return;
        neuralActive = null;
        controller.abort();
        for (const source of sources) { try { source.stop(); } catch {} }
        context?.close().catch(() => {});
        options.onFallback?.(code);
        const remaining = pieces.slice(pieceIndex).join(' ');
        if (remaining) playSpeech(remaining, options);
        else options.onEnd?.();
    };
    if (!pieces.length || !globalThis.AudioContext) { fallback('unavailable'); return job; }
    (async () => {
        try {
            context = new AudioContext({ sampleRate: 24000 });
            await context.resume();
            if (neuralActive !== job) return;
            position = context.currentTime + 0.05;
            for (const [index, piece] of pieces.entries()) {
                if (neuralActive !== job) return;
                pieceIndex = index;
                const token = document.querySelector('meta[name="csrf-token"]')?.content
                    || document.querySelector('[data-assistant-popover]')?.dataset.csrfToken;
                const header = document.querySelector('meta[name="csrf-header"]')?.content
                    || document.querySelector('[data-assistant-popover]')?.dataset.csrfHeader;
                const response = await fetch('/api/assistant/voice/neural/stream', {
                    method: 'POST', credentials: 'same-origin', signal: controller.signal,
                    headers: { 'Content-Type': 'application/json', ...(token && header ? { [header]: token } : {}) },
                    body: JSON.stringify({ text: piece, voice: options.neuralVoice || 'marin' })
                });
                if (!response.ok || !response.body) throw Error('service');
                const reader = response.body.getReader();
                const decoder = new TextDecoder();
                let pending = '', done = false;
                while (neuralActive === job) {
                    const part = await reader.read();
                    pending += decoder.decode(part.value || new Uint8Array(), { stream: !part.done });
                    for (const line of pending.split('\n').slice(0, -1)) {
                        if (!line) continue;
                        const event = JSON.parse(line);
                        if (event.type === 'error') throw Error('service');
                        if (event.type === 'done') done = true;
                        if (event.type !== 'audio') continue;
                        const bytes = Uint8Array.from(atob(event.pcm), char => char.charCodeAt(0));
                        const pcm = pendingByte === null ? bytes : new Uint8Array(bytes.length + 1);
                        if (pendingByte !== null) { pcm[0] = pendingByte; pcm.set(bytes, 1); }
                        pendingByte = pcm.length % 2 ? pcm[pcm.length - 1] : null;
                        const samples = new Float32Array(Math.floor(pcm.length / 2));
                        if (!samples.length) continue;
                        const view = new DataView(pcm.buffer);
                        for (let i = 0; i < samples.length; i++) samples[i] = view.getInt16(i * 2, true) / 32768;
                        const buffer = context.createBuffer(1, samples.length, 24000);
                        buffer.copyToChannel(samples, 0);
                        const source = context.createBufferSource();
                        source.buffer = buffer;
                        const rate = Math.max(0.7, Math.min(1.5, Number(options.preferences?.().rate ?? options.rate) || 1));
                        source.playbackRate.value = rate;
                        const gain = context.createGain();
                        gain.gain.value = Math.max(0, Math.min(1, Number(options.preferences?.().volume ?? options.volume ?? 1)));
                        source.connect(gain).connect(context.destination);
                        source.onended = () => { sources.delete(source); source.disconnect(); gain.disconnect(); };
                        source.start(position = Math.max(position, context.currentTime + 0.025));
                        position += buffer.duration / rate;
                        sources.add(source);
                        if (!started) { started = true; options.onStart?.(piece, index, pieces.length); }
                    }
                    pending = pending.slice(pending.lastIndexOf('\n') + 1);
                    if (part.done) break;
                }
                if (!done) throw Error('incomplete');
                if (pendingByte !== null) throw Error('invalid-audio');
                pieceIndex = index + 1;
            }
            const playbackDeadline = Date.now() + Math.max(10000, (position - context.currentTime) * 1000 + 10000);
            while (neuralActive === job && context.currentTime < position) {
                if (Date.now() > playbackDeadline) throw Error('playback-timeout');
                await new Promise(resolve => setTimeout(resolve, 60));
            }
            if (neuralActive === job) { neuralActive = null; await context.close(); options.onEnd?.(); }
        } catch (error) {
            if (neuralActive === job) fallback(error.message);
        }
    })();
    return job;
}

// The browser has one speech queue shared by Voice, the workspace and the widget.
export function playSpeech(value, options = {}) {
    cancelSpeech();
    const synth = globalThis.speechSynthesis;
    const lang = options.language === 'auto' ? 'vi-VN' : options.language || 'vi-VN';
    const pieces = splitSpeechChunks(value, 180, lang);
    if (!pieces.length || !synth || !globalThis.SpeechSynthesisUtterance) {
        options.onError?.(pieces.length ? 'synthesis-unavailable' : 'empty');
        return;
    }

    let cursor = 0;
    let waitTimer;
    let current;
    let playbackTimer;
    let localFallback;
    const job = { stop: () => finish('cancelled') };
    active = job;
    function cleanupWait() {
        clearTimeout(waitTimer);
        synth.removeEventListener?.('voiceschanged', voicesReady);
    }
    function finish(reason, code) {
        if (active !== job) return;
        active = null;
        clearTimeout(playbackTimer);
        cleanupWait();
        if (current) {
            current.onstart = current.onend = current.onerror = null;
            if (reason !== 'done') {
                try { synth.cancel(); } catch {}
            }
        }
        if (reason === 'error') options.onError?.(code);
        else if (reason === 'done') options.onEnd?.();
        else options.onCancel?.();
    }
    function next() {
        if (active !== job) return;
        if (cursor === pieces.length) return finish('done');
        const voices = synth.getVoices?.() || [];
        const preferences = options.preferences?.() || options;
        const { voice } = selectSpeechVoice(voices, preferences.voiceUri, lang);
        const selected = localFallback || voice || voices.find(v => v.default) || voices[0];
        const index = cursor++;
        try {
            const part = new SpeechSynthesisUtterance(pieces[index]);
            current = part;
            let started = false;
            const ownsPart = () => active === job && current === part;
            function fail(code) {
                if (!ownsPart()) return;
                clearTimeout(playbackTimer);
                // Only retry a phrase which has not yet been heard, once per answer.
                if (!started && !localFallback && ['voice-unavailable', 'network', 'synthesis-failed', 'timeout'].includes(code)) {
                    const alternatives = voices.filter(v => v.localService && v !== selected);
                    localFallback = selectSpeechVoice(alternatives, '', lang).voice;
                    if (localFallback) {
                        current = null;
                        if (code === 'timeout') synth.cancel();
                        options.onFallback?.(localFallback);
                        cursor--;
                        next();
                        return;
                    }
                }
                finish(['canceled', 'interrupted'].includes(code) ? 'cancelled' : 'error', code);
            }
            part.lang = selected?.lang || lang;
            if (selected) part.voice = selected;
            part.rate = Number(preferences.rate) || 1;
            part.volume = options.volume ?? 1;
            part.onstart = () => {
                if (!ownsPart() || started) return;
                started = true;
                clearTimeout(playbackTimer);
                options.onStart?.(pieces[index], index, pieces.length, localFallback);
            };
            part.onend = () => {
                if (!ownsPart()) return;
                clearTimeout(playbackTimer);
                next();
            };
            part.onerror = event => fail(event.error || 'synthesis-failed');
            playbackTimer = setTimeout(() => {
                if (!synth.speaking) fail('timeout');
            }, 5000);
            synth.speak(part);
        } catch { finish('error', 'synthesis-failed'); }
    }
    function voicesReady() {
        if (active !== job || cursor > 0 || !synth.getVoices?.().length) return;
        cleanupWait();
        next();
    }
    if (synth.getVoices?.().length) next();
    else {
        options.onWait?.();
        synth.addEventListener?.('voiceschanged', voicesReady);
        waitTimer = setTimeout(() => {
            cleanupWait();
            if (!cursor) next();
        }, 300);
    }
    return active === job ? job : null;
}

export function toggleAnswerSpeech(text, button, notify) {
    if (button.getAttribute('aria-pressed') === 'true') {
        cancelSpeech();
        return;
    }
    const update = speaking => {
        const action = speaking ? 'Dừng đọc' : 'Đọc';
        button.classList.toggle('is-active', speaking);
        button.setAttribute('aria-pressed', String(speaking));
        button.title = speaking ? action : 'Đọc câu trả lời bằng giọng nói';
        button.setAttribute('aria-label', button.title);
        const label = button.querySelector('span') || button;
        label.textContent = action;
    };
    const reset = () => update(false);
    update(true);
    cancelSpeech();
    const sequence = launchSequence;
    const options = {
        ...loadVoiceSettings(),
        onCancel: reset, onEnd: reset,
        onFallback: voice => notify?.('Đã chuyển sang giọng trên thiết bị · ' + voice.name),
        onError: code => {
            reset();
            notify?.(code === 'empty' ? 'Không có văn bản để đọc.' : 'Không đọc được câu trả lời. Hãy kiểm tra giọng đọc trên thiết bị.');
        }
    };
    if (options.ttsEngine === 'BROWSER') {
        playSpeech(text, options);
        return;
    }
    void neuralAvailable().then(ready => {
        if (sequence !== launchSequence || button.getAttribute('aria-pressed') !== 'true') return;
        if (ready && options.ttsEngine !== 'BROWSER') {
            options.onFallback = () => notify?.('Giọng Neural gặp lỗi. Đã chuyển sang giọng trình duyệt.');
            playNeuralSpeech(text, options);
        } else playSpeech(text, options);
    });
}

