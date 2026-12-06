class EduRepoPcmProcessor extends AudioWorkletProcessor {
    constructor() {
        super();
        this.sourceRate = sampleRate;
        this.targetRate = 16000;
        this.position = 0;
        this.pending = [];
        this.lastLevel = 0;
        this.port.onmessage = event => {
            const rate = Number(event.data?.targetRate);
            if (Number.isFinite(rate) && rate >= 8000 && rate <= 48000) this.targetRate = rate;
        };
    }

    process(inputs, outputs) {
        const input = inputs[0]?.[0];
        if (outputs[0]) outputs[0].forEach(channel => channel.fill(0));
        if (!input?.length) return true;
        let power = 0;
        for (const sample of input) power += sample * sample;
        const rms = Math.sqrt(power / input.length);
        const ratio = this.sourceRate / this.targetRate;
        while (this.position < input.length) {
            const start = Math.max(0, Math.floor(this.position));
            const end = Math.min(input.length, Math.max(start + 1, Math.floor(this.position + ratio)));
            let sum = 0;
            for (let i = start; i < end; i++) sum += input[i];
            const value = Math.max(-1, Math.min(1, sum / (end - start)));
            this.pending.push(value < 0 ? Math.round(value * 32768) : Math.round(value * 32767));
            this.position += ratio;
        }
        this.position -= input.length;
        if (this.pending.length >= 1280) {
            const size = this.pending.length;
            const bytes = new ArrayBuffer(size * 2);
            const view = new DataView(bytes);
            for (let i = 0; i < size; i++) view.setInt16(i * 2, this.pending[i], true);
            this.pending = [];
            this.port.postMessage({ pcm: bytes, rms }, [bytes]);
        } else if (Math.abs(rms - this.lastLevel) > 0.006 || this.pending.length % 256 < 48) {
            this.port.postMessage({ rms });
        }
        this.lastLevel = rms;
        return true;
    }
}

registerProcessor('edurepo-pcm', EduRepoPcmProcessor);
