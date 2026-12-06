/**
 * Điều hướng không tải lại trang (PJAX / SPA-like) cho toàn bộ các mục trong thanh bên (Sidebar).
 * Giữ nguyên header, sidebar, chatbot nổi và kết nối SSE; chỉ cập nhật mượt vùng #main-content,
 * tiêu đề trang, CSRF meta, trạng thái active và khởi tạo lại các module JS của trang mới.
 */

const loadedExternalScripts = new Set();

function ensureProgressBar() {
    let bar = document.querySelector(".pjax-progress-bar");
    if (!bar) {
        bar = document.createElement("div");
        bar.className = "pjax-progress-bar";
        bar.setAttribute("aria-hidden", "true");
        document.body.appendChild(bar);
    }
    return bar;
}

function normalizeUrl(href) {
    try {
        return new URL(href, window.location.origin);
    } catch {
        return null;
    }
}

function shouldInterceptClick(event, link) {
    if (event.defaultPrevented) return false;
    if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return false;
    if (link.target && link.target !== "_self") return false;
    if (link.hasAttribute("download") || link.dataset.noPjax === "true") return false;
    const url = normalizeUrl(link.href);
    if (!url || url.origin !== window.location.origin) return false;
    if (url.pathname.startsWith("/download/") || url.pathname.startsWith("/view/") || url.pathname.startsWith("/logout")) {
        return false;
    }
    return true;
}

function syncMeta(parsedDoc, name) {
    const incoming = parsedDoc.querySelector(`meta[name="${name}"]`);
    let current = document.querySelector(`meta[name="${name}"]`);
    if (incoming) {
        if (!current) {
            current = document.createElement("meta");
            current.setAttribute("name", name);
            document.head.appendChild(current);
        }
        current.setAttribute("content", incoming.getAttribute("content") || "");
    }
}

function syncPageScripts(parsedDoc) {
    const scripts = Array.from(parsedDoc.querySelectorAll("script[src]"));
    const tasks = [];
    for (const script of scripts) {
        const rawSrc = script.getAttribute("src");
        if (!rawSrc) continue;
        const resolved = normalizeUrl(rawSrc)?.href || rawSrc;
        // Bỏ qua shell scripts đã chạy sẵn
        if (resolved.includes("/js/main.js") || resolved.includes("/js/assistant-widget.js")) continue;
        if (loadedExternalScripts.has(resolved) || document.querySelector(`script[src="${rawSrc}"]`)) {
            // Với ES module hoặc script trang cụ thể có hàm auto-init (như audit-dashboard-charts, smart-upload-v3, document-ai-metadata),
            // nạp lại bản fresh nếu nằm trong body của trang mới.
            if (!resolved.includes("/js/vendor/")) {
                tasks.push(reexecuteModuleOrScript(resolved, script.type));
            }
            continue;
        }
        loadedExternalScripts.add(resolved);
        tasks.push(new Promise((resolve) => {
            const el = document.createElement("script");
            if (script.type) el.type = script.type;
            el.src = rawSrc;
            el.async = false;
            el.onload = () => resolve();
            el.onerror = () => resolve();
            document.body.appendChild(el);
        }));
    }
    return Promise.all(tasks);
}

function reexecuteModuleOrScript(resolvedHref, type) {
    if (type === "module") {
        const sep = resolvedHref.includes("?") ? "&" : "?";
        return import(`${resolvedHref}${sep}pjax=${Date.now()}`).catch(() => {});
    }
    return new Promise((resolve) => {
        const el = document.createElement("script");
        const sep = resolvedHref.includes("?") ? "&" : "?";
        el.src = `${resolvedHref}${sep}pjax=${Date.now()}`;
        el.async = false;
        el.onload = () => { el.remove(); resolve(); };
        el.onerror = () => { el.remove(); resolve(); };
        document.body.appendChild(el);
    });
}

export function initSidebarPjax({ onAfterSwap, onMarkActive } = {}) {
    if (window.__edurepoSidebarPjaxBound) return;
    const sidebar = document.querySelector(".sidebar");
    const pageShell = document.querySelector(".page-shell");
    if (!sidebar || !pageShell) return;
    window.__edurepoSidebarPjaxBound = true;

    // Ghi nhận các script đã có sẵn từ lần tải đầu tiên
    document.querySelectorAll("script[src]").forEach((s) => {
        const href = normalizeUrl(s.getAttribute("src"))?.href;
        if (href) loadedExternalScripts.add(href);
    });

    let activeController = null;
    let navToken = 0;

    const navigate = async (targetUrl, { pushState = true } = {}) => {
        const currentMain = document.querySelector(".page-shell > main#main-content");
        if (!currentMain) {
            window.location.assign(targetUrl);
            return;
        }

        const token = ++navToken;
        activeController?.abort();
        const controller = new AbortController();
        activeController = controller;
        const timeoutId = window.setTimeout(() => controller.abort("pjax-timeout"), 12000);

        const bar = ensureProgressBar();
        bar.classList.remove("is-done");
        bar.classList.add("is-loading");
        const fadeTimer = window.setTimeout(() => {
            if (token === navToken) {
                currentMain.classList.add("is-pjax-loading");
            }
        }, 150);
        currentMain.setAttribute("aria-busy", "true");

        try {
            const response = await fetch(targetUrl, {
                method: "GET",
                credentials: "same-origin",
                headers: {
                    "Accept": "text/html",
                    "X-Requested-With": "EduRepo-PJAX"
                },
                signal: controller.signal
            });
            window.clearTimeout(timeoutId);

            if (token !== navToken) return;

            // Nếu bị redirect sang trang đăng nhập hoặc lỗi nghiêm trọng -> điều hướng đầy đủ
            const finalUrl = normalizeUrl(response.url || targetUrl);
            if (!response.ok || (finalUrl && finalUrl.pathname.startsWith("/login"))) {
                window.location.assign(response.url || targetUrl);
                return;
            }

            const html = await response.text();
            if (token !== navToken) return;

            const parsed = new DOMParser().parseFromString(html, "text/html");
            const nextShell = parsed.querySelector(".page-shell");
            const nextMain = nextShell?.querySelector("main#main-content");

            // Nếu trang đích dùng bố cục toàn màn hình không có sidebar (ví dụ /repository, /profile)
            // thì điều hướng đầy đủ để giữ đúng layout gốc.
            if (!nextShell || !nextMain) {
                window.location.assign(response.url || targetUrl);
                return;
            }

            // Báo hiệu cho các module trang cũ (như polling/chart của dashboard) tự dọn tài nguyên
            window.dispatchEvent(new CustomEvent("edurepo:before-pjax-swap"));

            // Thay thế vùng nội dung chính mượt mà
            const importedMain = document.importNode(nextMain, true);
            currentMain.replaceWith(importedMain);

            // Cập nhật tiêu đề, body class và CSRF meta
            if (parsed.title) {
                document.title = parsed.title;
            }
            const preserveNavOpen = document.body.classList.contains("nav-open");
            document.body.className = parsed.body.className || "";
            if (preserveNavOpen) document.body.classList.remove("nav-open");

            syncMeta(parsed, "_csrf");
            syncMeta(parsed, "_csrf_header");
            syncMeta(parsed, "csrf-token");
            syncMeta(parsed, "csrf-header");

            if (pushState) {
                const stateUrl = finalUrl ? (finalUrl.pathname + finalUrl.search + finalUrl.hash) : targetUrl;
                window.history.pushState({ pjax: true, url: stateUrl }, "", stateUrl);
            }

            // Cập nhật mục active trên sidebar & header
            onMarkActive?.();

            // Cuộn lên đầu nội dung mượt mà
            window.scrollTo({ top: 0, behavior: "instant" });

            // Nạp script đặc thù của trang mới (ECharts, Audit Charts, Upload AI...) rồi khởi tạo lại features
            await syncPageScripts(parsed);
            if (token !== navToken) return;

            await onAfterSwap?.();
            window.dispatchEvent(new CustomEvent("edurepo:pjax-loaded", { detail: { url: targetUrl } }));
        } catch (error) {
            window.clearTimeout(timeoutId);
            if (error?.name === "AbortError" && controller.signal.reason !== "pjax-timeout") return;
            window.location.assign(targetUrl);
        } finally {
            window.clearTimeout(fadeTimer);
            window.clearTimeout(timeoutId);
            if (token === navToken) {
                bar.classList.remove("is-loading");
                bar.classList.add("is-done");
                setTimeout(() => bar.classList.remove("is-done"), 300);
                const latestMain = document.querySelector(".page-shell > main#main-content");
                if (latestMain) {
                    latestMain.classList.remove("is-pjax-loading");
                    latestMain.removeAttribute("aria-busy");
                }
            }
        }
    };

    sidebar.addEventListener("click", (event) => {
        const link = event.target.closest("a[data-sidebar-link]");
        if (!link || !shouldInterceptClick(event, link)) return;

        const target = normalizeUrl(link.href);
        if (!target) return;

        // Nếu đang ở đúng trang hiện tại thì cuộn lên đầu mà không cần reload
        if (target.pathname === window.location.pathname && target.search === window.location.search) {
            event.preventDefault();
            window.scrollTo({ top: 0, behavior: "smooth" });
            return;
        }

        event.preventDefault();
        void navigate(target.href, { pushState: true });
    });

    window.addEventListener("popstate", () => {
        if (!document.querySelector(".page-shell > main#main-content")) return;
        void navigate(window.location.href, { pushState: false });
    });
}
