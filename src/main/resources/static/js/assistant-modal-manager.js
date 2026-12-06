/**
 * EduRepo Unified Rich Response Modal Coordinator, Focus Trap, Dropdown Manager & IME Guard (4.0).
 *
 * Solves:
 * - Single active fullscreen modal across Table, Chart, Math, and Code (never two overlays or two X buttons)
 * - True Tab / Shift+Tab keyboard Focus Trap inside active dialog
 * - Safe body scroll lock & guaranteed restore on close
 * - Exact scrollY & trigger focus restoration
 * - Monaco-aware Escape guard (lets internal Monaco widgets consume Escape first)
 * - Single delegated outside-click / Escape dropdown closer (zero per-component document listener leaks)
 * - Vietnamese IME (UniKey Telex / VNI) compositionstart/compositionend input guard
 */

const FOCUSABLE_SELECTOR = [
    'button:not([disabled]):not([hidden])',
    'a[href]:not([hidden])',
    'input:not([disabled]):not([hidden])',
    'select:not([disabled]):not([hidden])',
    'textarea:not([disabled]):not([hidden])',
    '[tabindex]:not([tabindex="-1"]):not([hidden])',
].join(',');

let activeModal = null;
const openDropdowns = new Set();
let dropdownDelegationBound = false;

/**
 * Closes whichever Rich Response modal (Table, Chart, Math, or Code) is currently open.
 */
export function closeActiveRichModal() {
    if (!activeModal) return;
    const { doc, modal, keyHandler, onClose, triggerBtn, scrollY, prevBodyOverflow } = activeModal;
    activeModal = null;

    if (keyHandler && typeof doc?.removeEventListener === 'function') {
        doc.removeEventListener('keydown', keyHandler);
    }
    try { onClose?.(); } catch {}
    modal?.remove?.();

    if (doc?.body?.style && prevBodyOverflow !== undefined) {
        doc.body.style.overflow = prevBodyOverflow;
    }
    if (typeof globalThis.window?.scrollTo === 'function') {
        globalThis.window.scrollTo(0, scrollY || 0);
    }
    try { triggerBtn?.focus?.(); } catch {}
}

export function getActiveRichModal() {
    return activeModal;
}

/**
 * Registers and activates a singleton fullscreen modal with focus trap, Escape handling,
 * body scroll lock, and guaranteed cleanup. Automatically closes any previously open modal first.
 */
export function openManagedRichModal(doc, { modal, triggerBtn = null, initialFocusEl = null, shouldDeferEscape = null, onClose = null }) {
    if (!doc || !doc.body || typeof doc.body.appendChild !== 'function') return false;

    // Guarantee strictly 1 active modal across all 4 renderers
    if (activeModal) closeActiveRichModal();
    closeAllRichDropdowns();

    const scrollY = globalThis.window?.scrollY || 0;
    const prevBodyOverflow = doc.body.style ? doc.body.style.overflow : undefined;
    if (doc.body.style) {
        doc.body.style.overflow = 'hidden';
    }

    const keyHandler = (e) => {
        if (!activeModal || activeModal.modal !== modal) return;

        if (e.key === 'Escape') {
            if (typeof shouldDeferEscape === 'function' && shouldDeferEscape(e)) {
                return;
            }
            e.preventDefault?.();
            closeActiveRichModal();
            return;
        }

        // True Tab / Shift+Tab focus trap strictly inside the open dialog
        if (e.key === 'Tab' && typeof modal.querySelectorAll === 'function') {
            const focusables = [...modal.querySelectorAll(FOCUSABLE_SELECTOR)]
                .filter(el => el.offsetParent !== null || el === doc.activeElement);
            if (!focusables.length) return;
            const first = focusables[0];
            const last = focusables[focusables.length - 1];
            if (e.shiftKey) {
                if (doc.activeElement === first || !modal.contains?.(doc.activeElement)) {
                    e.preventDefault?.();
                    last.focus?.();
                }
            } else if (doc.activeElement === last || !modal.contains?.(doc.activeElement)) {
                e.preventDefault?.();
                first.focus?.();
            }
        }
    };

    modal.addEventListener('click', (e) => {
        if (e.target === modal) closeActiveRichModal();
    });

    doc.addEventListener?.('keydown', keyHandler);
    doc.body.appendChild(modal);

    activeModal = { doc, modal, keyHandler, onClose, triggerBtn, scrollY, prevBodyOverflow };
    (initialFocusEl || modal).focus?.();
    return true;
}

/**
 * Single delegated dropdown menu manager — avoids attaching document listeners per Table/Chart/Code card.
 */
export function closeAllRichDropdowns(exceptPanel = null) {
    for (const entry of [...openDropdowns]) {
        if (entry.panel === exceptPanel) continue;
        entry.panel.hidden = true;
        entry.button?.setAttribute?.('aria-expanded', 'false');
        openDropdowns.delete(entry);
    }
}

function ensureDropdownDelegation(doc) {
    if (dropdownDelegationBound || typeof doc?.addEventListener !== 'function') return;
    dropdownDelegationBound = true;
    doc.addEventListener('click', (e) => {
        if (!openDropdowns.size) return;
        for (const entry of [...openDropdowns]) {
            const clickedInside = entry.wrap?.contains?.(e.target);
            if (!clickedInside) {
                entry.panel.hidden = true;
                entry.button?.setAttribute?.('aria-expanded', 'false');
                openDropdowns.delete(entry);
            }
        }
    });
    doc.addEventListener('keydown', (e) => {
        if (e.key === 'Escape' && openDropdowns.size) {
            closeAllRichDropdowns();
        }
    });
}

export function toggleRichDropdown(doc, wrap, button, panel) {
    ensureDropdownDelegation(doc);
    const willOpen = Boolean(panel.hidden);
    closeAllRichDropdowns(willOpen ? panel : null);
    panel.hidden = !willOpen;
    button?.setAttribute?.('aria-expanded', String(willOpen));
    if (willOpen) {
        openDropdowns.add({ wrap, button, panel });
    } else {
        for (const entry of [...openDropdowns]) {
            if (entry.panel === panel) openDropdowns.delete(entry);
        }
    }
}

/**
 * Vietnamese IME (UniKey Telex / VNI) safe input binder:
 * Skips intermediate `input` events during active IME composition so caret & diacritics never jump,
 * then fires cleanly once `compositionend` commits the Vietnamese character.
 */
export function bindImeSafeInput(inputEl, onCommit) {
    if (!inputEl || typeof onCommit !== 'function') return;
    let composing = false;
    inputEl.addEventListener('compositionstart', () => { composing = true; });
    inputEl.addEventListener('compositionend', (e) => {
        composing = false;
        onCommit(e);
    });
    inputEl.addEventListener('input', (e) => {
        if (composing || e?.isComposing) return;
        onCommit(e);
    });
}
