/**
 * EduRepo Voice 2.0 — AI Voice Orb & Real-Time Audio Visualizer Engine.
 *
 * Uses Web Audio API (AudioContext + AnalyserNode + MediaStream) + Canvas 2D + rAF.
 * - Real microphone input drives real amplitude & frequency bars (no fake random noise).
 * - Quiet speech -> low bars; loud speech -> tall bars; silence -> rests flat.
 * - During browser SpeechSynthesis TTS, browsers do NOT expose an audio output MediaStream/Node;
 *   we therefore render a distinct, honest state-driven harmonic ring on the Orb and keep the
 *   visualizer in an explicit output-status mode unless a real output AudioNode is attached.
 * - Caps frame rate (~36fps) and automatically suspends rAF when hidden, closed, or reduced-motion.
 */

const FRAME_INTERVAL_MS = 1000 / 36;

/**
 * EduRepo signature multi-layer palette per voice state (distinct from generic purple AI-slop).
 * Primary brand anchors: Deep Oceanic Blue (#1d4ed8), EduRepo Cobalt (#2563eb),
 * Luminous Cyan (#06b6d4), Academic Emerald (#10b981), Warm Amber (#f59e0b), Signal Rose (#ef4444).
 */
const ORB_PALETTES = Object.freeze({
    IDLE: {
        core: ['#2563eb', '#0ea5e9', '#38bdf8'],
        glow: 'rgba(37, 99, 235, 0.32)',
        bar: '#3b82f6'
    },
    CONNECTING: {
        core: ['#0284c7', '#06b6d4', '#67e8f9'],
        glow: 'rgba(6, 182, 212, 0.36)',
        bar: '#06b6d4'
    },
    REQUESTING_PERMISSION: {
        core: ['#d97706', '#f59e0b', '#fcd34d'],
        glow: 'rgba(245, 158, 11, 0.34)',
        bar: '#f59e0b'
    },
    LISTENING: {
        core: ['#059669', '#10b981', '#2dd4bf'],
        glow: 'rgba(16, 185, 129, 0.40)',
        bar: '#10b981'
    },
    RECORDING: {
        core: ['#047857', '#10b981', '#06b6d4'],
        glow: 'rgba(16, 185, 129, 0.48)',
        bar: '#14b8a6'
    },
    TRANSCRIBING: {
        core: ['#1d4ed8', '#0ea5e9', '#22d3ee'],
        glow: 'rgba(14, 165, 233, 0.38)',
        bar: '#0ea5e9'
    },
    RETRIEVING: {
        core: ['#0f766e', '#0891b2', '#38bdf8'],
        glow: 'rgba(8, 145, 178, 0.38)',
        bar: '#0891b2'
    },
    THINKING: {
        core: ['#1e40af', '#2563eb', '#06b6d4'],
        glow: 'rgba(37, 99, 235, 0.42)',
        bar: '#2563eb'
    },
    SPEAKING: {
        core: ['#1d4ed8', '#0284c7', '#06b6d4'],
        glow: 'rgba(2, 132, 199, 0.45)',
        bar: '#0284c7'
    },
    MUTED: {
        core: ['#475569', '#64748b', '#94a3b8'],
        glow: 'rgba(100, 116, 139, 0.22)',
        bar: '#64748b'
    },
    PAUSED: {
        core: ['#b45309', '#d97706', '#fbbf24'],
        glow: 'rgba(217, 119, 6, 0.28)',
        bar: '#d97706'
    },
    ERROR: {
        core: ['#b91c1c', '#ef4444', '#fb7185'],
        glow: 'rgba(239, 68, 68, 0.38)',
        bar: '#ef4444'
    },
    DISCONNECTED: {
        core: ['#c2410c', '#ea580c', '#fb923c'],
        glow: 'rgba(234, 88, 12, 0.36)',
        bar: '#f97316'
    }
});

export function getOrbPalette(stateId) {
    return ORB_PALETTES[stateId] || ORB_PALETTES.IDLE;
}

/**
 * Computes real RMS amplitude (0..1) from an AnalyserNode's time-domain byte array.
 */
export function computeAnalyserRms(timeDomainBytes) {
    if (!timeDomainBytes || !timeDomainBytes.length) return 0;
    let sumSq = 0;
    for (let i = 0; i < timeDomainBytes.length; i++) {
        const normalized = (timeDomainBytes[i] - 128) / 128;
        sumSq += normalized * normalized;
    }
    const rms = Math.sqrt(sumSq / timeDomainBytes.length);
    return Number.isFinite(rms) ? Math.min(1, Math.max(0, rms)) : 0;
}

/**
 * Maps real AnalyserNode frequency bins (0..255) into symmetric bar levels (0..1).
 * Purely deterministic from actual audio energy — zero Math.random().
 */
export function extractSymmetricSpectrum(frequencyBytes, barCount = 32, noiseGate = 8) {
    const count = Math.max(4, barCount);
    const bars = new Float32Array(count);
    if (!frequencyBytes || !frequencyBytes.length) return bars;
    const half = Math.ceil(count / 2);
    // Focus on human speech band (lower ~60% of FFT bins at 48kHz/44.1kHz)
    const usableBins = Math.max(half, Math.floor(frequencyBytes.length * 0.62));
    const binStep = usableBins / half;

    for (let i = 0; i < half; i++) {
        const start = Math.floor(i * binStep);
        const end = Math.max(start + 1, Math.min(usableBins, Math.floor((i + 1) * binStep)));
        let peak = 0;
        let sum = 0;
        for (let b = start; b < end; b++) {
            const raw = frequencyBytes[b] || 0;
            sum += raw;
            if (raw > peak) peak = raw;
        }
        const avg = sum / (end - start);
        const blended = avg * 0.55 + peak * 0.45;
        const gated = blended <= noiseGate ? 0 : (blended - noiseGate) / (255 - noiseGate);
        const level = Math.min(1, Math.pow(Math.max(0, gated), 0.85));
        // Mirror from center outward for balanced visual composition
        const leftIdx = half - 1 - i;
        const rightIdx = count - 1 - leftIdx;
        if (leftIdx >= 0 && leftIdx < count) bars[leftIdx] = level;
        if (rightIdx >= 0 && rightIdx < count) bars[rightIdx] = level;
    }
    return bars;
}

/**
 * Subtle synthesized Web Audio feedback cues (no external files, zero bandwidth).
 */
export function playVoiceCue(type, enabled = true) {
    if (!enabled) return;
    const AudioCtx = globalThis.AudioContext || globalThis.webkitAudioContext;
    if (!AudioCtx) return;
    let ctx = null;
    try {
        ctx = new AudioCtx();
        const now = ctx.currentTime;
        const osc = ctx.createOscillator();
        const gain = ctx.createGain();
        osc.type = 'sine';
        if (type === 'start') {
            osc.frequency.setValueAtTime(520, now);
            osc.frequency.exponentialRampToValueAtTime(740, now + 0.11);
        } else if (type === 'stop') {
            osc.frequency.setValueAtTime(620, now);
            osc.frequency.exponentialRampToValueAtTime(420, now + 0.11);
        } else if (type === 'error') {
            osc.type = 'triangle';
            osc.frequency.setValueAtTime(300, now);
            osc.frequency.linearRampToValueAtTime(220, now + 0.14);
        } else {
            osc.frequency.setValueAtTime(580, now);
        }
        gain.gain.setValueAtTime(0.0001, now);
        gain.gain.exponentialRampToValueAtTime(0.06, now + 0.02);
        gain.gain.exponentialRampToValueAtTime(0.0001, now + 0.14);
        osc.connect(gain);
        gain.connect(ctx.destination);
        osc.start(now);
        osc.stop(now + 0.15);
        osc.onended = () => {
            try { ctx.close(); } catch (_) {}
        };
    } catch (_) {
        try { ctx?.close?.(); } catch (_) {}
    }
}

/**
 * Creates the coupled AI Voice Orb + Real-Time Audio Visualizer controller.
 */
export function createVoiceVisualizer({ orbCanvas = null, waveCanvas = null, onLevel = null } = {}) {
    let stateId = 'IDLE';
    let running = false;
    let rafId = 0;
    let lastFrameAt = 0;
    let phaseAngle = 0;

    // Real Web Audio API analyser nodes (input or output)
    let inputAnalyser = null;
    let inputSource = null;
    let ownedInputCtx = null;
    let outputAnalyser = null;
    let freqBuffer = null;
    let timeBuffer = null;

    // Fallback scalar RMS (when Worklet delivers real PCM RMS)
    let externalRms = 0;
    let smoothedLevel = 0;
    const BAR_COUNT = 28;
    const displayBars = new Float32Array(BAR_COUNT);

    function prefersReducedMotion() {
        try {
            return Boolean(globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches);
        } catch (_) {
            return false;
        }
    }

    function detachInputStream() {
        if (inputSource) {
            try { inputSource.disconnect(); } catch (_) {}
            inputSource = null;
        }
        if (inputAnalyser) {
            try { inputAnalyser.disconnect(); } catch (_) {}
            inputAnalyser = null;
        }
        if (ownedInputCtx) {
            try { ownedInputCtx.close?.(); } catch (_) {}
            ownedInputCtx = null;
        }
        freqBuffer = null;
        timeBuffer = null;
        externalRms = 0;
    }

    /**
     * Connects a live MediaStream (microphone) into a Web Audio API AnalyserNode.
     * Reuses an existing AudioContext if supplied (e.g., the PCM AudioWorklet context)
     * to save memory, or creates a dedicated one if none is supplied (e.g., Web Speech mode).
     */
    function attachInputStream(mediaStream, existingAudioContext = null) {
        detachInputStream();
        if (!mediaStream) return false;
        const AudioCtx = globalThis.AudioContext || globalThis.webkitAudioContext;
        if (!existingAudioContext && !AudioCtx) return false;
        try {
            const ctx = existingAudioContext || new AudioCtx();
            if (!existingAudioContext) ownedInputCtx = ctx;
            const analyser = ctx.createAnalyser();
            analyser.fftSize = 256;
            analyser.smoothingTimeConstant = 0.78;
            const source = ctx.createMediaStreamSource(mediaStream);
            source.connect(analyser);
            inputSource = source;
            inputAnalyser = analyser;
            freqBuffer = new Uint8Array(analyser.frequencyBinCount);
            timeBuffer = new Uint8Array(analyser.fftSize);
            if (ctx.state === 'suspended') {
                ctx.resume?.().catch(() => {});
            }
            return true;
        } catch (_) {
            detachInputStream();
            return false;
        }
    }

    /**
     * Optional hook for real TTS audio output pipelines (e.g. AudioElement/WebAudio TTS).
     * Browser SpeechSynthesis does not expose an AudioNode, so this stays null in browser TTS mode.
     */
    function attachOutputAnalyser(analyserNode) {
        outputAnalyser = analyserNode || null;
        if (outputAnalyser && !freqBuffer) {
            freqBuffer = new Uint8Array(outputAnalyser.frequencyBinCount);
            timeBuffer = new Uint8Array(outputAnalyser.fftSize);
        }
    }

    function pushExternalRms(rms) {
        if (Number.isFinite(rms)) {
            externalRms = Math.min(1, Math.max(0, rms));
        }
    }

    function setState(nextState) {
        stateId = nextState || 'IDLE';
        if (!['LISTENING', 'RECORDING'].includes(stateId)) {
            externalRms = 0;
        }
        if (running && prefersReducedMotion()) {
            drawSingleFrame(performance.now());
        }
    }

    function hasRealAudioSource() {
        if (['LISTENING', 'RECORDING'].includes(stateId)) {
            return Boolean(inputAnalyser || externalRms > 0);
        }
        if (stateId === 'SPEAKING') {
            return Boolean(outputAnalyser);
        }
        return false;
    }

    function sampleRealAudio() {
        const activeAnalyser = (stateId === 'SPEAKING' && outputAnalyser)
            ? outputAnalyser
            : (['LISTENING', 'RECORDING'].includes(stateId) ? inputAnalyser : null);

        if (activeAnalyser && freqBuffer && timeBuffer) {
            activeAnalyser.getByteFrequencyData(freqBuffer);
            activeAnalyser.getByteTimeDomainData(timeBuffer);
            const rms = computeAnalyserRms(timeBuffer);
            const boosted = Math.min(1, rms * 5.2);
            const spectrum = extractSymmetricSpectrum(freqBuffer, BAR_COUNT, 10);
            for (let i = 0; i < BAR_COUNT; i++) {
                displayBars[i] = displayBars[i] * 0.45 + spectrum[i] * 0.55;
            }
            smoothedLevel = smoothedLevel * 0.65 + boosted * 0.35;
            return { level: smoothedLevel, hasSpectrum: true };
        }

        if (['LISTENING', 'RECORDING'].includes(stateId) && externalRms > 0) {
            const boosted = Math.min(1, externalRms * 7.5);
            smoothedLevel = smoothedLevel * 0.6 + boosted * 0.4;
            const center = (BAR_COUNT - 1) / 2;
            for (let i = 0; i < BAR_COUNT; i++) {
                const dist = Math.abs(i - center) / center;
                const envelope = Math.max(0.08, Math.cos(dist * Math.PI * 0.5));
                const target = smoothedLevel * envelope;
                displayBars[i] = displayBars[i] * 0.5 + target * 0.5;
            }
            return { level: smoothedLevel, hasSpectrum: true };
        }

        // Rest smoothly to 0 when there is no real audio input
        smoothedLevel *= 0.82;
        if (smoothedLevel < 0.004) smoothedLevel = 0;
        for (let i = 0; i < BAR_COUNT; i++) {
            displayBars[i] *= 0.78;
            if (displayBars[i] < 0.004) displayBars[i] = 0;
        }
        return { level: smoothedLevel, hasSpectrum: false };
    }

    function drawOrb(level, reduced) {
        if (!orbCanvas || typeof orbCanvas.getContext !== 'function') return;
        const ctx = orbCanvas.getContext('2d');
        if (!ctx) return;
        const width = orbCanvas.width;
        const height = orbCanvas.height;
        const cx = width / 2;
        const cy = height / 2;
        const palette = getOrbPalette(stateId);

        ctx.clearRect(0, 0, width, height);

        const baseRadius = Math.min(width, height) * 0.27;
        let radiusScale = 1;
        let ringCount = 1;

        if (!reduced) {
            if (stateId === 'IDLE') {
                radiusScale = 1 + Math.sin(phaseAngle * 0.9) * 0.03;
            } else if (stateId === 'LISTENING' || stateId === 'RECORDING') {
                radiusScale = 1 + Math.min(0.2, level * 0.22) + Math.sin(phaseAngle * 1.4) * 0.012;
                ringCount = 2;
            } else if (stateId === 'CONNECTING' || stateId === 'REQUESTING_PERMISSION' || stateId === 'TRANSCRIBING') {
                radiusScale = 0.98 + Math.sin(phaseAngle * 1.8) * 0.025;
                ringCount = 2;
            } else if (stateId === 'RETRIEVING' || stateId === 'THINKING') {
                radiusScale = 0.99 + Math.sin(phaseAngle * 0.7) * 0.032;
                ringCount = 2;
            } else if (stateId === 'SPEAKING') {
                // Dedicated deterministic harmonic wave for speaking state (not fake random audio)
                radiusScale = 1.02 + (outputAnalyser ? level * 0.18 : Math.sin(phaseAngle * 2.1) * 0.045);
                ringCount = 3;
            } else if (stateId === 'MUTED' || stateId === 'PAUSED') {
                radiusScale = 0.94;
                ringCount = 0;
            } else if (stateId === 'ERROR' || stateId === 'DISCONNECTED') {
                radiusScale = 0.97 + Math.sin(phaseAngle * 1.5) * 0.018;
                ringCount = 1;
            }
        }

        const r = baseRadius * radiusScale;

        // Clean, airy ambient glow (subtle & crisp, no muddy halo)
        const outerGlow = ctx.createRadialGradient(cx, cy, r * 0.65, cx, cy, r * 1.62);
        outerGlow.addColorStop(0, palette.glow);
        outerGlow.addColorStop(0.55, 'rgba(0, 0, 0, 0)');
        outerGlow.addColorStop(1, 'rgba(0, 0, 0, 0)');
        ctx.save();
        ctx.globalAlpha = 0.58;
        ctx.fillStyle = outerGlow;
        ctx.beginPath();
        ctx.arc(cx, cy, r * 1.62, 0, Math.PI * 2);
        ctx.fill();
        ctx.restore();

        // Delicate concentric harmonic rings
        for (let i = 0; i < ringCount; i++) {
            const progress = reduced ? 0.32 + i * 0.28 : ((phaseAngle * 0.2 + i / Math.max(1, ringCount)) % 1);
            const ringRadius = r * (1.08 + progress * (stateId === 'LISTENING' || stateId === 'RECORDING' ? (0.34 + level * 0.24) : 0.36));
            const alpha = Math.max(0, (1 - progress) * (stateId === 'SPEAKING' ? 0.32 : 0.26));
            ctx.strokeStyle = palette.core[1];
            ctx.globalAlpha = alpha;
            ctx.lineWidth = stateId === 'SPEAKING' ? 1.8 : 1.35;
            ctx.beginPath();
            ctx.arc(cx, cy, ringRadius, 0, Math.PI * 2);
            ctx.stroke();
        }
        ctx.globalAlpha = 1;

        // Rotating orbital highlight arc during connecting / retrieving / thinking / transcribing
        if (!reduced && ['CONNECTING', 'REQUESTING_PERMISSION', 'TRANSCRIBING', 'RETRIEVING', 'THINKING'].includes(stateId)) {
            ctx.save();
            ctx.strokeStyle = palette.core[2];
            ctx.lineWidth = 2.4;
            ctx.lineCap = 'round';
            ctx.globalAlpha = 0.85;
            ctx.beginPath();
            ctx.arc(cx, cy, r * 1.14, phaseAngle * 1.35, phaseAngle * 1.35 + Math.PI * 0.62);
            ctx.stroke();
            ctx.restore();
        }

        // Core deep-glass liquid-aurora sphere (Voice 3.0)
        const shiftX = reduced ? -r * 0.16 : Math.cos(phaseAngle * 0.65) * r * 0.24;
        const shiftY = reduced ? -r * 0.16 : Math.sin(phaseAngle * 0.52) * r * 0.24;
        const sphereGrad = ctx.createRadialGradient(
            cx + shiftX - r * 0.22,
            cy + shiftY - r * 0.22,
            r * 0.08,
            cx + r * 0.06,
            cy + r * 0.1,
            r * 1.12
        );
        sphereGrad.addColorStop(0, palette.core[2]);
        sphereGrad.addColorStop(0.52, palette.core[1]);
        sphereGrad.addColorStop(1, palette.core[0]);

        ctx.fillStyle = sphereGrad;
        ctx.beginPath();
        ctx.arc(cx, cy, r, 0, Math.PI * 2);
        ctx.fill();

        // Multi-layer fluid aurora mesh ribbons clipped inside the orb
        ctx.save();
        ctx.beginPath();
        ctx.arc(cx, cy, r, 0, Math.PI * 2);
        ctx.clip();

        const blobAmp = r * (0.28 + level * 0.14);
        const blobs = [
            {
                x: cx + Math.cos(phaseAngle * 0.9) * blobAmp,
                y: cy + Math.sin(phaseAngle * 0.75) * blobAmp - r * 0.12,
                rad: r * 0.82,
                color: palette.core[2],
                alpha: 0.55
            },
            {
                x: cx - Math.cos(phaseAngle * 0.7 + 1.4) * blobAmp * 0.9,
                y: cy + Math.sin(phaseAngle * 0.85 + 0.8) * blobAmp + r * 0.18,
                rad: r * 0.76,
                color: '#ffffff',
                alpha: 0.24 + level * 0.16
            },
            {
                x: cx + Math.sin(phaseAngle * 0.55 + 2.6) * blobAmp * 0.85,
                y: cy - Math.cos(phaseAngle * 0.65 + 2.1) * blobAmp * 0.85,
                rad: r * 0.72,
                color: palette.core[0],
                alpha: 0.42
            }
        ];

        for (const b of blobs) {
            const g = ctx.createRadialGradient(b.x, b.y, r * 0.03, b.x, b.y, b.rad);
            g.addColorStop(0, b.color);
            g.addColorStop(1, 'rgba(255, 255, 255, 0)');
            ctx.globalAlpha = b.alpha;
            ctx.fillStyle = g;
            ctx.beginPath();
            ctx.arc(b.x, b.y, b.rad, 0, Math.PI * 2);
            ctx.fill();
        }
        ctx.globalAlpha = 1;

        // Soft top optical glass crescent + bottom bounce light
        const topSheen = ctx.createLinearGradient(cx, cy - r, cx, cy + r * 0.05);
        topSheen.addColorStop(0, 'rgba(255, 255, 255, 0.46)');
        topSheen.addColorStop(0.42, 'rgba(255, 255, 255, 0.1)');
        topSheen.addColorStop(1, 'rgba(255, 255, 255, 0)');
        ctx.fillStyle = topSheen;
        ctx.beginPath();
        ctx.ellipse(cx, cy - r * 0.44, r * 0.7, r * 0.36, 0, 0, Math.PI * 2);
        ctx.fill();

        const bottomRim = ctx.createRadialGradient(cx, cy + r * 0.85, r * 0.05, cx, cy + r * 0.7, r * 0.72);
        bottomRim.addColorStop(0, 'rgba(255, 255, 255, 0.26)');
        bottomRim.addColorStop(1, 'rgba(255, 255, 255, 0)');
        ctx.fillStyle = bottomRim;
        ctx.fillRect(cx - r, cy, r * 2, r);
        ctx.restore();

        // Crisp luminous rim finish
        ctx.save();
        ctx.strokeStyle = 'rgba(255, 255, 255, 0.42)';
        ctx.lineWidth = 1.5;
        ctx.beginPath();
        ctx.arc(cx, cy, r - 0.8, 0, Math.PI * 2);
        ctx.stroke();
        ctx.restore();
    }

    function drawWave(hasRealSpectrum, reduced) {
        if (!waveCanvas || typeof waveCanvas.getContext !== 'function') return;
        const ctx = waveCanvas.getContext('2d');
        if (!ctx) return;
        const width = waveCanvas.width;
        const height = waveCanvas.height;
        const midY = height / 2;
        const palette = getOrbPalette(stateId);

        ctx.clearRect(0, 0, width, height);

        const padX = 10;
        const usableW = Math.max(20, width - padX * 2);
        const step = usableW / BAR_COUNT;
        const barWidth = Math.max(2.6, Math.min(4.2, step * 0.44));
        const maxBarHeight = height * 0.78;

        // If SPEAKING without real output audio stream, draw an honest calm status wave line (not fake random bars)
        if (stateId === 'SPEAKING' && !outputAnalyser) {
            ctx.save();
            ctx.strokeStyle = palette.bar;
            ctx.lineWidth = 2.2;
            ctx.lineCap = 'round';
            ctx.globalAlpha = 0.85;
            ctx.beginPath();
            const amp = reduced ? 2.5 : 7;
            for (let x = padX; x <= width - padX; x += 4) {
                const norm = (x - padX) / usableW;
                const envelope = Math.sin(norm * Math.PI);
                const y = midY + Math.sin(norm * Math.PI * 4 - phaseAngle * 2.4) * amp * envelope;
                if (x === padX) ctx.moveTo(x, y);
                else ctx.lineTo(x, y);
            }
            ctx.stroke();
            ctx.restore();
            return;
        }

        const barGrad = ctx.createLinearGradient(0, 0, 0, height);
        barGrad.addColorStop(0, palette.core[2]);
        barGrad.addColorStop(0.5, palette.core[1]);
        barGrad.addColorStop(1, palette.core[0]);

        const center = (BAR_COUNT - 1) / 2;
        for (let i = 0; i < BAR_COUNT; i++) {
            const x = padX + i * step + (step - barWidth) / 2;
            const rawVal = displayBars[i];
            const edgeFade = 0.46 + 0.54 * Math.cos((Math.abs(i - center) / Math.max(1, center)) * Math.PI * 0.45);
            const h = hasRealSpectrum
                ? Math.max(5, Math.min(maxBarHeight, 5 + rawVal * (maxBarHeight - 5) * edgeFade))
                : 4.5;
            const y = midY - h / 2;
            const radius = barWidth / 2;
            ctx.fillStyle = barGrad;
            ctx.globalAlpha = hasRealSpectrum ? (0.42 + Math.min(0.56, rawVal * 0.85)) * edgeFade : 0.36 * edgeFade;
            ctx.beginPath();
            if (typeof ctx.roundRect === 'function') {
                ctx.roundRect(x, y, barWidth, h, radius);
            } else {
                ctx.rect(x, y, barWidth, h);
            }
            ctx.fill();
        }
        ctx.globalAlpha = 1;
    }

    function drawSingleFrame(now) {
        const reduced = prefersReducedMotion();
        const dt = lastFrameAt ? Math.min(0.1, (now - lastFrameAt) / 1000) : 0.028;
        lastFrameAt = now;
        if (!reduced) {
            phaseAngle = (phaseAngle + dt * 2.2) % (Math.PI * 200);
        }
        const { level, hasSpectrum } = sampleRealAudio();
        drawOrb(level, reduced);
        drawWave(hasSpectrum, reduced);
        if (typeof onLevel === 'function') {
            onLevel(level, hasRealAudioSource());
        }
    }

    function tick(now) {
        if (!running) return;
        if (globalThis.document?.hidden) {
            rafId = 0;
            return;
        }
        if (!lastFrameAt || now - lastFrameAt >= FRAME_INTERVAL_MS) {
            drawSingleFrame(now);
        }
        if (typeof globalThis.requestAnimationFrame === 'function') {
            rafId = globalThis.requestAnimationFrame(tick);
        }
    }

    function start() {
        if (running) return;
        running = true;
        lastFrameAt = 0;
        if (typeof globalThis.requestAnimationFrame === 'function' && !globalThis.document?.hidden) {
            rafId = globalThis.requestAnimationFrame(tick);
        } else {
            drawSingleFrame(performance.now());
        }
    }

    function stop() {
        running = false;
        if (rafId && typeof globalThis.cancelAnimationFrame === 'function') {
            globalThis.cancelAnimationFrame(rafId);
        }
        rafId = 0;
        smoothedLevel = 0;
        externalRms = 0;
        displayBars.fill(0);
    }

    function resumeIfVisible() {
        if (running && !rafId && !globalThis.document?.hidden && typeof globalThis.requestAnimationFrame === 'function') {
            lastFrameAt = 0;
            rafId = globalThis.requestAnimationFrame(tick);
        }
    }

    function dispose() {
        stop();
        detachInputStream();
        outputAnalyser = null;
    }

    return {
        start,
        stop,
        resumeIfVisible,
        setState,
        attachInputStream,
        detachInputStream,
        attachOutputAnalyser,
        pushExternalRms,
        hasRealAudioSource,
        dispose
    };
}
