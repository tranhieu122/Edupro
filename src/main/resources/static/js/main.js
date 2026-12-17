/**
 * Tập lệnh khởi tạo chính của toàn bộ hệ thống EduRepo (Main Application Script).
 * Tự động đăng ký các module tương tác, khởi tạo tooltip, modal popup và kết nối sự kiện giao diện.
 */

import { initCoreUi, ready, setupCardReveal } from "./modules/core.js";
import { initForms } from "./modules/forms.js?v=3.6";
import { initNavigation, markActiveNavigation } from "./modules/navigation.js?v=3.5";
import { initSidebarPjax } from "./modules/sidebar-pjax.js?v=1.0";

const loadFeature = (selector, modulePath, initializer) => {
    if (!document.querySelector(selector)) return Promise.resolve();
    return import(modulePath)
        .then((module) => {
            if (typeof module?.[initializer] === "function") {
                return module[initializer]();
            }
            return undefined;
        })
        .catch((err) => {
            console.warn(`[EduRepo] Không thể tải module ${modulePath}:`, err?.message || err);
        });
};

const initPageFeatures = () => {
    initForms();
    setupCardReveal();
    initLibraryCategoryCharts();

    return Promise.allSettled([
        loadFeature("[data-password-toggle], [data-login-form]", "./modules/auth.js", "initAuth"),
        loadFeature("[data-document-grid], [data-search-input]", "./modules/catalog.js?v=3.8", "initCatalog"),
        loadFeature("[data-share-link], [data-review-form], [data-citation-box]", "./modules/document-actions.js?v=2.2", "initDocumentActions"),
        loadFeature("[data-document-submission]", "./modules/document-submission.js", "initDocumentSubmission"),
        loadFeature("[data-review-list]", "./modules/review-queue.js", "initReviewQueue"),
        loadFeature("[data-admin-dashboard]", "./modules/admin-dashboard.js?v=3.0", "initAdminDashboard"),
        loadFeature("[data-admin-ai-cache]", "./modules/admin-ai-cache.js?v=2.1", "initAdminAiCache"),
        loadFeature("[data-admin-moderation]", "./modules/admin-moderation.js?v=1.2", "initAdminModeration"),
        loadFeature("[data-user-dashboard]", "./modules/user-dashboard.js?v=1.0", "initUserDashboard"),
        loadFeature("[data-document-rankings]", "./modules/document-rankings.js?v=7.0", "initDocumentRankings"),
        loadFeature("[data-profile-page]", "./modules/profile.js", "initProfile"),
        loadFeature("[data-audit-filters]", "./modules/audit-table.js?v=3.0", "initAuditTable"),
        loadFeature("[data-hero-3d-stage]", "./modules/hero-3d.js?v=4.0", "initHero3D"),
        loadFeature("body.home-page", "./modules/home-3d-tilt.js?v=1.0", "initHome3DTilt"),
        import("./modules/motion-v3.js?v=3.0").then(({ initMotionV3 }) => initMotionV3()),
        import("./modules/table-ux.js?v=1.1").then(({ initTableUx }) => initTableUx()),
        import("./modules/ux-polish.js?v=1.0").then(({ initUxPolish }) => initUxPolish())
    ]);
};

const initRealtimeFeatures = async () => {
    if (!document.querySelector("[data-realtime]")) return;

    // Register snapshot consumers before opening the SSE connection so the
    // first snapshot cannot arrive before a page-specific listener is ready.
    const [{ initRealtimeRegions }, { initNotifications }, { initRealtime }] = await Promise.all([
        import("./modules/realtime-regions.js"),
        import("./modules/notifications.js"),
        import("./modules/realtime.js")
    ]);
    const refreshReviewQueue = () => import("./modules/review-queue.js")
        .then(({ initReviewQueue }) => initReviewQueue());
    initRealtimeRegions(refreshReviewQueue);
    initNotifications();
    initRealtime();
};

if (!window.__edurepoMainInitialized) {
window.__edurepoMainInitialized = true;
ready(() => {
    // Existing PDFs are rendered in the background. Replace the temporary icon
    // as soon as its first-page image is available, without reloading the page.
    document.addEventListener("load", event => {
        const image = event.target;
        if (!(image instanceof HTMLImageElement) || !image.classList.contains("document-cover-image")
                || !image.src || image.dataset.coverCheck === "done") return;
        let pathname = "";
        try { pathname = new URL(image.src, window.location.origin).pathname; } catch { return; }
        if (!pathname.endsWith("/cover")) return;
        image.dataset.coverCheck = "done";
        const coverUrl = image.src;
        const check = async attempt => {
            if (!image.isConnected || attempt > 20) return;
            try {
                const response = await fetch(coverUrl, { method: "HEAD", credentials: "same-origin", cache: "no-store" });
                const state = response.headers.get("X-Document-Cover-State");
                if (state === "ready") {
                    image.src = `${coverUrl}${coverUrl.includes("?") ? "&" : "?"}ready=${Date.now()}`;
                } else if (state === "pending") {
                    window.setTimeout(() => void check(attempt + 1), 1500);
                }
            } catch (_) { /* Keep the fallback if the connection is unavailable. */ }
        };
        void check(0);
    }, true);
    document.addEventListener("error", event => {
        const image = event.target;
        if (!(image instanceof HTMLImageElement) || !image.classList.contains("document-cover-image")
                || image.dataset.coverFallback === "true") return;
        image.dataset.coverFallback = "true";
        image.src = new URL("../images/document-fallback.svg", import.meta.url).href;
    }, true);
    document.documentElement.classList.add("js-ready");

    initCoreUi();
    initNavigation();
    initSidebarPjax({
        onAfterSwap: initPageFeatures,
        onMarkActive: markActiveNavigation
    });

    // Most pages only need the shared shell. Loading feature modules on demand
    // avoids parsing the whole frontend bundle again after every navigation.
    void Promise.allSettled([
        initPageFeatures(),
        initRealtimeFeatures()
    ]);
});
}


function initLibraryCategoryCharts() {
    let tooltip = document.querySelector(".library-category-tooltip");
    if (!tooltip && document.querySelector("[data-library-category-chart]")) {
        tooltip = document.createElement("div");
        tooltip.className = "library-category-tooltip";
        tooltip.setAttribute("role", "tooltip");
        tooltip.hidden = true;
        document.body.append(tooltip);
    }

    const positionTooltip = (event) => {
        if (!tooltip || tooltip.hidden || !event) return;
        const offset = 14;
        const rect = tooltip.getBoundingClientRect();
        let left = event.clientX + offset;
        let top = event.clientY - rect.height - 10;
        if (left + rect.width > window.innerWidth - 12) {
            left = Math.max(12, event.clientX - rect.width - offset);
        }
        if (top < 12) {
            top = Math.min(window.innerHeight - rect.height - 12, event.clientY + offset);
        }
        tooltip.style.left = `${left}px`;
        tooltip.style.top = `${top}px`;
    };

    document.querySelectorAll("[data-library-category-chart]").forEach((root) => {
        const total = root.dataset.chartTotal || "0";
        const valueEl = root.querySelector("[data-chart-total-value]");
        const labelEl = root.querySelector("[data-chart-total-label]");
        const subEl = root.querySelector("[data-chart-total-sub]");
        const slices = [...root.querySelectorAll(".library-category-chart-slice")];
        const legendRows = [...root.querySelectorAll(".library-category-chart-legend li")];
        if (!slices.length || !valueEl || !labelEl) return;

        const truncateLabel = (text) => text.length > 16 ? `${text.slice(0, 15)}…` : text;

        const activate = (index, pointerEvent = null) => {
            const slice = slices[index];
            if (!slice) return;
            const color = slice.dataset.sliceColor || "#2563eb";
            const label = slice.dataset.sliceLabel || "";
            const count = slice.dataset.sliceCount || "0";
            const share = slice.dataset.sliceShare || "0";

            root.classList.add("has-active");
            slices.forEach((el, idx) => el.classList.toggle("is-active", idx === index));
            legendRows.forEach((row, idx) => {
                const active = idx === index;
                row.classList.toggle("is-active", active);
                if (active) row.style.setProperty("--active-slice-color", color);
            });
            valueEl.textContent = count;
            valueEl.style.fill = color;
            labelEl.textContent = truncateLabel(label);
            if (subEl) subEl.textContent = `${share}%`;

            if (tooltip && pointerEvent) {
                tooltip.replaceChildren();
                const head = document.createElement("div");
                head.className = "library-category-tooltip-head";
                const dot = document.createElement("span");
                dot.className = "library-category-tooltip-dot";
                dot.style.background = color;
                const title = document.createElement("span");
                title.textContent = label;
                head.append(dot, title);

                const meta = document.createElement("div");
                meta.className = "library-category-tooltip-meta";
                const strongCount = document.createElement("strong");
                strongCount.textContent = `${count} tài liệu`;
                meta.append(strongCount, document.createTextNode(` · ${share}%`));

                tooltip.append(head, meta);
                tooltip.hidden = false;
                positionTooltip(pointerEvent);
            }
        };

        const reset = () => {
            root.classList.remove("has-active");
            slices.forEach((el) => el.classList.remove("is-active"));
            legendRows.forEach((row) => row.classList.remove("is-active"));
            valueEl.textContent = total;
            valueEl.style.fill = "";
            labelEl.textContent = "tài liệu";
            if (subEl) subEl.textContent = "";
            if (tooltip) tooltip.hidden = true;
        };

        slices.forEach((slice, idx) => {
            slice.addEventListener("mouseenter", (event) => activate(idx, event));
            slice.addEventListener("mousemove", positionTooltip);
            slice.addEventListener("focus", () => activate(idx));
            slice.addEventListener("mouseleave", reset);
            slice.addEventListener("blur", reset);
        });
        legendRows.forEach((row, idx) => {
            row.addEventListener("mouseenter", () => activate(idx));
            row.addEventListener("focus", () => activate(idx));
            row.addEventListener("mouseleave", reset);
            row.addEventListener("blur", reset);
        });
    });
}
