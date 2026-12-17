/**
 * Module tiện ích cốt lõi của giao diện người dùng (Core UI Utilities).
 * Cung cấp các hàm dùng chung: hiển thị thông báo Toast, hộp thoại xác nhận Modal, định dạng tiền tệ/ngày tháng và escape HTML an toàn chống XSS.
 */

import { Toast, consumeFlashToasts } from "./toast.js?v=1.1";

export { Toast };

export const ready = (callback) => {
    if (document.readyState === "loading") {
        document.addEventListener("DOMContentLoaded", callback, { once: true });
        return;
    }
    callback();
};

export const normalizeText = (value) => (value || "")
    .toLocaleLowerCase("vi")
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "")
    .trim();

export const safeStorage = {
    get(key) {
        try {
            return window.localStorage.getItem(key);
        } catch (error) {
            return null;
        }
    },

    set(key, value) {
        try {
            window.localStorage.setItem(key, value);
        } catch (error) {
            // Device preferences are optional when browser storage is unavailable.
        }
    },

    remove(key) {
        try {
            window.localStorage.removeItem(key);
        } catch (error) {
            // Ignore storage removal errors in restricted environments.
        }
    }
};

export const safeSessionStorage = {
    get(key) {
        try {
            return window.sessionStorage.getItem(key);
        } catch (error) {
            return null;
        }
    },

    set(key, value) {
        try {
            window.sessionStorage.setItem(key, value);
        } catch (error) {
            // Ignore private-mode / quota errors.
        }
    },

    remove(key) {
        try {
            window.sessionStorage.removeItem(key);
        } catch (error) {
            // Ignore storage errors.
        }
    }
};

export const getCsrfHeaders = () => {
    if (typeof document === "undefined") return {};
    const token = document.querySelector('meta[name="_csrf"]')?.getAttribute("content");
    const header = document.querySelector('meta[name="_csrf_header"]')?.getAttribute("content") || "X-CSRF-TOKEN";
    return token ? { [header]: token } : {};
};

/**
 * Bounded, CSRF-aware JSON fetch helper for EduRepo frontend modules.
 * Guards against timeouts, network errors, and HTML login-redirect responses.
 */
export const fetchJsonSafe = async (url, options = {}) => {
    const {
        method = "GET",
        headers = {},
        body = undefined,
        timeoutMs = 15000,
        credentials = "same-origin",
        signal: externalSignal = null
    } = options;

    const upperMethod = String(method || "GET").toUpperCase();
    const mergedHeaders = { Accept: "application/json", ...headers };
    if (upperMethod !== "GET" && upperMethod !== "HEAD" && upperMethod !== "OPTIONS") {
        Object.assign(mergedHeaders, getCsrfHeaders());
    }
    let finalBody = body;
    if (body !== undefined && body !== null && typeof body === "object"
            && !(body instanceof FormData) && !(body instanceof URLSearchParams) && !(body instanceof Blob)) {
        if (!mergedHeaders["Content-Type"]) mergedHeaders["Content-Type"] = "application/json";
        finalBody = JSON.stringify(body);
    }

    const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
    const onExternalAbort = () => controller?.abort(externalSignal?.reason);
    if (externalSignal && controller) {
        if (externalSignal.aborted) controller.abort(externalSignal.reason);
        else externalSignal.addEventListener("abort", onExternalAbort, { once: true });
    }
    const timer = controller && timeoutMs > 0
        ? setTimeout(() => controller.abort("timeout"), timeoutMs)
        : null;

    try {
        const res = await fetch(url, {
            method: upperMethod,
            headers: mergedHeaders,
            body: finalBody,
            credentials,
            signal: controller ? controller.signal : externalSignal || undefined
        });
        const ct = (res.headers?.get?.("Content-Type") || "").toLowerCase();
        let data = null;
        if (ct.includes("json")) {
            try {
                data = await res.json();
            } catch (_) {
                data = null;
            }
        }
        if (!res.ok) {
            const err = new Error((data && (data.detail || data.message)) || `Yêu cầu thất bại (${res.status}).`);
            err.status = res.status;
            err.code = data?.code || "HTTP_ERROR";
            err.data = data;
            throw err;
        }
        if (!ct.includes("json")) {
            const err = new Error("Phiên đăng nhập có thể đã hết hạn hoặc máy chủ trả định dạng không hợp lệ.");
            err.status = res.status;
            err.code = "NON_JSON_RESPONSE";
            throw err;
        }
        return data;
    } catch (err) {
        if (err && (err.name === "AbortError" || err === "timeout" || controller?.signal?.reason === "timeout")) {
            const timeoutErr = new Error("Hết thời gian chờ phản hồi từ máy chủ.");
            timeoutErr.code = "TIMEOUT";
            throw timeoutErr;
        }
        throw err;
    } finally {
        if (timer) clearTimeout(timer);
        if (externalSignal) externalSignal.removeEventListener("abort", onExternalAbort);
    }
};

export const debounce = (callback, delay = 180) => {
    let timeoutId;

    return (...args) => {
        window.clearTimeout(timeoutId);
        timeoutId = window.setTimeout(() => callback(...args), delay);
    };
};

export const showToast = (message, type = "success", options = {}) => {
    const normalizedType = type === "error" || type === "warning" || type === "info" || type === "loading"
        ? type
        : "success";
    return Toast[normalizedType](message, undefined, options);
};

const DOWNLOAD_PATH_PATTERNS = [
    /^\/download\/\d+$/,
    /^\/reviews\/\d+\/download$/,
    /^\/reviews\/\d+\/versions\/\d+\/download$/,
    /^\/documents\/\d+\/versions\/\d+\/download$/
];

const isManagedDownloadUrl = (url) => {
    if (!url || url.origin !== window.location.origin) return false;
    const path = url.pathname.replace(/\/$/, "");
    return DOWNLOAD_PATH_PATTERNS.some((pattern) => pattern.test(path));
};

const isPlainLeftClick = (event) =>
    event.button === 0 && !event.ctrlKey && !event.metaKey && !event.shiftKey && !event.altKey;

let downloadListenerBound = false;

const setupDownloadToasts = () => {
    if (downloadListenerBound) return;
    downloadListenerBound = true;

    document.addEventListener("click", async (event) => {
        if (!isPlainLeftClick(event) || event.defaultPrevented) return;
        const link = event.target?.closest?.("a[href]");
        if (!link || link.target === "_blank" || link.hasAttribute("data-no-download-toast")) return;

        let url;
        try {
            url = new URL(link.href, window.location.href);
        } catch (_) {
            return;
        }
        if (!isManagedDownloadUrl(url)) return;

        event.preventDefault();
        if (link.dataset.downloading === "true") return;
        link.dataset.downloading = "true";

        const checkUrl = new URL(url.href);
        checkUrl.pathname = `${checkUrl.pathname.replace(/\/$/, "")}/check`;

        let loadingToastId = null;
        const loadingTimer = window.setTimeout(() => {
            loadingToastId = Toast.loading(
                "Đang chuẩn bị tài liệu",
                "EduRepo đang xử lý yêu cầu tải xuống của bạn.",
                { dedupeKey: `download-loading::${url.pathname}` }
            );
        }, 250);

        const finishWith = (type, title, message, extra = {}) => {
            window.clearTimeout(loadingTimer);
            if (loadingToastId) {
                Toast.update(loadingToastId, { type, title, message, ...extra });
            } else {
                Toast[type](title, message, extra);
            }
        };

        try {
            const response = await fetch(checkUrl.href, {
                method: "GET",
                credentials: "same-origin",
                headers: {
                    Accept: "application/json",
                    "X-Requested-With": "XMLHttpRequest"
                }
            });

            if (response.redirected || response.status === 401) {
                finishWith("error", "Không thể tải tài liệu", "Vui lòng đăng nhập để tải tài liệu.");
                return;
            }
            if (response.status === 403) {
                finishWith("error", "Không thể tải tài liệu", "Bạn không có quyền tải tài liệu này.");
                return;
            }
            if (response.status === 404) {
                finishWith("error", "Không thể tải tài liệu", "Tài liệu không tồn tại hoặc không còn khả dụng.");
                return;
            }
            if (response.status === 429) {
                finishWith("warning", "Quá nhiều yêu cầu", "Bạn đang gửi quá nhiều yêu cầu. Vui lòng thử lại sau.");
                return;
            }
            if (!response.ok) {
                finishWith("error", "Không thể tải tài liệu", "Không thể tải tài liệu lúc này. Vui lòng thử lại.");
                return;
            }

            const payload = await response.json().catch(() => null);
            if (!payload || payload.ok !== true) {
                finishWith("error", "Không thể tải tài liệu",
                    payload?.message || "Không thể tải tài liệu lúc này. Vui lòng thử lại.");
                return;
            }

            finishWith("info", "Tài liệu sẵn sàng", "Trình duyệt sẽ bắt đầu tải xuống.", {
                icon: "download",
                detail: payload.title || "",
                dedupeKey: `download-ready::${url.pathname}`
            });

            // Trigger native browser download (preserves Content-Disposition, filename, streaming).
            window.location.assign(url.href);
        } catch (_) {
            finishWith("error", "Lỗi kết nối", "Kết nối mạng bị gián đoạn.");
        } finally {
            window.clearTimeout(loadingTimer);
            window.setTimeout(() => {
                delete link.dataset.downloading;
            }, 900);
        }
    });
};

const setCurrentYear = () => {
    document.querySelectorAll("[data-current-year]").forEach((element) => {
        element.textContent = String(new Date().getFullYear());
    });
};

const ensureMainTarget = () => {
    if (document.getElementById("main-content")) return;
    const main = document.querySelector("main");
    if (main) main.id = "main-content";
};

const getFilePresentation = (rawType) => {
    const type = normalizeText(rawType);

    if (type.includes("pdf")) {
        return { label: "PDF", className: "type-pdf", name: "Tài liệu PDF" };
    }
    if (type.includes("word") || type.includes("doc")) {
        return { label: "DOCX", className: "type-doc", name: "Tài liệu Word" };
    }
    if (type.includes("presentation") || type.includes("ppt")) {
        return { label: "PPTX", className: "type-ppt", name: "Bài trình chiếu" };
    }
    if (type.includes("sheet") || type.includes("excel") || type.includes("xls")) {
        return { label: "XLSX", className: "type-xls", name: "Bảng tính" };
    }
    if (type.includes("text")) {
        return { label: "TXT", className: "type-text", name: "Tệp văn bản" };
    }
    if (type.includes("zip") || type.includes("rar")) {
        return { label: "ZIP", className: "type-zip", name: "Tệp nén" };
    }

    return { label: "FILE", className: "type-file", name: rawType || "Tài liệu" };
};

const enhanceFileTypes = () => {
    document.querySelectorAll("[data-file-type]").forEach((element) => {
        const presentation = getFilePresentation(element.dataset.fileType);

        if (element.classList.contains("js-file-type")) {
            element.textContent = presentation.name;
            return;
        }

        element.classList.add(presentation.className);
        const label = element.querySelector("[data-file-label]");
        if (label) label.textContent = presentation.label;
    });
};

export const formatBytes = (bytes) => {
    const value = Number(bytes);
    if (!Number.isFinite(value) || value < 0) return null;
    if (value === 0) return "0 B";

    const units = ["B", "KB", "MB", "GB", "TB"];
    const unitIndex = Math.min(
        Math.floor(Math.log(value) / Math.log(1024)),
        units.length - 1
    );
    const result = value / Math.pow(1024, unitIndex);
    const formatted = new Intl.NumberFormat("vi-VN", {
        maximumFractionDigits: result >= 10 || unitIndex === 0 ? 0 : 1
    }).format(result);

    return `${formatted} ${units[unitIndex]}`;
};

const enhanceFileSizes = () => {
    document.querySelectorAll(".js-file-size[data-bytes]").forEach((element) => {
        const formatted = formatBytes(element.dataset.bytes);
        if (formatted) element.textContent = formatted;
    });
};

const enhanceDates = () => {
    const formatter = new Intl.DateTimeFormat("vi-VN", {
        day: "2-digit",
        month: "2-digit",
        year: "numeric"
    });

    document.querySelectorAll("time.js-date[datetime]").forEach((element) => {
        const date = new Date(element.getAttribute("datetime"));
        if (Number.isNaN(date.getTime())) return;

        element.textContent = formatter.format(date);
        element.title = new Intl.DateTimeFormat("vi-VN", {
            dateStyle: "full",
            timeStyle: "short"
        }).format(date);
    });
};

const setupDismissibleAlerts = () => {
    document.querySelectorAll("[data-dismiss-alert]").forEach((button) => {
        button.addEventListener("click", () => {
            const alert = button.closest(".alert");
            if (!alert) return;

            alert.classList.add("is-dismissing");
            window.setTimeout(() => alert.remove(), 200);
        });
    });
};

const setupConfirmations = () => {
    const dialog = document.querySelector("[data-confirm-dialog]");
    const panel = dialog?.querySelector("[data-confirm-panel]");
    const messageElement = dialog?.querySelector("[data-confirm-message]");
    const acceptButton = dialog?.querySelector("[data-confirm-accept]");
    const cancelControls = dialog
        ? Array.from(dialog.querySelectorAll("[data-confirm-cancel]"))
        : [];
    const confirmedForms = new WeakSet();
    let pendingSubmission = null;
    let previousFocus = null;

    const closeDialog = (restoreFocus = true) => {
        if (!dialog) return;

        dialog.hidden = true;
        document.body.classList.remove("dialog-open");
        pendingSubmission = null;

        if (restoreFocus && previousFocus instanceof HTMLElement) {
            previousFocus.focus({ preventScroll: true });
        }
        previousFocus = null;
    };

    const openDialog = (form, submitter, message) => {
        if (!dialog || !messageElement || !acceptButton) return;

        const variants = ["button-success", "button-warning", "button-danger"];
        const variant = variants.find((className) => submitter?.classList.contains(className));
        acceptButton.classList.remove(...variants);
        if (variant) acceptButton.classList.add(variant);
        acceptButton.textContent = submitter?.dataset.confirmLabel || "Xác nhận";

        pendingSubmission = { form, submitter };
        previousFocus = submitter instanceof HTMLElement ? submitter : document.activeElement;
        messageElement.textContent = message;
        dialog.hidden = false;
        document.body.classList.add("dialog-open");
        window.requestAnimationFrame(() => acceptButton.focus({ preventScroll: true }));
    };

    document.addEventListener("submit", (event) => {
        const form = event.target;
        if (!(form instanceof HTMLFormElement)) return;

        if (confirmedForms.has(form)) {
            confirmedForms.delete(form);
            return;
        }

        const submitter = event.submitter;
        const explicitMessage = submitter?.dataset.confirmMessage || form.dataset.confirmMessage;
        const needsConfirmation = Boolean(explicitMessage)
            || submitter?.classList.contains("danger");
        if (!needsConfirmation) return;

        const message = explicitMessage
            || "Bạn chắc chắn muốn thực hiện thao tác này?";

        if (!dialog || !panel || !messageElement || !acceptButton) {
            if (!window.confirm(message)) event.preventDefault();
            return;
        }

        event.preventDefault();
        openDialog(form, submitter, message);
    });

    cancelControls.forEach((control) => {
        control.addEventListener("click", () => closeDialog());
    });

    acceptButton?.addEventListener("click", () => {
        if (!pendingSubmission) return;

        const { form, submitter } = pendingSubmission;
        closeDialog(false);

        // Submit simple confirmation actions without changing the submit button state.
        if (form.dataset.confirmNativeSubmit === "true") {
            if (form.reportValidity()) HTMLFormElement.prototype.submit.call(form);
            return;
        }
        confirmedForms.add(form);

        if (typeof form.requestSubmit === "function") {
            form.requestSubmit(submitter || undefined);
            return;
        }
        form.submit();
    });

    document.addEventListener("keydown", (event) => {
        if (!dialog || dialog.hidden) return;

        if (event.key === "Escape") {
            event.preventDefault();
            closeDialog();
            return;
        }

        if (event.key !== "Tab" || !panel) return;
        const focusable = Array.from(panel.querySelectorAll(
            'button:not([disabled]), a[href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'
        ));
        if (focusable.length === 0) return;

        const first = focusable[0];
        const last = focusable[focusable.length - 1];
        if (event.shiftKey && document.activeElement === first) {
            event.preventDefault();
            last.focus();
        } else if (!event.shiftKey && document.activeElement === last) {
            event.preventDefault();
            first.focus();
        }
    });
};

const setupAutoResizeTextareas = () => {
    document.querySelectorAll("textarea").forEach((textarea) => {
        const resize = () => {
            textarea.style.height = "auto";
            textarea.style.height = `${textarea.scrollHeight}px`;
        };

        textarea.addEventListener("input", resize);
        resize();
    });
};

const enhanceStaticAccessibility = () => {
    document.querySelectorAll("input[required], select[required], textarea[required]").forEach((field) => {
        if (field.type === "radio" || field.type === "checkbox") return;
        const label = field.closest("label") || (field.id
            ? Array.from(document.querySelectorAll("label[for]")).find((candidate) => candidate.htmlFor === field.id)
            : null);
        if (!label || label.querySelector(".required-marker")) return;
        const marker = document.createElement("span");
        marker.className = "required-marker";
        marker.setAttribute("aria-hidden", "true");
        marker.title = "Bắt buộc";
        marker.textContent = " *";
        const labelText = label.querySelector(".field-label") || label;
        labelText.append(marker);
    });

    document.querySelectorAll("table thead th").forEach((header) => {
        if (!header.hasAttribute("scope")) header.setAttribute("scope", "col");
    });

    document.querySelectorAll(".table-scroll").forEach((container, index) => {
        if (!container.hasAttribute("tabindex")) container.tabIndex = 0;
        if (!container.hasAttribute("role")) container.setAttribute("role", "region");
        if (!container.hasAttribute("aria-label")) {
            const heading = container.closest(".data-panel")?.querySelector(".data-panel-header strong");
            container.setAttribute("aria-label", heading?.textContent?.trim() || `Bảng dữ liệu ${index + 1}`);
        }
    });

    document.querySelectorAll(".field-error").forEach((error, index) => {
        if (!error.textContent.trim()) return;
        const field = error.previousElementSibling?.matches?.("input, select, textarea")
            ? error.previousElementSibling
            : error.closest("label, .form-field")?.querySelector("input, select, textarea");
        if (!field) return;
        if (!error.id) error.id = `${field.id || field.name || "field"}-error-${index + 1}`;
        const describedBy = new Set((field.getAttribute("aria-describedby") || "").split(/\s+/).filter(Boolean));
        describedBy.add(error.id);
        field.setAttribute("aria-describedby", Array.from(describedBy).join(" "));
        field.setAttribute("aria-invalid", "true");
    });
};

export const setupCardReveal = () => {
    const cards = Array.from(document.querySelectorAll(".product-card"));
    if (cards.length === 0 || !("IntersectionObserver" in window)) return;

    const reduceMotion = window.matchMedia("(prefers-reduced-motion: reduce), (update: slow)").matches;
    if (reduceMotion) return;

    cards.forEach((card, index) => {
        card.classList.add("reveal-card");
        card.style.setProperty("--reveal-delay", `${Math.min(index % 3, 2) * 30}ms`);
    });

    const observer = new IntersectionObserver((entries) => {
        entries.forEach((entry) => {
            if (!entry.isIntersecting) return;

            entry.target.classList.add("is-revealed");
            observer.unobserve(entry.target);
        });
    }, { threshold: 0.08, rootMargin: "0px 0px -20px" });

    cards.forEach((card) => observer.observe(card));
};

let networkStatusBound = false;

const setupNetworkStatusWatcher = () => {
    if (networkStatusBound || typeof window === "undefined") return;
    networkStatusBound = true;
    window.addEventListener("offline", () => {
        Toast.warning("Mất kết nối mạng", "Một số thao tác sẽ tạm gián đoạn cho đến khi có mạng trở lại.", {
            dedupeKey: "edurepo-network-status",
            duration: 6000
        });
    });
    window.addEventListener("online", () => {
        Toast.success("Đã khôi phục kết nối", "Bạn có thể tiếp tục sử dụng EduRepo bình thường.", {
            dedupeKey: "edurepo-network-status",
            duration: 3000
        });
    });
};

export const initCoreUi = () => {
    window.EduRepo = window.EduRepo || {};
    window.EduRepo.Toast = Toast;
    window.EduRepo.fetchJsonSafe = fetchJsonSafe;
    window.EduRepo.getCsrfHeaders = getCsrfHeaders;
    window.EduRepo.safeStorage = safeStorage;
    window.EduRepo.safeSessionStorage = safeSessionStorage;
    setCurrentYear();
    ensureMainTarget();
    enhanceFileTypes();
    enhanceFileSizes();
    enhanceDates();
    setupDismissibleAlerts();
    setupConfirmations();
    setupAutoResizeTextareas();
    enhanceStaticAccessibility();
    consumeFlashToasts();
    setupDownloadToasts();
    setupNetworkStatusWatcher();
};
