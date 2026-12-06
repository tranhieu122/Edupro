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
    const charts = {};
    const chart = (id) => {
        const el = document.getElementById(id);
        if (!el || !window.echarts) return null;
        if (!charts[id]) charts[id] = window.echarts.init(el);
        return charts[id];
    };

    const loadAnalytics = async () => {
        const res = await fetch(`/api/admin/moderation/analytics?period=${period}`, { credentials: "same-origin" });
        if (!res.ok) return;
        const data = await res.json();
        const k = data.kpis || {};
        Object.entries(k).forEach(([key, val]) => {
            const el = root.querySelector(`[data-mod-kpi="${key}"]`);
            if (el) el.textContent = new Intl.NumberFormat("vi-VN").format(Number(val || 0));
        });
        const c = data.charts || {};
        chart("modChartTimeline")?.setOption({
            tooltip: { trigger: "axis" },
            legend: { bottom: 0 },
            xAxis: { type: "category", data: c.timelineLabels || [] },
            yAxis: { type: "value" },
            series: [
                { name: "Vi phạm", type: "line", smooth: true, data: c.violationsTimeline || [], itemStyle: { color: "#ef4444" } },
                { name: "Spam", type: "bar", data: c.spamTimeline || [], itemStyle: { color: "#f59e0b" } }
            ]
        });
        const types = Object.entries(c.violationTypes || {}).map(([name, value]) => ({ name, value }));
        chart("modChartTypes")?.setOption({
            tooltip: { trigger: "item" },
            legend: { bottom: 0 },
            series: [{ type: "pie", radius: ["42%", "70%"], data: types.length ? types : [{ name: "Không có vi phạm", value: 0 }] }]
        });
        const cmp = c.commentVsChatbot || {};
        chart("modChartCompare")?.setOption({
            tooltip: { trigger: "axis" },
            xAxis: { type: "category", data: ["Bình luận học liệu", "Chatbot AI"] },
            yAxis: { type: "value" },
            series: [{ type: "bar", data: [
                { value: cmp.comments || 0, itemStyle: { color: "#2563eb" } },
                { value: cmp.chatbot || 0, itemStyle: { color: "#0ea5e9" } }
            ]}]
        });
        const hrs = c.peakHours || {};
        chart("modChartHours")?.setOption({
            tooltip: { trigger: "axis" },
            xAxis: { type: "category", data: hrs.labels || [] },
            yAxis: { type: "value" },
            series: [{ type: "bar", data: hrs.counts || [], itemStyle: { color: "#6366f1" } }]
        });
        const st = root.querySelector("[data-mod-status]");
        if (st) st.textContent = `Cập nhật lúc ${new Date().toLocaleTimeString("vi-VN")}`;
    };

    const loadReviews = async () => {
        const status = root.querySelector("[data-mod-review-filter]")?.value || "";
        const res = await fetch(`/api/admin/moderation/reviews?status=${encodeURIComponent(status)}`, { credentials: "same-origin" });
        if (!res.ok) return;
        const rows = await res.json();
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
            const ratingStr = String(Number(r.rating) || 0);
            const actionsCell = createEl(document, "td", { className: "aic-row-actions" }, [
                createEl(document, "button", { type: "button", className: "btn-link", attrs: { "data-mod-rev-act": "APPROVE", "data-id": idStr }, text: "Duyệt" }),
                " ",
                createEl(document, "button", { type: "button", className: "btn-link text-warn", attrs: { "data-mod-rev-act": "HIDE", "data-id": idStr }, text: "Ẩn" }),
                " ",
                createEl(document, "button", { type: "button", className: "btn-link text-danger", attrs: { "data-mod-rev-act": "DELETE", "data-id": idStr }, text: "Xóa" })
            ]);
            tbody.appendChild(createEl(document, "tr", {}, [
                createEl(document, "td", { text: `#${idStr}` }),
                createEl(document, "td", { text: r.documentTitle ?? "" }),
                createEl(document, "td", { text: `${r.userName ?? ""} (${ratingStr}★)` }),
                createEl(document, "td", { text: r.comment ?? "" }),
                createEl(document, "td", {}, [createEl(document, "span", { className: "aic-status", text: r.moderationStatus ?? "" })]),
                actionsCell
            ]));
        });
    };

    const loadDictionaries = async () => {
        const res = await fetch("/api/admin/moderation/keywords", { credentials: "same-origin" });
        if (!res.ok) return;
        const data = await res.json();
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
        const res = await fetch("/api/admin/moderation/restrictions", { credentials: "same-origin" });
        if (!res.ok) return;
        const data = await res.json();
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
            await fetch(`/api/admin/moderation/reviews/${revBtn.dataset.id}/action`, {
                method: "POST", credentials: "same-origin",
                headers: { "Content-Type": "application/json", ...csrfHeaders() },
                body: JSON.stringify({ action: revBtn.dataset.modRevAct })
            });
            await Promise.all([loadAnalytics(), loadReviews()]);
            return;
        }
        if (ev.target.closest("[data-mod-add-kw]")) {
            const term = root.querySelector("[data-mod-new-kw]")?.value?.trim();
            if (!term) return;
            await fetch("/api/admin/moderation/keywords", {
                method: "POST", credentials: "same-origin",
                headers: { "Content-Type": "application/json", ...csrfHeaders() },
                body: JSON.stringify({
                    term,
                    category: root.querySelector("[data-mod-new-kw-cat]")?.value || "PROFANITY",
                    severity: root.querySelector("[data-mod-new-kw-sev]")?.value || "HIGH"
                })
            });
            root.querySelector("[data-mod-new-kw]").value = "";
            await loadDictionaries();
            return;
        }
        const delKw = ev.target.closest("[data-mod-del-kw]");
        if (delKw) {
            await fetch(`/api/admin/moderation/keywords/${delKw.dataset.modDelKw}`, {
                method: "DELETE", credentials: "same-origin", headers: csrfHeaders()
            });
            await loadDictionaries();
            return;
        }
        if (ev.target.closest("[data-mod-add-wl]")) {
            const term = root.querySelector("[data-mod-new-wl]")?.value?.trim();
            if (!term) return;
            await fetch("/api/admin/moderation/whitelist", {
                method: "POST", credentials: "same-origin",
                headers: { "Content-Type": "application/json", ...csrfHeaders() },
                body: JSON.stringify({ term, domainNote: root.querySelector("[data-mod-new-wl-note]")?.value || "Học thuật" })
            });
            root.querySelector("[data-mod-new-wl]").value = "";
            await loadDictionaries();
            return;
        }
        const liftBtn = ev.target.closest("[data-mod-lift]");
        if (liftBtn) {
            await fetch(`/api/admin/moderation/restrictions/${liftBtn.dataset.modLift}/lift`, {
                method: "POST", credentials: "same-origin", headers: csrfHeaders()
            });
            await Promise.all([loadAnalytics(), loadRestrictions()]);
        }
    });

    root.querySelector("[data-mod-review-filter]")?.addEventListener("change", () => void loadReviews());
    window.addEventListener("resize", () => Object.values(charts).forEach((ch) => ch?.resize()));
    void Promise.all([loadAnalytics(), loadReviews(), loadDictionaries(), loadRestrictions()]);
}
