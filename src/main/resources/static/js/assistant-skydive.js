/**
 * EduRepo Skydive Co-Pilot (In-App Action Agent + Screen Vision)
 * - Plans & executes auditable multi-step UI actions inside EduRepo with explicit user permission
 * - Visual animated AI cursor, spotlight ring, live HUD, cross-page continuation via sessionStorage
 * - Screen Vision via browser getDisplayMedia (capture frame directly into EduRepo Vision AI)
 * - Double-Esc (Esc x2) global emergency stop kill switch
 */

import {
    RUN_STORAGE_KEY, createRunControl, abortableDelay, waitForElement,
    formatSkydiveHttpError, formatDuration, clampFloatingRect,
    safeInternalUrl, isValidPlan, savePendingRun, takePendingRun
} from './assistant-skydive-run.js?v=3.0';
import { skydiveIntent, isStopVoiceCommand, parseSkydiveModeCommand, parseOneShotAskCommand, parseConfirmAskCommand } from './assistant-skydive-intent.js?v=24';
import { isBrowserRequest, browserInstruction, skydiveNavigation } from './assistant-browser-intent.js?v=16';
export { skydiveChatHooks } from './assistant-skydive-intent.js?v=24';

const STYLE_HREF = '/css/components/assistant-skydive.css?v=5.3';
const HISTORY_STORAGE_KEY = 'edurepo_skydive_cmd_history_v1';
const TURNS_STORAGE_KEY = 'edurepo_skydive_turns_v1';
const PILL_POS_STORAGE_KEY = 'edurepo_skydive_pill_pos_v1';
const VISION_WANTED_KEY = 'edurepo_skydive_vision_wanted_v1';
const KEEP_OPEN_STORAGE_KEY = 'edurepo_skydive_keep_open_v1';
const LIVE_VOICE_STORAGE_KEY = 'edurepo_skydive_live_voice_v1';
const MODE_STORAGE_KEY = 'edurepo_skydive_mode_v1';
const MAX_STEP_DELAY_MS = 460;

function setInputValueSafely(el, value) {
    const next = String(value ?? '');
    if (el.isContentEditable) {
        el.textContent = next;
        return;
    }
    const proto = el.tagName === 'TEXTAREA'
        ? globalThis.HTMLTextAreaElement?.prototype
        : globalThis.HTMLInputElement?.prototype;
    const descriptor = proto ? Object.getOwnPropertyDescriptor(proto, 'value') : null;
    if (descriptor?.set) descriptor.set.call(el, next);
    else el.value = next;
}

function isAdminUser() {
    return document.querySelector('[data-admin="true"]') !== null;
}

function loadCommandHistory() {
    try {
        const raw = JSON.parse(sessionStorage.getItem(HISTORY_STORAGE_KEY) || '[]');
        return Array.isArray(raw) ? raw.filter(v => typeof v === 'string' && v.trim()).slice(0, 12) : [];
    } catch (_) {
        return [];
    }
}

function pushCommandHistory(instruction) {
    const clean = String(instruction || '').trim();
    if (!clean) return loadCommandHistory();
    const next = [clean, ...loadCommandHistory().filter(item => item !== clean)].slice(0, 12);
    try { sessionStorage.setItem(HISTORY_STORAGE_KEY, JSON.stringify(next)); } catch (_) {}
    return next;
}

function loadRecentTurns() {
    try {
        const raw = JSON.parse(sessionStorage.getItem(TURNS_STORAGE_KEY) || '[]');
        return Array.isArray(raw) ? raw.slice(0, 6) : [];
    } catch (_) {
        return [];
    }
}

function recordRecentTurn(instruction, action, outcome, url = '') {
    const clean = String(instruction || '').trim();
    if (!clean) return;
    const entry = {
        instruction: clean.slice(0, 180),
        action: String(action || 'action').slice(0, 40),
        outcome: String(outcome || '').slice(0, 180),
        url: String(url || window.location.pathname || '').slice(0, 220)
    };
    const next = [entry, ...loadRecentTurns()].slice(0, 6);
    try { sessionStorage.setItem(TURNS_STORAGE_KEY, JSON.stringify(next)); } catch (_) {}
}

function stepTypeBadgeLabel(type) {
    switch (String(type || '').toUpperCase()) {
        case 'NAVIGATE': return 'Mở trang';
        case 'TYPE': return 'Nhập liệu';
        case 'SELECT': return 'Chọn lọc';
        case 'CLICK':
        case 'SUBMIT_OR_CLICK': return 'Nhấn nút';
        case 'AUDIT_UI': return 'Kiểm tra UI';
        case 'SCREEN_SHARE': return 'Màn hình';
        case 'SET_THEME': return 'Giao diện';
        case 'SCROLL': return 'Cuộn trang';
        case 'JUMP_PDF_PAGE': return 'Trang PDF';
        case 'HIGHLIGHT': return 'Định vị';
        default: return 'Thao tác';
    }
}

let singletonInstance = null;

function ensureSkydiveStyles() {
    if (document.querySelector('link[data-edurepo-skydive-css]')) return;
    const link = document.createElement('link');
    link.rel = 'stylesheet';
    link.href = STYLE_HREF;
    link.dataset.edurepoSkydiveCss = '1';
    document.head.append(link);
}

function sleep(ms, signal) {
    return abortableDelay(ms, signal);
}

function getCsrfHeaders(customGetCsrf) {
    if (typeof customGetCsrf === 'function') {
        const pair = customGetCsrf();
        if (pair?.token && pair?.header) return { [pair.header]: pair.token };
    }
    const token = document.querySelector('meta[name="csrf-token"]')?.getAttribute('content')
        || document.querySelector('[data-assistant-popover]')?.dataset?.csrfToken
        || document.querySelector('[data-realtime]')?.dataset?.csrfToken;
    const header = document.querySelector('meta[name="csrf-header"]')?.getAttribute('content')
        || document.querySelector('[data-assistant-popover]')?.dataset?.csrfHeader
        || document.querySelector('[data-realtime]')?.dataset?.csrfHeader
        || 'X-CSRF-TOKEN';
    return token ? { [header]: token } : {};
}

function isElementVisible(el) {
    if (!el || !el.isConnected || el.closest('[hidden], [inert], [aria-hidden="true"]')) return false;
    const style = window.getComputedStyle(el);
    if (style.display === 'none' || style.visibility === 'hidden' || Number(style.opacity) === 0) return false;
    const rect = el.getBoundingClientRect();
    return rect.width > 4 && rect.height > 4;
}

const snapshotTargets = new Map();
function targetDescription(el) {
    const role = el.getAttribute('role');
    return {
        tag: ['button', 'tab', 'link', 'menuitem'].includes(role) ? 'role-' + role : el.tagName.toLowerCase(),
        text: String(el.textContent || (el.matches('input[type=button], input[type=submit]') ? el.value : '') || '')
            .replace(/\s+/g, ' ').trim().slice(0, 80),
        href: el.getAttribute('href') || '',
        name: el.getAttribute('name') || '',
        placeholder: el.getAttribute('placeholder') || '',
        ariaLabel: el.getAttribute('aria-label') || el.getAttribute('title') || ''
    };
}

function collectPageSnapshot() {
    const headings = [...document.querySelectorAll('h1, h2, h3')]
        .filter(isElementVisible)
        .map(h => (h.textContent || '').replace(/\s+/g, ' ').trim())
        .filter(Boolean)
        .slice(0, 12);

    const targets = [];
    snapshotTargets.clear();
    const snapshotId = crypto.randomUUID();
    let refCounter = 1;
    const candidates = document.querySelectorAll(
        'a[href], button:not([disabled]), summary, [role="button"], [role="tab"], [role="link"], [role="menuitem"], input:not([type="hidden"]):not([disabled]), select:not([disabled]), textarea:not([disabled])'
    );
    for (const el of candidates) {
        if (el.closest('.skydive-sheet-backdrop, .skydive-hud, .skydive-report-card, .skydive-vision-dock, [data-voice-panel]')) continue;
        if (!isElementVisible(el) || el.matches(':disabled, [aria-disabled="true"]')) continue;
        const ref = 'sd-' + snapshotId + '-' + refCounter++;
        const description = targetDescription(el);
        snapshotTargets.set(ref, { el, description: JSON.stringify(description) });
        targets.push({ ref, ...description });
        if (targets.length >= 120) break;
    }

    return {
        path: window.location.pathname || '/',
        title: document.title || '',
        query: window.location.search || '',
        headings,
        targets,
        visibleIssues: []
    };
}

function runDomUiAudit() {
    const findings = [];
    const vw = window.innerWidth;
    const vh = window.innerHeight;
    const sw = document.documentElement.scrollWidth;
    const sh = document.documentElement.scrollHeight;

    findings.push({
        level: 'info',
        text: `Trang ${window.location.pathname} · Khung nhìn ${vw}×${vh}px · Chiều cao nội dung ${sh}px`
    });

    if (sw > vw + 2) {
        const culprit = [...document.querySelectorAll('main *, section *, table, pre, img, div')]
            .find(el => isElementVisible(el) && !el.closest('.skydive-sheet-backdrop, .skydive-hud, .skydive-report-card')
                && el.getBoundingClientRect().right > vw + 2);
        const culpritHint = culprit
            ? ` (${culprit.tagName.toLowerCase()}${culprit.id ? '#' + culprit.id : culprit.className && typeof culprit.className === 'string' ? '.' + culprit.className.trim().split(/\s+/).slice(0, 2).join('.') : ''})`
            : '';
        findings.push({
            level: 'warn',
            text: `Phát hiện tràn chiều ngang (+${sw - vw}px)${culpritHint}: trang có thanh cuộn ngang ngoài ý muốn.`
        });
    } else {
        findings.push({
            level: 'ok',
            text: 'Không có lỗi tràn chiều ngang (horizontal overflow = 0px).'
        });
    }

    const brokenImgs = [...document.querySelectorAll('img')]
        .filter(img => isElementVisible(img) && img.complete && img.naturalWidth === 0);
    if (brokenImgs.length > 0) {
        findings.push({
            level: 'warn',
            text: `Có ${brokenImgs.length} hình ảnh đang hiển thị nhưng bị lỗi tải (naturalWidth = 0).`
        });
    } else {
        const visibleImgs = [...document.querySelectorAll('img')].filter(isElementVisible).length;
        findings.push({
            level: 'ok',
            text: `Hình ảnh ổn định (${visibleImgs} ảnh hiển thị, 0 ảnh vỡ).`
        });
    }

    const buttons = [...document.querySelectorAll('button, a.btn, [role="button"]')]
        .filter(el => isElementVisible(el) && !el.closest('.skydive-sheet-backdrop, .skydive-hud, .skydive-report-card'));
    const tinyButtons = buttons.filter(el => {
        const r = el.getBoundingClientRect();
        return r.width < 24 || r.height < 24;
    });
    const clippedButtons = buttons.filter(el => el.scrollWidth > el.clientWidth + 6 && window.getComputedStyle(el).overflowX === 'hidden');
    const unlabeledButtons = buttons.filter(el => {
        const text = (el.textContent || '').replace(/\s+/g, ' ').trim();
        return !text && !el.getAttribute('aria-label') && !el.getAttribute('title');
    });
    if (tinyButtons.length > 0) {
        findings.push({
            level: 'warn',
            text: `${tinyButtons.length} nút bấm hiển thị có kích thước khá nhỏ (< 24px), khó chạm trên màn hình cảm ứng.`
        });
    }
    if (clippedButtons.length > 0) {
        findings.push({
            level: 'warn',
            text: `${clippedButtons.length} nút/thẻ có chữ bị cắt tràn nhẹ bên trong.`
        });
    }
    if (unlabeledButtons.length > 0) {
        findings.push({
            level: 'warn',
            text: `${unlabeledButtons.length} nút biểu tượng thiếu nhãn trợ năng (aria-label/title).`
        });
    }
    if (tinyButtons.length === 0 && clippedButtons.length === 0 && unlabeledButtons.length === 0) {
        findings.push({
            level: 'ok',
            text: `Đã rà soát ${buttons.length} nút tương tác hiển thị: kích thước, nhãn & vùng chữ đều rõ ràng.`
        });
    }

    const scrollContainers = [...document.querySelectorAll('textarea, .edurepo-messages-container, main, section')]
        .filter(el => isElementVisible(el) && el.scrollHeight > el.clientHeight + 2 && el.clientHeight < 42);
    if (scrollContainers.length > 0) {
        findings.push({
            level: 'warn',
            text: `Phát hiện ${scrollContainers.length} vùng quá thấp (< 42px) nhưng vẫn xuất hiện thanh cuộn dọc.`
        });
    } else {
        findings.push({
            level: 'ok',
            text: 'Các vùng cuộn & khung nhập liệu không bị kẹt thanh cuộn bất thường.'
        });
    }

    return findings;
}

function createSkydiveController() {
    ensureSkydiveStyles();

    const hooks = {
        priority: 0,
        onAttachImage: null,
        onInsertReport: null,
        getCsrf: null
    };

    let activeAbort = null;
    let activePlan = null;
    let planRequest = null;
    let planRevision = 0;
    let runProgress = '';
    let pendingResumeTimer = null;
    let isRunning = false;
    let lastEscAt = 0;
    let screenStream = null;
    let screenShareRevision = 0;
    let pendingScreenRequest = null;
    let speechRec = null;
    let isDictating = false;
    let inlineVoiceActive = false;
    let continuousVoiceActive = false;
    let continuousResumeTimer = null;
    let voiceAutoResumeAttempted = false;
    let browserSessionActive = false;
    let attachHintShown = false;
    let skydiveMode = (() => {
        try {
            return sessionStorage.getItem(MODE_STORAGE_KEY) === 'chat' ? 'chat' : 'control';
        } catch (_) {
            return 'control';
        }
    })();
    let mismatchCandidateText = '';

    // 1. Visual AI Cursor
    const cursorEl = document.createElement('div');
    cursorEl.className = 'skydive-cursor';
    cursorEl.setAttribute('aria-hidden', 'true');
    cursorEl.innerHTML = `
        <svg class="skydive-cursor-arrow" viewBox="0 0 24 24" fill="none">
            <path d="M5 3L19 12.2L12.1 13.7L9.3 20.5L5 3Z" fill="#2563eb" stroke="#ffffff" stroke-width="1.8" stroke-linejoin="round"/>
        </svg>
        <span class="skydive-cursor-pill">EduRepo Skydive</span>
    `;
    document.body.append(cursorEl);

    // 2. Spotlight Ring
    const spotlightEl = document.createElement('div');
    spotlightEl.className = 'skydive-spotlight';
    spotlightEl.setAttribute('aria-hidden', 'true');
    const spotlightTag = document.createElement('span');
    spotlightTag.className = 'skydive-spotlight-tag';
    spotlightEl.append(spotlightTag);
    document.body.append(spotlightEl);

    // 3. Live HUD Pill (Dynamic Island Execution Bar)
    const hudEl = document.createElement('div');
    hudEl.className = 'skydive-hud';
    hudEl.hidden = true;
    hudEl.setAttribute('role', 'status');
    hudEl.setAttribute('aria-live', 'polite');
    hudEl.innerHTML = `
        <span class="skydive-hud-pulse" aria-hidden="true"></span>
        <span class="skydive-hud-step" data-skydive-hud-step hidden></span>
        <div class="skydive-hud-main">
            <span class="skydive-hud-text" data-skydive-hud-text>EduRepo Skydive đang chạy…</span>
            <div class="skydive-hud-dots" data-skydive-hud-dots hidden aria-hidden="true"></div>
        </div>
        <span class="skydive-hud-timer" data-skydive-hud-timer hidden>00:00</span>
        <button type="button" class="skydive-hud-stop" data-skydive-reshare hidden>Bật lại chia sẻ</button>
        <button type="button" class="skydive-hud-stop" data-skydive-pause aria-pressed="false" hidden>Tạm dừng</button>
        <span class="skydive-hud-esc">Esc × 2</span>
        <button type="button" class="skydive-hud-stop" data-skydive-hud-stop>Dừng</button>
    `;
    document.body.append(hudEl);
    const hudStepEl = hudEl.querySelector('[data-skydive-hud-step]');
    const hudTextEl = hudEl.querySelector('[data-skydive-hud-text]');
    const hudDotsEl = hudEl.querySelector('[data-skydive-hud-dots]');
    const hudTimerEl = hudEl.querySelector('[data-skydive-hud-timer]');
    const reshareBtn = hudEl.querySelector('[data-skydive-reshare]');
    const pauseBtn = hudEl.querySelector('[data-skydive-pause]');
    reshareBtn?.addEventListener('click', () => {
        reshareBtn.hidden = true;
        startScreenShare();
    });
    let hudTimerInterval = null;
    let runStartedAt = 0;
    function stopHudTimer() {
        clearInterval(hudTimerInterval);
        hudTimerInterval = null;
        if (hudTimerEl) hudTimerEl.hidden = true;
    }
    function startHudTimer() {
        stopHudTimer();
        runStartedAt = Date.now();
        if (!hudTimerEl) return;
        hudTimerEl.textContent = '00:00';
        hudTimerEl.hidden = false;
        hudTimerInterval = setInterval(() => {
            const sec = Math.max(0, Math.floor((Date.now() - runStartedAt) / 1000));
            const mm = String(Math.floor(sec / 60)).padStart(2, '0');
            const ss = String(sec % 60).padStart(2, '0');
            hudTimerEl.textContent = `${mm}:${ss}`;
        }, 1000);
    }
    function renderHudDots(total, currentIdx) {
        if (!hudDotsEl) return;
        if (!total || total <= 1) {
            hudDotsEl.hidden = true;
            hudDotsEl.replaceChildren();
            return;
        }
        hudDotsEl.replaceChildren();
        for (let i = 0; i < total; i++) {
            const seg = document.createElement('span');
            seg.className = 'skydive-hud-dot';
            if (i < currentIdx) seg.classList.add('is-done');
            else if (i === currentIdx) seg.classList.add('is-active');
            hudDotsEl.append(seg);
        }
        hudDotsEl.hidden = false;
    }
    pauseBtn.addEventListener('click', () => {
        if (!isRunning || !activeAbort) return;
        if (activeAbort.paused) activeAbort.resume();
        else activeAbort.pause();
    });
    hudEl.querySelector('[data-skydive-hud-stop]')?.addEventListener('click', () => emergencyStop('Người dùng đã nhấn Dừng.'));

    // 4. Screen Vision Floating Dock
    const visionDock = document.createElement('aside');
    visionDock.className = 'skydive-vision-dock';
    visionDock.hidden = true;
    visionDock.setAttribute('aria-label', 'Chia sẻ màn hình cho EduRepo AI');
    visionDock.innerHTML = `
        <div class="skydive-vision-preview-wrap">
            <video autoplay muted playsinline data-skydive-video></video>
            <span class="skydive-vision-flash" data-skydive-flash aria-hidden="true"></span>
            <span class="skydive-vision-live-badge">Screen Vision · Đang chia sẻ</span>
        </div>
        <div class="skydive-vision-actions">
            <button type="button" class="skydive-btn-primary" data-skydive-capture-ask>
                <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M23 19a2 2 0 0 1-2 2H3a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h4l2-3h6l2 3h4a2 2 0 0 1 2 2z"/><circle cx="12" cy="13" r="4"/></svg>
                <span data-skydive-capture-label>Chụp &amp; gửi vào Chatbot</span>
            </button>
            <button type="button" class="skydive-btn-secondary" data-skydive-stop-share>Dừng</button>
        </div>
    `;
    document.body.append(visionDock);
    const visionVideo = visionDock.querySelector('[data-skydive-video]');
    const visionFlash = visionDock.querySelector('[data-skydive-flash]');
    const visionCaptureLabel = visionDock.querySelector('[data-skydive-capture-label]');
    let visionCaptureTimer = null;
    visionDock.querySelector('[data-skydive-stop-share]')?.addEventListener('click', () => stopScreenShare());
    visionDock.querySelector('[data-skydive-capture-ask]')?.addEventListener('click', () => captureAndAttachScreen());

    // 5. Audit / Completion Report Card
    const reportCard = document.createElement('aside');
    reportCard.className = 'skydive-report-card';
    reportCard.hidden = true;
    reportCard.setAttribute('aria-label', 'Báo cáo EduRepo Skydive');
    reportCard.innerHTML = `
        <div class="skydive-report-head">
            <div class="skydive-report-title-wrap">
                <span class="skydive-report-status-icon" data-skydive-report-icon aria-hidden="true"></span>
                <h4 data-skydive-report-title>Báo cáo kiểm tra Skydive</h4>
                <span class="skydive-report-summary-pill" data-skydive-report-summary hidden></span>
            </div>
            <button type="button" class="skydive-icon-btn" data-skydive-report-close aria-label="Đóng báo cáo">✕</button>
        </div>
        <ul class="skydive-report-list" data-skydive-report-list></ul>
        <div class="skydive-report-footer">
            <button type="button" class="skydive-btn-secondary" data-skydive-report-rescan hidden>Quét lại</button>
            <button type="button" class="skydive-btn-secondary" data-skydive-report-reopen>Lệnh mới</button>
            <button type="button" class="skydive-btn-secondary" data-skydive-report-copy>Sao chép</button>
            <button type="button" class="skydive-btn-primary" data-skydive-report-send>Gửi vào Chatbot</button>
        </div>
    `;
    document.body.append(reportCard);
    let lastReportMarkdown = '';
    const reportCopyBtn = reportCard.querySelector('[data-skydive-report-copy]');
    const reportRescanBtn = reportCard.querySelector('[data-skydive-report-rescan]');
    let reportCopyTimer = null;
    reportCard.querySelector('[data-skydive-report-close]')?.addEventListener('click', () => { reportCard.hidden = true; });
    reportRescanBtn?.addEventListener('click', () => {
        reportCard.hidden = true;
        const freshItems = runDomUiAudit();
        showReport('Skydive · Báo cáo kiểm tra lại', freshItems, { isAudit: true });
    });
    reportCard.querySelector('[data-skydive-report-reopen]')?.addEventListener('click', () => {
        reportCard.hidden = true;
        openSheet();
    });
    reportCopyBtn?.addEventListener('click', async () => {
        try {
            await navigator.clipboard.writeText(lastReportMarkdown);
            clearTimeout(reportCopyTimer);
            reportCopyBtn.textContent = 'Đã chép ✓';
            reportCopyTimer = setTimeout(() => { reportCopyBtn.textContent = 'Sao chép'; }, 1800);
            showHudNotice('Đã sao chép báo cáo Skydive.');
        } catch (_) {}
    });
    reportCard.querySelector('[data-skydive-report-send]')?.addEventListener('click', () => {
        reportCard.hidden = true;
        if (typeof hooks.onInsertReport === 'function') {
            hooks.onInsertReport(lastReportMarkdown);
        } else {
            const widgetTrigger = document.querySelector('[data-assistant-trigger]');
            if (widgetTrigger && document.querySelector('[data-assistant-popover]')?.hidden) {
                widgetTrigger.click();
            }
            const ta = document.querySelector('#question, #assistant-widget-question');
            if (ta) {
                ta.value = `Đây là báo cáo kiểm tra giao diện từ EduRepo Skydive, hãy phân tích và đề xuất cách tối ưu:\n\n${lastReportMarkdown}`;
                ta.dispatchEvent(new Event('input', { bubbles: true }));
                ta.focus();
            }
        }
    });

    // 6. Compact Floating Top Command Pill (non-blocking, docked at top-center)
    const backdrop = document.createElement('div');
    backdrop.className = 'skydive-sheet-backdrop';
    backdrop.hidden = true;
    backdrop.innerHTML = `
        <section class="skydive-sheet" role="dialog" aria-modal="false" aria-label="EduRepo Skydive Co-Pilot">
            <div class="skydive-pill-bar" data-skydive-pill-bar>
                <span class="skydive-pill-indicator" data-skydive-drag-handle title="Kéo thanh để di chuyển · Nhấp đúp để căn giữa" aria-hidden="true"></span>
                <input type="text" class="skydive-pill-input" maxlength="1200" autocomplete="off" spellcheck="false"
                    data-skydive-input placeholder="Hỏi AI hoặc nhập lệnh…" aria-label="Hỏi AI hoặc nhập lệnh cho Skydive">
                <button type="button" class="skydive-clear-btn" data-skydive-clear
                    aria-label="Xóa nội dung" title="Xóa nội dung" hidden>✕</button>
                <button type="button" class="skydive-wave-btn" data-skydive-wave
                    aria-label="Đang lắng nghe giọng nói (nhấn để dừng)" title="Đang nghe… (nhấn để dừng)" hidden>
                    <span class="skydive-wave-bars" aria-hidden="true"><i></i><i></i><i></i><i></i></span>
                </button>
                <button type="button" class="skydive-send-btn" data-skydive-plan-btn
                    aria-label="Lập kế hoạch" title="Thực hiện (Enter)" hidden>
                    <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                        <line x1="12" y1="19" x2="12" y2="5"></line>
                        <polyline points="5 12 12 5 19 12"></polyline>
                    </svg>
                </button>
                <button type="button" class="skydive-mic-circle" data-skydive-voice
                    aria-label="Nói yêu cầu bằng giọng nói" aria-pressed="false" title="Nhấn để nói">
                    <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                        <path d="M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z"></path>
                        <path d="M19 10v2a7 7 0 0 1-14 0v-2"></path>
                        <line x1="12" y1="19" x2="12" y2="22"></line>
                    </svg>
                </button>
                <button type="button" class="skydive-stop-circle" data-skydive-close
                    aria-label="Dừng" title="Dừng (Esc)" hidden>
                    <svg viewBox="0 0 24 24" width="11" height="11" fill="currentColor" aria-hidden="true">
                        <rect x="5.5" y="5.5" width="13" height="13" rx="3"></rect>
                    </svg>
                </button>
            </div>

            <div class="skydive-pill-subbar">
                <div class="skydive-mode-switch" role="group" aria-label="Chế độ Skydive">
                    <button type="button" class="skydive-mode-seg is-active" data-skydive-mode="control" aria-pressed="true"
                        title="Điều khiển trực tiếp EduRepo &amp; trình duyệt ngoài — không tự nhảy vào Chatbot">
                        <svg viewBox="0 0 24 24" width="11.5" height="11.5" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                            <path d="M5 3l14 8.5-6.6 1.6L9.4 20 5 3z"></path>
                        </svg>
                        <span>Điều khiển</span>
                    </button>
                    <button type="button" class="skydive-mode-seg" data-skydive-mode="chat" aria-pressed="false"
                        title="Gửi mọi câu nói/nhập thẳng vào Chatbot EduRepo AI">
                        <svg viewBox="0 0 24 24" width="11.5" height="11.5" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                            <path d="M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9L12 3z"></path>
                        </svg>
                        <span>Hỏi AI</span>
                    </button>
                </div>
                <div class="skydive-pill-subtools" data-skydive-admin-tools hidden>
                    <button type="button" class="skydive-sub-icon-btn" data-skydive-screen-btn
                        data-tip="Chia sẻ màn hình trực tiếp" aria-label="Chia sẻ màn hình trực tiếp" title="Chia sẻ màn hình trực tiếp (Admin)">
                        <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                            <path d="M12 15V4"></path>
                            <polyline points="7 9 12 4 17 9"></polyline>
                            <path d="M5 14v4a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-4"></path>
                        </svg>
                    </button>
                </div>
            </div>

            <div class="skydive-pill-feedback" data-skydive-feedback hidden>
                <span class="skydive-pill-status" data-skydive-pill-status hidden></span>
                <span class="skydive-readonly-pill" data-skydive-readonly-badge hidden>Chỉ kiểm tra</span>
                <div class="skydive-mode-hint" data-skydive-mode-hint hidden>
                    <span class="skydive-mode-hint-text" data-skydive-mode-hint-text>Chưa khớp lệnh điều khiển</span>
                    <button type="button" class="skydive-mode-hint-cta" data-skydive-ask-fallback>Hỏi AI ngay →</button>
                </div>
            </div>

            <div class="skydive-plan-card" data-skydive-plan-card hidden>
                <div class="skydive-plan-top">
                    <div class="skydive-plan-meta">
                        <span class="skydive-mode-badge" data-skydive-mode-badge>Điều khiển trực tiếp</span>
                        <span class="skydive-step-count-pill" data-skydive-step-count hidden></span>
                    </div>
                    <span class="skydive-esc-hint"><kbd>Esc</kbd> × 2</span>
                </div>
                <p class="skydive-plan-summary" data-skydive-plan-summary></p>
                <ol class="skydive-step-list" data-skydive-step-list></ol>
                <ul class="skydive-plan-notes" data-skydive-plan-notes></ul>
                <div class="skydive-plan-actions">
                    <span class="skydive-safety-tag">
                        <svg viewBox="0 0 24 24" width="12" height="12" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/></svg>
                        <span>An toàn · Nội bộ EduRepo</span>
                    </span>
                    <div class="skydive-plan-btns">
                        <button type="button" class="skydive-btn-secondary" data-skydive-cancel-plan>Hủy bỏ</button>
                        <button type="button" class="skydive-btn-primary" data-skydive-approve-btn>Cấp quyền &amp; Chạy ngay</button>
                    </div>
                </div>
            </div>
        </section>
    `;
    document.body.append(backdrop);

    const pillBarEl = backdrop.querySelector('[data-skydive-pill-bar]');
    const dragHandleEl = backdrop.querySelector('[data-skydive-drag-handle]');
    const inputEl = backdrop.querySelector('[data-skydive-input]');
    const clearBtn = backdrop.querySelector('[data-skydive-clear]');
    const readonlyBadge = backdrop.querySelector('[data-skydive-readonly-badge]');
    const planBtn = backdrop.querySelector('[data-skydive-plan-btn]');
    const voiceBtn = backdrop.querySelector('[data-skydive-voice]');
    const waveBtn = backdrop.querySelector('[data-skydive-wave]');
    const stopCircleBtn = backdrop.querySelector('[data-skydive-close]');
    const adminToolsWrap = backdrop.querySelector('[data-skydive-admin-tools]');
    const screenBtn = backdrop.querySelector('[data-skydive-screen-btn]');
    const feedbackRowEl = backdrop.querySelector('[data-skydive-feedback]');
    const pillStatusEl = backdrop.querySelector('[data-skydive-pill-status]');
    const modeHintEl = backdrop.querySelector('[data-skydive-mode-hint]');
    const modeHintTextEl = backdrop.querySelector('[data-skydive-mode-hint-text]');
    const askFallbackBtn = backdrop.querySelector('[data-skydive-ask-fallback]');
    const modeSegBtns = [...backdrop.querySelectorAll('[data-skydive-mode]')];
    const planCard = backdrop.querySelector('[data-skydive-plan-card]');
    const modeBadge = backdrop.querySelector('[data-skydive-mode-badge]');
    const stepCountEl = backdrop.querySelector('[data-skydive-step-count]');
    const planSummary = backdrop.querySelector('[data-skydive-plan-summary]');
    const stepList = backdrop.querySelector('[data-skydive-step-list]');
    const planNotes = backdrop.querySelector('[data-skydive-plan-notes]');
    const approveBtn = backdrop.querySelector('[data-skydive-approve-btn]');

    let commandHistory = loadCommandHistory();
    let historyCursor = -1;
    let draftBeforeHistory = '';

    function syncAdminToolVisibility() {
        const admin = isAdminUser();
        if (adminToolsWrap) adminToolsWrap.hidden = !admin;
        return admin;
    }

    // Smooth drag-to-reposition on pill frame (double-click indicator snaps back to top-center)
    let dragState = null;
    function applyCustomPillPosition(left, top, persist = false) {
        const rect = backdrop.getBoundingClientRect();
        const width = rect.width || 344;
        const height = rect.height || 56;
        const clamped = clampFloatingRect(left, top, width, height, window.innerWidth, window.innerHeight, 8);
        backdrop.classList.add('is-custom-pos');
        backdrop.style.left = `${clamped.left}px`;
        backdrop.style.top = `${clamped.top}px`;
        backdrop.style.transform = 'none';
        if (persist) {
            try { sessionStorage.setItem(PILL_POS_STORAGE_KEY, JSON.stringify(clamped)); } catch (_) {}
        }
    }
    function restoreCustomPillPosition() {
        try {
            const raw = sessionStorage.getItem(PILL_POS_STORAGE_KEY);
            if (!raw) return;
            const pos = JSON.parse(raw);
            if (Number.isFinite(pos?.left) && Number.isFinite(pos?.top)) {
                applyCustomPillPosition(pos.left, pos.top, false);
            }
        } catch (_) {}
    }
    function clampCustomPillPosition() {
        if (!backdrop.classList.contains('is-custom-pos')) return;
        const left = parseFloat(backdrop.style.left);
        const top = parseFloat(backdrop.style.top);
        if (Number.isFinite(left) && Number.isFinite(top)) {
            applyCustomPillPosition(left, top, false);
        }
    }
    function resetPillPosition() {
        backdrop.classList.remove('is-custom-pos');
        backdrop.style.left = '';
        backdrop.style.top = '';
        backdrop.style.transform = '';
        try { sessionStorage.removeItem(PILL_POS_STORAGE_KEY); } catch (_) {}
    }
    window.addEventListener('resize', clampCustomPillPosition);
    dragHandleEl?.addEventListener('dblclick', (e) => {
        e.preventDefault();
        resetPillPosition();
    });
    pillBarEl?.addEventListener('pointerdown', (e) => {
        if (e.button !== 0) return;
        if (e.target.closest('input, button')) return;
        const rect = backdrop.getBoundingClientRect();
        dragState = {
            pointerId: e.pointerId,
            startX: e.clientX,
            startY: e.clientY,
            origLeft: rect.left,
            origTop: rect.top,
            width: rect.width,
            height: rect.height,
            moved: false
        };
        pillBarEl.classList.add('is-dragging');
        try { pillBarEl.setPointerCapture(e.pointerId); } catch (_) {}
    });
    pillBarEl?.addEventListener('pointermove', (e) => {
        if (!dragState || e.pointerId !== dragState.pointerId) return;
        const dx = e.clientX - dragState.startX;
        const dy = e.clientY - dragState.startY;
        if (!dragState.moved && Math.hypot(dx, dy) < 5) return;
        dragState.moved = true;
        const clamped = clampFloatingRect(
            dragState.origLeft + dx,
            dragState.origTop + dy,
            dragState.width,
            dragState.height,
            window.innerWidth,
            window.innerHeight,
            8
        );
        backdrop.classList.add('is-custom-pos');
        backdrop.style.left = `${clamped.left}px`;
        backdrop.style.top = `${clamped.top}px`;
        backdrop.style.transform = 'none';
    });
    const endDrag = (e) => {
        if (!dragState || e.pointerId !== dragState.pointerId) return;
        const moved = dragState.moved;
        pillBarEl.classList.remove('is-dragging');
        try { pillBarEl.releasePointerCapture(e.pointerId); } catch (_) {}
        dragState = null;
        if (moved) {
            const left = parseFloat(backdrop.style.left);
            const top = parseFloat(backdrop.style.top);
            if (Number.isFinite(left) && Number.isFinite(top)) {
                try { sessionStorage.setItem(PILL_POS_STORAGE_KEY, JSON.stringify({ left, top })); } catch (_) {}
            }
        }
    };
    pillBarEl?.addEventListener('pointerup', endDrag);
    pillBarEl?.addEventListener('pointercancel', endDrag);

    function syncTriggerActiveState() {
        const active = !backdrop.hidden || isRunning;
        document.querySelectorAll('.skydive-trigger-btn, #open-skydive').forEach(b => {
            b.classList.toggle('is-active', active);
        });
    }

    function syncFeedbackRow() {
        if (!feedbackRowEl) return;
        const anyVisible = Boolean(
            (pillStatusEl && !pillStatusEl.hidden)
            || (readonlyBadge && !readonlyBadge.hidden)
            || (modeHintEl && !modeHintEl.hidden)
        );
        feedbackRowEl.hidden = !anyVisible;
    }

    function clearControlMismatchHint() {
        mismatchCandidateText = '';
        if (modeHintEl) modeHintEl.hidden = true;
        syncFeedbackRow();
    }

    function showControlMismatchHint(text, label = 'Chưa khớp lệnh điều khiển') {
        mismatchCandidateText = String(text || '').trim();
        if (modeHintTextEl) {
            modeHintTextEl.textContent = label || 'Chưa khớp lệnh điều khiển';
        }
        if (askFallbackBtn) {
            askFallbackBtn.hidden = !hooks.onAsk || !mismatchCandidateText;
        }
        if (modeHintEl) modeHintEl.hidden = false;
        syncFeedbackRow();
    }

    function applySkydiveModeUi() {
        const isChat = skydiveMode === 'chat';
        backdrop.dataset.skydiveMode = skydiveMode;
        if (pillBarEl) pillBarEl.dataset.skydiveMode = skydiveMode;
        modeSegBtns.forEach(btn => {
            const active = btn.dataset.skydiveMode === skydiveMode;
            btn.classList.toggle('is-active', active);
            btn.setAttribute('aria-pressed', String(active));
        });
        if (inputEl) {
            inputEl.placeholder = isChat ? 'Hỏi EduRepo AI…' : 'Nhập hoặc nói lệnh điều khiển…';
            inputEl.setAttribute('aria-label', isChat ? 'Hỏi EduRepo AI qua Skydive' : 'Nhập hoặc nói lệnh điều khiển cho Skydive');
        }
        if (voiceBtn) {
            voiceBtn.title = isChat ? 'Nhấn để hỏi EduRepo AI bằng giọng nói' : 'Nhấn để nói lệnh điều khiển';
            voiceBtn.setAttribute('aria-label', isChat ? 'Hỏi EduRepo AI bằng giọng nói' : 'Nói lệnh điều khiển bằng giọng nói');
        }
    }

    function setSkydiveMode(nextMode, { announce = false, focusInput = false } = {}) {
        const normalized = nextMode === 'chat' ? 'chat' : 'control';
        const changed = skydiveMode !== normalized;
        skydiveMode = normalized;
        try { sessionStorage.setItem(MODE_STORAGE_KEY, normalized); } catch (_) {}
        clearControlMismatchHint();
        invalidatePlan();
        applySkydiveModeUi();
        syncInputState();
        if (announce) {
            const msg = normalized === 'chat'
                ? 'Đã chuyển sang chế độ Hỏi AI · Mọi câu nói/nhập sẽ gửi thẳng vào Chatbot.'
                : 'Đã chuyển sang chế độ Điều khiển · Chỉ thực thi lệnh EduRepo & trình duyệt.';
            showHudNotice(msg, 2600);
        } else if (changed && !isDictating && !planRequest) {
            setPillStatus('');
        }
        if (focusInput && !document.hidden) inputEl?.focus();
    }

    modeSegBtns.forEach(btn => {
        btn.addEventListener('click', () => {
            setSkydiveMode(btn.dataset.skydiveMode, { focusInput: true });
        });
    });

    askFallbackBtn?.addEventListener('click', () => {
        const question = (mismatchCandidateText || inputEl?.value || '').trim();
        clearControlMismatchHint();
        if (!question) return;
        if (!hooks.onAsk) {
            showHudNotice('Chưa kết nối khung Chatbot trên trang này.');
            return;
        }
        const reason = hooks.onAsk(question);
        if (reason) {
            showHudNotice(reason);
            inputEl?.focus();
            return;
        }
        commandHistory = pushCommandHistory(question);
        if (inputEl) inputEl.value = '';
        if (continuousVoiceActive && isAdminUser()) {
            syncInputState();
            scheduleContinuousResume(450);
        } else {
            closeSheet({ keepContinuousVoice: false });
        }
    });

    applySkydiveModeUi();

    function syncExpandedWidth() {
        const expanded = Boolean((inputEl?.value || '').trim())
            || Boolean(planCard && !planCard.hidden)
            || Boolean(modeHintEl && !modeHintEl.hidden);
        backdrop.classList.toggle('is-expanded', expanded);
    }

    function syncInputState() {
        const hasText = Boolean((inputEl?.value || '').trim());
        const isBusyOrAsking = hasText || isDictating || Boolean(planRequest) || isRunning;
        const modeSwitch = hasText ? parseSkydiveModeCommand(inputEl.value) : null;
        const browserMode = skydiveMode === 'control' && hasText && !modeSwitch && isBrowserRequest(inputEl.value, browserSessionActive);
        const canPlan = skydiveMode === 'control' && hasText && !modeSwitch
            && (browserMode || Boolean(skydiveNavigation(inputEl.value)) || skydiveIntent(inputEl.value, { mode: 'control' }) === 'plan');
        const label = modeSwitch
            ? (modeSwitch === 'chat' ? 'Chuyển sang Hỏi AI' : 'Chuyển sang Điều khiển')
            : skydiveMode === 'chat'
                ? 'Hỏi EduRepo AI'
                : browserMode
                    ? 'Trình duyệt MCP'
                    : canPlan
                        ? 'Thực thi lệnh'
                        : 'Kiểm tra lệnh';
        if (!planRequest && !isDictating && !mismatchCandidateText) {
            setPillStatus(hasText && (modeSwitch || browserMode) ? label : '');
        }
        planBtn.title = label + ' (Enter)';
        planBtn.setAttribute('aria-label', label);
        planBtn.classList.toggle('is-control-mode', skydiveMode === 'control');
        if (planBtn) planBtn.hidden = !hasText && !planRequest;
        if (clearBtn) clearBtn.hidden = !hasText || Boolean(planRequest) || isDictating;
        if (waveBtn) {
            waveBtn.hidden = !isDictating;
            waveBtn.classList.toggle('is-recording', isDictating);
        }
        if (voiceBtn) voiceBtn.hidden = isBusyOrAsking;
        if (stopCircleBtn) stopCircleBtn.hidden = !isBusyOrAsking;
        syncExpandedWidth();
    }

    function setPillStatus(text = '', mode = '') {
        if (!pillStatusEl) return;
        pillStatusEl.textContent = text;
        pillStatusEl.hidden = !text;
        pillStatusEl.classList.toggle('is-listening', mode === 'listening');
        syncFeedbackRow();
    }

    function invalidatePlan() {
        planRevision++;
        if (planRequest) {
            const pending = planRequest;
            planRequest = null;
            pending.abort();
            if (planBtn) {
                planBtn.disabled = false;
                planBtn.classList.remove('is-loading');
            }
            pillBarEl?.classList.remove('is-planning');
            setPillStatus('');
        }
        activePlan = null;
        planCard.hidden = true;
        syncExpandedWidth();
    }
    inputEl.addEventListener('input', () => {
        if (isDictating || inlineVoiceActive) stopDictation();
        clearControlMismatchHint();
        setPillStatus('');
        historyCursor = -1;
        invalidatePlan();
        syncInputState();
    });
    clearBtn?.addEventListener('click', () => {
        if (inputEl) inputEl.value = '';
        clearControlMismatchHint();
        historyCursor = -1;
        invalidatePlan();
        syncInputState();
        inputEl?.focus();
    });
    function openSheet(prefill = '', { focus = true } = {}) {
        backdrop.hidden = false;
        try { sessionStorage.setItem(KEEP_OPEN_STORAGE_KEY, '1'); } catch (_) {}
        restoreCustomPillPosition();
        syncAdminToolVisibility();
        applySkydiveModeUi();
        historyCursor = -1;
        if (prefill && inputEl) {
            clearControlMismatchHint();
            invalidatePlan();
            inputEl.value = prefill;
        }
        syncInputState();
        syncTriggerActiveState();
        if (focus) inputEl?.focus();
    }

    function closeSheet({ keepOpenOnNextPage = false, keepContinuousVoice = false } = {}) {
        clearControlMismatchHint();
        invalidatePlan();
        backdrop.hidden = true;
        if (!keepOpenOnNextPage) {
            try { sessionStorage.removeItem(KEEP_OPEN_STORAGE_KEY); } catch (_) {}
        }
        setPillStatus('');
        pillBarEl?.classList.remove('is-listening', 'is-planning');
        stopDictation({ stopContinuous: !keepContinuousVoice });
        syncTriggerActiveState();
    }

    function toggleSheet() {
        if (backdrop.hidden) openSheet();
        else closeSheet();
    }

    stopCircleBtn?.addEventListener('click', () => {
        if (isDictating || inlineVoiceActive) {
            stopDictation();
            syncInputState();
            inputEl?.focus();
            return;
        }
        if (isRunning) {
            emergencyStop('Người dùng đã nhấn Dừng.');
            closeSheet();
            return;
        }
        if (planRequest) {
            invalidatePlan();
            syncInputState();
            inputEl?.focus();
            return;
        }
        if (inputEl && inputEl.value.trim()) {
            inputEl.value = '';
            historyCursor = -1;
            invalidatePlan();
            syncInputState();
            inputEl.focus();
            return;
        }
        closeSheet();
    });
    waveBtn?.addEventListener('click', () => {
        if (isDictating) {
            stopDictation();
            syncInputState();
            inputEl?.focus();
        }
    });
    backdrop.querySelector('[data-skydive-cancel-plan]')?.addEventListener('click', () => {
        hideVisualGuides();
        invalidatePlan();
        inputEl?.focus();
    });

    inputEl?.addEventListener('keydown', (e) => {
        if (e.isComposing || e.keyCode === 229) return;
        if (e.key === 'Enter' && (e.ctrlKey || e.metaKey) && activePlan && !planCard.hidden) {
            e.preventDefault();
            approveBtn?.click();
            return;
        }
        if (e.key === 'Enter' && !e.shiftKey) {
            e.preventDefault();
            if (!e.repeat) submitInstruction();
            return;
        }
        // Command history recall with ArrowUp / ArrowDown
        if (e.key === 'ArrowUp' && commandHistory.length > 0) {
            e.preventDefault();
            if (historyCursor === -1) draftBeforeHistory = inputEl.value;
            historyCursor = Math.min(commandHistory.length - 1, historyCursor + 1);
            inputEl.value = commandHistory[historyCursor];
            invalidatePlan();
            syncInputState();
        } else if (e.key === 'ArrowDown' && historyCursor >= 0) {
            e.preventDefault();
            historyCursor--;
            inputEl.value = historyCursor === -1 ? draftBeforeHistory : commandHistory[historyCursor];
            invalidatePlan();
            syncInputState();
        }
    });
    planBtn?.addEventListener('click', () => submitInstruction());
    approveBtn?.addEventListener('click', () => {
        if (!activePlan) return;
        const planToRun = activePlan;
        activePlan = null;
        planCard.hidden = true;
        closeSheet({ keepOpenOnNextPage: true });
        executePlan(planToRun);
    });

    // Voice dictation & continuous hands-free listening inside Skydive pill
    function clearContinuousVoiceFlag() {
        continuousVoiceActive = false;
        clearTimeout(continuousResumeTimer);
        continuousResumeTimer = null;
        try { sessionStorage.removeItem(LIVE_VOICE_STORAGE_KEY); } catch (_) {}
    }

    function stopDictation({ stopContinuous = true } = {}) {
        clearTimeout(continuousResumeTimer);
        continuousResumeTimer = null;
        if (stopContinuous) {
            clearContinuousVoiceFlag();
        }
        const wasInline = inlineVoiceActive;
        if (stopContinuous || !continuousVoiceActive) {
            inlineVoiceActive = false;
            if (wasInline) {
                try { hooks.onVoiceStop?.(); } catch (_) {}
            }
        }
        if (speechRec) {
            const current = speechRec;
            speechRec = null;
            try { current.stop(); } catch (_) {}
        }
        isDictating = false;
        voiceBtn?.classList.remove('is-recording');
        voiceBtn?.setAttribute('aria-pressed', 'false');
        waveBtn?.classList.remove('is-recording');
        pillBarEl?.classList.remove('is-listening');
        if (pillStatusEl?.textContent === 'Đang nghe…') setPillStatus('');
        syncInputState();
    }

    function scheduleContinuousResume(delayMs = 420) {
        clearTimeout(continuousResumeTimer);
        if (!continuousVoiceActive || !isAdminUser()) return;
        continuousResumeTimer = setTimeout(() => {
            continuousResumeTimer = null;
            if (!continuousVoiceActive || isRunning || planRequest || pendingResumeTimer !== null) return;
            if (hooks.onVoiceResume && hooks.onVoiceResume()) return;
            startVoiceListening({ autoResume: true });
        }, delayMs);
    }

    function tryHandleInstantPageAction(instruction, keepContinuous) {
        const folded = String(instruction || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '')
            .replace(/đ/gi, 'd').toLowerCase().replace(/[.!?,;:]+$/g, '').replace(/\s+/g, ' ').trim()
            .replace(/^(?:(?:skydive(?: oi)?|ban hay|hay|vui long|giup (?:toi|minh)|cho (?:toi|minh)|please)[, ]+)+/, '');
        if (/^(?:tai lai trang|lam moi trang|reload|refresh)$/.test(folded)) {
            inputEl.value = '';
            closeSheet({ keepOpenOnNextPage: true, keepContinuousVoice: keepContinuous });
            window.location.reload();
            return true;
        }
        if (/^(?:quay lai(?: trang truoc)?|tro lai(?: trang truoc)?|lui lai)$/.test(folded)) {
            inputEl.value = '';
            closeSheet({ keepOpenOnNextPage: true, keepContinuousVoice: keepContinuous });
            window.history.back();
            return true;
        }
        return false;
    }

    function dispatchOneShotAsk(question, keepContinuous) {
        if (!hooks.onAsk) {
            showHudNotice('Chưa kết nối khung Chatbot trên trang này.');
            return false;
        }
        const reason = hooks.onAsk(question);
        if (reason) {
            showHudNotice(reason);
            if (!document.hidden) inputEl?.focus();
            return false;
        }
        commandHistory = pushCommandHistory(question);
        if (inputEl) inputEl.value = '';
        if (keepContinuous && continuousVoiceActive && isAdminUser()) {
            syncInputState();
            scheduleContinuousResume(550);
        } else {
            closeSheet({ keepContinuousVoice: false });
        }
        return true;
    }

    function startVoiceListening({ autoResume = false } = {}) {
        if (isDictating) {
            if (!autoResume) stopDictation({ stopContinuous: true });
            return;
        }
        if (isRunning || pendingResumeTimer !== null || planRequest) {
            if (!autoResume) showHudNotice('Hãy dừng kế hoạch đang chạy trước khi nói.');
            return;
        }
        if (isAdminUser()) {
            continuousVoiceActive = true;
            try { sessionStorage.setItem(LIVE_VOICE_STORAGE_KEY, '1'); } catch (_) {}
        }
        // Deterministic routing based on the user's selected mode ('control' vs 'chat'):
        // - Always honor stop-voice & explicit voice mode-switch commands first.
        // - 'chat' mode: every spoken turn goes straight to EduRepo AI Chatbot.
        // - 'control' mode: always stays in continuous control; never auto-switches to Chatbot
        //   unless the user explicitly says "Vào chatbot" / "Chuyển sang hỏi AI" or prefixes "Hỏi AI <câu hỏi>".
        if (hooks.onVoice) {
            const reason = hooks.onVoice(text => {
                if (isStopVoiceCommand(text)) {
                    stopDictation({ stopContinuous: true });
                    showHudNotice('Đã dừng lắng nghe Skydive.', 2400);
                    return 'stop';
                }
                const nextMode = parseSkydiveModeCommand(text);
                if (nextMode) {
                    const keepLive = continuousVoiceActive && isAdminUser();
                    openSheet('', { focus: false });
                    setSkydiveMode(nextMode, { announce: true });
                    if (keepLive) {
                        scheduleContinuousResume(380);
                        return 'keep-alive';
                    }
                    return true;
                }
                if (skydiveMode === 'chat') {
                    return false;
                }
                const keepLive = continuousVoiceActive && isAdminUser();
                if (mismatchCandidateText) {
                    const confirmDecision = parseConfirmAskCommand(text);
                    if (confirmDecision === 'confirm') {
                        const pendingQ = mismatchCandidateText;
                        clearControlMismatchHint();
                        openSheet('', { focus: false });
                        dispatchOneShotAsk(pendingQ, keepLive);
                        return keepLive ? 'keep-alive' : true;
                    }
                    if (confirmDecision === 'dismiss') {
                        clearControlMismatchHint();
                        if (inputEl) inputEl.value = '';
                        syncInputState();
                        if (keepLive) {
                            scheduleContinuousResume(380);
                            return 'keep-alive';
                        }
                        return true;
                    }
                }
                const oneShotQuestion = parseOneShotAskCommand(text);
                if (oneShotQuestion) {
                    openSheet('', { focus: false });
                    dispatchOneShotAsk(oneShotQuestion, keepLive);
                    return keepLive ? 'keep-alive' : true;
                }
                // Route BOTH fast-path commands AND natural-language logical requests through submitInstruction
                // (Stage 1 = 0ms fast-path; Stage 2 = semantic /api/assistant/skydive/understand).
                openSheet(text, { focus: !document.hidden });
                submitInstruction({ spoken: true, keepContinuous: keepLive });
                return keepLive ? 'keep-alive' : true;
            }, {
                isContinuous: () => continuousVoiceActive && isAdminUser(),
                isControlOnly: () => skydiveMode === 'control',
                keepListeningInBackground: () => continuousVoiceActive && isAdminUser(),
                onState({ state, message }) {
                    inlineVoiceActive = state !== 'CLOSED';
                    isDictating = inlineVoiceActive && !['IDLE', 'MUTED', 'ERROR', 'DISCONNECTED', 'REVIEW'].includes(state);
                    voiceBtn?.classList.toggle('is-recording', isDictating);
                    voiceBtn?.setAttribute('aria-pressed', String(isDictating));
                    pillBarEl?.classList.toggle('is-listening', isDictating);
                    syncInputState();
                    const statusMsg = (mismatchCandidateText && state === 'IDLE') ? '' : (message || '');
                    setPillStatus(statusMsg, isDictating ? 'listening' : '');
                },
                onDraft(text, message) {
                    inputEl.value = text;
                    syncInputState();
                    setPillStatus(message || '');
                    if (!document.hidden) inputEl.focus();
                }
            });
            if (reason) {
                clearContinuousVoiceFlag();
                if (!autoResume) showHudNotice(reason);
            }
            return;
        }
        const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
        if (!SR) {
            clearContinuousVoiceFlag();
            if (!autoResume) showHudNotice('Trình duyệt này chưa hỗ trợ nhận diện giọng nói.');
            return;
        }
        const rec = new SR();
        rec.lang = 'vi-VN';
        rec.interimResults = true;
        rec.continuous = false;
        speechRec = rec;
        isDictating = true;
        voiceBtn.classList.add('is-recording');
        voiceBtn.setAttribute('aria-pressed', 'true');
        pillBarEl?.classList.add('is-listening');
        setPillStatus('Đang nghe…', 'listening');
        syncInputState();
        let complete = false;
        rec.onresult = (event) => {
            if (speechRec !== rec) return;
            let transcript = '';
            complete = event.results.length > 0;
            for (let i = 0; i < event.results.length; i++) {
                complete &&= event.results[i].isFinal;
                transcript += event.results[i][0].transcript + ' ';
            }
            complete &&= Boolean(transcript.trim()) && transcript.trim().length <= inputEl.maxLength;
            if (inputEl && transcript.trim()) {
                invalidatePlan();
                inputEl.value = transcript.trim();
                syncInputState();
            }
        };
        rec.onerror = (event) => {
            if (speechRec !== rec) return;
            const code = event?.error;
            stopDictation({ stopContinuous: code !== 'no-speech' });
            if (code === 'no-speech' && continuousVoiceActive) {
                scheduleContinuousResume(450);
                return;
            }
            if (code === 'not-allowed' || code === 'service-not-allowed') {
                showHudNotice('Chưa có quyền micro. Hãy cho phép truy cập microphone trên trình duyệt.');
            } else if (code === 'audio-capture') {
                showHudNotice('Không tìm thấy thiết bị microphone đang hoạt động.');
            }
        };
        rec.onend = () => {
            if (speechRec !== rec) return;
            const keepLive = continuousVoiceActive && isAdminUser();
            stopDictation({ stopContinuous: !keepLive });
            const heard = (inputEl?.value || '').trim();
            if (heard && isStopVoiceCommand(heard)) {
                inputEl.value = '';
                stopDictation({ stopContinuous: true });
                showHudNotice('Đã dừng lắng nghe Skydive.', 2400);
                return;
            }
            if (complete && (!document.hidden || browserSessionActive) && !backdrop.hidden) {
                submitInstruction({ spoken: true, keepContinuous: keepLive });
            } else if (keepLive && !backdrop.hidden) {
                scheduleContinuousResume(450);
            }
        };
        try { rec.start(); } catch (_) { stopDictation({ stopContinuous: true }); }
    }

    voiceBtn?.addEventListener('click', () => startVoiceListening({ autoResume: false }));

    // Screen Vision (getDisplayMedia)
    async function startScreenShare() {
        if (!isAdminUser()) {
            showHudNotice('Chia sẻ màn hình Skydive chỉ dành cho quản trị viên.');
            return false;
        }
        if (!navigator.mediaDevices?.getDisplayMedia) {
            showHudNotice('Trình duyệt không hỗ trợ chia sẻ màn hình (getDisplayMedia).');
            return false;
        }
        stopScreenShare(false);
        const revision = screenShareRevision;
        pendingScreenRequest = revision;
        try {
            const stream = await navigator.mediaDevices.getDisplayMedia({
                video: { cursor: 'always' },
                audio: false
            });
            if (revision !== screenShareRevision) {
                stream.getTracks().forEach(t => t.stop());
                return false;
            }
            screenStream = stream;
            if (visionVideo) {
                visionVideo.srcObject = stream;
                await visionVideo.play().catch(() => {});
            }
            if (revision !== screenShareRevision || screenStream !== stream) {
                stream.getTracks().forEach(t => t.stop());
                return false;
            }
            visionDock.hidden = false;
            if (reshareBtn) reshareBtn.hidden = true;
            try { sessionStorage.setItem(VISION_WANTED_KEY, '1'); } catch (_) {}
            screenBtn?.classList.add('is-sharing');
            screenBtn?.setAttribute('title', 'Đang chia sẻ màn hình (nhấn để chụp & gửi AI)');
            stream.getVideoTracks()[0]?.addEventListener('ended', () => {
                if (screenStream === stream) stopScreenShare(false, { clearPreference: true });
            });
            showHudNotice('Screen Vision đang bật · Skydive đang quan sát màn hình website.');
            return true;
        } catch (err) {
            if (err?.name !== 'AbortError' && err?.name !== 'NotAllowedError') {
                showHudNotice('Không thể khởi tạo chia sẻ màn hình.');
            }
            return false;
        } finally {
            if (pendingScreenRequest === revision) pendingScreenRequest = null;
        }
    }

    function stopScreenShare(notify = true, { clearPreference = true } = {}) {
        screenShareRevision++;
        pendingScreenRequest = null;
        if (clearPreference) {
            try { sessionStorage.removeItem(VISION_WANTED_KEY); } catch (_) {}
        }
        if (screenStream) {
            screenStream.getTracks().forEach(t => t.stop());
            screenStream = null;
        }
        if (visionVideo) visionVideo.srcObject = null;
        visionDock.hidden = true;
        screenBtn?.classList.remove('is-sharing');
        screenBtn?.setAttribute('title', 'Chia sẻ màn hình trực tiếp (Admin)');
        if (notify) showHudNotice('Đã dừng chia sẻ màn hình.');
    }

    async function captureAndAttachScreen() {
        if (!screenStream || !visionVideo || visionVideo.readyState < 2 || !visionVideo.videoWidth) {
            showHudNotice('Chưa có khung hình màn hình sẵn sàng.');
            return;
        }
        const maxW = 1600;
        const scale = Math.min(1, maxW / visionVideo.videoWidth);
        const w = Math.max(1, Math.round(visionVideo.videoWidth * scale));
        const h = Math.max(1, Math.round(visionVideo.videoHeight * scale));
        const canvas = document.createElement('canvas');
        canvas.width = w;
        canvas.height = h;
        const ctx = canvas.getContext('2d');
        ctx.drawImage(visionVideo, 0, 0, w, h);
        const blob = await new Promise(resolve => canvas.toBlob(resolve, 'image/png', 0.92));
        if (!blob) return;
        const file = new File([blob], `edurepo-screen-${Date.now()}.png`, { type: 'image/png' });

        // Tactile camera shutter flash & button confirmation
        if (visionFlash) {
            visionFlash.classList.remove('is-flashing');
            void visionFlash.offsetWidth;
            visionFlash.classList.add('is-flashing');
        }
        if (visionCaptureLabel) {
            clearTimeout(visionCaptureTimer);
            visionCaptureLabel.textContent = 'Đã chụp ✓';
            visionCaptureTimer = setTimeout(() => {
                visionCaptureLabel.textContent = 'Chụp & gửi vào Chatbot';
            }, 1600);
        }

        if (typeof hooks.onAttachImage === 'function') {
            hooks.onAttachImage(file);
            showHudNotice('Đã chụp màn hình và đính kèm vào khung chat EduRepo AI.');
            return;
        }
        let copied = false;
        if (typeof ClipboardItem === 'function' && navigator.clipboard?.write) {
            try {
                await navigator.clipboard.write([new ClipboardItem({ 'image/png': blob })]);
                copied = true;
            } catch (_) {}
        }
        // Fallback: open floating widget if available
        const trigger = document.querySelector('[data-assistant-trigger]');
        if (trigger && document.querySelector('[data-assistant-popover]')?.hidden) {
            trigger.click();
        }
        showHudNotice(copied
            ? 'Đã chụp & sao chép ảnh màn hình! Nhấn Ctrl+V để dán vào khung chat.'
            : 'Đã chụp ảnh màn hình! Hãy dán hoặc đính kèm vào khung chat.');
    }

    screenBtn?.addEventListener('click', () => {
        if (!isAdminUser()) return;
        if (screenStream) {
            captureAndAttachScreen();
        } else {
            closeSheet({ keepOpenOnNextPage: true });
            startScreenShare();
        }
    });

    async function runBrowserInstruction(instruction) {
        if (!isAdminUser()) { showHudNotice('Chỉ admin được dùng trình duyệt Skydive.'); return; }
        if (navigator.onLine === false) {
            showHudNotice(formatSkydiveHttpError(0, null, '', false));
            return;
        }
        commandHistory = pushCommandHistory(instruction);
        const request = new AbortController();
        planRequest = request;
        let timedOut = false;
        planBtn.hidden = false;
        planBtn.disabled = true;
        planBtn.classList.add('is-loading');
        pillBarEl?.classList.add('is-planning');
        if (clearBtn) clearBtn.hidden = true;
        syncInputState();
        setPillStatus('Đang thao tác trong trình duyệt…');
        const timer = setTimeout(() => { timedOut = true; request.abort(); }, 155_000);
        request.signal.addEventListener('abort', () => {
            fetch('/api/assistant/skydive/browser/stop', { method: 'POST', credentials: 'same-origin',
                headers: getCsrfHeaders(hooks.getCsrf), keepalive: true }).catch(() => {});
        }, { once: true });
        try {
            const response = await fetch('/api/assistant/skydive/browser/run', { method: 'POST',
                signal: request.signal, credentials: 'same-origin', headers: { 'Content-Type': 'application/json',
                    ...getCsrfHeaders(hooks.getCsrf) }, body: JSON.stringify({ instruction: browserInstruction(instruction) }) });
            const data = await response.json().catch(() => null);
            if (planRequest !== request) return;
            if (data?.resumable) browserSessionActive = true;
            if (!response.ok || !data?.ok) {
                const errMsg = formatSkydiveHttpError(response.status, data, 'Chưa hoàn tất thao tác trình duyệt.');
                if (data && (data.steps?.length || data.verifiedUrl)) {
                    const failItems = [{ level: 'warn', text: errMsg }];
                    if (data.verifiedUrl) failItems.push({ level: 'info', text: `Trang thực tế: ${data.verifiedUrl}` });
                    (data.steps || []).forEach(step => failItems.push({ level: step.ok ? 'ok' : 'warn', text: step.tool }));
                    showReport('Skydive · Chưa hoàn tất (Trình duyệt)', failItems);
                }
                throw new Error(errMsg);
            }
            browserSessionActive = true;
            inputEl.value = '';
            reportCard.hidden = true;
            const baseMsg = data.answer || 'Đã hoàn tất thao tác trình duyệt.';
            recordRecentTurn(instruction, 'BROWSER_ACTION', baseMsg, data.verifiedUrl || '');
            if (data.attached === false && !attachHintShown) {
                attachHintShown = true;
                showHudNotice(`${baseMsg} · Bật edge://inspect/#remote-debugging để Skydive tua & chọn video trực tiếp trên tab đang xem.`, 8000);
            } else {
                showHudNotice(baseMsg, 3600);
            }
        } catch (error) {
            if (planRequest === request) {
                if (error?.name === 'AbortError') {
                    if (timedOut) {
                        showHudNotice('Thao tác trình duyệt quá thời gian. Bạn có thể nhập "Tiếp tục" để chạy tiếp.');
                    }
                } else {
                    showHudNotice(formatSkydiveHttpError(0, { message: error?.message }, 'Chưa hoàn tất thao tác trình duyệt.'));
                }
            }
        } finally {
            clearTimeout(timer);
            if (planRequest === request) {
                planRequest = null;
                planBtn.disabled = false;
                planBtn.classList.remove('is-loading');
                pillBarEl?.classList.remove('is-planning');
                setPillStatus('');
                syncInputState();
                if (continuousVoiceActive && isAdminUser()) {
                    scheduleContinuousResume(450);
                }
            }
        }
    }

    async function understandAndDispatch(instruction, { spoken = false, keepContinuous = false } = {}) {
        if (navigator.onLine === false) {
            showControlMismatchHint(instruction, 'Đang ngoại tuyến');
            syncInputState();
            return;
        }
        const revision = planRevision;
        const request = new AbortController();
        planRequest = request;
        let timedOut = false;
        const requestTimeout = setTimeout(() => { timedOut = true; request.abort(); }, 10_000);
        planBtn.hidden = false;
        planBtn.disabled = true;
        planBtn.classList.add('is-loading');
        pillBarEl?.classList.add('is-planning');
        if (clearBtn) clearBtn.hidden = true;
        setPillStatus('Đang hiểu yêu cầu…');
        let handedToSubtask = false;
        try {
            const snapshot = collectPageSnapshot();
            const res = await fetch('/api/assistant/skydive/understand', {
                signal: request.signal,
                method: 'POST',
                credentials: 'same-origin',
                headers: {
                    'Content-Type': 'application/json',
                    ...getCsrfHeaders(hooks.getCsrf)
                },
                body: JSON.stringify({
                    utterance: instruction,
                    page: snapshot,
                    mode: skydiveMode,
                    browserSessionActive,
                    recentTurns: loadRecentTurns()
                })
            });
            const data = await res.json().catch(() => null);
            if (revision !== planRevision || planRequest !== request) return;
            if (!res.ok || !data?.ok) {
                throw new Error(formatSkydiveHttpError(res.status, data, 'Chưa hiểu rõ yêu cầu.'));
            }
            const decision = String(data.decision || '').toUpperCase();
            // Clear pending request handle before delegating to browser/plan execution
            planRequest = null;
            planBtn.disabled = false;
            planBtn.classList.remove('is-loading');
            pillBarEl?.classList.remove('is-planning');
            setPillStatus('');

            if (decision === 'NO_OP') {
                if (inputEl) inputEl.value = '';
                syncInputState();
                return;
            }
            if (decision === 'SWITCH_MODE' && (data.targetMode === 'chat' || data.targetMode === 'control')) {
                if (inputEl) inputEl.value = '';
                setSkydiveMode(data.targetMode, { announce: true, focusInput: !spoken });
                return;
            }
            if (decision === 'BROWSER_ACTION') {
                const browserCmd = (data.normalizedInstruction || instruction).trim();
                handedToSubtask = true;
                await runBrowserInstruction(browserCmd);
                return;
            }
            if (decision === 'IN_APP_PLAN' && isValidPlan(data.plan)) {
                commandHistory = pushCommandHistory(instruction);
                recordRecentTurn(instruction, 'IN_APP_PLAN', data.reply || data.plan.summary || '', window.location.pathname);
                if (isAdminUser() && data.plan.requiresPermission === false
                        && !data.plan.steps.some(step => step.requiresConfirm)) {
                    activePlan = null;
                    planCard.hidden = true;
                    inputEl.value = '';
                    closeSheet({ keepOpenOnNextPage: true, keepContinuousVoice: keepContinuous });
                    handedToSubtask = true;
                    executePlan(data.plan);
                    return;
                }
                activePlan = data.plan;
                renderPlanPreview(data.plan);
                return;
            }
            if (decision === 'ASK_CHATBOT') {
                const question = (data.chatQuestion || instruction).trim();
                if (data.explicitChatRequest && hooks.onAsk) {
                    recordRecentTurn(instruction, 'ASK_CHATBOT', 'Đã gửi câu hỏi vào Chatbot', window.location.pathname);
                    dispatchOneShotAsk(question, keepContinuous);
                    handedToSubtask = true;
                    return;
                }
                // Respect Control mode: never auto-hijack into Chatbot on plain questions;
                // offer instant 1-click button OR quick voice confirmation ("Ừ hỏi đi").
                showControlMismatchHint(question, data.reply || 'Câu hỏi kiến thức');
                syncInputState();
                return;
            }
            // CLARIFY or unknown decision
            const clarifyMsg = data.reply || 'Chưa rõ thao tác điều khiển';
            showControlMismatchHint(data.chatQuestion || instruction, clarifyMsg);
            if (!spoken || document.hidden) showHudNotice(clarifyMsg, 3600);
            syncInputState();
        } catch (err) {
            if (revision === planRevision && planRequest === request) {
                planRequest = null;
                if (err?.name === 'AbortError' && !timedOut) return;
                showControlMismatchHint(instruction, 'Chưa khớp lệnh điều khiển');
                syncInputState();
            }
        } finally {
            clearTimeout(requestTimeout);
            if (planRequest === request) {
                planRequest = null;
            }
            planBtn.disabled = false;
            planBtn.classList.remove('is-loading');
            pillBarEl?.classList.remove('is-planning');
            if (!mismatchCandidateText) setPillStatus('');
            syncInputState();
            if (!handedToSubtask && keepContinuous && continuousVoiceActive && isAdminUser()
                    && !isRunning && pendingResumeTimer === null && !planRequest) {
                scheduleContinuousResume(580);
            }
        }
    }

    async function submitInstruction({ spoken = false, keepContinuous = false } = {}) {
        if (backdrop.hidden) return;
        stopDictation({ stopContinuous: !keepContinuous });
        if (isRunning || pendingResumeTimer !== null || planRequest) {
            showHudNotice('Hãy dừng kế hoạch đang chạy trước khi lập kế hoạch mới.');
            return;
        }
        const instruction = (inputEl?.value || '').trim();
        if (!instruction) {
            inputEl?.focus();
            return;
        }
        if (spoken && isStopVoiceCommand(instruction)) {
            inputEl.value = '';
            stopDictation({ stopContinuous: true });
            showHudNotice('Đã dừng lắng nghe Skydive.', 2400);
            return;
        }
        const switchedMode = parseSkydiveModeCommand(instruction);
        if (switchedMode) {
            inputEl.value = '';
            setSkydiveMode(switchedMode, { announce: true, focusInput: !spoken });
            if (keepContinuous && continuousVoiceActive && isAdminUser()) {
                scheduleContinuousResume(380);
            }
            return;
        }
        historyCursor = -1;
        clearControlMismatchHint();
        invalidatePlan();
        if (skydiveMode === 'chat') {
            dispatchOneShotAsk(instruction, keepContinuous);
            return;
        }
        const oneShotQuestion = parseOneShotAskCommand(instruction);
        if (oneShotQuestion) {
            dispatchOneShotAsk(oneShotQuestion, keepContinuous);
            return;
        }
        if (isBrowserRequest(instruction, browserSessionActive)) {
            await runBrowserInstruction(instruction);
            return;
        }
        if (tryHandleInstantPageAction(instruction, keepContinuous)) {
            return;
        }
        const navigation = skydiveNavigation(instruction);
        if (navigation) {
            if (!isAdminUser()) {
                showHudNotice('Chỉ admin được dùng điều hướng Skydive.');
                return;
            }
            commandHistory = pushCommandHistory(instruction);
            recordRecentTurn(instruction, 'NAVIGATE', 'Điều hướng nội bộ EduRepo', navigation.then ?? navigation.url);
            inputEl.value = '';
            closeSheet({ keepOpenOnNextPage: true, keepContinuousVoice: keepContinuous });
            if (navigation.then && window.location.pathname !== navigation.url) {
                executePlan({
                    ok: true, mode: 'INSPECT', goal: instruction, summary: instruction,
                    steps: [
                        { type: 'NAVIGATE', url: navigation.url, label: 'Mở trang chủ' },
                        { type: 'NAVIGATE', url: navigation.then, label: 'Tìm tài liệu trong kho' }
                    ]
                });
            } else {
                window.location.assign(navigation.then ?? navigation.url);
            }
            return;
        }
        if (skydiveIntent(instruction, { mode: 'control' }) !== 'plan') {
            await understandAndDispatch(instruction, { spoken, keepContinuous });
            return;
        }
        if (navigator.onLine === false) {
            showHudNotice(formatSkydiveHttpError(0, null, '', false));
            return;
        }
        commandHistory = pushCommandHistory(instruction);
        const revision = planRevision;
        const request = new AbortController();
        planRequest = request;
        let timedOut = false;
        const requestTimeout = setTimeout(() => { timedOut = true; request.abort(); }, 15_000);
        planBtn.hidden = false;
        planBtn.disabled = true;
        planBtn.classList.add('is-loading');
        pillBarEl?.classList.add('is-planning');
        if (clearBtn) clearBtn.hidden = true;
        setPillStatus('Đang lập kế hoạch…');
        try {
            const snapshot = collectPageSnapshot();
            const res = await fetch('/api/assistant/skydive/plan', {
                signal: request.signal,
                method: 'POST',
                credentials: 'same-origin',
                headers: {
                    'Content-Type': 'application/json',
                    ...getCsrfHeaders(hooks.getCsrf)
                },
                body: JSON.stringify({
                    instruction,
                    page: snapshot,
                    readOnly: false
                })
            });
            const data = await res.json().catch(() => null);
            if (revision !== planRevision || planRequest !== request) return;
            if (!res.ok || !isValidPlan(data)) {
                throw new Error(formatSkydiveHttpError(res.status, data, 'Không thể lập kế hoạch Skydive.'));
            }
            if (isAdminUser() && data.requiresPermission === false
                    && !data.steps.some(step => step.requiresConfirm)) {
                activePlan = null;
                planCard.hidden = true;
                inputEl.value = '';
                recordRecentTurn(instruction, 'IN_APP_PLAN', data.summary || '', window.location.pathname);
                closeSheet({ keepOpenOnNextPage: true, keepContinuousVoice: keepContinuous });
                executePlan(data);
                return;
            }
            activePlan = data;
            renderPlanPreview(data);
        } catch (err) {
            if (revision === planRevision && planRequest === request) {
                showHudNotice(err?.name === 'AbortError'
                    ? (timedOut ? 'Lập kế hoạch quá thời gian. Hãy thử lại.' : 'Đã hủy lập kế hoạch.')
                    : formatSkydiveHttpError(0, { message: err?.message }, 'Không thể lập kế hoạch Skydive.'));
            }
        } finally {
            clearTimeout(requestTimeout);
            if (planRequest === request) {
                planRequest = null;
                planBtn.disabled = false;
                planBtn.classList.remove('is-loading');
                pillBarEl?.classList.remove('is-planning');
                setPillStatus('');
                syncInputState();
                if (continuousVoiceActive && isAdminUser() && !isRunning && pendingResumeTimer === null) {
                    scheduleContinuousResume(520);
                }
            }
        }
    }

    function renderPlanPreview(plan) {
        modeBadge.textContent = plan.mode === 'INSPECT' ? 'Chỉ kiểm tra · An toàn' : 'Điều khiển trực tiếp';
        modeBadge.classList.toggle('is-inspect', plan.mode === 'INSPECT');
        const stepCount = (plan.steps || []).length;
        if (stepCountEl) {
            stepCountEl.textContent = `${stepCount} bước`;
            stepCountEl.hidden = stepCount === 0;
        }
        planSummary.textContent = plan.summary || '';
        stepList.replaceChildren();
        (plan.steps || []).forEach((step, idx) => {
            const li = document.createElement('li');
            li.className = 'skydive-step-item';
            const num = document.createElement('span');
            num.className = 'skydive-step-num';
            num.textContent = String(idx + 1);
            const copy = document.createElement('div');
            copy.className = 'skydive-step-copy';
            const headRow = document.createElement('div');
            headRow.className = 'skydive-step-head';
            const title = document.createElement('strong');
            title.textContent = step.label || step.type;
            const kind = document.createElement('span');
            kind.className = 'skydive-step-kind';
            kind.textContent = stepTypeBadgeLabel(step.type);
            headRow.append(title, kind);
            copy.append(headRow);
            if (step.detail) {
                const desc = document.createElement('span');
                desc.className = 'skydive-step-detail';
                desc.textContent = step.detail;
                copy.append(desc);
            }
            li.append(num, copy);
            // Live hover preview: spotlight the target element on the page before approving
            const previewTarget = resolveStepElement(step);
            if (previewTarget) {
                li.classList.add('is-previewable');
                li.title = 'Di chuột để xem vị trí thao tác trên trang';
                li.addEventListener('mouseenter', () => {
                    const liveTarget = resolveStepElement(step);
                    if (liveTarget) spotlightElement(liveTarget, `Bước ${idx + 1} · ${step.label || step.type}`);
                });
                li.addEventListener('mouseleave', () => {
                    if (!isRunning) hideVisualGuides();
                });
            }
            stepList.append(li);
        });
        planNotes.replaceChildren();
        (plan.notes || []).forEach(note => {
            const li = document.createElement('li');
            li.textContent = `• ${note}`;
            planNotes.append(li);
        });
        planCard.hidden = false;
        syncExpandedWidth();
        planCard.scrollTop = 0;
        approveBtn?.focus({ preventScroll: true });
    }

    function moveCursorTo(x, y, label = 'EduRepo Skydive') {
        cursorEl.querySelector('.skydive-cursor-pill').textContent = label;
        cursorEl.classList.add('is-visible');
        cursorEl.style.transform = `translate3d(${Math.round(x)}px, ${Math.round(y)}px, 0)`;
    }

    function pulseClickAt(x, y) {
        cursorEl.classList.add('is-clicking');
        setTimeout(() => cursorEl.classList.remove('is-clicking'), 180);
        const ripple = document.createElement('span');
        ripple.className = 'skydive-click-ripple';
        ripple.style.left = `${Math.round(x)}px`;
        ripple.style.top = `${Math.round(y)}px`;
        document.body.append(ripple);
        setTimeout(() => ripple.remove(), 560);
    }

    function spotlightElement(el, tagText = '') {
        if (!el || !isElementVisible(el)) {
            spotlightEl.classList.remove('is-visible');
            return;
        }
        const rect = el.getBoundingClientRect();
        spotlightEl.style.left = `${Math.max(2, rect.left - 4)}px`;
        spotlightEl.style.top = `${Math.max(2, rect.top - 4)}px`;
        spotlightEl.style.width = `${rect.width + 8}px`;
        spotlightEl.style.height = `${rect.height + 8}px`;
        spotlightTag.textContent = tagText || 'Skydive';
        spotlightTag.hidden = !tagText;
        spotlightTag.classList.toggle('is-below', rect.top < 36);
        spotlightEl.classList.add('is-visible');
    }

    function hideVisualGuides() {
        cursorEl.classList.remove('is-visible');
        spotlightEl.classList.remove('is-visible');
    }

    let hudNoticeTimer = null;
    function showHudNotice(message, durationMs = 3400) {
        clearTimeout(hudNoticeTimer);
        hudTextEl.textContent = message;
        hudEl.hidden = false;
        if (!isRunning && durationMs > 0) {
            hudNoticeTimer = setTimeout(() => {
                if (!isRunning) hudEl.hidden = true;
            }, durationMs);
        }
    }

    function resolveStepElement(step) {
        if (step.targetRef) {
            const saved = snapshotTargets.get(step.targetRef);
            const byRef = saved?.el;
            if (byRef && isElementVisible(byRef) && !byRef.matches(':disabled, [aria-disabled="true"]')
                    && JSON.stringify(targetDescription(byRef)) === saved.description) return byRef;
            return null;
        }
        if (step.selector) {
            const list = document.querySelectorAll(step.selector);
            for (const el of list) {
                if (isElementVisible(el) && !el.matches(':disabled, [aria-disabled="true"]')) return el;
            }
        }
        return null;
    }

    function clearPendingRun() {
        try { sessionStorage.removeItem(RUN_STORAGE_KEY); } catch (_) {}
    }

    function formDestination(form, submitter) {
        const method = (submitter?.getAttribute('formmethod') || form.method || 'get').toLowerCase();
        if (method !== 'get') return null;
        const action = submitter?.getAttribute('formaction') || form.getAttribute('action') || window.location.pathname;
        const url = safeInternalUrl(action, window.location.href);
        if (!url) throw new Error('Biểu mẫu không có đường dẫn nội bộ hợp lệ.');
        url.search = new URLSearchParams(new FormData(form, submitter)).toString();
        return url.pathname + url.search;
    }

    function showReport(title, items, { isAudit = false, elapsedMs = 0 } = {}) {
        const titleEl = reportCard.querySelector('[data-skydive-report-title]');
        const iconEl = reportCard.querySelector('[data-skydive-report-icon]');
        const summaryEl = reportCard.querySelector('[data-skydive-report-summary]');
        const listEl = reportCard.querySelector('[data-skydive-report-list]');
        if (titleEl) titleEl.textContent = title;
        const okCount = items.filter(i => i.level === 'ok').length;
        const warnCount = items.filter(i => i.level === 'warn').length;
        const isWarnTitle = /dừng|chưa hoàn tất/i.test(String(title || '')) || warnCount > 0;
        if (iconEl) {
            iconEl.classList.toggle('is-warn', isWarnTitle);
            iconEl.innerHTML = isWarnTitle
                ? '<svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="9"/><line x1="12" y1="8" x2="12" y2="12"/><line x1="12" y1="16" x2="12.01" y2="16"/></svg>'
                : '<svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><polyline points="20 6 9 17 4 12"/></svg>';
        }
        if (summaryEl) {
            const parts = [];
            if (okCount > 0) parts.push(`${okCount} ổn`);
            if (warnCount > 0) parts.push(`${warnCount} cảnh báo`);
            if (elapsedMs > 0) parts.push(formatDuration(elapsedMs));
            summaryEl.textContent = parts.join(' · ');
            summaryEl.classList.toggle('is-warn', warnCount > 0);
            summaryEl.classList.toggle('is-ok', warnCount === 0 && okCount > 0);
            summaryEl.hidden = parts.length === 0;
        }
        if (reportRescanBtn) {
            const looksAudit = isAudit || items.some(i => /Khung nhìn|tràn chiều ngang|hình ảnh/i.test(i.text || ''));
            reportRescanBtn.hidden = !looksAudit;
        }
        if (listEl) {
            listEl.replaceChildren();
            items.forEach(item => {
                const li = document.createElement('li');
                if (item.level === 'warn') li.className = 'is-warn';
                else if (item.level === 'ok') li.className = 'is-ok';
                const ico = document.createElement('span');
                ico.className = 'skydive-report-item-ico';
                ico.setAttribute('aria-hidden', 'true');
                ico.innerHTML = item.level === 'warn'
                    ? '<svg viewBox="0 0 24 24" width="13" height="13" fill="none" stroke="currentColor" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round"><path d="M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"/><line x1="12" y1="9" x2="12" y2="13"/><line x1="12" y1="17" x2="12.01" y2="17"/></svg>'
                    : item.level === 'ok'
                        ? '<svg viewBox="0 0 24 24" width="13" height="13" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"><polyline points="20 6 9 17 4 12"/></svg>'
                        : '<svg viewBox="0 0 24 24" width="13" height="13" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="9"/><line x1="12" y1="16" x2="12" y2="12"/><line x1="12" y1="8" x2="12.01" y2="8"/></svg>';
                const textSpan = document.createElement('span');
                if (item.href && /^(?:https:\/\/|\/)/i.test(String(item.href))) {
                    const link = document.createElement('a');
                    link.href = item.href;
                    link.target = '_blank';
                    link.rel = 'noopener noreferrer';
                    link.textContent = `${item.text} ↗`;
                    link.style.color = 'inherit';
                    link.style.textDecoration = 'underline';
                    link.style.fontWeight = '600';
                    textSpan.append(link);
                } else {
                    textSpan.textContent = item.text;
                }
                li.append(ico, textSpan);
                listEl.append(li);
            });
        }
        lastReportMarkdown = `${title}\n\n` + items.map(i => `- [${i.level === 'warn' ? 'Cảnh báo' : i.level === 'ok' ? 'Ổn' : 'Thông tin'}] ${i.text}`).join('\n');
        reportCard.hidden = false;
    }

    async function executePlan(plan, startIndex = 0, priorLog = []) {
        if (isRunning || !isValidPlan(plan)) return;
        const control = createRunControl(paused => {
            pauseBtn.textContent = paused ? 'Tiếp tục' : 'Tạm dừng';
            pauseBtn.setAttribute('aria-pressed', String(paused));
            hudEl.classList.toggle('is-paused', paused);
            hudTextEl.textContent = paused ? `Đã tạm dừng · ${runProgress}` : runProgress;
            if (paused) hideVisualGuides();
        });
        activeAbort = control;
        const signal = control.signal;
        const wait = async ms => {
            await sleep(ms, signal);
            await control.checkpoint();
        };
        const waitForTarget = async step => {
            const el = await waitForElement(() => resolveStepElement(step), {
                signal,
                checkpoint: () => control.checkpoint(),
                timeoutMs: 4200,
                pollMs: 200
            });
            if (el) return el;
            throw new Error(`Không tìm thấy phần tử sẵn sàng cho bước: ${step.label}`);
        };
        isRunning = true;
        clearTimeout(hudNoticeTimer);
        hudEl.hidden = false;
        reportCard.hidden = true;
        pauseBtn.hidden = false;
        pauseBtn.textContent = 'Tạm dừng';
        pauseBtn.setAttribute('aria-pressed', 'false');
        hudEl.classList.remove('is-paused');
        startHudTimer();
        syncTriggerActiveState();

        const log = [...priorLog];
        let currentStep = null;
        let handedOff = false;
        const handoff = async (destination, nextIndex, action, message) => {
            await control.checkpoint();
            if (!safeInternalUrl(destination, window.location.href)) {
                throw new Error('Đường dẫn điều hướng không hợp lệ.');
            }
            savePendingRun(sessionStorage, { plan, nextIndex,
                log: [...log, { level: 'ok', text: message }], destination }, window.location.href);
            pauseBtn.hidden = true;
            // Do not execute destination-page steps on the old DOM. A canceled
            // submit or missing navigation becomes an error instead of success.
            await new Promise((resolve, reject) => {
                const cleanup = () => {
                    clearTimeout(timer);
                    window.removeEventListener('pagehide', leftPage);
                    signal.removeEventListener('abort', canceled);
                };
                const leftPage = () => { handedOff = true; cleanup(); resolve(); };
                const canceled = () => { cleanup(); reject(new DOMException('Aborted', 'AbortError')); };
                const timer = setTimeout(() => {
                    cleanup();
                    reject(new Error('Trang chưa chuyển hoặc biểu mẫu đã chặn thao tác. Hãy kiểm tra và lập lại kế hoạch.'));
                }, 8000);
                window.addEventListener('pagehide', leftPage, { once: true });
                signal.addEventListener('abort', canceled, { once: true });
                try { action(); } catch (err) { cleanup(); reject(err); }
            });
        };
        try {
            for (let idx = startIndex; idx < plan.steps.length; idx++) {
                await control.checkpoint();
                const step = plan.steps[idx];
                currentStep = step;
                runProgress = `${step.label}`;
                if (hudStepEl) {
                    hudStepEl.textContent = `${idx + 1}/${plan.steps.length}`;
                    hudStepEl.hidden = false;
                }
                renderHudDots(plan.steps.length, idx);
                hudTextEl.textContent = runProgress;
                hudEl.style.setProperty('--skydive-progress', String((idx + 1) / Math.max(1, plan.steps.length)));

                if (step.type === 'SCREEN_SHARE') {
                    await wait(220);
                    const started = await startScreenShare();
                    await control.checkpoint();
                    if (!started) throw new Error('Chưa bật chia sẻ màn hình.');
                    log.push({ level: 'ok', text: 'Đã bật Screen Vision chia sẻ màn hình.' });
                    continue;
                }

                if (step.type === 'NAVIGATE' && step.url) {
                    moveCursorTo(window.innerWidth * 0.5, 58, step.label);
                    await wait(MAX_STEP_DELAY_MS);
                    await handoff(step.url, idx + 1, () => window.location.assign(step.url), `Đã mở trang ${step.url}`);
                    return;
                }

                if (step.type === 'SET_THEME') {
                    const nextTheme = step.value === 'dark' ? 'dark' : 'light';
                    document.documentElement.setAttribute('data-theme', nextTheme);
                    document.documentElement.classList.toggle('dark', nextTheme === 'dark');
                    try { localStorage.setItem('edurepo-theme', nextTheme); localStorage.setItem('theme', nextTheme); } catch (_) {}
                    log.push({ level: 'ok', text: step.label });
                    await wait(320);
                    continue;
                }

                if (step.type === 'SCROLL') {
                    const top = step.value === 'top' ? 0 : document.documentElement.scrollHeight;
                    window.scrollTo({ top, behavior: 'smooth' });
                    log.push({ level: 'ok', text: step.label });
                    await wait(500);
                    continue;
                }

                if (step.type === 'AUDIT_UI') {
                    const landmarks = [
                        document.querySelector('header'),
                        document.querySelector('main, #chat-workspace'),
                        document.querySelector('.edurepo-capsule-input-box, form input[type="search"], form input[name="keyword"]')
                    ].filter(isElementVisible);
                    for (const landmark of landmarks) {
                        const r = landmark.getBoundingClientRect();
                        moveCursorTo(r.left + Math.min(r.width * 0.5, 160), r.top + Math.min(r.height * 0.5, 48), 'Đang quét bố cục…');
                        spotlightElement(landmark, 'Kiểm tra giao diện');
                        await wait(380);
                    }
                    const auditItems = runDomUiAudit();
                    hideVisualGuides();
                    log.push(...auditItems);
                    continue;
                }

                if (step.type === 'SET_HIDDEN') {
                    const hiddenInput = step.selector ? document.querySelector(step.selector) : null;
                    if (hiddenInput?.matches('input[type="hidden"]')) {
                        hiddenInput.value = String(step.value || '');
                        log.push({ level: 'ok', text: step.label });
                    } else {
                        throw new Error(`Không tìm thấy trường ẩn cho bước: ${step.label}`);
                    }
                    await wait(160);
                    continue;
                }

                const target = await waitForTarget(step);

                const initialRect = target.getBoundingClientRect();
                if (initialRect.top < 80 || initialRect.bottom > window.innerHeight - 80) {
                    target.scrollIntoView({ behavior: 'smooth', block: 'center' });
                    await wait(240);
                } else {
                    await wait(80);
                }
                const rect = target.getBoundingClientRect();
                const cx = rect.left + rect.width / 2;
                const cy = rect.top + rect.height / 2;
                moveCursorTo(cx, cy, step.label);
                spotlightElement(target, step.label);
                await wait(MAX_STEP_DELAY_MS);
                if (!target.isConnected || !isElementVisible(target)
                    || target.matches(':disabled, [aria-disabled="true"]') || (step.targetRef && resolveStepElement(step) !== target)) {
                    throw new Error(`Phần tử đã thay đổi hoặc bị vô hiệu hóa: ${step.label}`);
                }

                if (step.type === 'HIGHLIGHT') {
                    log.push({ level: 'ok', text: `Đã định vị: ${step.label}` });
                } else if (step.type === 'JUMP_PDF_PAGE' && target.tagName === 'IFRAME') {
                    const pageNum = Math.max(1, parseInt(String(step.value || '1'), 10) || 1);
                    const baseSrc = String(target.getAttribute('src') || target.src || '').split('#')[0];
                    if (baseSrc) {
                        pulseClickAt(cx, cy);
                        target.src = `${baseSrc}#page=${pageNum}`;
                        log.push({ level: 'ok', text: `Đã chuyển trình xem PDF tới trang ${pageNum}.` });
                    } else throw new Error('Trình xem PDF chưa có tệp để mở.');
                } else if (step.type === 'TYPE' || step.type === 'JUMP_PDF_PAGE') {
                    const editable = target.isContentEditable
                        || (target.matches('input:not([type="password"]):not([type="file"]), textarea') && !target.readOnly);
                    if (!editable) {
                        throw new Error('Phần tử không phải ô nhập liệu có thể chỉnh sửa.');
                    }
                    pulseClickAt(cx, cy);
                    target.focus();
                    const text = String(step.value || '');
                    setInputValueSafely(target, '');
                    target.dispatchEvent(new Event('input', { bubbles: true }));
                    // Fast natural typing preview
                    const chunkSize = Math.max(1, Math.ceil(text.length / 8));
                    for (let pos = chunkSize; pos <= text.length + chunkSize; pos += chunkSize) {
                        setInputValueSafely(target, text.slice(0, pos));
                        target.dispatchEvent(new Event('input', { bubbles: true }));
                        await wait(40);
                    }
                    target.dispatchEvent(new Event('change', { bubbles: true }));
                    if (step.type === 'JUMP_PDF_PAGE') {
                        target.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
                    }
                    log.push({ level: 'ok', text: step.label });
                } else if (step.type === 'SELECT') {
                    if (target.tagName !== 'SELECT' || ![...target.options].some(o => o.value === String(step.value || '') && !o.disabled)) {
                        throw new Error('Không tìm thấy lựa chọn phù hợp trong bộ lọc.');
                    }
                    pulseClickAt(cx, cy);
                    target.value = String(step.value || '');
                    if (target.matches('[data-document-sort]') && target.form) {
                        const destination = formDestination(target.form);
                        if (!destination) throw new Error('Bộ lọc không dùng biểu mẫu tìm kiếm an toàn.');
                        await handoff(destination, idx + 1,
                            () => target.dispatchEvent(new Event('change', { bubbles: true })), step.label);
                        return;
                    }
                    target.dispatchEvent(new Event('change', { bubbles: true }));
                    log.push({ level: 'ok', text: step.label });
                } else if (step.type === 'CLICK' || step.type === 'SUBMIT_OR_CLICK') {
                    if (step.requiresConfirm && !window.confirm(`Xác nhận cho phép Skydive thực hiện: "${step.label}"?`)) {
                        throw new Error(`Bạn đã hủy thao tác: ${step.label}`);
                    }
                    pulseClickAt(cx, cy);
                    await wait(160);
                    if (!target.isConnected || !isElementVisible(target) || target.matches(':disabled, [aria-disabled="true"]')
                            || (step.targetRef && resolveStepElement(step) !== target)) {
                        throw new Error('Nút đã thay đổi. Hãy yêu cầu Skydive nhận diện lại.');
                    }
                    const click = () => {
                        if (step.type === 'SUBMIT_OR_CLICK' && target.form && typeof target.form.requestSubmit === 'function') {
                            target.form.requestSubmit(target);
                        } else target.click();
                    };
                    let destination = null;
                    if (target.tagName === 'A') {
                        const href = target.getAttribute('href') || '';
                        const url = safeInternalUrl(href.startsWith('#')
                            ? window.location.pathname + window.location.search + href : href, window.location.href);
                        if (!url || target.hasAttribute('download') || (target.target && target.target !== '_self')) {
                            throw new Error('Liên kết này không hỗ trợ thao tác trong trang EduRepo hiện tại.');
                        }
                        if (url.pathname !== window.location.pathname || url.search !== window.location.search || !url.hash) {
                            destination = url.pathname + url.search + url.hash;
                        }
                    } else if (target.form && ['submit', 'image'].includes(target.type)) {
                        if (!target.form.checkValidity()) throw new Error('Biểu mẫu còn trường chưa hợp lệ.');
                        destination = formDestination(target.form, target);
                    }
                    if (destination) {
                        await handoff(destination, idx + 1, click, step.label);
                        return;
                    }
                    click();
                    log.push({ level: 'ok', text: step.label });
                }
                await wait(240);
            }

            const hasAuditStep = plan.steps.some(s => s.type === 'AUDIT_UI');
            const hasWarn = log.some(item => item.level === 'warn');
            if (hasAuditStep || hasWarn) {
                showReport('Skydive · Đã hoàn tất kế hoạch', log, { isAudit: hasAuditStep, elapsedMs: control.elapsedMs() });
            } else {
                reportCard.hidden = true;
                const lastOk = [...log].reverse().find(item => item.level === 'ok')?.text || 'Đã hoàn tất thao tác.';
                showHudNotice(`✓ ${lastOk}`, 2600);
            }
        } catch (err) {
            if (activeAbort === control) {
                log.push({ level: 'warn', text: err?.name === 'AbortError'
                    ? `Đã dừng tại bước: ${currentStep?.label || 'Chuẩn bị thực hiện'}`
                    : `${currentStep?.label || 'Tiếp tục kế hoạch'}: ${err?.message || 'Thao tác không thành công.'}` });
                showReport(err?.name === 'AbortError' ? 'Skydive · Đã dừng' : 'Skydive · Chưa hoàn tất', log, {
                    elapsedMs: control.elapsedMs()
                });
            }
        } finally {
            if (activeAbort === control) {
                if (!handedOff) clearPendingRun();
                activeAbort = null;
                hideVisualGuides();
                isRunning = false;
                pauseBtn.hidden = true;
                stopHudTimer();
                if (hudStepEl) hudStepEl.hidden = true;
                if (hudDotsEl) { hudDotsEl.hidden = true; hudDotsEl.replaceChildren(); }
                hudEl.classList.remove('is-paused');
                hudEl.style.setProperty('--skydive-progress', '0');
                syncTriggerActiveState();
                if (!handedOff) {
                    if (!reportCard.hidden) showHudNotice('Xem báo cáo kết quả Skydive.');
                    try {
                        if (sessionStorage.getItem(KEEP_OPEN_STORAGE_KEY) === '1' && backdrop.hidden) {
                            openSheet('', { focus: false });
                        }
                        if (isAdminUser() && sessionStorage.getItem(LIVE_VOICE_STORAGE_KEY) === '1') {
                            continuousVoiceActive = true;
                            scheduleContinuousResume(520);
                        }
                    } catch (_) {}
                }
            }
        }
    }

    function emergencyStop(reason = 'Đã dừng EduRepo Skydive (Esc × 2).') {
        clearPendingRun();
        clearTimeout(pendingResumeTimer);
        pendingResumeTimer = null;
        invalidatePlan();
        if (activeAbort) {
            activeAbort.abort();
        }
        pauseBtn.hidden = true;
        stopHudTimer();
        if (hudStepEl) hudStepEl.hidden = true;
        if (hudDotsEl) { hudDotsEl.hidden = true; hudDotsEl.replaceChildren(); }
        hudEl.classList.remove('is-paused');
        hudEl.style.setProperty('--skydive-progress', '0');
        pillBarEl?.classList.remove('is-listening', 'is-planning');
        if (planBtn) {
            planBtn.disabled = false;
            planBtn.classList.remove('is-loading');
        }
        hideVisualGuides();
        stopDictation();
        stopScreenShare(false);
        setPillStatus('');
        syncInputState();
        syncTriggerActiveState();
        showHudNotice(reason, 3200);
    }

    // Release active media/speech handles cleanly when leaving the page
    window.addEventListener('pagehide', () => {
        if (screenStream) stopScreenShare(false, { clearPreference: false });
        if (speechRec) {
            const current = speechRec;
            speechRec = null;
            try { current.stop(); } catch (_) {}
        }
        stopHudTimer();
    });

    // Global Esc x2 emergency stop + progressive single-Esc + Alt+K shortcut
    document.addEventListener('keydown', (event) => {
        if (event.key === 'Escape') {
            const now = Date.now();
            const hasActiveWork = isRunning || Boolean(screenStream) || pendingScreenRequest !== null
                || pendingResumeTimer !== null || Boolean(planRequest) || isDictating || inlineVoiceActive;
            if (hasActiveWork && now - lastEscAt <= 650) {
                event.preventDefault();
                emergencyStop('Đã dừng khẩn cấp EduRepo Skydive (Esc × 2).');
                lastEscAt = 0;
                return;
            }
            lastEscAt = now;
            if (planCard && !planCard.hidden) {
                hideVisualGuides();
                invalidatePlan();
                syncInputState();
                inputEl?.focus();
                return;
            }
            if (isDictating || inlineVoiceActive) {
                stopDictation();
                syncInputState();
                inputEl?.focus();
                return;
            }
            if (!backdrop.hidden) {
                closeSheet();
            }
            return;
        }
        if (event.altKey && !event.ctrlKey && !event.metaKey && String(event.key || '').toLowerCase() === 'k') {
            event.preventDefault();
            toggleSheet();
        }
    });

    // Keep Skydive floating pill open across EduRepo page transitions until the user explicitly closes it
    (function restorePersistentSkydive() {
        try {
            if (sessionStorage.getItem(KEEP_OPEN_STORAGE_KEY) === '1' && backdrop.hidden) {
                openSheet('', { focus: false });
            }
        } catch (_) {}
    })();

    // Resume cross-page Skydive run automatically on destination page
    (function resumePendingRun() {
        try {
            const saved = takePendingRun(sessionStorage, window.location.href);
            if (!saved) return;
            showHudNotice('Skydive đang tiếp tục kế hoạch trên trang mới…', 0);
            pendingResumeTimer = setTimeout(() => {
                pendingResumeTimer = null;
                executePlan(saved.plan, saved.nextIndex, saved.log);
            }, 420);
        } catch (_) {
            clearPendingRun();
        }
    })();

    // If Admin had Screen Vision enabled before a cross-page navigation, offer 1-click re-share
    (function offerScreenVisionResume() {
        try {
            if (!isAdminUser() || sessionStorage.getItem(VISION_WANTED_KEY) !== '1') return;
            if (reshareBtn) {
                reshareBtn.hidden = false;
                showHudNotice('Trang vừa chuyển — nhấn "Bật lại chia sẻ" để tiếp tục chia sẻ màn hình cho Skydive.', 9000);
            }
        } catch (_) {}
    })();

    return {
        openSheet,
        closeSheet,
        toggleSheet,
        resetPosition: resetPillPosition,
        startScreenShare,
        stopScreenShare,
        emergencyStop,
        getState() {
            return {
                open: !backdrop.hidden,
                mode: skydiveMode,
                running: isRunning,
                planning: Boolean(planRequest),
                dictating: isDictating || inlineVoiceActive,
                screenSharing: Boolean(screenStream),
                browserSessionActive,
                hasPlan: Boolean(activePlan),
                historyCount: commandHistory.length
            };
        },
        setMode: setSkydiveMode,
        registerHooks(nextHooks = {}) {
            const nextPriority = Number.isFinite(nextHooks.priority) ? nextHooks.priority : 1;
            if (nextPriority < hooks.priority) return;
            hooks.priority = nextPriority;
            if (typeof nextHooks.onAsk === 'function') hooks.onAsk = nextHooks.onAsk;
            if (typeof nextHooks.onVoice === 'function') hooks.onVoice = nextHooks.onVoice;
            if (typeof nextHooks.onVoiceStop === 'function') hooks.onVoiceStop = nextHooks.onVoiceStop;
            if (typeof nextHooks.onVoiceResume === 'function') hooks.onVoiceResume = nextHooks.onVoiceResume;
            if (typeof nextHooks.onAttachImage === 'function') hooks.onAttachImage = nextHooks.onAttachImage;
            if (typeof nextHooks.onInsertReport === 'function') hooks.onInsertReport = nextHooks.onInsertReport;
            if (typeof nextHooks.getCsrf === 'function') hooks.getCsrf = nextHooks.getCsrf;
            if (!voiceAutoResumeAttempted && typeof hooks.onVoice === 'function') {
                voiceAutoResumeAttempted = true;
                try {
                    if (isAdminUser() && sessionStorage.getItem(LIVE_VOICE_STORAGE_KEY) === '1' && !isRunning && pendingResumeTimer === null) {
                        continuousVoiceActive = true;
                        if (backdrop.hidden) openSheet('', { focus: false });
                        scheduleContinuousResume(550);
                    }
                } catch (_) {}
            }
        },
        createTriggerButton({ compact = false } = {}) {
            const btn = document.createElement('button');
            btn.type = 'button';
            btn.className = compact ? 'skydive-trigger-btn is-compact' : 'skydive-trigger-btn';
            btn.title = 'EduRepo Skydive — Thanh điều khiển nhanh & Xem màn hình (Alt+K)';
            btn.setAttribute('aria-label', 'Mở EduRepo Skydive Co-Pilot');
            btn.innerHTML = `<span class="skydive-dot" aria-hidden="true"></span><span>Skydive</span>`;
            btn.addEventListener('click', () => toggleSheet());
            return btn;
        }
    };
}

export function mountSkydiveCopilot(options = {}) {
    if (!singletonInstance) {
        singletonInstance = createSkydiveController();
    }
    singletonInstance.registerHooks(options);
    return singletonInstance;
}
