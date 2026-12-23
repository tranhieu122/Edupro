/** Run controls shared by Skydive's UI executor and navigation handoff. */
export const RUN_STORAGE_KEY = 'edurepo_skydive_active_run_v2';
const RUN_TTL_MS = 120_000;
const STEP_TYPES = new Set([
    'NAVIGATE', 'SCREEN_SHARE', 'SET_THEME', 'SCROLL', 'AUDIT_UI', 'SET_HIDDEN',
    'HIGHLIGHT', 'JUMP_PDF_PAGE', 'TYPE', 'SELECT', 'CLICK', 'SUBMIT_OR_CLICK'
]);

export function createRunControl(onChange = () => {}) {
    const abort = new AbortController();
    const startedAt = Date.now();
    let paused = false;
    let releasePause = null;
    const checkAbort = () => {
        if (abort.signal.aborted) throw new DOMException('Aborted', 'AbortError');
    };
    return {
        signal: abort.signal,
        get paused() { return paused; },
        get aborted() { return abort.signal.aborted; },
        elapsedMs(now = Date.now()) { return Math.max(0, now - startedAt); },
        pause() {
            if (abort.signal.aborted || paused) return;
            paused = true;
            onChange(true);
        },
        resume() {
            if (!paused) return;
            paused = false;
            releasePause?.();
            releasePause = null;
            onChange(false);
        },
        abort() {
            abort.abort();
            releasePause?.();
            releasePause = null;
        },
        async checkpoint() {
            checkAbort();
            while (paused) {
                await new Promise(resolve => { releasePause = resolve; });
                checkAbort();
            }
        }
    };
}

export function abortableDelay(ms, signal) {
    return new Promise((resolve, reject) => {
        if (signal?.aborted) {
            reject(new DOMException('Aborted', 'AbortError'));
            return;
        }
        const done = () => {
            signal?.removeEventListener('abort', cancel);
            resolve();
        };
        const timer = setTimeout(done, ms);
        const cancel = () => {
            clearTimeout(timer);
            signal?.removeEventListener('abort', cancel);
            reject(new DOMException('Aborted', 'AbortError'));
        };
        signal?.addEventListener('abort', cancel, { once: true });
    });
}

/**
 * Resolves as soon as resolver() returns a truthy element, accelerated by MutationObserver
 * with a fallback poll, respecting pause checkpoints and AbortSignal.
 */
export async function waitForElement(resolver, {
    signal,
    checkpoint = async () => {},
    timeoutMs = 4200,
    pollMs = 200,
    root = globalThis.document?.body || globalThis.document?.documentElement || null
} = {}) {
    await checkpoint();
    const immediate = resolver();
    if (immediate) return immediate;

    const deadline = Date.now() + Math.max(0, timeoutMs);
    while (true) {
        await checkpoint();
        const found = resolver();
        if (found) return found;
        const remaining = deadline - Date.now();
        if (remaining <= 0) return null;

        await new Promise((resolve, reject) => {
            if (signal?.aborted) {
                reject(new DOMException('Aborted', 'AbortError'));
                return;
            }
            let observer = null;
            const cleanup = () => {
                clearTimeout(timer);
                observer?.disconnect();
                observer = null;
                signal?.removeEventListener('abort', onAbort);
            };
            const finish = () => { cleanup(); resolve(); };
            const onAbort = () => { cleanup(); reject(new DOMException('Aborted', 'AbortError')); };
            const timer = setTimeout(finish, Math.min(pollMs, remaining));
            signal?.addEventListener('abort', onAbort, { once: true });

            if (typeof MutationObserver === 'function' && root) {
                try {
                    observer = new MutationObserver(() => {
                        if (resolver()) finish();
                    });
                    observer.observe(root, {
                        childList: true,
                        subtree: true,
                        attributes: true,
                        attributeFilter: ['hidden', 'disabled', 'aria-disabled', 'aria-hidden', 'class', 'style']
                    });
                } catch (_) {
                    observer = null;
                }
            }
        });
    }
}

export function formatSkydiveHttpError(status, payload, fallback = 'Thao tác Skydive chưa thành công.', online = globalThis.navigator?.onLine !== false) {
    if (!online) {
        return 'Bạn đang ngoại tuyến. Hãy kiểm tra kết nối mạng rồi thử lại.';
    }
    const serverMsg = payload?.answer || payload?.detail || payload?.message;
    if (status === 401) {
        return 'Phiên đăng nhập đã hết hạn. Hãy tải lại trang và đăng nhập lại.';
    }
    if (status === 403) {
        return serverMsg || 'Bạn chưa có quyền thực hiện thao tác này hoặc phiên bảo mật CSRF đã hết hạn.';
    }
    if (status === 429) {
        return serverMsg || 'Hệ thống đang nhận quá nhiều yêu cầu. Hãy đợi vài giây rồi thử lại.';
    }
    if (status >= 500) {
        return serverMsg || 'Máy chủ EduRepo đang gặp sự cố tạm thời. Hãy thử lại sau ít giây.';
    }
    return serverMsg || fallback;
}

export function formatDuration(ms) {
    const safeMs = Math.max(0, Number(ms) || 0);
    if (safeMs < 1000) return `${Math.round(safeMs)}ms`;
    const tenths = Math.round(safeMs / 100);
    if (tenths < 600) return `${(tenths / 10).toFixed(1)}s`;
    const totalSec = Math.round(safeMs / 1000);
    const mins = Math.floor(totalSec / 60);
    const secs = totalSec % 60;
    return secs > 0 ? `${mins}m ${secs}s` : `${mins}m`;
}

export function clampFloatingRect(left, top, width, height, viewportW, viewportH, margin = 8) {
    const safeW = Math.max(0, Number(width) || 0);
    const safeH = Math.max(0, Number(height) || 0);
    const maxLeft = Math.max(margin, viewportW - safeW - margin);
    const maxTop = Math.max(margin, viewportH - Math.max(72, safeH) - margin);
    return {
        left: Math.round(Math.min(maxLeft, Math.max(margin, Number(left) || margin))),
        top: Math.round(Math.min(maxTop, Math.max(margin, Number(top) || margin)))
    };
}

export function safeInternalUrl(value, base) {
    if (typeof value !== 'string' || !value.startsWith('/') || value.startsWith('//')
        || /[\\\s\u0000-\u001f]/u.test(value)) return null;
    try {
        const url = new URL(value, base);
        if (url.origin !== new URL(base).origin || url.username || url.password) return null;
        return url;
    } catch (_) { return null; }
}

export function isValidPlan(plan) {
    return plan?.ok === true && ['ACT', 'INSPECT'].includes(plan.mode)
        && Array.isArray(plan.steps) && plan.steps.length > 0 && plan.steps.length <= 40
        && plan.steps.every(step => step && STEP_TYPES.has(step.type)
            && (plan.mode !== 'INSPECT' || ['NAVIGATE', 'SCREEN_SHARE', 'SCROLL', 'AUDIT_UI', 'HIGHLIGHT'].includes(step.type)));
}

export function savePendingRun(storage, { plan, nextIndex, log, destination }, base, now = Date.now()) {
    const url = safeInternalUrl(destination, base);
    if (!url || !isValidPlan(plan) || !Number.isInteger(nextIndex)
        || nextIndex < 0 || nextIndex > plan.steps.length) {
        throw new Error('Không thể lưu tiến trình chuyển trang của Skydive.');
    }
    storage.setItem(RUN_STORAGE_KEY, JSON.stringify({
        plan, nextIndex, log, destination: url.pathname + url.search,
        createdAt: now, version: 2
    }));
}

/** Consume once, and resume only on the planned destination before expiry. */
export function takePendingRun(storage, currentUrl, now = Date.now()) {
    const raw = storage.getItem(RUN_STORAGE_KEY);
    storage.removeItem(RUN_STORAGE_KEY);
    if (!raw) return null;
    try {
        const saved = JSON.parse(raw);
        const here = new URL(currentUrl);
        const destination = safeInternalUrl(saved.destination, currentUrl);
        if (saved.version !== 2 || !isValidPlan(saved.plan) || !destination
            || !Number.isInteger(saved.nextIndex) || saved.nextIndex < 0 || saved.nextIndex > saved.plan.steps.length
            || !Number.isFinite(saved.createdAt) || now < saved.createdAt || now - saved.createdAt > RUN_TTL_MS
            || destination.pathname !== here.pathname || destination.search !== here.search
            || !Array.isArray(saved.log)) return null;
        return saved;
    } catch (_) { return null; }
}
