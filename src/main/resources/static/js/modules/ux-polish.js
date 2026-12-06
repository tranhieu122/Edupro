/**
 * EduRepo UX/UI 3.5 — Global Interactive Micro-UX Module
 * - Scroll-reactive frosted header elevation (.site-header.is-scrolled)
 * - Smooth top reading progress bar (.ux-scroll-progress)
 * - Floating Back-to-Top button (.ux-back-to-top)
 * - Global search focus shortcut (Ctrl/Cmd+K or '/') + kbd hint badge
 * - Escape key dismissal for open modal backdrops (.aic-modal-backdrop)
 */

export function computeScrollProgress(scrollTop, scrollHeight, clientHeight) {
    const maxScroll = Math.max(0, Number(scrollHeight || 0) - Number(clientHeight || 0));
    if (maxScroll <= 0) return 0;
    const raw = Number(scrollTop || 0) / maxScroll;
    if (!Number.isFinite(raw)) return 0;
    return Math.min(1, Math.max(0, raw));
}

export function isEditableElement(target) {
    if (!target) return false;
    const tag = String(target.tagName || "").toUpperCase();
    if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") return true;
    if (target.isContentEditable) return true;
    return false;
}

export function shouldTriggerSearchShortcut(event) {
    if (!event) return false;
    const key = String(event.key || "");
    if ((event.ctrlKey || event.metaKey) && !event.altKey && key.toLowerCase() === "k") {
        return true;
    }
    if (!event.ctrlKey && !event.metaKey && !event.altKey && key === "/" && !isEditableElement(event.target)) {
        return true;
    }
    return false;
}

function findBestSearchInput() {
    const selectors = [
        ".hero-search-box input[type='search']",
        "[data-search-input]",
        "input[name='keyword']",
        ".coursera-search-input",
        "input[type='search']"
    ];
    for (const selector of selectors) {
        const candidates = document.querySelectorAll(selector);
        for (const el of candidates) {
            if (el instanceof HTMLInputElement && !el.disabled && el.offsetParent !== null) {
                return el;
            }
        }
    }
    return null;
}

function createBackToTopButton(reducedMotion) {
    if (document.querySelector(".ux-back-to-top")) return document.querySelector(".ux-back-to-top");
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "ux-back-to-top";
    btn.setAttribute("aria-label", "Cuộn lên đầu trang");
    btn.title = "Lên đầu trang";
    btn.innerHTML =
        '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' +
        '<line x1="12" y1="19" x2="12" y2="5"></line>' +
        '<polyline points="5 12 12 5 19 12"></polyline>' +
        "</svg><span>Đầu trang</span>";
    btn.addEventListener("click", () => {
        window.scrollTo({ top: 0, behavior: reducedMotion ? "auto" : "smooth" });
    });
    document.body.append(btn);
    return btn;
}

function injectHeaderSearchHint() {
    const pill = document.querySelector(".coursera-search-pill");
    if (!pill || pill.querySelector(".ux-kbd-hint")) return;
    const submitBtn = pill.querySelector(".coursera-search-circle-btn");
    const hint = document.createElement("kbd");
    hint.className = "ux-kbd-hint";
    hint.textContent = "/";
    hint.setAttribute("aria-hidden", "true");
    if (submitBtn) {
        pill.insertBefore(hint, submitBtn);
    } else {
        pill.append(hint);
    }
}

export function initUxPolish() {
    if (typeof document === "undefined" || typeof window === "undefined") return;
    if (window.__edurepoUxPolishInitialized) return;
    window.__edurepoUxPolishInitialized = true;

    const isAssistantPage = document.body.classList.contains("edurepo-assistant-page");
    const isAuthPage = document.body.classList.contains("auth-page");
    const reducedMotion = Boolean(window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches);

    const header = document.querySelector(".site-header");
    let progressBar = null;
    let backToTop = null;

    if (!isAssistantPage && !isAuthPage) {
        progressBar = document.querySelector(".ux-scroll-progress");
        if (!progressBar) {
            progressBar = document.createElement("div");
            progressBar.className = "ux-scroll-progress";
            progressBar.setAttribute("aria-hidden", "true");
            document.body.prepend(progressBar);
        }
        backToTop = createBackToTopButton(reducedMotion);
    }

    injectHeaderSearchHint();

    let rafId = 0;
    const updateScrollState = () => {
        rafId = 0;
        const scrollY = window.scrollY || document.documentElement.scrollTop || 0;
        if (header) {
            header.classList.toggle("is-scrolled", scrollY > 12);
        }
        if (progressBar) {
            const docEl = document.documentElement;
            const ratio = computeScrollProgress(scrollY, docEl.scrollHeight, window.innerHeight);
            progressBar.style.transform = `scaleX(${ratio.toFixed(4)})`;
            progressBar.classList.toggle("is-active", scrollY > 18 && ratio > 0);
        }
        if (backToTop) {
            backToTop.classList.toggle("is-visible", scrollY > 420);
        }
    };

    const scheduleUpdate = () => {
        if (rafId) return;
        rafId = window.requestAnimationFrame(updateScrollState);
    };

    window.addEventListener("scroll", scheduleUpdate, { passive: true });
    window.addEventListener("resize", scheduleUpdate, { passive: true });
    updateScrollState();

    document.addEventListener("keydown", (event) => {
        if (event.key === "Escape") {
            const openModals = document.querySelectorAll(".aic-modal-backdrop:not([hidden])");
            openModals.forEach((backdrop) => {
                backdrop.hidden = true;
            });
            return;
        }
        if (shouldTriggerSearchShortcut(event)) {
            const searchInput = findBestSearchInput();
            if (searchInput) {
                event.preventDefault();
                searchInput.focus();
                if (typeof searchInput.select === "function") {
                    searchInput.select();
                }
            }
        }
    });
}
