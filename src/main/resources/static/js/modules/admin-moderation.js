import { clearChildren, createEl } from "./safe-dom.js";

/**
 * Admin Content Moderation & Anti-Spam Dashboard (/admin/moderation).
 */
const csrfHeaders = () => {
    const token = document.querySelector('meta[name="_csrf"]')?.content;
    const header = document.querySelector('meta[name="_csrf_header"]')?.content || "X-CSRF-TOKEN";
    return token ? { [header]: token } : {};
};

export function initAdminModeration() {
    const root = document.querySelector("[data-admin-moderation]");
    if (!root || root.dataset.modBound === "true") return;
    root.dataset.modBound = "true";

    let period = "WEEK";
    let lastAnalyticsData = null;
    const charts = {};
    const chart = (id) => {
        const el = document.getElementById(id);
        if (!el || !window.echarts) return null;
        if (!charts[id]) charts[id] = window.echarts.init(el);
        return charts[id];
    };

    const VIOLATION_LABELS = {
        PROFANITY: "Ngôn từ thô tục",
        SPAM_AD: "Quảng cáo / Link rác",
        SPAM: "Spam tần suất cao",
        INSULT: "Xúc phạm / Công kích",
        HARASSMENT: "Quấy rối",
        THREAT: "Đe dọa",
        NONE: "Hợp lệ"
    };
    const VIOLATION_COLORS = {
        PROFANITY: "#e11d48",
        SPAM_AD: "#f59e0b",
        SPAM: "#8b5cf6",
        INSULT: "#2563eb",
        HARASSMENT: "#0ea5e9",
        THREAT: "#dc2626"
    };
    const FALLBACK_PALETTE = ["#4f46e5", "#e11d48", "#f59e0b", "#0ea5e9", "#10b981", "#8b5cf6"];

    const isDark = () => document.documentElement.getAttribute("data-theme") === "dark";

    const renderCharts = (data) => {
        if (!data) return;
        const dark = isDark();
        const textColor = dark ? "#f1f5f9" : "#000000";
        const subTextColor = dark ? "#cbd5e1" : "#1e293b";
        const splitColor = dark ? "rgba(148,163,184,0.14)" : "rgba(15,23,42,0.08)";
        const axisColor = dark ? "rgba(148,163,184,0.24)" : "rgba(15,23,42,0.16)";
        const cardBg = dark ? "#141926" : "#ffffff";
        const tooltipStyle = {
            backgroundColor: dark ? "#0f172a" : "#ffffff",
            borderColor: dark ? "rgba(148,163,184,0.25)" : "rgba(15,23,42,0.12)",
            borderWidth: 1,
            padding: [10, 14],
            textStyle: { color: textColor, fontSize: 13, fontWeight: 500 },
            extraCssText: "border-radius:10px;box-shadow:0 10px 28px rgba(15,23,42,0.14);"
        };

        const c = data.charts || {};
        const fmtNum = (n) => new Intl.NumberFormat("vi-VN").format(Number(n || 0));

        // 1. Timeline: Violations (smooth area spline) + Spam (rounded gradient bars)
        const timelineChart = chart("modChartTimeline");
        if (timelineChart) {
            timelineChart.setOption({
                animationDuration: 450,
                tooltip: {
                    ...tooltipStyle,
                    trigger: "axis",
                    axisPointer: { type: "shadow", shadowStyle: { color: dark ? "rgba(129,140,248,0.08)" : "rgba(79,70,229,0.05)" } }
                },
                legend: {
                    top: 2,
                    right: 6,
                    icon: "roundRect",
                    itemWidth: 12,
                    itemHeight: 8,
                    itemGap: 16,
                    textStyle: { color: textColor, fontSize: 12, fontWeight: 600 }
                },
                grid: { top: 38, right: 16, bottom: 28, left: 12, containLabel: true },
                xAxis: {
                    type: "category",
                    data: c.timelineLabels || [],
                    axisLine: { lineStyle: { color: axisColor } },
                    axisTick: { show: false },
                    axisLabel: { color: textColor, fontSize: 12, fontWeight: 600, margin: 10 }
                },
                yAxis: {
                    type: "value",
                    minInterval: 1,
                    axisLine: { show: false },
                    axisTick: { show: false },
                    splitLine: { lineStyle: { color: splitColor, type: "dashed" } },
                    axisLabel: { color: subTextColor, fontSize: 12, fontWeight: 600 }
                },
                series: [
                    {
                        name: "Spam ngăn chặn",
                        type: "bar",
                        barMaxWidth: 26,
                        data: c.spamTimeline || [],
                        itemStyle: {
                            borderRadius: [6, 6, 0, 0],
                            color: new window.echarts.graphic.LinearGradient(0, 0, 0, 1, [
                                { offset: 0, color: "#fbbf24" },
                                { offset: 1, color: "#f59e0b" }
                            ])
                        }
                    },
                    {
                        name: "Tổng vi phạm",
                        type: "line",
                        smooth: 0.35,
                        symbol: "circle",
                        symbolSize: 8,
                        data: c.violationsTimeline || [],
                        lineStyle: { width: 3, color: "#e11d48" },
                        itemStyle: { color: "#e11d48", borderColor: cardBg, borderWidth: 2 },
                        areaStyle: {
                            color: new window.echarts.graphic.LinearGradient(0, 0, 0, 1, [
                                { offset: 0, color: "rgba(225, 29, 72, 0.22)" },
                                { offset: 1, color: "rgba(225, 29, 72, 0.01)" }
                            ])
                        }
                    }
                ]
            }, true);
        }

        // 2. Violation Types: Modern Donut with Center Total & Vietnamese Labels
        const typesChart = chart("modChartTypes");
        if (typesChart) {
            const rawEntries = Object.entries(c.violationTypes || {}).filter(([, v]) => Number(v) > 0);
            const totalViolations = rawEntries.reduce((acc, [, v]) => acc + Number(v || 0), 0);
            const pieData = rawEntries.length
                ? rawEntries.map(([key, value], idx) => ({
                    name: VIOLATION_LABELS[key] || key,
                    value: Number(value || 0),
                    itemStyle: { color: VIOLATION_COLORS[key] || FALLBACK_PALETTE[idx % FALLBACK_PALETTE.length] }
                }))
                : [{ name: "Không có vi phạm", value: 1, itemStyle: { color: dark ? "#334155" : "#e2e8f0" } }];

            typesChart.setOption({
                animationDuration: 450,
                tooltip: {
                    ...tooltipStyle,
                    trigger: "item",
                    formatter: (p) => rawEntries.length
                        ? `<strong>${p.name}</strong><br/>Số lượt: <strong>${fmtNum(p.value)}</strong> (${p.percent}%)`
                        : "Chưa ghi nhận vi phạm trong kỳ này"
                },
                legend: {
                    bottom: 0,
                    left: "center",
                    icon: "circle",
                    itemWidth: 10,
                    itemHeight: 10,
                    itemGap: 14,
                    textStyle: { color: textColor, fontSize: 12, fontWeight: 600 }
                },
                title: {
                    text: fmtNum(totalViolations),
                    subtext: "Tổng vi phạm",
                    left: "center",
                    top: "35%",
                    itemGap: 4,
                    textStyle: { color: textColor, fontSize: 24, fontWeight: 800 },
                    subtextStyle: { color: subTextColor, fontSize: 12, fontWeight: 600 }
                },
                series: [{
                    type: "pie",
                    radius: ["54%", "76%"],
                    center: ["50%", "44%"],
                    padAngle: 3,
                    avoidLabelOverlap: true,
                    itemStyle: { borderRadius: 7, borderColor: cardBg, borderWidth: 2 },
                    label: { show: false },
                    emphasis: { scale: true, scaleSize: 6 },
                    data: pieData
                }]
            }, true);
        }

        // 3. Comment vs Chatbot: Bold Rounded Bars with Track Background + Value & % Labels
        const cmpChart = chart("modChartCompare");
        if (cmpChart) {
            const cmp = c.commentVsChatbot || {};
            const cmtVal = Number(cmp.comments || 0);
            const botVal = Number(cmp.chatbot || 0);
            const sumCmp = cmtVal + botVal;
            const pct = (v) => sumCmp > 0 ? Math.round((v * 100) / sumCmp) : 0;

            cmpChart.setOption({
                animationDuration: 450,
                tooltip: {
                    ...tooltipStyle,
                    trigger: "axis",
                    axisPointer: { type: "none" },
                    formatter: (params) => {
                        const p = params[0];
                        return `<strong>${p.name}</strong><br/>Vi phạm bị chặn: <strong>${fmtNum(p.value)}</strong> (${pct(p.value)}%)`;
                    }
                },
                grid: { top: 34, right: 20, bottom: 28, left: 16, containLabel: true },
                xAxis: {
                    type: "category",
                    data: ["Bình luận học liệu", "Chatbot AI"],
                    axisLine: { lineStyle: { color: axisColor } },
                    axisTick: { show: false },
                    axisLabel: { color: textColor, fontSize: 13, fontWeight: 700, margin: 12 }
                },
                yAxis: {
                    type: "value",
                    minInterval: 1,
                    axisLine: { show: false },
                    axisTick: { show: false },
                    splitLine: { lineStyle: { color: splitColor, type: "dashed" } },
                    axisLabel: { color: subTextColor, fontSize: 12, fontWeight: 600 }
                },
                series: [{
                    type: "bar",
                    barMaxWidth: 64,
                    showBackground: true,
                    backgroundStyle: {
                        color: dark ? "rgba(148,163,184,0.08)" : "rgba(15,23,42,0.04)",
                        borderRadius: [10, 10, 0, 0]
                    },
                    label: {
                        show: true,
                        position: "top",
                        distance: 8,
                        color: textColor,
                        fontSize: 13,
                        fontWeight: 800,
                        formatter: (p) => `${fmtNum(p.value)} (${pct(p.value)}%)`
                    },
                    data: [
                        {
                            value: cmtVal,
                            itemStyle: {
                                borderRadius: [10, 10, 0, 0],
                                color: new window.echarts.graphic.LinearGradient(0, 0, 0, 1, [
                                    { offset: 0, color: "#6366f1" },
                                    { offset: 1, color: "#4338ca" }
                                ])
                            }
                        },
                        {
                            value: botVal,
                            itemStyle: {
                                borderRadius: [10, 10, 0, 0],
                                color: new window.echarts.graphic.LinearGradient(0, 0, 0, 1, [
                                    { offset: 0, color: "#38bdf8" },
                                    { offset: 1, color: "#0284c7" }
                                ])
                            }
                        }
                    ]
                }]
            }, true);
        }

        // 4. Peak Hours: 24h Distribution highlighting Peak Hours in Rose-Red
        const hrsChart = chart("modChartHours");
        if (hrsChart) {
            const hrs = c.peakHours || {};
            const labels = hrs.labels || [];
            const counts = (hrs.counts || []).map((v) => Number(v || 0));
            const maxVal = Math.max(0, ...counts);

            hrsChart.setOption({
                animationDuration: 450,
                tooltip: {
                    ...tooltipStyle,
                    trigger: "axis",
                    axisPointer: { type: "shadow", shadowStyle: { color: dark ? "rgba(129,140,248,0.08)" : "rgba(79,70,229,0.05)" } },
                    formatter: (params) => {
                        const p = params[0];
                        const tag = maxVal > 0 && Number(p.value) === maxVal ? " · <span style='color:#e11d48;font-weight:700;'>Cao điểm</span>" : "";
                        return `<strong>Khung giờ ${p.name}</strong>${tag}<br/>Số lượt vi phạm: <strong>${fmtNum(p.value)}</strong>`;
                    }
                },
                grid: { top: 28, right: 16, bottom: 28, left: 12, containLabel: true },
                xAxis: {
                    type: "category",
                    data: labels,
                    axisLine: { lineStyle: { color: axisColor } },
                    axisTick: { show: false },
                    axisLabel: {
                        color: textColor,
                        fontSize: 11,
                        fontWeight: 600,
                        interval: 2,
                        margin: 10
                    }
                },
                yAxis: {
                    type: "value",
                    minInterval: 1,
                    axisLine: { show: false },
                    axisTick: { show: false },
                    splitLine: { lineStyle: { color: splitColor, type: "dashed" } },
                    axisLabel: { color: subTextColor, fontSize: 12, fontWeight: 600 }
                },
                series: [{
                    type: "bar",
                    barMaxWidth: 16,
                    data: counts.map((v) => {
                        const isPeak = maxVal > 0 && v === maxVal;
                        return {
                            value: v,
                            label: isPeak ? { show: true, position: "top", color: "#e11d48", fontWeight: 800, fontSize: 12 } : { show: false },
                            itemStyle: {
                                borderRadius: [5, 5, 0, 0],
                                color: isPeak
                                    ? new window.echarts.graphic.LinearGradient(0, 0, 0, 1, [
                                        { offset: 0, color: "#fb7185" },
                                        { offset: 1, color: "#e11d48" }
                                    ])
                                    : new window.echarts.graphic.LinearGradient(0, 0, 0, 1, [
                                        { offset: 0, color: "#818cf8" },
                                        { offset: 1, color: "#4f46e5" }
                                    ])
                            }
                        };
                    })
                }]
            }, true);
        }
    };

    window.addEventListener("resize", () => {
        Object.values(charts).forEach((inst) => inst && inst.resize());
    });
    const themeObserver = new MutationObserver(() => {
        if (lastAnalyticsData) renderCharts(lastAnalyticsData);
    });
    themeObserver.observe(document.documentElement, { attributes: true, attributeFilter: ["data-theme"] });

    const safeFetchJson = async (url) => {
        try {
            const res = await fetch(url, { credentials: "same-origin" });
            if (!res.ok) return null;
            const ct = res.headers.get("Content-Type") || "";
            if (!ct.toLowerCase().includes("json")) return null;
            return await res.json();
        } catch (_) {
            return null;
        }
    };

    const loadAnalytics = async () => {
        const data = await safeFetchJson(`/api/admin/moderation/analytics?period=${encodeURIComponent(period)}`);
        if (!data) return;
        lastAnalyticsData = data;
        const k = data.kpis || {};
        Object.entries(k).forEach(([key, val]) => {
            const el = root.querySelector(`[data-mod-kpi="${key}"]`);
            if (el) el.textContent = new Intl.NumberFormat("vi-VN").format(Number(val || 0));
        });
        renderCharts(data);
        const st = root.querySelector("[data-mod-status]");
        if (st) st.textContent = `Cập nhật lúc ${new Date().toLocaleTimeString("vi-VN")}`;
    };

    const loadReviews = async () => {
        const status = root.querySelector("[data-mod-review-filter]")?.value || "";
        const rows = await safeFetchJson(`/api/admin/moderation/reviews?status=${encodeURIComponent(status)}`);
        if (!Array.isArray(rows)) return;
        const tbody = root.querySelector("[data-mod-reviews-body]");
        if (!tbody) return;
        clearChildren(tbody);
        if (!rows.length) {
            tbody.appendChild(createEl(document, "tr", {}, [
                createEl(document, "td", { className: "aic-empty", attrs: { colspan: "6" }, text: "Không có đánh giá nào khớp bộ lọc." })
            ]));
            return;
        }
        rows.forEach((r) => {
            const idStr = String(Number(r.id) || 0);
            const docId = Number(r.documentId) || 0;
            const ratingStr = String(Number(r.rating) || 0);
            const titleText = r.documentTitle ?? "";
            const docCellChildren = [];
            if (docId > 0) {
                const img = createEl(document, "img", {
                    attrs: {
                        src: `/repository/${docId}/cover`,
                        alt: `Ảnh bìa ${titleText}`,
                        loading: "lazy",
                        style: "width:54px;height:72px;object-fit:cover;border-radius:7px;border:1px solid rgba(15,23,42,0.14);flex-shrink:0;background:#eef2ff;"
                    }
                });
                img.addEventListener("error", () => { img.style.display = "none"; });
                docCellChildren.push(
                    createEl(document, "div", { attrs: { style: "display:flex;align-items:center;gap:0.75rem;min-width:220px;" } }, [
                        createEl(document, "a", { attrs: { href: `/repository/${docId}` } }, [img]),
                        createEl(document, "a", {
                            attrs: { href: `/repository/${docId}`, style: "font-weight:700;color:inherit;text-decoration:none;line-height:1.38;" },
                            text: titleText
                        })
                    ])
                );
            } else {
                docCellChildren.push(titleText);
            }
            const actionsCell = createEl(document, "td", { className: "aic-row-actions" }, [
                createEl(document, "button", { type: "button", className: "btn-link", attrs: { "data-mod-rev-act": "APPROVE", "data-id": idStr }, text: "Duyệt" }),
                " ",
                createEl(document, "button", { type: "button", className: "btn-link text-warn", attrs: { "data-mod-rev-act": "HIDE", "data-id": idStr }, text: "Ẩn" }),
                " ",
                createEl(document, "button", { type: "button", className: "btn-link text-danger", attrs: { "data-mod-rev-act": "DELETE", "data-id": idStr }, text: "Xóa" })
            ]);
            tbody.appendChild(createEl(document, "tr", {}, [
                createEl(document, "td", { text: `#${idStr}` }),
                createEl(document, "td", {}, docCellChildren),
                createEl(document, "td", { text: `${r.userName ?? ""} (${ratingStr}★)` }),
                createEl(document, "td", { text: r.comment ?? "" }),
                createEl(document, "td", {}, [createEl(document, "span", { className: "aic-status", text: r.moderationStatus ?? "" })]),
                actionsCell
            ]));
        });
    };

    const loadDictionaries = async () => {
        const data = await safeFetchJson("/api/admin/moderation/keywords");
        if (!data) return;
        const tbody = root.querySelector("[data-mod-kw-body]");
        if (tbody) {
            clearChildren(tbody);
            (data.keywords || []).forEach((k) => {
                const idStr = String(Number(k.id) || 0);
                tbody.appendChild(createEl(document, "tr", {}, [
                    createEl(document, "td", {}, [createEl(document, "strong", { text: k.term ?? "" })]),
                    createEl(document, "td", { text: k.category ?? "" }),
                    createEl(document, "td", { text: k.severity ?? "" }),
                    createEl(document, "td", {}, [
                        createEl(document, "button", { type: "button", className: "btn-link text-danger", attrs: { "data-mod-del-kw": idStr }, text: "Xóa" })
                    ])
                ]));
            });
        }
    };

    const loadRestrictions = async () => {
        const data = await safeFetchJson("/api/admin/moderation/restrictions");
        if (!data) return;
        const tbody = root.querySelector("[data-mod-restrictions-body]");
        if (tbody) {
            const list = data.restrictions || [];
            clearChildren(tbody);
            if (!list.length) {
                tbody.appendChild(createEl(document, "tr", {}, [
                    createEl(document, "td", { className: "aic-empty", attrs: { colspan: "6" }, text: "Hiện không có tài khoản nào đang bị hạn chế." })
                ]));
                return;
            }
            list.forEach((r) => {
                const idStr = String(Number(r.id) || 0);
                const userIdStr = String(Number(r.userId) || 0);
                const untilText = String(r.restrictedUntil || "").replace("T", " ").slice(0, 16);
                tbody.appendChild(createEl(document, "tr", {}, [
                    createEl(document, "td", { text: `#${idStr}` }),
                    createEl(document, "td", { text: `User #${userIdStr}` }),
                    createEl(document, "td", { text: r.featureScope ?? "" }),
                    createEl(document, "td", { text: r.reason ?? "" }),
                    createEl(document, "td", { text: untilText }),
                    createEl(document, "td", {}, [
                        createEl(document, "button", { type: "button", className: "btn-link", attrs: { "data-mod-lift": idStr }, text: "Mở khóa" })
                    ])
                ]));
            });
        }
    };

    const saveChange = async (url, options) => {
        const status = root.querySelector("[data-mod-status]");
        try {
            const res = await fetch(url, options);
            if (res.ok && !res.redirected && (await res.json())?.ok === true) {
                if (status) status.textContent = "Đã lưu thay đổi.";
                return true;
            }
        } catch (_) {
            // A lost response leaves the write outcome unknown.
        }
        if (status) status.textContent = "Chưa xác nhận được thay đổi. Hãy tải lại dữ liệu để kiểm tra.";
        return false;
    };

    root.addEventListener("click", async (ev) => {
        const pBtn = ev.target.closest("[data-mod-period]");
        if (pBtn) {
            period = pBtn.dataset.modPeriod;
            root.querySelectorAll("[data-mod-period]").forEach((b) => b.classList.toggle("is-active", b === pBtn));
            await loadAnalytics();
            return;
        }
        if (ev.target.closest("[data-mod-refresh]")) {
            await Promise.all([loadAnalytics(), loadReviews(), loadDictionaries(), loadRestrictions()]);
            return;
        }
        const revBtn = ev.target.closest("[data-mod-rev-act]");
        if (revBtn) {
            if (!await saveChange(`/api/admin/moderation/reviews/${revBtn.dataset.id}/action`, {
                method: "POST", credentials: "same-origin",
                headers: { "Content-Type": "application/json", ...csrfHeaders() },
                body: JSON.stringify({ action: revBtn.dataset.modRevAct })
            })) return;
            await Promise.all([loadAnalytics(), loadReviews()]);
            return;
        }
        if (ev.target.closest("[data-mod-add-kw]")) {
            const input = root.querySelector("[data-mod-new-kw]");
            const term = input?.value?.trim();
            if (!term) return;
            if (!await saveChange("/api/admin/moderation/keywords", {
                method: "POST", credentials: "same-origin",
                headers: { "Content-Type": "application/json", ...csrfHeaders() },
                body: JSON.stringify({
                    term,
                    category: root.querySelector("[data-mod-new-kw-cat]")?.value || "PROFANITY",
                    severity: root.querySelector("[data-mod-new-kw-sev]")?.value || "HIGH"
                })
            })) return;
            if (input.value.trim() === term) input.value = "";
            await loadDictionaries();
            return;
        }
        const delKw = ev.target.closest("[data-mod-del-kw]");
        if (delKw) {
            if (!await saveChange(`/api/admin/moderation/keywords/${delKw.dataset.modDelKw}`, {
                method: "DELETE", credentials: "same-origin", headers: csrfHeaders()
            })) return;
            await loadDictionaries();
            return;
        }
        if (ev.target.closest("[data-mod-add-wl]")) {
            const input = root.querySelector("[data-mod-new-wl]");
            const term = input?.value?.trim();
            if (!term) return;
            if (!await saveChange("/api/admin/moderation/whitelist", {
                method: "POST", credentials: "same-origin",
                headers: { "Content-Type": "application/json", ...csrfHeaders() },
                body: JSON.stringify({ term, domainNote: root.querySelector("[data-mod-new-wl-note]")?.value || "Học thuật" })
            })) return;
            if (input.value.trim() === term) input.value = "";
            await loadDictionaries();
            return;
        }
        const liftBtn = ev.target.closest("[data-mod-lift]");
        if (liftBtn) {
            if (!await saveChange(`/api/admin/moderation/restrictions/${liftBtn.dataset.modLift}/lift`, {
                method: "POST", credentials: "same-origin", headers: csrfHeaders()
            })) return;
            await Promise.all([loadAnalytics(), loadRestrictions()]);
        }
    });

    root.querySelector("[data-mod-review-filter]")?.addEventListener("change", () => void loadReviews());
    window.addEventListener("resize", () => Object.values(charts).forEach((ch) => ch?.resize()));
    void Promise.all([loadAnalytics(), loadReviews(), loadDictionaries(), loadRestrictions()]);
}
