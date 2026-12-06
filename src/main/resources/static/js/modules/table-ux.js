/**
 * EduRepo Smooth Table UX Module
 * - Dynamic horizontal scroll edge indicators (.is-scrollable-x, .has-scroll-left, .has-scroll-right)
 * - Smooth mouse drag-to-scroll on horizontally overflowing tables (preserves native touch & link clicks)
 * - Shift+Wheel smooth horizontal scrolling for wide tables
 * - Subtle staggered row entrance animation (respects prefers-reduced-motion)
 * - Automatic enhancement of dynamically rendered/AJAX-replaced tables (audit logs, AI cache, rankings)
 */

const TABLE_WRAPPER_SELECTOR = ".table-scroll, .aic-table-wrap, .ranking-data-table-wrap, .assistant-table-wrap";
const INTERACTIVE_TARGET_SELECTOR = "a, button, input, select, textarea, label, summary, [role='button'], [contenteditable='true']";
const DRAG_THRESHOLD_PX = 6;
const MAX_STAGGER_ROWS = 12;

export function computeScrollState({ scrollLeft = 0, scrollWidth = 0, clientWidth = 0, threshold = 2 } = {}) {
    const overflow = Math.max(0, scrollWidth - clientWidth);
    const isScrollable = overflow > threshold;
    const hasLeft = isScrollable && scrollLeft > threshold;
    const hasRight = isScrollable && scrollLeft < overflow - threshold;
    return { isScrollable, hasLeft, hasRight };
}

export function shouldIgnoreDragTarget(target) {
    if (!target || typeof target.closest !== "function") return false;
    return Boolean(target.closest(INTERACTIVE_TARGET_SELECTOR));
}

export function applyRowStagger(table, { reducedMotion = false, maxRows = MAX_STAGGER_ROWS } = {}) {
    if (!table || reducedMotion) return 0;
    const rows = table.querySelectorAll("tbody tr");
    if (!rows.length) return 0;

    let count = 0;
    rows.forEach((row, index) => {
        row.style.setProperty("--row-idx", String(Math.min(index, maxRows)));
        count += 1;
    });
    table.classList.add("is-table-animated");
    return count;
}

function prefersReducedMotion() {
    return Boolean(window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches);
}

function syncContainerScrollClasses(container) {
    const state = computeScrollState({
        scrollLeft: container.scrollLeft,
        scrollWidth: container.scrollWidth,
        clientWidth: container.clientWidth
    });
    container.classList.toggle("is-scrollable-x", state.isScrollable);
    container.classList.toggle("has-scroll-left", state.hasLeft);
    container.classList.toggle("has-scroll-right", state.hasRight);
    return state;
}

function bindDragScroll(container) {
    let active = false;
    let dragged = false;
    let startX = 0;
    let startScrollLeft = 0;
    let pointerId = null;

    const reset = () => {
        if (!active) return;
        active = false;
        container.classList.remove("is-dragging");
        if (pointerId !== null && typeof container.hasPointerCapture === "function" && container.hasPointerCapture(pointerId)) {
            container.releasePointerCapture(pointerId);
        }
        pointerId = null;
    };

    container.addEventListener("pointerdown", (event) => {
        if (event.pointerType !== "mouse" || event.button !== 0) return;
        if (!container.classList.contains("is-scrollable-x")) return;
        if (shouldIgnoreDragTarget(event.target)) return;

        active = true;
        dragged = false;
        startX = event.clientX;
        startScrollLeft = container.scrollLeft;
        pointerId = event.pointerId;
    });

    container.addEventListener("pointermove", (event) => {
        if (!active || event.pointerId !== pointerId) return;
        const deltaX = event.clientX - startX;
        if (!dragged && Math.abs(deltaX) < DRAG_THRESHOLD_PX) return;

        if (!dragged) {
            dragged = true;
            container.classList.add("is-dragging");
            if (typeof container.setPointerCapture === "function") {
                try {
                    container.setPointerCapture(pointerId);
                } catch (_) { /* ignore capture failure */ }
            }
        }
        container.scrollLeft = startScrollLeft - deltaX;
    });

    container.addEventListener("pointerup", reset);
    container.addEventListener("pointercancel", reset);
    container.addEventListener("lostpointercapture", reset);

    // Prevent accidental link click right after a horizontal drag gesture
    container.addEventListener("click", (event) => {
        if (!dragged) return;
        dragged = false;
        event.preventDefault();
        event.stopPropagation();
    }, true);
}

function bindShiftWheelScroll(container) {
    container.addEventListener("wheel", (event) => {
        if (!event.shiftKey || !container.classList.contains("is-scrollable-x")) return;
        if (Math.abs(event.deltaY) <= Math.abs(event.deltaX)) return;
        event.preventDefault();
        container.scrollLeft += event.deltaY;
    }, { passive: false });
}

export function enhanceTableContainer(container) {
    if (!container) return;

    const table = container.querySelector("table");
    if (table && table.dataset.tableRowsAnimated !== "true") {
        table.dataset.tableRowsAnimated = "true";
        applyRowStagger(table, { reducedMotion: prefersReducedMotion() });
    }

    if (container.dataset.tableUxBound === "true") {
        syncContainerScrollClasses(container);
        return;
    }
    container.dataset.tableUxBound = "true";

    let rafId = 0;
    const scheduleSync = () => {
        if (rafId) return;
        rafId = requestAnimationFrame(() => {
            rafId = 0;
            syncContainerScrollClasses(container);
        });
    };

    syncContainerScrollClasses(container);
    container.addEventListener("scroll", scheduleSync, { passive: true });
    bindDragScroll(container);
    bindShiftWheelScroll(container);

    if (typeof ResizeObserver === "function") {
        const ro = new ResizeObserver(scheduleSync);
        ro.observe(container);
        if (table) ro.observe(table);
    }
}

export function initTableUx(root = document) {
    if (typeof document === "undefined") return;

    const enhanceAll = () => {
        root.querySelectorAll(TABLE_WRAPPER_SELECTOR).forEach(enhanceTableContainer);
    };

    enhanceAll();

    if (root === document && !window.__edurepoTableUxObserved && typeof MutationObserver === "function" && document.body) {
        window.__edurepoTableUxObserved = true;
        let pendingRaf = 0;
        const observer = new MutationObserver((mutations) => {
            const hasAddedNodes = mutations.some((m) => m.addedNodes && m.addedNodes.length > 0);
            if (!hasAddedNodes || pendingRaf) return;
            pendingRaf = requestAnimationFrame(() => {
                pendingRaf = 0;
                enhanceAll();
            });
        });
        observer.observe(document.body, { childList: true, subtree: true });
    }
}
