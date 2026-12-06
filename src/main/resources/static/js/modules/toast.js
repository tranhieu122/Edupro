/**
 * Global Toast Notification Manager (EduRepo).
 * Supports SUCCESS, ERROR, WARNING, INFO, LOADING with queue (max 3 visible),
 * deduplication, progress bar, hover/focus pause, WCAG accessibility, and XSS-safe DOM APIs.
 */

const SVG_NS = "http://www.w3.org/2000/svg";
const MAX_VISIBLE = 3;
const MAX_QUEUED = 20;
const EXIT_MS = 220;
const PRIORITY = { error: 4, warning: 3, loading: 2, success: 1, info: 0 };

const DEFAULT_DURATIONS = {
    success: 4000,
    info: 4000,
    warning: 5000,
    error: 6000,
    loading: 0
};

const DEFAULT_TITLES = {
    success: "Thao tác thành công",
    error: "Đã xảy ra lỗi",
    warning: "Lưu ý",
    info: "Thông báo",
    loading: "Đang xử lý..."
};

const VALID_TYPES = new Set(["success", "error", "warning", "info", "loading"]);

const createSvgIcon = (iconName, doc) => {
    const svg = doc.createElementNS(SVG_NS, "svg");
    svg.setAttribute("viewBox", "0 0 24 24");
    svg.setAttribute("fill", "none");
    svg.setAttribute("stroke", "currentColor");
    svg.setAttribute("stroke-width", "2");
    svg.setAttribute("stroke-linecap", "round");
    svg.setAttribute("stroke-linejoin", "round");
    svg.setAttribute("width", "20");
    svg.setAttribute("height", "20");
    svg.setAttribute("aria-hidden", "true");

    const add = (tag, attrs) => {
        const el = doc.createElementNS(SVG_NS, tag);
        for (const [k, v] of Object.entries(attrs)) el.setAttribute(k, v);
        svg.appendChild(el);
    };

    switch (iconName) {
        case "download":
            add("path", { d: "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" });
            add("polyline", { points: "7 10 12 15 17 10" });
            add("line", { x1: "12", y1: "15", x2: "12", y2: "3" });
            break;
        case "error":
            add("circle", { cx: "12", cy: "12", r: "10" });
            add("line", { x1: "12", y1: "8", x2: "12", y2: "12" });
            add("line", { x1: "12", y1: "16", x2: "12.01", y2: "16" });
            break;
        case "warning":
            add("path", { d: "M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z" });
            add("line", { x1: "12", y1: "9", x2: "12", y2: "13" });
            add("line", { x1: "12", y1: "17", x2: "12.01", y2: "17" });
            break;
        case "info":
            add("circle", { cx: "12", cy: "12", r: "10" });
            add("line", { x1: "12", y1: "16", x2: "12", y2: "12" });
            add("line", { x1: "12", y1: "8", x2: "12.01", y2: "8" });
            break;
        case "loading":
            add("path", { d: "M21 12a9 9 0 1 1-6.219-8.56" });
            break;
        case "close":
            add("line", { x1: "18", y1: "6", x2: "6", y2: "18" });
            add("line", { x1: "6", y1: "6", x2: "18", y2: "18" });
            break;
        case "check":
        default:
            add("circle", { cx: "12", cy: "12", r: "10" });
            add("path", { d: "m9 12 2 2 4-4" });
            break;
    }
    return svg;
};

export const truncateSafe = (text, maxLength = 72) => {
    const clean = String(text ?? "").replace(/\s+/g, " ").trim();
    if (clean.length <= maxLength) return clean;
    return `${clean.slice(0, Math.max(1, maxLength - 1)).trimEnd()}…`;
};

const resolveType = (type) => (VALID_TYPES.has(type) ? type : "info");

const defaultIconFor = (type) => (type === "success" ? "check" : type);

export function createToastManager(doc = typeof document !== "undefined" ? document : null) {
    let seq = 0;
    const active = new Map();
    const queue = [];

    const getRegion = () => {
        if (!doc) return null;
        const existing = doc.querySelector("[data-toast-region]");
        if (existing) {
            doc.querySelectorAll("[data-toast-region]").forEach((region) => {
                if (region === existing) return;
                while (region.firstChild) existing.appendChild(region.firstChild);
                region.remove();
            });
            // Avoid double announcement by letting each toast carry its own role.
            existing.removeAttribute("aria-live");
            existing.removeAttribute("aria-atomic");
            return existing;
        }
        if (!doc.body) return null;
        const created = doc.createElement("div");
        created.className = "toast-region";
        created.setAttribute("data-toast-region", "");
        doc.body.appendChild(created);
        return created;
    };

    const normalizeArgs = (type, titleOrMessage, message, options) => {
        let resolvedTitle = "";
        let resolvedMessage = "";
        let opts = {};

        if (typeof titleOrMessage === "object" && titleOrMessage !== null) {
            opts = titleOrMessage;
            resolvedTitle = String(opts.title ?? DEFAULT_TITLES[type]).trim();
            resolvedMessage = String(opts.message ?? "").trim();
        } else if (typeof message === "object" && message !== null) {
            opts = message;
            resolvedTitle = String(titleOrMessage ?? "").trim();
            resolvedMessage = "";
        } else if (message === undefined) {
            resolvedTitle = DEFAULT_TITLES[type] || "";
            resolvedMessage = String(titleOrMessage ?? "").trim();
            opts = options && typeof options === "object" ? options : {};
        } else {
            resolvedTitle = String(titleOrMessage ?? "").trim();
            resolvedMessage = String(message ?? "").trim();
            opts = options && typeof options === "object" ? options : {};
        }

        if (!resolvedTitle && resolvedMessage) {
            resolvedTitle = resolvedMessage;
            resolvedMessage = "";
        }

        const duration = typeof opts.duration === "number"
            ? Math.max(0, opts.duration)
            : DEFAULT_DURATIONS[type];

        return {
            type,
            title: resolvedTitle,
            message: resolvedMessage,
            detail: opts.detail ? truncateSafe(opts.detail, 90) : "",
            icon: opts.icon || defaultIconFor(type),
            duration,
            dismissible: opts.dismissible !== false,
            dedupeKey: opts.dedupeKey || null
        };
    };

    const clearTimer = (entry) => {
        if (entry.timerId != null) {
            clearTimeout(entry.timerId);
            entry.timerId = null;
        }
    };

    const startTimer = (entry) => {
        clearTimer(entry);
        if (!entry.duration || entry.duration <= 0 || entry.remaining <= 0) return;
        entry.startedAt = Date.now();
        entry.paused = false;
        entry.element.classList.remove("is-paused");
        if (entry.progressBar) {
            entry.progressBar.style.transition = "none";
            const ratio = Math.max(0, Math.min(1, entry.remaining / entry.duration));
            entry.progressBar.style.transform = `scaleX(${ratio})`;
            // Force reflow so transition from current ratio to 0 runs smoothly.
            void entry.progressBar.offsetWidth;
            entry.progressBar.style.transition = `transform ${entry.remaining}ms linear`;
            entry.progressBar.style.transform = "scaleX(0)";
        }
        entry.timerId = setTimeout(() => dismiss(entry.id), entry.remaining);
    };

    const pauseTimer = (entry) => {
        if (entry.paused || !entry.duration || entry.timerId == null) return;
        const elapsed = Date.now() - entry.startedAt;
        entry.remaining = Math.max(0, entry.remaining - elapsed);
        entry.paused = true;
        clearTimer(entry);
        entry.element.classList.add("is-paused");
        if (entry.progressBar) {
            const ratio = Math.max(0, Math.min(1, entry.remaining / entry.duration));
            entry.progressBar.style.transition = "none";
            entry.progressBar.style.transform = `scaleX(${ratio})`;
        }
    };

    const resumeTimer = (entry) => {
        if (!entry.paused || !entry.duration) return;
        if (entry.remaining <= 0) {
            dismiss(entry.id);
            return;
        }
        startTimer(entry);
    };

    const renderEntryContent = (entry) => {
        const { element, type, title, message, detail, icon, dismissible, duration } = entry;
        element.className = `toast toast-${type}${entry.visible ? " is-visible" : ""}${entry.paused ? " is-paused" : ""}`;
        element.setAttribute("role", type === "error" ? "alert" : "status");
        element.setAttribute("aria-live", type === "error" ? "assertive" : "polite");
        element.setAttribute("aria-atomic", "true");
        element.dataset.toastId = entry.id;
        element.dataset.toastType = type;

        entry.iconEl.replaceChildren(createSvgIcon(icon, doc));
        entry.titleEl.textContent = title;
        entry.titleEl.hidden = !title;

        entry.messageEl.textContent = message;
        entry.messageEl.hidden = !message;

        entry.detailEl.textContent = detail;
        entry.detailEl.hidden = !detail;

        entry.closeBtn.hidden = !dismissible;
        entry.progressTrack.hidden = !(duration > 0);
    };

    const mount = (config) => {
        const region = getRegion();
        if (!region) return null;

        const id = config.id || `toast-${++seq}`;
        const element = doc.createElement("div");
        element.tabIndex = 0;

        const iconEl = doc.createElement("span");
        iconEl.className = "toast-icon";
        iconEl.setAttribute("aria-hidden", "true");

        const bodyEl = doc.createElement("div");
        bodyEl.className = "toast-body";

        const titleEl = doc.createElement("strong");
        titleEl.className = "toast-title";

        const messageEl = doc.createElement("p");
        messageEl.className = "toast-message";

        const detailEl = doc.createElement("small");
        detailEl.className = "toast-detail";

        bodyEl.append(titleEl, messageEl, detailEl);

        const closeBtn = doc.createElement("button");
        closeBtn.type = "button";
        closeBtn.className = "toast-close";
        closeBtn.setAttribute("aria-label", "Đóng thông báo");
        closeBtn.appendChild(createSvgIcon("close", doc));

        const progressTrack = doc.createElement("div");
        progressTrack.className = "toast-progress";
        progressTrack.setAttribute("aria-hidden", "true");

        const progressBar = doc.createElement("span");
        progressBar.className = "toast-progress-bar";
        progressTrack.appendChild(progressBar);

        element.append(iconEl, bodyEl, closeBtn, progressTrack);

        const abortController = new AbortController();
        const entry = {
            ...config,
            id,
            element,
            iconEl,
            titleEl,
            messageEl,
            detailEl,
            closeBtn,
            progressTrack,
            progressBar,
            abortController,
            timerId: null,
            exitTimerId: null,
            remaining: config.duration,
            startedAt: 0,
            paused: false,
            visible: false,
            dismissing: false
        };

        renderEntryContent(entry);

        const signal = abortController.signal;
        closeBtn.addEventListener("click", () => dismiss(id), { signal });
        element.addEventListener("mouseenter", () => pauseTimer(entry), { signal });
        element.addEventListener("mouseleave", () => resumeTimer(entry), { signal });
        element.addEventListener("focusin", () => pauseTimer(entry), { signal });
        element.addEventListener("focusout", (event) => {
            if (!element.contains(event.relatedTarget)) resumeTimer(entry);
        }, { signal });
        element.addEventListener("keydown", (event) => {
            if (event.key === "Escape" && entry.dismissible) dismiss(id);
        }, { signal });

        active.set(id, entry);
        region.appendChild(element);

        const raf = typeof requestAnimationFrame === "function"
            ? requestAnimationFrame
            : (fn) => setTimeout(fn, 0);
        raf(() => {
            if (!active.has(id) || entry.dismissing) return;
            entry.visible = true;
            element.classList.add("is-visible");
            startTimer(entry);
        });

        return id;
    };

    const flushQueue = () => {
        while (active.size < MAX_VISIBLE && queue.length > 0) {
            const next = queue.shift();
            mount(next);
        }
    };

    const orderQueue = () => queue.sort((a, b) => PRIORITY[b.type] - PRIORITY[a.type]);

    const findDuplicate = (dedupeKey) => {
        if (!dedupeKey) return null;
        for (const entry of active.values()) {
            if (!entry.dismissing && entry.dedupeKey === dedupeKey) return { scope: "active", entry };
        }
        const queuedIndex = queue.findIndex((item) => item.dedupeKey === dedupeKey);
        if (queuedIndex >= 0) return { scope: "queue", entry: queue[queuedIndex] };
        return null;
    };

    const show = (config) => {
        const type = resolveType(config.type);
        const normalized = {
            id: `toast-${++seq}`,
            type,
            title: String(config.title ?? "").trim(),
            message: String(config.message ?? "").trim(),
            detail: config.detail ? truncateSafe(config.detail, 90) : "",
            icon: config.icon || defaultIconFor(type),
            duration: typeof config.duration === "number" ? Math.max(0, config.duration) : DEFAULT_DURATIONS[type],
            dismissible: config.dismissible !== false,
            dedupeKey: config.dedupeKey || null
        };

        if (!normalized.title && !normalized.message) return null;

        const existing = findDuplicate(normalized.dedupeKey);
        if (existing) {
            if (existing.scope === "active") {
                existing.entry.remaining = existing.entry.duration;
                startTimer(existing.entry);
            }
            return existing.entry.id;
        }

        if (active.size >= MAX_VISIBLE) {
            if (queue.length >= MAX_QUEUED) {
                const lowest = queue[queue.length - 1];
                if (PRIORITY[normalized.type] < PRIORITY[lowest.type]) return null;
                queue.pop();
            }
            queue.push(normalized);
            orderQueue();
            if (type === "error") {
                const lower = [...active.values()].filter((entry) => !entry.dismissing
                    && PRIORITY[entry.type] < PRIORITY.error)
                    .sort((a, b) => PRIORITY[a.type] - PRIORITY[b.type])[0];
                if (lower) dismiss(lower.id);
            }
            return normalized.id;
        }

        return mount(normalized);
    };

    const dismiss = (id) => {
        const queuedIndex = queue.findIndex((item) => item.id === id);
        if (queuedIndex >= 0) {
            queue.splice(queuedIndex, 1);
            return;
        }

        const entry = active.get(id);
        if (!entry || entry.dismissing) return;

        entry.dismissing = true;
        clearTimer(entry);
        entry.abortController.abort();
        entry.element.classList.remove("is-visible");
        entry.element.classList.add("is-leaving");

        const finalize = () => {
            entry.exitTimerId = null;
            entry.element.remove();
            active.delete(id);
            flushQueue();
        };

        const reduced = typeof window !== "undefined"
            && typeof window.matchMedia === "function"
            && window.matchMedia("(prefers-reduced-motion: reduce)").matches;

        if (reduced) {
            finalize();
        } else {
            entry.exitTimerId = setTimeout(finalize, EXIT_MS);
        }
    };

    const update = (id, patch = {}) => {
        const queued = queue.find((item) => item.id === id);
        if (queued) {
            if (patch.type) queued.type = resolveType(patch.type);
            if (patch.title !== undefined) queued.title = String(patch.title ?? "").trim();
            if (patch.message !== undefined) queued.message = String(patch.message ?? "").trim();
            if (patch.detail !== undefined) queued.detail = patch.detail ? truncateSafe(patch.detail, 90) : "";
            if (patch.icon !== undefined) queued.icon = patch.icon || defaultIconFor(queued.type);
            if (typeof patch.duration === "number") queued.duration = Math.max(0, patch.duration);
            else if (patch.type) queued.duration = DEFAULT_DURATIONS[queued.type];
            if (patch.dedupeKey !== undefined) queued.dedupeKey = patch.dedupeKey || null;
            orderQueue();
            return id;
        }

        const entry = active.get(id);
        if (!entry || entry.dismissing) {
            return show({
                type: patch.type || "info",
                title: patch.title || "",
                message: patch.message || "",
                detail: patch.detail || "",
                icon: patch.icon,
                duration: patch.duration,
                dismissible: patch.dismissible,
                dedupeKey: patch.dedupeKey
            });
        }

        clearTimer(entry);
        if (patch.type) entry.type = resolveType(patch.type);
        if (patch.title !== undefined) entry.title = String(patch.title ?? "").trim();
        if (patch.message !== undefined) entry.message = String(patch.message ?? "").trim();
        if (patch.detail !== undefined) entry.detail = patch.detail ? truncateSafe(patch.detail, 90) : "";
        if (patch.icon !== undefined) entry.icon = patch.icon || defaultIconFor(entry.type);
        else if (patch.type) entry.icon = defaultIconFor(entry.type);
        if (patch.dismissible !== undefined) entry.dismissible = patch.dismissible !== false;

        if (typeof patch.duration === "number") {
            entry.duration = Math.max(0, patch.duration);
        } else if (patch.type) {
            entry.duration = DEFAULT_DURATIONS[entry.type];
        }
        entry.remaining = entry.duration;
        entry.dedupeKey = patch.dedupeKey !== undefined ? (patch.dedupeKey || null) : entry.dedupeKey;

        renderEntryContent(entry);
        if (entry.duration > 0) {
            startTimer(entry);
        }
        return id;
    };

    const clear = () => {
        queue.length = 0;
        for (const entry of active.values()) {
            clearTimer(entry);
            if (entry.exitTimerId != null) clearTimeout(entry.exitTimerId);
            entry.abortController.abort();
            entry.element.remove();
        }
        active.clear();
    };

    return {
        show,
        success: (title, message, options) => show(normalizeArgs("success", title, message, options)),
        error: (title, message, options) => show(normalizeArgs("error", title, message, options)),
        warning: (title, message, options) => show(normalizeArgs("warning", title, message, options)),
        info: (title, message, options) => show(normalizeArgs("info", title, message, options)),
        loading: (title, message, options) => show(normalizeArgs("loading", title, message, options)),
        dismiss,
        update,
        clear,
        _state: () => ({ activeCount: active.size, queuedCount: queue.length })
    };
}

export const Toast = createToastManager();

export const consumeFlashToasts = (manager = Toast, doc = typeof document !== "undefined" ? document : null) => {
    if (!doc) return;
    const nodes = doc.querySelectorAll("[data-flash-toast]");
    nodes.forEach((node) => {
        const type = resolveType(node.dataset.toastType || "info");
        const title = (node.dataset.toastTitle || "").trim();
        const message = (node.dataset.toastMessage || "").trim();
        const icon = (node.dataset.toastIcon || "").trim() || undefined;
        // Remove immediately so BFCache or duplicate init never replays the flash toast.
        node.remove();
        if (title || message) {
            manager.show({ type, title, message, icon });
        }
    });
};
