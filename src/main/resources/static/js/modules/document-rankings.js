/**
 * Module biểu đồ hình tròn thống kê và xếp hạng học liệu (Refined Airy Donut Charts).
 *
 * Đặc điểm UX/UI:
 * - Vòng tròn mảnh tinh tế (slim rounded-corner donut), khe thoáng trắng mềm mại, dải màu chuyển sắc êm dịu.
 * - Nội suy góc mượt 60/120fps (easeOutQuart) khi tải và khi chuyển đổi Ngày/Tuần/Tháng/Năm/Tất cả.
 * - Lướt chuột qua các lát cắt liền mạch không nháy (hover grace bridge), tách lát nhẹ 3px và tooltip trượt êm trên GPU.
 */

const INTEGER_FORMATTER = new Intl.NumberFormat("vi-VN");
const PERCENT_FORMATTER = new Intl.NumberFormat("vi-VN", {
    minimumFractionDigits: 1,
    maximumFractionDigits: 1
});
const RATING_FORMATTER = new Intl.NumberFormat("vi-VN", {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2
});

const PIE_CX = 110;
const PIE_CY = 110;
const PIE_OUTER_R = 92;
const PIE_INNER_R = 57;
const START_ANGLE = -Math.PI / 2;

const PIE_PALETTES = {
    VIEWS: [
        "#2563eb", "#0d9488", "#f59e0b", "#7c3aed", "#e11d48",
        "#0891b2", "#16a34a", "#ea580c", "#4f46e5", "#db2777",
        "#0284c7", "#059669", "#d97706", "#9333ea", "#dc2626",
        "#0e7490", "#65a30d", "#c2410c", "#4338ca", "#be185d"
    ],
    DOWNLOADS: [
        "#059669", "#2563eb", "#f59e0b", "#e11d48", "#7c3aed",
        "#0891b2", "#ea580c", "#4f46e5", "#db2777", "#65a30d",
        "#0d9488", "#0284c7", "#d97706", "#dc2626", "#9333ea",
        "#0e7490", "#16a34a", "#c2410c", "#4338ca", "#be185d"
    ],
    RATINGS: [
        "#f59e0b", "#2563eb", "#059669", "#7c3aed", "#e11d48",
        "#0891b2", "#ea580c", "#16a34a", "#4f46e5", "#db2777",
        "#d97706", "#0284c7", "#0d9488", "#9333ea", "#dc2626",
        "#0e7490", "#65a30d", "#c2410c", "#4338ca", "#be185d"
    ]
};

function easeOutQuart(t) {
    return 1 - Math.pow(1 - t, 4);
}

function prefersReducedMotion() {
    try {
        return Boolean(globalThis.window?.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches);
    } catch {
        return false;
    }
}

export function computeAxisMax(type, items) {
    if (type === "RATINGS") {
        return 5;
    }
    const maxVal = items.reduce((acc, item) => Math.max(acc, Number(item.value) || 0), 0);
    if (maxVal <= 4) {
        return 4;
    }
    const magnitude = Math.pow(10, Math.floor(Math.log10(maxVal)));
    const normalized = maxVal / magnitude;
    let stepMultiplier = 10;
    if (normalized <= 1.2) stepMultiplier = 1.2;
    else if (normalized <= 2) stepMultiplier = 2;
    else if (normalized <= 4) stepMultiplier = 4;
    else if (normalized <= 5) stepMultiplier = 5;
    else if (normalized <= 8) stepMultiplier = 8;
    return Math.ceil((stepMultiplier * magnitude) / 4) * 4;
}

export function buildAxisTicks(type, axisMax) {
    if (type === "RATINGS") {
        return ["0", "1", "2", "3", "4", "5"];
    }
    return [0, 0.25, 0.5, 0.75, 1].map((ratio) =>
        INTEGER_FORMATTER.format(Math.round(axisMax * ratio))
    );
}

export function formatEndOfBarValue(type, item) {
    if (type === "RATINGS") {
        const avg = Number(item.averageRating ?? item.value ?? 0);
        const count = Number(item.reviewCount ?? 0);
        return `${RATING_FORMATTER.format(avg)} / 5 · ${INTEGER_FORMATTER.format(count)} đánh giá`;
    }
    return INTEGER_FORMATTER.format(Math.round(Number(item.value) || 0));
}

export function formatTooltipMetric(type, item, sharePercent) {
    const shareSuffix = Number.isFinite(sharePercent)
        ? ` · Tỷ trọng: ${PERCENT_FORMATTER.format(sharePercent)}%`
        : "";
    if (type === "VIEWS") {
        const views = Number(item.viewCount ?? item.value ?? 0);
        return `Tổng lượt xem: ${INTEGER_FORMATTER.format(views)} lượt${shareSuffix}`;
    }
    if (type === "DOWNLOADS") {
        const downloads = Number(item.downloadCount ?? item.value ?? 0);
        return `Lượt tải thành công: ${INTEGER_FORMATTER.format(downloads)} lượt${shareSuffix}`;
    }
    const avg = Number(item.averageRating ?? item.value ?? 0);
    const reviews = Number(item.reviewCount ?? 0);
    return `Điểm trung bình: ${RATING_FORMATTER.format(avg)} / 5,00 sao (${INTEGER_FORMATTER.format(reviews)} đánh giá)`;
}

export function orderRankingItems(type, items) {
    if (!Array.isArray(items)) return [];
    const score = (item) => {
        const raw = type === "RATINGS" ? item.averageRating ?? item.value
            : type === "DOWNLOADS" ? item.downloadCount ?? item.value
            : item.viewCount ?? item.value;
        const value = Number(raw);
        return Number.isFinite(value) ? value : 0;
    };
    return [...items]
        .sort((a, b) => score(b) - score(a)
            || (type === "RATINGS" ? (Number(b.reviewCount) || 0) - (Number(a.reviewCount) || 0) : 0))
        .map((item, index) => ({ ...item, rank: index + 1 }));
}

export function orderDownloadComparison(items) {
    if (!Array.isArray(items)) return [];
    return [...items]
        .sort((a, b) => (Number(b.currentCount) || 0) - (Number(a.currentCount) || 0)
            || (Number(b.previousCount) || 0) - (Number(a.previousCount) || 0))
        .map((item, index) => ({ ...item, rank: index + 1 }));
}

function polarToCartesian(cx, cy, radius, angleInRadians) {
    return {
        x: cx + radius * Math.cos(angleInRadians),
        y: cy + radius * Math.sin(angleInRadians)
    };
}

function describeSharpSector(cx, cy, outerR, innerR, a0, a1) {
    const sweep = Math.max(0, a1 - a0);
    if (sweep <= 0.0004) {
        return "";
    }
    const largeArc = sweep > Math.PI ? 1 : 0;
    const outerStart = polarToCartesian(cx, cy, outerR, a0);
    const outerEnd = polarToCartesian(cx, cy, outerR, a1);
    const innerEnd = polarToCartesian(cx, cy, innerR, a1);
    const innerStart = polarToCartesian(cx, cy, innerR, a0);

    return [
        `M ${outerStart.x.toFixed(3)} ${outerStart.y.toFixed(3)}`,
        `A ${outerR} ${outerR} 0 ${largeArc} 1 ${outerEnd.x.toFixed(3)} ${outerEnd.y.toFixed(3)}`,
        `L ${innerEnd.x.toFixed(3)} ${innerEnd.y.toFixed(3)}`,
        `A ${innerR} ${innerR} 0 ${largeArc} 0 ${innerStart.x.toFixed(3)} ${innerStart.y.toFixed(3)}`,
        "Z"
    ].join(" ");
}

export function describeDonutSector(
    cx,
    cy,
    outerR,
    innerR,
    startAngle,
    endAngle,
    sliceCount = 1
) {
    const rawSweep = Math.max(0, endAngle - startAngle);
    if (rawSweep <= 0.0005) {
        return "";
    }
    if (sliceCount <= 1 && rawSweep >= Math.PI * 2 - 0.0005) {
        const midAngle = startAngle + Math.PI;
        return [
            describeSharpSector(cx, cy, outerR, innerR, startAngle, midAngle - 0.0001),
            describeSharpSector(cx, cy, outerR, innerR, midAngle - 0.0001, endAngle)
        ].join(" ");
    }

    const targetPad = sliceCount >= 15 ? 0.014 : sliceCount >= 10 ? 0.024 : 0.045;
    const basePad = sliceCount > 1 ? Math.min(targetPad, (Math.PI * 0.28) / sliceCount) : 0;
    const effectivePad = Math.min(basePad, rawSweep * 0.22);
    const a0 = startAngle + effectivePad * 0.5;
    const a1 = endAngle - effectivePad * 0.5;
    return describeSharpSector(cx, cy, outerR, innerR, a0, a1);
}

export function buildPieSlices(type, items) {
    const palette = PIE_PALETTES[type] || PIE_PALETTES.VIEWS;
    const weights = items.map((item) => {
        if (type === "RATINGS") {
            return Math.max(0, Number(item.reviewCount ?? 0));
        }
        return Math.max(0, Number(item.value) || 0);
    });
    const totalWeight = weights.reduce((sum, w) => sum + w, 0) || 1;
    const rawTotal = items.reduce((sum, item) => sum + (Number(item.value) || 0), 0);
    const sliceCount = items.length;

    let currentAngle = START_ANGLE;

    return items.map((item, idx) => {
        const ratio = weights[idx] / totalWeight;
        const sweep = ratio * Math.PI * 2;
        const startAngle = currentAngle;
        const endAngle = currentAngle + sweep;
        const midAngle = (startAngle + endAngle) / 2;
        currentAngle = endAngle;

        const sharePercent = type === "RATINGS"
            ? ratio * 100
            : (rawTotal > 0 ? ((Number(item.value) || 0) / rawTotal) * 100 : ratio * 100);

        const pullDistance = sliceCount > 1 ? 3 : 0;
        const pullX = Math.cos(midAngle) * pullDistance;
        const pullY = Math.sin(midAngle) * pullDistance;

        return {
            index: idx,
            item,
            color: palette[idx % palette.length],
            startAngle,
            endAngle,
            midAngle,
            pullX,
            pullY,
            sharePercent,
            pathData: describeDonutSector(PIE_CX, PIE_CY, PIE_OUTER_R, PIE_INNER_R, startAngle, endAngle, sliceCount)
        };
    });
}

function buildCenterSummary(type, items) {
    if (type === "VIEWS") {
        const sum = items.reduce((acc, it) => acc + (Number(it.viewCount ?? it.value) || 0), 0);
        return { numericValue: sum, isRating: false, value: INTEGER_FORMATTER.format(sum), label: `lượt xem · Top ${items.length}` };
    }
    if (type === "DOWNLOADS") {
        const sum = items.reduce((acc, it) => acc + (Number(it.downloadCount ?? it.value) || 0), 0);
        return { numericValue: sum, isRating: false, value: INTEGER_FORMATTER.format(sum), label: `lượt tải · Top ${items.length}` };
    }
    const topAvg = items.length > 0 ? Number(items[0].averageRating ?? items[0].value ?? 0) : 0;
    return {
        numericValue: topAvg,
        isRating: true,
        value: `${RATING_FORMATTER.format(topAvg)}★`,
        label: `cao nhất · ${items.length} mục`
    };
}

function formatAnimatedCenterNumber(numericVal, isRating) {
    if (isRating) {
        return `${RATING_FORMATTER.format(Math.max(0, numericVal))}★`;
    }
    return INTEGER_FORMATTER.format(Math.max(0, Math.round(numericVal)));
}

function createSkeletonMarkup() {
    return `
        <div class="ranking-pie-skeleton" data-ranking-skeleton>
            <div class="ranking-pie-skeleton-ring"></div>
            <div class="ranking-skeleton-list">
                <div class="ranking-skeleton-row"><span class="sk-dot"></span><span class="sk-bar w-90"></span></div>
                <div class="ranking-skeleton-row"><span class="sk-dot"></span><span class="sk-bar w-75"></span></div>
                <div class="ranking-skeleton-row"><span class="sk-dot"></span><span class="sk-bar w-60"></span></div>
            </div>
        </div>
    `;
}

function escapeHtml(text) {
    return String(text ?? "")
        .replace(/&/g, "&amp;")
        .replace(/</g, "&lt;")
        .replace(/>/g, "&gt;")
        .replace(/"/g, "&quot;")
        .replace(/'/g, "&#39;");
}

function resolveDetailUrl(detailBaseUrl, item) {
    if (item.detailUrl && item.detailUrl.startsWith("/")) {
        const normalizedBase = detailBaseUrl.endsWith("/")
            ? detailBaseUrl.slice(0, -1)
            : detailBaseUrl;
        if (normalizedBase && normalizedBase !== "/repository" && item.detailUrl.startsWith("/repository/")) {
            return normalizedBase + item.detailUrl.substring("/repository".length);
        }
        return item.detailUrl;
    }
    return `${detailBaseUrl.replace(/\/$/, "")}/${encodeURIComponent(item.documentId)}`;
}

export function initDocumentRankings(root = document) {
    const sections = root.querySelectorAll("[data-document-rankings]");
    const controllers = [];

    sections.forEach((section) => {
        if (section.dataset.rankingsInitialized === "true") {
            return;
        }
        section.dataset.rankingsInitialized = "true";

        const apiUrl = section.dataset.apiUrl || "/api/rankings/documents";
        const detailBaseUrl = section.dataset.detailBaseUrl || "/repository";
        const defaultMinReviews = Math.max(1, Number.parseInt(section.dataset.defaultMinReviews || "10", 10) || 10);
        const tooltip = section.querySelector("[data-ranking-tooltip]");
        const globalPeriodSelect = section.querySelector("[data-ranking-global-period]");
        const globalDates = section.querySelector("[data-ranking-global-dates]");
        const globalFrom = section.querySelector("[data-ranking-global-from]");
        const globalTo = section.querySelector("[data-ranking-global-to]");
        const globalFromTime = section.querySelector("[data-ranking-global-from-time]");
        const globalToTime = section.querySelector("[data-ranking-global-to-time]");
        const detailDialog = section.querySelector("[data-ranking-dialog]");

        const todayIso = () => {
            const now = new Date();
            const pad = (n) => String(n).padStart(2, "0");
            return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
        };
        const ensureDefaultDates = (fromEl, toEl) => {
            if (!fromEl || !toEl) return;
            const today = todayIso();
            if (!fromEl.value) fromEl.value = today;
            if (!toEl.value) toEl.value = today;
        };
        const sectionControllers = [];
        let cachedTooltipRect = { width: 260, height: 110 };

        function hideTooltip() {
            if (!tooltip) return;
            tooltip.classList?.remove?.("is-visible");
            tooltip.hidden = true;
            tooltip.innerHTML = "";
        }

        function showTooltip(anchorElement, payload, pointerEvent) {
            if (!tooltip) return;
            const { type, periodLabel, item, sharePercent } = payload;
            const coverUrl = `${detailBaseUrl.replace(/\/$/, "")}/${encodeURIComponent(item.documentId)}/cover`;
            tooltip.innerHTML = `
                <span class="ranking-tooltip-preview">
                    <img class="ranking-tooltip-cover document-cover-image" src="${escapeHtml(coverUrl)}" alt="" loading="eager" decoding="async">
                    <span class="ranking-tooltip-content">
                        <span class="ranking-tooltip-title">#${escapeHtml(item.rank)} · ${escapeHtml(item.title)}</span>
                        <span class="ranking-tooltip-meta">${escapeHtml(item.categoryName || "Chưa phân loại")} · ${escapeHtml(item.authorName || "Chưa cập nhật tác giả")}</span>
                        <span class="ranking-tooltip-meta">Kỳ thống kê: ${escapeHtml(periodLabel || "Toàn bộ thời gian")}</span>
                        <span class="ranking-tooltip-metric">${escapeHtml(formatTooltipMetric(type, item, sharePercent))}</span>
                    </span>
                </span>
                <span class="ranking-tooltip-hint">Nhấn để mở trang chi tiết tài liệu</span>
            `;
            tooltip.hidden = false;
            const measured = tooltip.getBoundingClientRect();
            cachedTooltipRect = {
                width: measured.width || 260,
                height: measured.height || 110
            };
            positionTooltip(anchorElement, pointerEvent);
            tooltip.classList?.add?.("is-visible");
        }

        function positionTooltip(anchor, pointerEvent) {
            if (!tooltip || tooltip.hidden) return;
            const margin = 12;
            let left;
            let top;
            const anchorRect = anchor.getBoundingClientRect();
            if (pointerEvent && Number.isFinite(pointerEvent.clientX) && Number.isFinite(pointerEvent.clientY)) {
                left = pointerEvent.clientX + 16;
                top = pointerEvent.clientY + 16;
            } else {
                left = anchorRect.left + 12;
                top = anchorRect.bottom + 8;
            }
            const win = globalThis.window;
            const viewportWidth = win?.innerWidth || 1280;
            const viewportHeight = win?.innerHeight || 800;
            if (left + cachedTooltipRect.width + margin > viewportWidth) {
                left = Math.max(margin, viewportWidth - cachedTooltipRect.width - margin);
            }
            if (top + cachedTooltipRect.height + margin > viewportHeight) {
                top = Math.max(margin, top - cachedTooltipRect.height - 28);
            }
            top = Math.max(margin, Math.min(top, viewportHeight - cachedTooltipRect.height - margin));
            const x = Math.round(left);
            const y = Math.round(top);
            tooltip.style.left = "0px";
            tooltip.style.top = "0px";
            tooltip.style.setProperty("--tt-x", `${x}px`);
            tooltip.style.setProperty("--tt-y", `${y}px`);
        }

        section.querySelectorAll("[data-ranking-card]").forEach((card) => {
            const type = card.dataset.rankingType;
            const body = card.querySelector("[data-ranking-body]");
            const periodButtons = [...card.querySelectorAll("[data-ranking-period]")];
            const periodSelect = card.querySelector("[data-ranking-period-select]");
            const localDates = card.querySelector("[data-ranking-local-dates]");
            const localFrom = card.querySelector("[data-ranking-local-from]");
            const localTo = card.querySelector("[data-ranking-local-to]");
            const localFromTime = card.querySelector("[data-ranking-local-from-time]");
            const localToTime = card.querySelector("[data-ranking-local-to-time]");
            const compareSelect = card.querySelector("[data-ranking-compare-select]");
            const limitSelect = card.querySelector("[data-ranking-limit]");
            const minReviewsInput = card.querySelector("[data-ranking-min-reviews]");
            const scopeLabel = card.querySelector("[data-ranking-filter-scope]");
            const viewToggle = card.querySelector("[data-ranking-view-toggle]");
            const refreshButton = card.querySelector("[data-ranking-refresh]");
            const expandButton = card.querySelector("[data-ranking-expand]");

            const state = {
                type,
                period: periodSelect && periodSelect.value !== "GLOBAL"
                    ? periodSelect.value
                    : globalPeriodSelect?.value || periodButtons.find((btn) => btn.classList.contains("is-active"))?.dataset.rankingPeriod || "ALL",
                periodOverride: periodSelect?.value || "GLOBAL",
                comparePeriod: compareSelect?.value || "NONE",
                limit: Number.parseInt(limitSelect?.value || "5", 10) || 5,
                view: "chart",
                lastData: null,
                rawData: null,
                minReviews: minReviewsInput
                    ? Math.max(1, Number.parseInt(minReviewsInput.value, 10) || defaultMinReviews)
                    : defaultMinReviews,
                abortController: null,
                requestSeq: 0,
                hasRenderedChart: false,
                minReviewsDebounce: null,
                leaveTimer: null,
                animFrameId: null,
                previousAngles: [],
                previousCenterValue: 0,
                isHoveringSlice: false
            };

            function cancelActiveAnimation() {
                clearTimeout(state.leaveTimer);
                if (state.animFrameId !== null && typeof globalThis.window?.cancelAnimationFrame === "function") {
                    globalThis.window.cancelAnimationFrame(state.animFrameId);
                }
                state.animFrameId = null;
            }

            function renderEmptyState(data) {
                cancelActiveAnimation();
                state.hasRenderedChart = false;
                state.previousAngles = [];
                state.previousCenterValue = 0;
                const emptyText = type === "RATINGS"
                    ? `Chưa có tài liệu công khai nào đạt tối thiểu ${escapeHtml(data.minReviews ?? state.minReviews)} lượt đánh giá trong khoảng thời gian này.`
                    : "Chưa có dữ liệu tương tác trong khoảng thời gian đã chọn.";
                body.innerHTML = `
                    <div class="ranking-state-box ranking-fade-in" data-ranking-empty>
                        <p class="ranking-state-title">Chưa có dữ liệu xếp hạng</p>
                        <p class="ranking-state-desc">${emptyText}</p>
                    </div>
                `;
            }

            function renderErrorState(message) {
                cancelActiveAnimation();
                state.lastData = null;
                state.hasRenderedChart = false;
                state.previousAngles = [];
                body.innerHTML = `
                    <div class="ranking-state-box ranking-fade-in" data-ranking-error>
                        <p class="ranking-state-title">Không thể tải biểu đồ</p>
                        <p class="ranking-state-desc">${escapeHtml(message || "Đã xảy ra lỗi kết nối khi tải thống kê.")}</p>
                        <button type="button" class="ranking-retry-btn" data-ranking-retry>Thử lại</button>
                    </div>
                `;
                body.querySelector("[data-ranking-retry]")?.addEventListener("click", () => {
                    void loadChart(true);
                });
            }

            function tableMarkup(data) {
                const items = Array.isArray(data.items) ? data.items : [];
                const heading = type === "RATINGS" ? "Điểm / 5 · Đánh giá" : type === "VIEWS" ? "Lượt xem" : "Lượt tải";
                return `<div class="ranking-data-table-wrap"><table class="ranking-data-table">
                    <thead><tr><th scope="col">#</th><th scope="col">Tài liệu</th><th scope="col">Tác giả / Danh mục</th><th scope="col" class="ranking-number">${heading}</th></tr></thead>
                    <tbody>${items.map((item) => `<tr>
                        <td>${escapeHtml(item.rank)}</td>
                        <td><a href="${escapeHtml(resolveDetailUrl(detailBaseUrl, item))}">${escapeHtml(item.title)}</a></td>
                        <td>${escapeHtml(item.authorName || "Chưa cập nhật tác giả")}<br><small>${escapeHtml(item.categoryName || "Chưa phân loại")}</small></td>
                        <td class="ranking-number">${escapeHtml(formatEndOfBarValue(type, item))}</td>
                    </tr>`).join("")}</tbody></table></div>`;
            }

            function expandedPieMarkup(data) {
                const items = Array.isArray(data.items) ? data.items : [];
                const slices = buildPieSlices(type, items);
                const center = buildCenterSummary(type, items);
                return `<div class="ranking-pie-stage ranking-pie-stage-expanded">
                    <div class="ranking-pie-figure">
                        <svg class="ranking-pie-svg" viewBox="0 0 220 220" role="img" aria-label="Biểu đồ tròn xếp hạng học liệu">
                            ${slices.map((slice) => `<a href="${escapeHtml(resolveDetailUrl(detailBaseUrl, slice.item))}" aria-label="${escapeHtml(`Hạng ${slice.item.rank}: ${slice.item.title}. ${formatTooltipMetric(type, slice.item, slice.sharePercent)}`)}">
                                <path class="ranking-pie-slice" d="${slice.pathData}" fill="${escapeHtml(slice.color)}"></path>
                            </a>`).join("")}
                        </svg>
                        <div class="ranking-pie-center" aria-hidden="true"><strong class="ranking-pie-center-value">${escapeHtml(center.value)}</strong><span class="ranking-pie-center-label">${escapeHtml(center.label)}</span></div>
                    </div>
                </div>`;
            }

            function chartMarkup(data) {
                const items = Array.isArray(data.items) ? data.items : [];
                const axisMax = computeAxisMax(type, items);
                const unit = type === "RATINGS" ? "Điểm trung bình / 5" : type === "VIEWS" ? "Lượt xem" : "Lượt tải";
                const rows = items.map((item) => {
                    const value = type === "RATINGS" ? Number(item.averageRating ?? item.value ?? 0) : Number(item.value ?? 0);
                    const width = Math.max(0, Math.min(100, value / axisMax * 100));
                    const metric = formatTooltipMetric(type, item);
                    const displayValue = type === "RATINGS"
                        ? `${RATING_FORMATTER.format(value)} <small>/ 5 · ${INTEGER_FORMATTER.format(Number(item.reviewCount ?? 0))} đánh giá</small>`
                        : `${INTEGER_FORMATTER.format(value)} <small>${type === "VIEWS" ? "lượt xem" : "lượt tải"}</small>`;
                    return `<a class="ranking-horizontal-row" data-ranking-item data-document-id="${escapeHtml(item.documentId)}"
                               href="${escapeHtml(resolveDetailUrl(detailBaseUrl, item))}"
                               aria-label="${escapeHtml(`Hạng ${item.rank}: ${item.title}. ${metric}`)}">
                        <span class="ranking-horizontal-heading">
                            <span class="ranking-horizontal-title"><small>#${escapeHtml(item.rank)}</small>${escapeHtml(item.title)}</span>
                            <span class="ranking-horizontal-value"><strong>${displayValue}</strong></span>
                        </span>
                        <svg class="ranking-horizontal-track" viewBox="0 0 100 18" preserveAspectRatio="none" aria-hidden="true">
                            <rect class="ranking-track-base" x="0" y="0" width="100" height="18" rx="4"/>
                            <rect class="ranking-track-fill" x="0" y="0" width="${width.toFixed(3)}" height="18" rx="4"/>
                        </svg>
                    </a>`;
                }).join("");
                const mid = type === "RATINGS" ? "2,5" : INTEGER_FORMATTER.format(axisMax / 2);
                const max = type === "RATINGS" ? "5" : INTEGER_FORMATTER.format(axisMax);
                return `<div class="ranking-horizontal-chart" role="group" aria-label="${escapeHtml(`Biểu đồ ${unit.toLowerCase()}`)}">${rows}</div>
                    <div class="ranking-horizontal-axis" aria-label="Trục ${escapeHtml(unit.toLowerCase())}"><span>0</span><span>${escapeHtml(mid)}</span><span>${escapeHtml(max)} ${escapeHtml(unit)}</span></div>`;
            }

            function renderHorizontalChart(data) {
                cancelActiveAnimation();
                state.lastData = data;
                const items = Array.isArray(data.items) ? data.items : [];
                if (items.length === 0) {
                    renderEmptyState(data);
                    return;
                }
                body.innerHTML = `<div class="ranking-plot-summary" data-ranking-summary>
                    <span>${escapeHtml(INTEGER_FORMATTER.format(items.length))} tài liệu</span>
                    <span>${escapeHtml(data.periodLabel || "Toàn bộ thời gian")}</span>
                </div>${state.view === "table" ? tableMarkup(data) : chartMarkup(data)}`;
                state.hasRenderedChart = true;
                if (state.view === "chart") {
                    body.querySelectorAll("[data-ranking-item]").forEach((row, index) => {
                        const payload = () => ({ type, periodLabel: data.periodLabel, item: items[index] });
                        row.addEventListener("pointerenter", (event) => showTooltip(row, payload(), event));
                        row.addEventListener("pointerleave", hideTooltip);
                        row.addEventListener("focus", () => showTooltip(row, payload(), null));
                        row.addEventListener("blur", hideTooltip);
                    });
                }
            }

            function renderPieChart(data) {
                cancelActiveAnimation();
                state.lastData = data;
                const items = Array.isArray(data.items) ? data.items : [];
                const totalWeight = items.reduce((sum, item) => sum + Math.max(0, Number(type === "RATINGS" ? item.reviewCount : item.value) || 0), 0);
                if (items.length === 0 || totalWeight === 0) {
                    renderEmptyState(data);
                    return;
                }

                const slices = buildPieSlices(type, items);
                const sliceCount = slices.length;
                const centerSummary = buildCenterSummary(type, items);
                const totalValue = items.reduce((sum, item) => sum + Math.max(0, Number(item.value) || 0), 0);
                const highestValue = Math.max(0, Number(items[0]?.value) || 0);
                const lowestValue = Math.max(0, Number(items[items.length - 1]?.value) || 0);
                const leadRatio = items.length > 1 && Number(items[1]?.value) > 0
                    ? `${PERCENT_FORMATTER.format(highestValue / Number(items[1].value))} lần` : "—";
                const pieInsightsHtml = `<div class="ranking-pie-insights" data-pie-insights>
                    <div class="ranking-insight"><span>Hạng #1 chiếm</span><strong>${escapeHtml(PERCENT_FORMATTER.format(slices[0]?.sharePercent || 0))}%</strong><small>tổng lượt xem của Top ${items.length}</small></div>
                    <div class="ranking-insight"><span>Top ${Math.min(items.length, 2)} chiếm</span><strong>${escapeHtml(PERCENT_FORMATTER.format((slices[0]?.sharePercent || 0) + (slices[1]?.sharePercent || 0)))}%</strong><small>tỷ trọng cộng lại</small></div>
                    <div class="ranking-insight"><span>Hạng #1 so với #2</span><strong>${escapeHtml(leadRatio)}</strong><small>theo lượt xem</small></div>
                </div>`;
                const pieBreakdownHtml = `<div class="ranking-pie-breakdown" data-pie-breakdown role="list" aria-label="Chi tiết tỷ trọng lượt xem theo tài liệu">
                    ${slices.map((slice, idx) => {
                        const { item } = slice;
                        const href = resolveDetailUrl(detailBaseUrl, item);
                        const viewsVal = INTEGER_FORMATTER.format(Math.round(Number(item.viewCount ?? item.value ?? 0)));
                        const shareText = `${PERCENT_FORMATTER.format(slice.sharePercent)}%`;
                        const barWidth = Math.max(6, Math.min(100, slice.sharePercent)).toFixed(1);
                        return `<a class="ranking-pie-breakdown-row" role="listitem"
                            href="${escapeHtml(href)}"
                            data-pie-breakdown-row
                            data-slice-index="${slice.index}"
                            data-rank="${escapeHtml(item.rank)}"
                            style="--slice-color: ${escapeHtml(slice.color)}; --row-delay: ${Math.min(idx * 35, 220)}ms;">
                            <span class="ranking-pie-breakdown-head">
                                <span class="ranking-pie-breakdown-left">
                                    <span class="ranking-pie-swatch" style="background: ${escapeHtml(slice.color)};"></span>
                                    <span class="ranking-col-rank" data-rank="${escapeHtml(item.rank)}">#${escapeHtml(item.rank)}</span>
                                    <span class="ranking-pie-breakdown-title">${escapeHtml(item.title)}</span>
                                </span>
                                <span class="ranking-pie-breakdown-metric">
                                    <strong>${escapeHtml(viewsVal)}</strong>
                                    <small>${escapeHtml(shareText)}</small>
                                </span>
                            </span>
                            <span class="ranking-pie-breakdown-track" aria-hidden="true">
                                <span class="ranking-pie-breakdown-fill" style="width: ${barWidth}%; background: ${escapeHtml(slice.color)};"></span>
                            </span>
                        </a>`;
                    }).join("")}
                </div>`;
                const canAnimate = typeof globalThis.window?.requestAnimationFrame === "function"
                    && typeof globalThis.performance?.now === "function"
                    && !prefersReducedMotion();

                const prevAngles = state.previousAngles;
                const hadPrev = prevAngles.length > 0;
                const fromAngles = slices.map((slice, idx) => {
                    if (!canAnimate) {
                        return { startAngle: slice.startAngle, endAngle: slice.endAngle };
                    }
                    if (hadPrev) {
                        if (idx < prevAngles.length) {
                            return prevAngles[idx];
                        }
                        const tailAngle = prevAngles[prevAngles.length - 1].endAngle;
                        return { startAngle: tailAngle, endAngle: tailAngle };
                    }
                    return { startAngle: START_ANGLE, endAngle: START_ANGLE };
                });

                const svgPathsHtml = slices.map((slice, idx) => {
                    const { item } = slice;
                    const docIdKey = String(item.documentId);
                    const href = resolveDetailUrl(detailBaseUrl, item);
                    const initialD = canAnimate
                        ? describeDonutSector(PIE_CX, PIE_CY, PIE_OUTER_R, PIE_INNER_R, fromAngles[idx].startAngle, fromAngles[idx].endAngle, sliceCount)
                        : slice.pathData;
                    const ariaLabel = `Hạng ${item.rank}: ${item.title} — ${formatTooltipMetric(type, item, slice.sharePercent)}`;
                    return `
                        <a href="${escapeHtml(href)}"
                           class="ranking-pie-slice-link"
                           data-pie-slice
                           data-ranking-item
                           data-slice-index="${slice.index}"
                           data-document-id="${escapeHtml(docIdKey)}"
                           style="--pull-x: ${slice.pullX.toFixed(2)}px; --pull-y: ${slice.pullY.toFixed(2)}px;"
                           aria-label="${escapeHtml(ariaLabel)}">
                            <path class="ranking-pie-slice"
                                  data-pie-path
                                  d="${initialD}"
                                  fill="${escapeHtml(slice.color)}"></path>
                        </a>
                    `;
                }).join("");
                const existingSvg = type === "VIEWS" && canAnimate ? body.querySelector?.("[data-pie-svg]") : null;
                const existingSlices = existingSvg ? [...existingSvg.querySelectorAll("[data-pie-slice]")] : [];
                const existingSummarySpans = existingSvg ? [...(body.querySelector?.("[data-ranking-summary]")?.querySelectorAll("span") || [])] : [];

                if (type === "DOWNLOADS" || type === "RATINGS") {
                    const axisMax = computeAxisMax(type, items);
                    const ticks = buildAxisTicks(type, axisMax).reverse();
                    const columnsHtml = slices.map((slice, idx) => {
                        const { item } = slice;
                        const docIdKey = String(item.documentId);
                        const href = resolveDetailUrl(detailBaseUrl, item);
                        const val = type === "RATINGS"
                            ? Number(item.averageRating ?? item.value ?? 0)
                            : Number(item.value ?? 0);
                        const heightPct = Math.max(0, Math.min(100, (val / Math.max(1, axisMax)) * 100));
                        const ariaLabel = `Hạng ${item.rank}: ${item.title} — ${formatTooltipMetric(type, item, slice.sharePercent)}`;
                        return `
                            <a class="ranking-col-item"
                               href="${escapeHtml(href)}"
                               data-ranking-item
                               data-rank="${escapeHtml(item.rank)}"
                               data-slice-index="${slice.index}"
                               data-document-id="${escapeHtml(docIdKey)}"
                               style="--col-color: ${escapeHtml(slice.color)}; --col-delay: ${Math.min(idx * 45, 260)}ms;"
                               aria-label="${escapeHtml(ariaLabel)}">
                                <span class="ranking-col-track">
                                    <span class="ranking-col-bar" ${val > 0 ? "data-positive" : ""} style="height: ${heightPct.toFixed(1)}%;">
                                        <span class="ranking-col-value">${escapeHtml(type === "RATINGS" ? RATING_FORMATTER.format(val) : INTEGER_FORMATTER.format(val))}</span>
                                    </span>
                                </span>
                                <span class="ranking-col-caption">
                                    <span class="ranking-col-rank" data-rank="${escapeHtml(item.rank)}">#${escapeHtml(item.rank)}</span>
                                    <span class="ranking-col-name">${escapeHtml(item.title)}</span>
                                    ${type === "RATINGS" ? `<span class="ranking-col-review-count">${escapeHtml(INTEGER_FORMATTER.format(item.reviewCount ?? 0))} đánh giá</span>` : ""}
                                </span>
                            </a>
                        `;
                    }).join("");

                    body.innerHTML = `
                        <div class="ranking-plot-summary" data-ranking-summary>
                            <span>${escapeHtml(INTEGER_FORMATTER.format(items.length))} tài liệu</span>
                            <span>${escapeHtml(data.periodLabel || "Toàn bộ thời gian")}</span>
                        </div>
                        <div class="ranking-column-stage${type === "RATINGS" ? " ranking-rating-columns" : ""}" data-ranking-plot role="group" aria-label="${type === "RATINGS" ? "Điểm đánh giá trung bình của tài liệu trên thang 5 sao" : "Lượt tải theo từng tài liệu"}">
                            <div class="ranking-column-gridlines" aria-hidden="true">
                                ${ticks.map((tick) => `<span class="ranking-column-gridline"><small>${escapeHtml(tick)}</small></span>`).join("")}
                            </div>
                            <div class="ranking-column-bars" style="--col-count: ${items.length}; --chart-min-width: ${items.length * 96}px;">
                                ${columnsHtml}
                            </div>
                        </div>
                        ${type === "DOWNLOADS" ? `<div class="ranking-column-insights" aria-label="Tóm tắt biểu đồ lượt tải">
                            <span><strong>${escapeHtml(INTEGER_FORMATTER.format(totalValue))}</strong> tổng lượt tải trong Top ${items.length}</span>
                            <span><strong>${escapeHtml(INTEGER_FORMATTER.format(highestValue))}</strong> lượt tải của hạng #1</span>
                            <span><strong>${escapeHtml(INTEGER_FORMATTER.format(lowestValue))}</strong> lượt tải của hạng cuối</span>
                        </div>${items.some((item) => Number(item.value) > 0 && Number(item.value) / axisMax < .025)
                            ? `<p class="ranking-small-value-note">Cột có ít lượt tải được hiển thị cao tối thiểu 6px để dễ nhìn; số trên cột là giá trị thực.</p>` : ""}`
                            : `<p class="ranking-rating-note">Điểm trung bình / 5 sao · Số đánh giá ghi dưới mỗi cột</p>`}
                    `;
                } else if (type === "RATINGS") {
                    const maxReviews = Math.max(1, ...items.map((item) => Number(item.reviewCount) || 0));
                    const lollipopsHtml = slices.map((slice, idx) => {
                        const { item } = slice;
                        const docIdKey = String(item.documentId);
                        const href = resolveDetailUrl(detailBaseUrl, item);
                        const rating = Math.max(0, Math.min(5, Number(item.averageRating ?? item.value ?? 0)));
                        const widthPct = (rating / 5) * 100;
                        const reviewCount = Number(item.reviewCount ?? 0);
                        const ariaLabel = `Hạng ${item.rank}: ${item.title} — ${formatTooltipMetric(type, item, slice.sharePercent)}`;
                        return `
                            <a class="ranking-lollipop-row"
                               href="${escapeHtml(href)}"
                               data-ranking-item
                               data-slice-index="${slice.index}"
                               data-document-id="${escapeHtml(docIdKey)}"
                               style="--dot-color: ${escapeHtml(slice.color)}; --row-delay: ${Math.min(idx * 40, 240)}ms;"
                               aria-label="${escapeHtml(ariaLabel)}">
                                <span class="ranking-lollipop-head">
                                    <span class="ranking-lollipop-title-wrap">
                                        <span class="ranking-lollipop-rank">#${escapeHtml(item.rank)}</span>
                                        <span class="ranking-lollipop-title">${escapeHtml(item.title)}</span>
                                    </span>
                                    <span class="ranking-lollipop-score">
                                        <strong>${escapeHtml(RATING_FORMATTER.format(rating))} ★</strong>
                                        <small>${escapeHtml(INTEGER_FORMATTER.format(reviewCount))} đánh giá</small>
                                    </span>
                                </span>
                                <span class="ranking-lollipop-track" aria-hidden="true">
                                    <span class="ranking-lollipop-dot" style="left: ${widthPct.toFixed(1)}%;"></span>
                                </span>
                            </a>
                        `;
                    }).join("");
                    const reviewVolumeHtml = slices.map((slice) => {
                        const item = slice.item;
                        const count = Math.max(0, Number(item.reviewCount) || 0);
                        const width = Math.max(3, (count / maxReviews) * 100);
                        return `<a class="ranking-review-row" href="${escapeHtml(resolveDetailUrl(detailBaseUrl, item))}"
                            aria-label="${escapeHtml(`Hạng ${item.rank}: ${item.title}, ${INTEGER_FORMATTER.format(count)} lượt đánh giá`)}">
                            <span class="ranking-review-row-head"><span>#${escapeHtml(item.rank)}</span><strong>${escapeHtml(INTEGER_FORMATTER.format(count))}</strong></span>
                            <span class="ranking-review-track" aria-hidden="true"><span style="width:${width.toFixed(1)}%;background:${escapeHtml(slice.color)}"></span></span>
                        </a>`;
                    }).join("");

                    body.innerHTML = `
                        <div class="ranking-plot-summary" data-ranking-summary>
                            <span>${escapeHtml(INTEGER_FORMATTER.format(items.length))} tài liệu</span>
                            <span>${escapeHtml(data.periodLabel || "Toàn bộ thời gian")}</span>
                        </div>
                        <div class="ranking-ratings-dashboard" data-ranking-plot>
                            <div class="ranking-lollipop-stage">
                                <div class="ranking-lollipop-list">
                                    ${lollipopsHtml}
                                </div>
                                <div class="ranking-lollipop-axis" aria-hidden="true">
                                    <span>0</span><span>1</span><span>2</span><span>3</span><span>4</span><span>5 ★</span>
                                </div>
                            </div>
                            <section class="ranking-review-volume" aria-label="Biểu đồ số lượt đánh giá của các tài liệu xếp hạng cao">
                                <h4>Số lượt đánh giá</h4>
                                <p>Thanh dài hơn nghĩa là có nhiều lượt chấm hơn.</p>
                                <div class="ranking-review-list">${reviewVolumeHtml}</div>
                            </section>
                        </div>
                    `;
                } else if (existingSvg && existingSlices.length === slices.length) {
                    if (existingSummarySpans.length >= 2) {
                        existingSummarySpans[0].textContent = `${INTEGER_FORMATTER.format(items.length)} tài liệu`;
                        existingSummarySpans[1].textContent = data.periodLabel || "Toàn bộ thời gian";
                    }
                    existingSlices.forEach((sliceEl, idx) => {
                        const slice = slices[idx];
                        const { item } = slice;
                        const href = resolveDetailUrl(detailBaseUrl, item);
                        const ariaLabel = `Hạng ${item.rank}: ${item.title} — ${formatTooltipMetric(type, item, slice.sharePercent)}`;
                        sliceEl.setAttribute("href", href);
                        sliceEl.setAttribute("aria-label", ariaLabel);
                        sliceEl.style.setProperty("--pull-x", `${slice.pullX.toFixed(2)}px`);
                        sliceEl.style.setProperty("--pull-y", `${slice.pullY.toFixed(2)}px`);
                        sliceEl.classList.remove("is-highlighted", "is-dimmed");
                        const pathEl = sliceEl.querySelector("[data-pie-path]");
                        pathEl?.setAttribute("fill", slice.color);
                    });
                    const centerLbl = body.querySelector?.("[data-pie-center-label]");
                    if (centerLbl) {
                        centerLbl.textContent = centerSummary.label;
                    }
                    const centerDot = body.querySelector?.("[data-pie-center-dot]");
                    if (centerDot) {
                        centerDot.hidden = true;
                    }
                    const pieInsights = body.querySelector?.("[data-pie-insights]");
                    if (pieInsights) pieInsights.outerHTML = pieInsightsHtml;
                    const pieBreakdown = body.querySelector?.("[data-pie-breakdown]");
                    if (pieBreakdown) pieBreakdown.outerHTML = pieBreakdownHtml;
                } else {
                    body.innerHTML = `
                        <div class="ranking-plot-summary" data-ranking-summary>
                            <span>${escapeHtml(INTEGER_FORMATTER.format(items.length))} tài liệu</span>
                            <span>${escapeHtml(data.periodLabel || "Toàn bộ thời gian")}</span>
                        </div>
                        <div class="ranking-pie-stage ranking-pie-stage-clean" data-ranking-plot>
                            <div class="ranking-pie-figure">
                                <svg class="ranking-pie-svg" data-pie-svg viewBox="0 0 220 220" role="img" aria-label="Biểu đồ tròn xếp hạng học liệu">
                                    <circle class="ranking-pie-outer-ring" cx="110" cy="110" r="100" fill="none"></circle>
                                    ${svgPathsHtml}
                                </svg>
                                <div class="ranking-pie-center" data-pie-center aria-hidden="true">
                                    <span class="ranking-pie-center-dot" data-pie-center-dot hidden></span>
                                    <strong class="ranking-pie-center-value" data-pie-center-value>${escapeHtml(centerSummary.value)}</strong>
                                    <span class="ranking-pie-center-label" data-pie-center-label>${escapeHtml(centerSummary.label)}</span>
                                </div>
                            </div>
                            <div class="ranking-pie-details">
                                ${pieBreakdownHtml}
                                ${pieInsightsHtml}
                            </div>
                        </div>
                    `;
                }
                state.hasRenderedChart = true;
                state.isHoveringSlice = false;
                state.currentSlices = slices;
                state.currentPeriodLabel = data.periodLabel;
                state.currentCenterSummary = centerSummary;
                state.chartMarkup = body.querySelector?.("[data-ranking-plot]")?.outerHTML || "";

                const sliceElements = [...(body.querySelectorAll?.("[data-pie-slice]") || [])];
                const pathElements = [...(body.querySelectorAll?.("[data-pie-path]") || [])];
                const rowElements = [...body.querySelectorAll("[data-ranking-item]")];
                const centerValEl = body.querySelector?.("[data-pie-center-value]");
                const centerLblEl = body.querySelector?.("[data-pie-center-label]");
                const centerDotEl = body.querySelector?.("[data-pie-center-dot]");

                if (canAnimate && pathElements.length === slices.length) {
                    const durationMs = hadPrev ? 640 : 720;
                    const startTime = globalThis.performance.now();
                    const fromCenterVal = hadPrev ? state.previousCenterValue : 0;
                    const toCenterVal = centerSummary.numericValue;

                    const stepFrame = (now) => {
                        const rawProgress = Math.min(1, Math.max(0, (now - startTime) / durationMs));
                        const eased = easeOutQuart(rawProgress);

                        const currentFrameAngles = [];
                        for (let i = 0; i < slices.length; i++) {
                            const sAngle = fromAngles[i].startAngle + (slices[i].startAngle - fromAngles[i].startAngle) * eased;
                            const eAngle = fromAngles[i].endAngle + (slices[i].endAngle - fromAngles[i].endAngle) * eased;
                            currentFrameAngles.push({ startAngle: sAngle, endAngle: eAngle });
                            pathElements[i].setAttribute(
                                "d",
                                describeDonutSector(PIE_CX, PIE_CY, PIE_OUTER_R, PIE_INNER_R, sAngle, eAngle, sliceCount)
                            );
                        }
                        state.previousAngles = currentFrameAngles;

                        const currentVal = fromCenterVal + (toCenterVal - fromCenterVal) * eased;
                        state.previousCenterValue = currentVal;
                        if (centerValEl && !state.isHoveringSlice) {
                            centerValEl.textContent = rawProgress >= 1
                                ? centerSummary.value
                                : formatAnimatedCenterNumber(currentVal, centerSummary.isRating);
                        }

                        if (rawProgress < 1) {
                            state.animFrameId = globalThis.window.requestAnimationFrame(stepFrame);
                        } else {
                            state.animFrameId = null;
                            state.previousAngles = slices.map((s) => ({ startAngle: s.startAngle, endAngle: s.endAngle }));
                            state.previousCenterValue = toCenterVal;
                        }
                    };
                    state.animFrameId = globalThis.window.requestAnimationFrame(stepFrame);
                } else {
                    state.previousAngles = slices.map((s) => ({ startAngle: s.startAngle, endAngle: s.endAngle }));
                    state.previousCenterValue = centerSummary.numericValue;
                }

                const setActiveSlice = (activeIdx) => {
                    state.isHoveringSlice = activeIdx !== null;
                    const activeSlices = state.currentSlices || slices;
                    const activeSummary = state.currentCenterSummary || centerSummary;
                    sliceElements.forEach((el, idx) => {
                        el.classList.toggle("is-highlighted", idx === activeIdx);
                        el.classList.toggle("is-dimmed", activeIdx !== null && idx !== activeIdx);
                    });
                    const latestRows = [...body.querySelectorAll("[data-ranking-item]")];
                    latestRows.forEach((el, idx) => {
                        el.classList.toggle("is-highlighted", idx === activeIdx);
                        el.classList.toggle("is-dimmed", activeIdx !== null && idx !== activeIdx);
                    });
                    const breakdownRows = [...(body.querySelectorAll?.("[data-pie-breakdown-row]") || [])];
                    breakdownRows.forEach((el, idx) => {
                        el.classList.toggle("is-highlighted", idx === activeIdx);
                        el.classList.toggle("is-dimmed", activeIdx !== null && idx !== activeIdx);
                    });
                    const colBarsHost = body.querySelector?.(".ranking-column-bars");
                    colBarsHost?.classList?.toggle?.("has-active-col", activeIdx !== null);
                    if (centerValEl && centerLblEl) {
                        if (activeIdx !== null && activeSlices[activeIdx]) {
                            const activeSlice = activeSlices[activeIdx];
                            if (centerDotEl) {
                                centerDotEl.style.setProperty("background-color", activeSlice.color);
                                centerDotEl.hidden = false;
                            }
                            centerValEl.textContent = type === "RATINGS"
                                ? `${RATING_FORMATTER.format(Number(activeSlice.item.averageRating ?? activeSlice.item.value ?? 0))}★`
                                : `${PERCENT_FORMATTER.format(activeSlice.sharePercent)}%`;
                            centerLblEl.textContent = `Hạng #${activeSlice.item.rank}`;
                        } else {
                            if (centerDotEl) {
                                centerDotEl.hidden = true;
                            }
                            centerValEl.textContent = activeSummary.value;
                            centerLblEl.textContent = activeSummary.label;
                        }
                    }
                };

                const scheduleClearSlice = () => {
                    if (!canAnimate) {
                        setActiveSlice(null);
                        hideTooltip();
                        return;
                    }
                    clearTimeout(state.leaveTimer);
                    state.leaveTimer = setTimeout(() => {
                        setActiveSlice(null);
                        hideTooltip();
                    }, 65);
                };

                const bindInteractiveItem = (element, idx) => {
                    if (element.dataset?.interactiveBound === "true") return;
                    if (element.dataset) {
                        element.dataset.interactiveBound = "true";
                    }
                    const getPayload = () => {
                        const activeSlices = state.currentSlices || slices;
                        const slice = activeSlices[idx];
                        if (!slice) return null;
                        return {
                            type,
                            periodLabel: state.currentPeriodLabel ?? data.periodLabel,
                            item: slice.item,
                            sharePercent: slice.sharePercent
                        };
                    };
                    element.addEventListener("pointerenter", (ev) => {
                        clearTimeout(state.leaveTimer);
                        const payload = getPayload();
                        if (!payload) return;
                        setActiveSlice(idx);
                        showTooltip(element, payload, ev);
                    });
                    element.addEventListener("pointermove", (ev) => positionTooltip(element, ev));
                    element.addEventListener("pointerleave", scheduleClearSlice);
                    element.addEventListener("focus", () => {
                        clearTimeout(state.leaveTimer);
                        const payload = getPayload();
                        if (!payload) return;
                        setActiveSlice(idx);
                        showTooltip(element, payload, null);
                    });
                    element.addEventListener("blur", scheduleClearSlice);
                };

                const breakdownElements = [...(body.querySelectorAll?.("[data-pie-breakdown-row]") || [])];
                rowElements.forEach((rowEl, idx) => bindInteractiveItem(rowEl, idx));
                sliceElements.forEach((sliceEl, idx) => bindInteractiveItem(sliceEl, idx));
                breakdownElements.forEach((bEl, idx) => bindInteractiveItem(bEl, idx));
            }

            function comparisonTableMarkup(data) {
                return `<div class="ranking-data-table-wrap"><table class="ranking-data-table">
                    <thead><tr><th scope="col">#</th><th scope="col">Tài liệu</th><th scope="col">${escapeHtml(data.previousLabel)}</th><th scope="col">${escapeHtml(data.currentLabel)}</th><th scope="col">Thay đổi</th></tr></thead>
                    <tbody>${data.items.map((item) => {
                        const delta = item.currentCount - item.previousCount;
                        const deltaLabel = delta > 0 ? `+${INTEGER_FORMATTER.format(delta)}` : INTEGER_FORMATTER.format(delta);
                        return `<tr><td>${escapeHtml(item.rank)}</td><td><a href="${escapeHtml(resolveDetailUrl(detailBaseUrl, item))}">${escapeHtml(item.title)}</a></td>
                            <td>${escapeHtml(INTEGER_FORMATTER.format(item.previousCount))}</td><td>${escapeHtml(INTEGER_FORMATTER.format(item.currentCount))}</td><td>${escapeHtml(deltaLabel)}</td></tr>`;
                    }).join("")}</tbody></table></div>`;
            }

            function renderDownloadComparison(data) {
                cancelActiveAnimation();
                state.lastData = data;
                const items = Array.isArray(data?.items) ? data.items : [];
                if (!items.length) {
                    renderEmptyState(data);
                    return;
                }
                if (state.view === "table") {
                    body.innerHTML = comparisonTableMarkup(data);
                    state.hasRenderedChart = true;
                    return;
                }
                const maxValue = Math.max(1, ...items.flatMap((item) => [item.previousCount, item.currentCount]));
                const axisMax = computeAxisMax("DOWNLOADS", [{ value: maxValue }]);
                const previousTotal = items.reduce((sum, item) => sum + item.previousCount, 0);
                const currentTotal = items.reduce((sum, item) => sum + item.currentCount, 0);
                const changePercent = previousTotal > 0
                    ? Math.round(((currentTotal - previousTotal) / previousTotal) * 100)
                    : null;
                const changeLabel = changePercent == null ? "Chưa có kỳ trước"
                    : `${changePercent > 0 ? "+" : ""}${changePercent}% so với kỳ trước`;
                body.innerHTML = `<div class="ranking-compare-summary">
                        <span><strong>${escapeHtml(data.previousLabel)}</strong> ${escapeHtml(INTEGER_FORMATTER.format(previousTotal))} lượt</span>
                        <span><strong>${escapeHtml(data.currentLabel)}</strong> ${escapeHtml(INTEGER_FORMATTER.format(currentTotal))} lượt</span>
                        <span class="${currentTotal >= previousTotal ? "is-up" : "is-down"}">${escapeHtml(changeLabel)}</span>
                    </div>
                    <div class="ranking-compare-legend" aria-label="Chú giải biểu đồ">
                        <span class="is-previous">${escapeHtml(data.previousLabel)}</span>
                        <span class="is-current">${escapeHtml(data.currentLabel)}</span>
                    </div>
                    <div class="ranking-compare-chart" data-ranking-plot role="group" style="--group-count:${items.length}" aria-label="So sánh lượt tải ${escapeHtml(data.previousLabel)} và ${escapeHtml(data.currentLabel)}">
                        ${items.map((item, index) => {
                            const previousHeight = (Math.max(0, item.previousCount) / axisMax) * 100;
                            const currentHeight = (Math.max(0, item.currentCount) / axisMax) * 100;
                            const delta = item.currentCount - item.previousCount;
                            const change = item.previousCount > 0
                                ? `${delta > 0 ? "+" : ""}${Math.round(delta / item.previousCount * 100)}%`
                                : (item.currentCount > 0 ? "Mới" : "0%");
                            return `<a class="ranking-compare-group" href="${escapeHtml(resolveDetailUrl(detailBaseUrl, item))}"
                                title="${escapeHtml(item.title)}"
                                style="--compare-delay:${index * 55}ms"
                                aria-label="${escapeHtml(`${item.title}. ${data.previousLabel}: ${item.previousCount} lượt; ${data.currentLabel}: ${item.currentCount} lượt; thay đổi ${change}`)}">
                                <span class="ranking-compare-pair">
                                    <span class="ranking-compare-column is-previous" ${item.previousCount > 0 ? "data-positive" : ""} style="--bar-height:${previousHeight.toFixed(1)}%"><strong>${escapeHtml(INTEGER_FORMATTER.format(item.previousCount))}</strong></span>
                                    <span class="ranking-compare-column is-current" ${item.currentCount > 0 ? "data-positive" : ""} style="--bar-height:${currentHeight.toFixed(1)}%"><strong>${escapeHtml(INTEGER_FORMATTER.format(item.currentCount))}</strong></span>
                                </span>
                                <span class="ranking-compare-caption"><b>#${escapeHtml(item.rank)}</b><span>${escapeHtml(item.title)}</span><em class="${delta >= 0 ? "is-up" : "is-down"}">${escapeHtml(change)}</em></span>
                            </a>`;
                        }).join("")}
                    </div>
                    <div class="ranking-compare-axis"><span>0</span><span>${escapeHtml(INTEGER_FORMATTER.format(Math.round(axisMax / 2)))}</span><span>${escapeHtml(INTEGER_FORMATTER.format(axisMax))} lượt tải</span></div>
                    <p class="ranking-compare-note">Kỳ hiện tại tính đến lúc này; kỳ trước gồm toàn bộ tháng, quý hoặc năm.</p>`;
                state.chartMarkup = body.querySelector?.("[data-ranking-plot]")?.outerHTML || "";
                state.hasRenderedChart = true;
            }

            async function loadChart(forceSkeleton = false) {
                clearTimeout(state.minReviewsDebounce);
                state.abortController?.abort();
                const controller = new AbortController();
                state.abortController = controller;
                const seq = ++state.requestSeq;

                hideTooltip();
                body.setAttribute("aria-busy", "true");
                if (forceSkeleton || !state.hasRenderedChart) {
                    body.classList.remove("is-updating");
                    body.innerHTML = createSkeletonMarkup();
                } else {
                    body.classList.add("is-updating");
                }

                const origin = globalThis.window?.location?.origin || "http://localhost:8080";
                const comparing = type === "DOWNLOADS" && state.comparePeriod !== "NONE";
                const comparisonUrl = `${apiUrl.replace(/\/$/, "")}/download-comparison`;
                const url = new URL(comparing ? comparisonUrl : apiUrl, origin);
                if (comparing) {
                    url.searchParams.set("period", state.comparePeriod);
                } else {
                    url.searchParams.set("type", state.type);
                    url.searchParams.set("period", state.period);
                    if (state.period === "CUSTOM") {
                        const isLocalCustom = state.periodOverride === "CUSTOM";
                        const from = isLocalCustom ? localFrom?.value : globalFrom?.value;
                        const to = isLocalCustom ? localTo?.value : globalTo?.value;
                        const fromTime = (isLocalCustom ? localFromTime?.value : globalFromTime?.value) || "";
                        const toTime = (isLocalCustom ? localToTime?.value : globalToTime?.value) || "";
                        const hasTime = Boolean(fromTime || toTime);
                        const invalidRange = !from || !to || from > to
                            || (hasTime && from === to && (fromTime || "00:00") >= (toTime || "23:59:59"));
                        if (invalidRange) {
                            renderErrorState(hasTime
                                ? "Chọn ngày và khung giờ bắt đầu nhỏ hơn kết thúc để xem biểu đồ."
                                : "Chọn ngày bắt đầu và kết thúc hợp lệ để xem biểu đồ.");
                            body.classList.remove("is-updating");
                            body.setAttribute("aria-busy", "false");
                            return;
                        }
                        url.searchParams.set("fromDate", from);
                        url.searchParams.set("toDate", to);
                        if (fromTime) url.searchParams.set("fromTime", fromTime);
                        if (toTime) url.searchParams.set("toTime", toTime);
                    }
                }
                url.searchParams.set("limit", String(state.limit));
                if (state.type === "RATINGS") {
                    url.searchParams.set("minReviews", String(state.minReviews));
                }

                try {
                    const response = await fetch(url.toString(), {
                        method: "GET",
                        headers: { Accept: "application/json" },
                        credentials: "same-origin",
                        signal: controller.signal
                    });
                    if (seq !== state.requestSeq) return;

                    let payload = null;
                    try {
                        payload = await response.json();
                    } catch {
                        payload = null;
                    }

                    if (!response.ok) {
                        const errMessage = payload?.message || "Không thể tải dữ liệu xếp hạng lúc này.";
                        renderErrorState(errMessage);
                        return;
                    }

                    if (comparing) {
                        const comparison = payload || { items: [] };
                        renderDownloadComparison({ ...comparison, items: orderDownloadComparison(comparison.items) });
                        return;
                    }
                    state.rawData = { ...(payload || {}), items: orderRankingItems(type, payload?.items) };
                    if (state.view === "table") {
                        renderHorizontalChart(state.rawData);
                    } else {
                        renderPieChart(state.rawData);
                    }
                } catch (error) {
                    if (error?.name === "AbortError" || seq !== state.requestSeq) {
                        return;
                    }
                    renderErrorState("Không thể kết nối máy chủ thống kê. Vui lòng thử lại.");
                } finally {
                    if (seq === state.requestSeq) {
                        body.classList.remove("is-updating");
                        body.setAttribute("aria-busy", "false");
                    }
                }
            }

            periodButtons.forEach((button) => {
                button.addEventListener("click", () => {
                    const nextPeriod = button.dataset.rankingPeriod;
                    if (!nextPeriod || nextPeriod === state.period) return;
                    state.period = nextPeriod;
                    periodButtons.forEach((btn) => {
                        const active = btn === button;
                        btn.classList.toggle("is-active", active);
                        btn.setAttribute("aria-pressed", String(active));
                    });
                    void loadChart(false);
                });
            });

            const updateScope = () => {
                if (!scopeLabel) return;
                const local = state.periodOverride !== "GLOBAL";
                scopeLabel.textContent = local ? "Bộ lọc riêng" : "Theo bộ lọc chung";
                scopeLabel.classList.toggle("is-local", local);
            };
            periodSelect?.addEventListener("change", () => {
                state.periodOverride = periodSelect.value;
                state.period = periodSelect.value === "GLOBAL" ? globalPeriodSelect?.value || "ALL" : periodSelect.value;
                if (state.periodOverride === "CUSTOM") ensureDefaultDates(localFrom, localTo);
                updateScope();
                syncComparisonControls();
                void loadChart(false);
            });
            const syncComparisonControls = () => {
                const periodField = periodSelect?.closest?.("label");
                if (periodField) periodField.hidden = state.comparePeriod !== "NONE";
                if (localDates) localDates.hidden = state.comparePeriod !== "NONE" || state.periodOverride !== "CUSTOM";
            };
            [localFrom, localTo, localFromTime, localToTime].forEach((field) => field?.addEventListener("change", () => {
                if (state.periodOverride === "CUSTOM" && state.comparePeriod === "NONE") void loadChart(false);
            }));
            compareSelect?.addEventListener("change", () => {
                state.comparePeriod = compareSelect.value;
                syncComparisonControls();
                void loadChart(false);
            });
            syncComparisonControls();
            updateScope();

            viewToggle?.addEventListener("click", () => {
                state.view = state.view === "chart" ? "table" : "chart";
                viewToggle.textContent = state.view === "chart" ? "Bảng dữ liệu" : "Biểu đồ";
                viewToggle.setAttribute("aria-pressed", String(state.view === "table"));
                if (state.lastData) {
                    if (type === "DOWNLOADS" && state.comparePeriod !== "NONE") renderDownloadComparison(state.lastData);
                    else if (state.view === "table") renderHorizontalChart(state.lastData);
                    else renderPieChart(state.lastData);
                }
            });
            refreshButton?.addEventListener("click", () => void loadChart(false));
            const toolsHost = card.querySelector?.(".ranking-card-tools");
            if (toolsHost && typeof globalThis.document?.createElement === "function" && !toolsHost.querySelector?.("[data-ranking-csv]")) {
                const csvBtn = globalThis.document.createElement("button");
                csvBtn.type = "button";
                csvBtn.className = "ranking-tool-button";
                csvBtn.dataset.rankingCsv = "true";
                csvBtn.textContent = "↓ CSV";
                csvBtn.setAttribute("aria-label", "Xuất dữ liệu xếp hạng CSV");
                csvBtn.addEventListener("click", () => {
                    const current = state.lastData;
                    const rows = Array.isArray(current?.items) ? current.items : [];
                    if (!rows.length || typeof URL?.createObjectURL !== "function") return;
                    const esc = (v) => {
                        const s = String(v ?? "");
                        return /[",\n]/.test(s) ? `"${s.replaceAll('"', '""')}"` : s;
                    };
                    const comparing = type === "DOWNLOADS" && state.comparePeriod !== "NONE";
                    const headers = comparing
                        ? ["Hạng", "Tài liệu", current.previousLabel || "Kỳ trước", current.currentLabel || "Kỳ này"]
                        : ["Hạng", "Tài liệu", "Tác giả", "Danh mục", type === "RATINGS" ? "Điểm TB" : type === "VIEWS" ? "Lượt xem" : "Lượt tải"];
                    const bodyRows = rows.map((item) => comparing
                        ? [item.rank, item.title, item.previousCount ?? 0, item.currentCount ?? 0]
                        : [item.rank, item.title, item.authorName || "", item.categoryName || "", type === "RATINGS" ? (item.averageRating ?? item.value ?? 0) : (item.value ?? 0)]);
                    const csv = "\ufeff" + [headers, ...bodyRows].map((r) => r.map(esc).join(",")).join("\n");
                    const blob = new Blob([csv], { type: "text/csv;charset=utf-8" });
                    const link = globalThis.document.createElement("a");
                    link.href = URL.createObjectURL(blob);
                    link.download = `xep-hang-${String(type || "tai-lieu").toLowerCase()}.csv`;
                    link.click();
                    globalThis.window?.setTimeout?.(() => URL.revokeObjectURL(link.href), 1000);
                });
                toolsHost.appendChild(csvBtn);
            }
            expandButton?.addEventListener("click", () => {
                if (!detailDialog || !state.lastData?.items?.length || typeof detailDialog.showModal !== "function") return;
                const content = detailDialog.querySelector("[data-ranking-dialog-content]");
                const heading = detailDialog.querySelector("[data-ranking-dialog-title]");
                if (!content || !heading) return;
                heading.textContent = card.querySelector(".ranking-card-title")?.textContent || "Bảng xếp hạng";
                const expandedChart = type === "VIEWS"
                    ? expandedPieMarkup(state.lastData)
                    : state.chartMarkup;
                const comparing = type === "DOWNLOADS" && state.comparePeriod !== "NONE";
                content.innerHTML = `<p class="ranking-section-description">${escapeHtml(comparing ? `${state.lastData.previousLabel} / ${state.lastData.currentLabel}` : state.lastData.periodLabel || "Toàn bộ thời gian")}</p>
                    ${expandedChart}${comparing ? comparisonTableMarkup(state.lastData) : tableMarkup(state.lastData)}`;
                detailDialog._returnFocus = expandButton;
                detailDialog.showModal();
                detailDialog.querySelector("[data-ranking-dialog-close]")?.focus();
            });

            limitSelect?.addEventListener("change", () => {
                const parsed = Number.parseInt(limitSelect.value, 10);
                if ([5, 10, 15, 20].includes(parsed) && parsed !== state.limit) {
                    state.limit = parsed;
                    void loadChart(false);
                }
            });

            if (minReviewsInput) {
                const commitMinReviews = (immediate = false) => {
                    clearTimeout(state.minReviewsDebounce);
                    const run = () => {
                        let parsed = Number.parseInt(minReviewsInput.value, 10);
                        if (!Number.isFinite(parsed) || parsed < 1) parsed = 1;
                        if (parsed > 100) parsed = 100;
                        minReviewsInput.value = String(parsed);
                        if (parsed !== state.minReviews) {
                            state.minReviews = parsed;
                            void loadChart(false);
                        }
                    };
                    if (immediate) {
                        run();
                    } else {
                        state.minReviewsDebounce = setTimeout(run, 260);
                    }
                };

                minReviewsInput.addEventListener("input", () => commitMinReviews(false));
                minReviewsInput.addEventListener("change", () => commitMinReviews(true));
            }

            const controller = { card, state, reload: loadChart,
                renderTable: renderHorizontalChart, renderChart: renderPieChart,
                renderComparison: renderDownloadComparison,
                setGlobalPeriod(period, force = false) {
                if (state.periodOverride !== "GLOBAL" || (state.period === period && !force)) return;
                state.period = period;
                void loadChart(false);
            } };
            controllers.push(controller);
            sectionControllers.push(controller);
            void loadChart(true);
        });

        globalPeriodSelect?.addEventListener("change", () => {
            if (globalPeriodSelect.value === "CUSTOM") ensureDefaultDates(globalFrom, globalTo);
            if (globalDates) globalDates.hidden = globalPeriodSelect.value !== "CUSTOM";
            sectionControllers.forEach((entry) => entry.setGlobalPeriod(globalPeriodSelect.value));
        });
        [globalFrom, globalTo, globalFromTime, globalToTime].forEach((field) => field?.addEventListener("change", () => {
            if (globalPeriodSelect?.value === "CUSTOM")
                sectionControllers.forEach((entry) => entry.setGlobalPeriod("CUSTOM", true));
        }));
        detailDialog?.querySelector("[data-ranking-dialog-close]")?.addEventListener("click", () => detailDialog.close());
        detailDialog?.addEventListener("close", () => detailDialog._returnFocus?.focus());

        globalThis.window?.addEventListener?.("scroll", hideTooltip, { passive: true });

        // Live auto-refresh (SSE realtime:changed + periodic 10s polling in real browser sessions)
        if (typeof globalThis.document?.addEventListener === "function"
                && typeof globalThis.window?.setInterval === "function"
                && typeof globalThis.window?.addEventListener === "function") {
            const refreshVisibleCharts = () => {
                if (globalThis.document.visibilityState === "hidden") return;
                if (detailDialog?.open) return;
                sectionControllers.forEach((entry) => {
                    if (!entry.state.isHoveringSlice) {
                        void entry.reload(false);
                    }
                });
            };
            let sseRefreshTimer = null;
            const onRealtimeChanged = () => {
                clearTimeout(sseRefreshTimer);
                sseRefreshTimer = globalThis.window.setTimeout(refreshVisibleCharts, 800);
            };
            globalThis.document.addEventListener("realtime:changed", onRealtimeChanged);
            const pollTimer = globalThis.window.setInterval(refreshVisibleCharts, 10000);
            globalThis.window.addEventListener("pagehide", () => {
                globalThis.window.clearInterval(pollTimer);
                clearTimeout(sseRefreshTimer);
                globalThis.document.removeEventListener("realtime:changed", onRealtimeChanged);
            }, { once: true });
        }
    });

    return controllers;
}
