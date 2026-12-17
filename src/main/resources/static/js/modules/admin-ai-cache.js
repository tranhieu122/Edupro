/**
 * Admin AI Response Cache & Semantic Caching Dashboard Controller (/admin/ai-cache).
 * Loads real-time MySQL + Micrometer analytics, renders 10 interactive Apache ECharts charts,
 * and manages CRUD + runtime configuration without full page reloads.
 */

const csrfHeaders = () => {
    const token = document.querySelector('meta[name="_csrf"]')?.content;
    const header = document.querySelector('meta[name="_csrf_header"]')?.content || "X-CSRF-TOKEN";
    return token ? { [header]: token } : {};
};

const fmtNum = (n) => new Intl.NumberFormat("vi-VN").format(Number(n || 0));

const escapeHtml = (s) => String(s ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");

export function initAdminAiCache() {
    const root = document.querySelector("[data-admin-ai-cache]");
    if (!root || root.dataset.aicBound === "true") return;
    root.dataset.aicBound = "true";

    let currentPeriod = "WEEK";
    let currentPage = 0;
    let activeEntryId = null;
    const charts = {};

    const statusNote = root.querySelector("[data-aic-status-note]");
    const customRange = root.querySelector("[data-aic-custom-range]");
    const fromInput = root.querySelector("[data-aic-from]");
    const toInput = root.querySelector("[data-aic-to]");
    const searchInput = root.querySelector("[data-aic-search]");
    const statusFilter = root.querySelector("[data-aic-filter-status]");
    const scopeFilter = root.querySelector("[data-aic-filter-scope]");
    const tbody = root.querySelector("[data-aic-entries-body]");
    const pagination = root.querySelector("[data-aic-pagination]");
    const configForm = root.querySelector("[data-aic-config-form]");
    const modal = root.querySelector("[data-aic-modal]");

    const getChart = (id) => {
        const el = document.getElementById(id);
        if (!el || !window.echarts) return null;
        if (!charts[id]) charts[id] = window.echarts.init(el);
        return charts[id];
    };

    const setKpi = (key, text) => {
        const el = root.querySelector(`[data-kpi="${key}"]`);
        if (el) el.textContent = text;
    };

    const setSub = (key, text) => {
        const el = root.querySelector(`[data-kpi-sub="${key}"]`);
        if (el) el.textContent = text;
    };

    const renderAnalytics = (data) => {
        const k = data.kpis || {};
        const c = data.charts || {};
        const cfg = data.config || {};

        setKpi("totalSavedEntries", fmtNum(k.totalSavedEntries));
        setSub("activeEntries", `Đang hoạt động: ${fmtNum(k.activeEntries)}`);
        setKpi("hitRatePercent", `${Number(k.hitRatePercent || 0).toFixed(1)}%`);
        setSub("eligibleRatioPercent", `Tỷ lệ đủ điều kiện: ${Number(k.eligibleRatioPercent || 0).toFixed(1)}%`);
        setKpi("totalHits", fmtNum(k.totalHits));
        setSub("exactVsSemanticSub", `Exact: ${fmtNum(k.exactHits)} · Semantic: ${fmtNum(k.semanticHits)}`);
        setKpi("totalMisses", fmtNum(k.totalMisses));
        setKpi("exactHits", fmtNum(k.exactHits));
        setKpi("semanticHits", fmtNum(k.semanticHits));
        setKpi("avoidedApiCalls", fmtNum(k.avoidedApiCalls));
        setSub("singleFlightSub", `Single-Flight gộp: ${fmtNum(k.singleFlightCoalesced)}`);
        setKpi("actualApiCalls", fmtNum(k.actualApiCalls));
        setKpi("estimatedInputTokensSaved", fmtNum(k.estimatedInputTokensSaved));
        setKpi("estimatedOutputTokensSaved", fmtNum(k.estimatedOutputTokensSaved));
        setKpi("estimatedCostSavedUsd", `$${Number(k.estimatedCostSavedUsd || 0).toFixed(4)}`);
        setKpi("avgCacheLatencyMs", `${Number(k.avgCacheLatencyMs || 0).toFixed(1)} ms`);
        setSub("latencyPercentiles", `P50: ${k.p50CacheLatencyMs || 0} · P95: ${k.p95CacheLatencyMs || 0} · P99: ${k.p99CacheLatencyMs || 0} ms`);
        setKpi("avgRagLatencyMs", `${Number(k.avgRagLatencyMs || 0).toFixed(1)} ms`);
        setKpi("memorySize", `${fmtNum(k.l1MemoryEntries)} / ${fmtNum(k.l3SemanticEntries)}`);
        setKpi("expiredEntries", fmtNum(k.expiredEntries));
        setKpi("invalidatedEntries", fmtNum(k.invalidatedEntries));

        // Advanced RAG 5.0 online operational telemetry (strictly real runtime counters)
        const r5 = data.rag5 || {};
        const setRag5 = (key, val) => {
            const el = root.querySelector(`[data-rag5="${key}"]`);
            if (el) el.textContent = val;
        };
        const strat = r5.strategyDistribution || {};
        const evid = r5.evidenceDistribution || {};
        setRag5("totalTraces", fmtNum(r5.totalRagTraces || 0));
        setRag5("strategySplit", `Fast: ${fmtNum(strat.LEVEL_1_FAST_RAG || 0)} · Std: ${fmtNum(strat.LEVEL_2_STANDARD_HYBRID || 0)} · Multi: ${fmtNum(strat.LEVEL_3_MULTI_STEP || 0)}`);
        setRag5("avgSelectedChunks", Number(r5.avgSelectedChunks || 0).toFixed(2));
        setRag5("correctiveRate", `${Number(r5.correctiveRatePercent || 0).toFixed(1)}%`);
        setRag5("correctiveSub", `Kích hoạt: ${fmtNum(r5.correctiveTriggeredCount || 0)} · Phục hồi: ${fmtNum(r5.correctiveRecoveredCount || 0)}`);
        setRag5("noEvidenceRate", `${Number(r5.noEvidenceRatePercent || 0).toFixed(1)}%`);
        setRag5("evidenceSub", `Đủ: ${fmtNum(evid.SUFFICIENT_EVIDENCE || 0)} · Thiếu: ${fmtNum(evid.NO_EVIDENCE || 0)} · Mâu thuẫn: ${fmtNum(evid.CONFLICTING_EVIDENCE || 0)}`);
        setRag5("compressionSaved", fmtNum(r5.compressionTokensSavedTotal || 0));
        setRag5("rerankLatency", `Rerank TB: ${Number(r5.avgRerankLatencyMs || 0).toFixed(1)} ms (0 API call)`);
        setRag5("citationValidity", `${Number(r5.citationValidityPercent ?? 100).toFixed(1)}%`);
        setRag5("verificationSub", `Đạt kiểm định: ${Number(r5.verificationPassRatePercent ?? 100).toFixed(1)}% (${fmtNum(r5.verificationTotal || 0)} lượt)`);

        // AI Agent & Intelligent Tool Calling 6.0 online operational telemetry
        const a6 = data.agent6 || {};
        const setA6 = (key, val) => {
            const el = root.querySelector(`[data-agent6="${key}"]`);
            if (el) el.textContent = val;
        };
        const a6Modes = a6.modeDistribution || {};
        const multiTotal = Number(a6Modes.MODE_4_MULTI_TOOL || 0) + Number(a6Modes.MODE_5_BOUNDED_AGENTIC || 0);
        setA6("totalTasks", fmtNum(a6.totalTasks || 0));
        setA6("modeSplit", `Local: ${fmtNum(a6Modes.MODE_1_LOCAL_TOOL || 0)} · Single: ${fmtNum(a6Modes.MODE_3_SINGLE_TOOL || 0)} · Multi: ${fmtNum(multiTotal)}`);
        setA6("completionRate", `${Number(a6.taskCompletionRatePercent ?? 100).toFixed(1)}%`);
        setA6("stateSplit", `Xong: ${fmtNum(a6.completedTasks || 0)} · Một phần: ${fmtNum(a6.partialTasks || 0)} · Lỗi: ${fmtNum(a6.failedTasks || 0)}`);
        setA6("toolCalls", fmtNum(a6.totalToolCalls || 0));
        setA6("toolSuccessSub", `Thành công: ${Number(a6.toolSuccessRatePercent ?? 100).toFixed(1)}% · TB: ${Number(a6.avgToolCallsPerTask || 0).toFixed(2)} tool/task`);
        setA6("toolCacheRate", `${Number(a6.toolCacheHitRatePercent || 0).toFixed(1)}%`);
        setA6("toolCacheSub", `Hits: ${fmtNum(a6.toolCacheHits || 0)} · Công cụ đăng ký: ${fmtNum(a6.registeredToolsCount || 0)}`);
        setA6("blockedOrDenied", fmtNum(Number(a6.blockedTasks || 0) + Number(a6.toolDenialCount || 0)));
        setA6("securitySub", `Xác nhận: ${fmtNum(a6.confirmationTriggered || 0)} · Chống trùng: ${fmtNum(a6.duplicatePrevented || 0)}`);
        setA6("avgTaskLatency", `${Number(a6.avgTaskLatencyMs || 0).toFixed(1)} ms`);
        setA6("avgToolLatency", `Tool TB: ${Number(a6.avgToolLatencyMs || 0).toFixed(1)} ms (0đ LLM local)`);

        // Populate runtime config form
        if (configForm) {
            configForm.enabled.checked = !!cfg.enabled;
            configForm.exactEnabled.checked = !!cfg.exactEnabled;
            configForm.semanticEnabled.checked = !!cfg.semanticEnabled;
            configForm.similarityThreshold.value = cfg.similarityThreshold ?? 0.86;
            configForm.maxL1Entries.value = cfg.maxL1Entries ?? 1000;
            configForm.l1TtlMinutes.value = cfg.l1TtlMinutes ?? 30;
            configForm.ttlBasicKnowledgeDays.value = cfg.ttlBasicKnowledgeDays ?? 90;
            configForm.ttlLearningGuideDays.value = cfg.ttlLearningGuideDays ?? 30;
            configForm.ttlRepoGroundedDays.value = cfg.ttlRepoGroundedDays ?? 14;
            configForm.ttlWebSearchHours.value = cfg.ttlWebSearchHours ?? 6;
        }

        const labels = c.timelineLabels || [];

        // 1. Hit vs Miss
        getChart("aicChartHitMiss")?.setOption({
            tooltip: { trigger: "axis" },
            legend: { bottom: 0 },
            grid: { top: 20, left: 42, right: 16, bottom: 36 },
            xAxis: { type: "category", data: labels },
            yAxis: { type: "value" },
            series: [
                { name: "Cache Hit", type: "line", smooth: true, data: c.hitVsMiss?.hits || [], itemStyle: { color: "#10b981" }, areaStyle: { opacity: 0.14 } },
                { name: "Cache Miss", type: "line", smooth: true, data: c.hitVsMiss?.misses || [], itemStyle: { color: "#f59e0b" } }
            ]
        });

        // 2. Exact vs Semantic
        getChart("aicChartExactSemantic")?.setOption({
            tooltip: { trigger: "axis" },
            legend: { bottom: 0 },
            grid: { top: 20, left: 42, right: 16, bottom: 36 },
            xAxis: { type: "category", data: labels },
            yAxis: { type: "value" },
            series: [
                { name: "Exact Hit", type: "bar", stack: "hits", data: c.exactVsSemantic?.exact || [], itemStyle: { color: "#2563eb" } },
                { name: "Semantic Hit", type: "bar", stack: "hits", data: c.exactVsSemantic?.semantic || [], itemStyle: { color: "#0ea5e9" } }
            ]
        });

        // 3. OpenAI API Calls vs Avoided
        getChart("aicChartApiCalls")?.setOption({
            tooltip: { trigger: "axis" },
            legend: { bottom: 0 },
            grid: { top: 20, left: 42, right: 16, bottom: 36 },
            xAxis: { type: "category", data: labels },
            yAxis: { type: "value" },
            series: [
                { name: "API thực tế", type: "bar", data: c.apiCalls?.actual || [], itemStyle: { color: "#ef4444" } },
                { name: "Tránh được", type: "bar", data: c.apiCalls?.avoided || [], itemStyle: { color: "#10b981" } }
            ]
        });

        // 4. Tokens Saved
        getChart("aicChartTokens")?.setOption({
            tooltip: { trigger: "axis" },
            legend: { bottom: 0 },
            grid: { top: 20, left: 54, right: 16, bottom: 36 },
            xAxis: { type: "category", data: labels },
            yAxis: { type: "value" },
            series: [
                { name: "Input Tokens", type: "bar", stack: "tok", data: c.tokensSaved?.input || [], itemStyle: { color: "#3b82f6" } },
                { name: "Output Tokens", type: "bar", stack: "tok", data: c.tokensSaved?.output || [], itemStyle: { color: "#14b8a6" } }
            ]
        });

        // 5. Cost Saved USD
        getChart("aicChartCost")?.setOption({
            tooltip: { trigger: "axis" },
            grid: { top: 20, left: 54, right: 16, bottom: 28 },
            xAxis: { type: "category", data: labels },
            yAxis: { type: "value", axisLabel: { formatter: "${value}" } },
            series: [
                { name: "Tiết kiệm (USD)", type: "line", smooth: true, data: c.costSaved?.usd || [], itemStyle: { color: "#059669" }, areaStyle: { opacity: 0.18 } }
            ]
        });

        // 6. Latency Comparison
        const lat = c.latencyComparison || {};
        getChart("aicChartLatency")?.setOption({
            tooltip: { trigger: "axis" },
            grid: { top: 20, left: 54, right: 16, bottom: 28 },
            xAxis: { type: "category", data: ["Cache TB", "Cache P50", "Cache P95", "Cache P99", "RAG/LLM TB"] },
            yAxis: { type: "value", name: "ms" },
            series: [{
                type: "bar",
                data: [
                    { value: lat.cacheAvgMs || 0, itemStyle: { color: "#10b981" } },
                    { value: lat.cacheP50Ms || 0, itemStyle: { color: "#34d399" } },
                    { value: lat.cacheP95Ms || 0, itemStyle: { color: "#3b82f6" } },
                    { value: lat.cacheP99Ms || 0, itemStyle: { color: "#6366f1" } },
                    { value: lat.ragAvgMs || 0, itemStyle: { color: "#f97316" } }
                ]
            }]
        });

        // 7. Top 10 Reused Questions
        const topQ = (c.topQuestions || []).slice(0, 10).reverse();
        getChart("aicChartTopQuestions")?.setOption({
            tooltip: { trigger: "axis" },
            grid: { top: 10, left: 160, right: 24, bottom: 24 },
            xAxis: { type: "value" },
            yAxis: {
                type: "category",
                data: topQ.map((q) => q.question.length > 26 ? `${q.question.slice(0, 26)}…` : q.question)
            },
            series: [{ name: "Lượt dùng lại", type: "bar", data: topQ.map((q) => q.hitCount), itemStyle: { color: "#2563eb" } }]
        });

        // 8. Top Topics
        const topics = c.topTopics || [];
        getChart("aicChartTopTopics")?.setOption({
            tooltip: { trigger: "item" },
            legend: { bottom: 0 },
            series: [{
                name: "Chủ đề",
                type: "pie",
                radius: ["42%", "70%"],
                data: topics.map((t) => ({ name: t.topic, value: Math.max(t.hits, t.entries) }))
            }]
        });

        // 9. Status Distribution
        const st = c.statusDistribution || {};
        getChart("aicChartStatus")?.setOption({
            tooltip: { trigger: "item" },
            legend: { bottom: 0 },
            series: [{
                type: "pie",
                radius: ["42%", "70%"],
                data: [
                    { name: "ACTIVE", value: st.active || 0, itemStyle: { color: "#10b981" } },
                    { name: "EXPIRED", value: st.expired || 0, itemStyle: { color: "#f59e0b" } },
                    { name: "INVALIDATED", value: st.invalidated || 0, itemStyle: { color: "#ef4444" } }
                ]
            }]
        });

        // 10. Cache Growth
        const g = c.cacheGrowth || {};
        getChart("aicChartGrowth")?.setOption({
            tooltip: { trigger: "axis" },
            legend: { bottom: 0 },
            grid: { top: 20, left: 42, right: 16, bottom: 36 },
            xAxis: { type: "category", data: g.labels || [] },
            yAxis: { type: "value" },
            series: [
                { name: "Thêm mới", type: "bar", data: g.newEntries || [], itemStyle: { color: "#38bdf8" } },
                { name: "Tích lũy", type: "line", smooth: true, data: g.cumulative || [], itemStyle: { color: "#0284c7" } }
            ]
        });

        if (statusNote) {
            statusNote.textContent = `Cập nhật lúc ${new Date().toLocaleTimeString("vi-VN")} · Model embedding cục bộ: ${cfg.embeddingModel || "local"}`;
        }

        // Long-Term Memory & Backfill metrics
        const mem = data.memory || {};
        const setMem = (k, t) => { const el = root.querySelector(`[data-mem="${k}"]`); if (el) el.textContent = t; };
        const setMemSub = (k, t) => { const el = root.querySelector(`[data-mem-sub="${k}"]`); if (el) el.textContent = t; };
        setMem("convMsg", `${fmtNum(mem.totalConversations)} / ${fmtNum(mem.totalMessages)}`);
        setMemSub("indexedConv", `Đã lập chỉ mục: ${fmtNum(mem.indexedConversations)} hội thoại`);
        setMem("completion", `${Number(mem.backfillCompletionPercent || 0).toFixed(1)}%`);
        setMemSub("jobStatus", `Trạng thái: ${mem.backfillJobStatus || "IDLE"} · Shared promoted: ${fmtNum(mem.backfillSharedPromoted)}`);
        setMem("personalUnindexed", `${fmtNum(mem.personalMemoryCount)} / ${fmtNum(mem.unindexedMessages)}`);
        setMemSub("skippedErr", `Bỏ qua bảo mật: ${fmtNum(mem.skippedSecurityRecords)} · Lỗi: ${fmtNum(mem.errorRecords)}`);
        setMem("recallCross", `${fmtNum(mem.memoryRecallHits)} / ${fmtNum(mem.crossSessionHits)}`);
        setMemSub("recallLatency", `Độ trễ TB: ${Number(mem.avgMemoryRetrievalLatencyMs || 0).toFixed(1)} ms · Embedding: ${mem.embeddingStatus || "READY"}`);
        setMem("hybridSynth", fmtNum(mem.hybridSynthesisHits));
        setMemSub("hybridSynthSub", `Semantic Ref: ${fmtNum(mem.semanticReferenceHits)} · Token bộ nhớ: ${fmtNum(mem.memoryTokensUsedInPeriod)}`);
        setMem("verifiedKnow", fmtNum(mem.verifiedKnowledgeCount));
        setMemSub("unverifiedKnow", `Chờ xác minh: ${fmtNum(mem.unverifiedKnowledgeCount)} · Lỗi truy xuất: ${fmtNum(mem.memoryRetrievalErrors)}`);
        setMem("negFeedbackRate", `${Number(mem.negativeFeedbackRatePercent || 0).toFixed(1)}%`);
        setMemSub("feedbackDetail", `Thích: ${fmtNum(mem.positiveFeedbackCount)} · Không thích: ${fmtNum(mem.negativeFeedbackCount)}`);
        setMem("invAudit", fmtNum(mem.invalidationAuditCount));
    };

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
        const params = new URLSearchParams({ period: currentPeriod });
        if (currentPeriod === "CUSTOM") {
            if (fromInput?.value) params.set("from", fromInput.value);
            if (toInput?.value) params.set("to", toInput.value);
        }
        const data = await safeFetchJson(`/api/admin/ai-cache/analytics?${params}`);
        if (!data) return;
        renderAnalytics(data);
    };

    const loadEntries = async () => {
        if (!tbody) return;
        const params = new URLSearchParams({
            page: String(currentPage),
            size: "15",
            keyword: searchInput?.value?.trim() || "",
            status: statusFilter?.value || "",
            accessScope: scopeFilter?.value || ""
        });
        const data = await safeFetchJson(`/api/admin/ai-cache/entries?${params}`);
        if (!data) return;
        const items = data.items || [];
        tbody.textContent = "";
        if (!items.length) {
            const tr = document.createElement("tr");
            const td = document.createElement("td");
            td.colSpan = 8;
            td.className = "aic-empty";
            td.textContent = "Chưa có mục bộ nhớ AI nào khớp bộ lọc.";
            tr.appendChild(td);
            tbody.appendChild(tr);
        } else {
            items.forEach((e) => {
                const tr = document.createElement("tr");
                const idNum = String(Number(e.id) || 0);
                const statusSlug = String(e.status || "").toLowerCase().replace(/[^a-z0-9_-]/g, "");

                const tdId = document.createElement("td");
                tdId.textContent = `#${idNum}`;

                const tdQ = document.createElement("td");
                tdQ.className = "aic-q-cell";
                tdQ.textContent = e.originalQuestion ?? "";

                const tdTopic = document.createElement("td");
                const tagSpan = document.createElement("span");
                tagSpan.className = "aic-tag";
                tagSpan.textContent = e.topic ?? "";
                const intentSmall = document.createElement("small");
                intentSmall.textContent = e.intent ?? "";
                tdTopic.append(tagSpan, " ", intentSmall);

                const tdScope = document.createElement("td");
                const scopeSpan = document.createElement("span");
                scopeSpan.className = `aic-scope ${e.accessScope === "ADMIN_WEB" ? "is-admin" : "is-public"}`;
                scopeSpan.textContent = e.accessScope ?? "";
                tdScope.appendChild(scopeSpan);

                const tdHits = document.createElement("td");
                const hitsStrong = document.createElement("strong");
                hitsStrong.textContent = fmtNum(e.hitCount);
                tdHits.appendChild(hitsStrong);

                const tdStatus = document.createElement("td");
                const statusSpan = document.createElement("span");
                statusSpan.className = `aic-status is-${statusSlug}`;
                statusSpan.textContent = e.status ?? "";
                tdStatus.appendChild(statusSpan);

                const tdExp = document.createElement("td");
                tdExp.textContent = e.expiresAt ? String(e.expiresAt).replace("T", " ").slice(0, 16) : "—";

                const tdAct = document.createElement("td");
                tdAct.className = "aic-row-actions";
                const makeBtn = (cls, attr, label) => {
                    const b = document.createElement("button");
                    b.type = "button";
                    b.className = cls;
                    b.setAttribute(attr, idNum);
                    b.textContent = label;
                    return b;
                };
                tdAct.append(
                    makeBtn("btn-link", "data-aic-view", "Xem/Sửa"), " ",
                    makeBtn("btn-link text-warn", "data-aic-invalidate", "Hủy"), " ",
                    makeBtn("btn-link text-danger", "data-aic-delete", "Xóa")
                );

                tr.append(tdId, tdQ, tdTopic, tdScope, tdHits, tdStatus, tdExp, tdAct);
                tbody.appendChild(tr);
            });
        }

        const totalPages = Number(data.totalPages || 0);
        if (pagination) {
            pagination.textContent = "";
            if (totalPages > 1) {
                const prevBtn = document.createElement("button");
                prevBtn.type = "button";
                prevBtn.className = "btn btn-secondary btn-sm";
                prevBtn.setAttribute("data-aic-page", String(currentPage - 1));
                prevBtn.disabled = currentPage <= 0;
                prevBtn.textContent = "← Trước";

                const info = document.createElement("span");
                info.textContent = `Trang ${currentPage + 1} / ${totalPages} (${fmtNum(data.totalElements)} mục)`;

                const nextBtn = document.createElement("button");
                nextBtn.type = "button";
                nextBtn.className = "btn btn-secondary btn-sm";
                nextBtn.setAttribute("data-aic-page", String(currentPage + 1));
                nextBtn.disabled = currentPage + 1 >= totalPages;
                nextBtn.textContent = "Sau →";

                pagination.append(prevBtn, " ", info, " ", nextBtn);
            }
        }
    };

    const openDetailModal = async (id) => {
        const d = await safeFetchJson(`/api/admin/ai-cache/entries/${encodeURIComponent(id)}`);
        if (!d) return;
        activeEntryId = d.id;
        const qInput = root.querySelector("[data-aic-modal-question]");
        const aInput = root.querySelector("[data-aic-modal-answer]");
        const appInput = root.querySelector("[data-aic-modal-approve]");
        const extInput = root.querySelector("[data-aic-modal-extend]");
        if (qInput) qInput.value = d.originalQuestion || "";
        if (aInput) aInput.value = d.answerMarkdown || "";
        if (appInput) appInput.checked = !!d.adminApproved;
        if (extInput) extInput.value = "0";
        const metaHost = root.querySelector("[data-aic-modal-meta]");
        if (metaHost) {
            metaHost.textContent = "";
            const metaItems = [
                `ID: #${Number(d.id) || 0}`,
                `Phạm vi: ${d.accessScope ?? ""}`,
                `Hit: ${fmtNum(d.hitCount)}`,
                `Độ tương đồng TB: ${d.avgSimilarity ?? 1.0}`,
                `Model: ${d.modelVersion || ""}`,
                `Trạng thái: ${d.status ?? ""}`
            ];
            metaItems.forEach((txt) => {
                const span = document.createElement("span");
                span.textContent = txt;
                metaHost.appendChild(span);
            });
        }
        modal.hidden = false;
    };

    root.addEventListener("click", async (event) => {
        const periodBtn = event.target.closest("[data-aic-period]");
        if (periodBtn) {
            currentPeriod = periodBtn.dataset.aicPeriod;
            root.querySelectorAll("[data-aic-period]").forEach((b) => b.classList.toggle("is-active", b === periodBtn));
            if (customRange) customRange.hidden = currentPeriod !== "CUSTOM";
            if (currentPeriod !== "CUSTOM") await loadAnalytics();
            return;
        }
        if (event.target.closest("[data-aic-apply-custom]")) {
            await loadAnalytics();
            return;
        }
        if (event.target.closest('[data-aic-action="refresh"]')) {
            await Promise.all([loadAnalytics(), loadEntries()]);
            return;
        }
        const memBtn = event.target.closest("[data-aic-memory-action]");
        if (memBtn) {
            const act = memBtn.dataset.aicMemoryAction;
            const endpointMap = {
                backfill: "/api/admin/ai-cache/memory/backfill",
                pause: "/api/admin/ai-cache/memory/backfill/pause",
                resume: "/api/admin/ai-cache/memory/backfill/resume",
                retry: "/api/admin/ai-cache/memory/backfill/retry-failed"
            };
            const url = endpointMap[act];
            if (url) {
                const res = await fetch(url, { method: "POST", credentials: "same-origin", headers: csrfHeaders() });
                if (res.ok) await Promise.all([loadAnalytics(), loadEntries()]);
            }
            return;
        }
        if (event.target.closest('[data-aic-action="purge"]')) {
            const res = await fetch("/api/admin/ai-cache/purge-expired", {
                method: "POST",
                credentials: "same-origin",
                headers: csrfHeaders()
            });
            if (res.ok) {
                await Promise.all([loadAnalytics(), loadEntries()]);
            }
            return;
        }
        if (event.target.closest("[data-aic-save-config]") && configForm) {
            const payload = {
                enabled: configForm.enabled.checked,
                exactEnabled: configForm.exactEnabled.checked,
                semanticEnabled: configForm.semanticEnabled.checked,
                similarityThreshold: Number(configForm.similarityThreshold.value),
                maxL1Entries: Number(configForm.maxL1Entries.value),
                l1TtlMinutes: Number(configForm.l1TtlMinutes.value),
                ttlBasicKnowledgeDays: Number(configForm.ttlBasicKnowledgeDays.value),
                ttlLearningGuideDays: Number(configForm.ttlLearningGuideDays.value),
                ttlRepoGroundedDays: Number(configForm.ttlRepoGroundedDays.value),
                ttlWebSearchHours: Number(configForm.ttlWebSearchHours.value)
            };
            const res = await fetch("/api/admin/ai-cache/config", {
                method: "POST",
                credentials: "same-origin",
                headers: { "Content-Type": "application/json", ...csrfHeaders() },
                body: JSON.stringify(payload)
            });
            if (res.ok) await loadAnalytics();
            return;
        }
        const viewBtn = event.target.closest("[data-aic-view]");
        if (viewBtn) {
            await openDetailModal(viewBtn.dataset.aicView);
            return;
        }
        const invBtn = event.target.closest("[data-aic-invalidate]");
        if (invBtn) {
            const res = await fetch(`/api/admin/ai-cache/entries/${invBtn.dataset.aicInvalidate}/invalidate`, {
                method: "POST",
                credentials: "same-origin",
                headers: { "Content-Type": "application/json", ...csrfHeaders() },
                body: JSON.stringify({ reason: "ADMIN_MANUAL_INVALIDATE" })
            });
            if (res.ok) await Promise.all([loadAnalytics(), loadEntries()]);
            return;
        }
        const delBtn = event.target.closest("[data-aic-delete]");
        if (delBtn) {
            const res = await fetch(`/api/admin/ai-cache/entries/${delBtn.dataset.aicDelete}`, {
                method: "DELETE",
                credentials: "same-origin",
                headers: csrfHeaders()
            });
            if (res.ok) await Promise.all([loadAnalytics(), loadEntries()]);
            return;
        }
        const pageBtn = event.target.closest("[data-aic-page]");
        if (pageBtn && !pageBtn.disabled) {
            currentPage = Number(pageBtn.dataset.aicPage);
            await loadEntries();
            return;
        }
        if (event.target.closest("[data-aic-modal-close]")) {
            modal.hidden = true;
            return;
        }
        if (event.target.closest("[data-aic-modal-save]") && activeEntryId) {
            const body = {
                answerMarkdown: root.querySelector("[data-aic-modal-answer]").value,
                adminApproved: root.querySelector("[data-aic-modal-approve]").checked,
                extendDays: Number(root.querySelector("[data-aic-modal-extend]").value || 0)
            };
            const res = await fetch(`/api/admin/ai-cache/entries/${activeEntryId}/update`, {
                method: "POST",
                credentials: "same-origin",
                headers: { "Content-Type": "application/json", ...csrfHeaders() },
                body: JSON.stringify(body)
            });
            if (res.ok) {
                modal.hidden = true;
                await Promise.all([loadAnalytics(), loadEntries()]);
            }
            return;
        }
        if (event.target.closest("[data-aic-save-mem3]") && mem3Form) {
            const payload = {
                semanticWeight: Number(mem3Form.semanticWeight.value),
                keywordWeight: Number(mem3Form.keywordWeight.value),
                contextWeight: Number(mem3Form.contextWeight.value),
                qualityWeight: Number(mem3Form.qualityWeight.value),
                recencyWeight: Number(mem3Form.recencyWeight.value),
                retrievalCandidates: Number(mem3Form.retrievalCandidates.value),
                rerankingCandidates: Number(mem3Form.rerankingCandidates.value),
                finalMemories: Number(mem3Form.finalMemories.value),
                memoryTokenBudget: Number(mem3Form.memoryTokenBudget.value),
                semanticDirectThreshold: Number(mem3Form.semanticDirectThreshold.value),
                semanticReferenceThreshold: Number(mem3Form.semanticReferenceThreshold.value),
                negativeFeedbackInvalidateThreshold: Number(mem3Form.negativeFeedbackInvalidateThreshold.value),
                scheduledConsolidationEnabled: mem3Form.scheduledConsolidationEnabled.checked
            };
            const res = await fetch("/api/admin/ai-cache/memory-config", {
                method: "POST",
                credentials: "same-origin",
                headers: { "Content-Type": "application/json", ...csrfHeaders() },
                body: JSON.stringify(payload)
            });
            if (res.ok) await loadMemory3Config();
            return;
        }
        const verifyKnowBtn = event.target.closest("[data-aic-know-verify]");
        if (verifyKnowBtn) {
            const res = await fetch(`/api/admin/ai-cache/knowledge/${verifyKnowBtn.dataset.aicKnowVerify}/verify`, {
                method: "POST",
                credentials: "same-origin",
                headers: { "Content-Type": "application/json", ...csrfHeaders() },
                body: JSON.stringify({ promoteToShared: true })
            });
            if (res.ok) await Promise.all([loadAnalytics(), loadSharedKnowledge()]);
            return;
        }
        const invKnowBtn = event.target.closest("[data-aic-know-invalidate]");
        if (invKnowBtn) {
            const res = await fetch(`/api/admin/ai-cache/knowledge/${invKnowBtn.dataset.aicKnowInvalidate}/invalidate`, {
                method: "POST",
                credentials: "same-origin",
                headers: { "Content-Type": "application/json", ...csrfHeaders() },
                body: JSON.stringify({ reason: "ADMIN_MANUAL_INVALIDATE" })
            });
            if (res.ok) await Promise.all([loadAnalytics(), loadSharedKnowledge(), loadInvalidations()]);
            return;
        }
        const delKnowBtn = event.target.closest("[data-aic-know-delete]");
        if (delKnowBtn) {
            const res = await fetch(`/api/admin/ai-cache/knowledge/${delKnowBtn.dataset.aicKnowDelete}`, {
                method: "DELETE",
                credentials: "same-origin",
                headers: csrfHeaders()
            });
            if (res.ok) await Promise.all([loadAnalytics(), loadSharedKnowledge()]);
        }
    });

    const mem3Form = root.querySelector("[data-aic-mem3-form]");
    const knowBody = root.querySelector("[data-aic-knowledge-body]");
    const knowSearch = root.querySelector("[data-aic-know-search]");
    const knowStatus = root.querySelector("[data-aic-know-status]");
    const knowCreateForm = root.querySelector("[data-aic-know-create-form]");
    const invBody = root.querySelector("[data-aic-invalidations-body]");

    const loadMemory3Config = async () => {
        if (!mem3Form) return;
        const cfg = await safeFetchJson("/api/admin/ai-cache/memory-config");
        if (!cfg) return;
        if (cfg.semanticWeight != null) mem3Form.semanticWeight.value = cfg.semanticWeight;
        if (cfg.keywordWeight != null) mem3Form.keywordWeight.value = cfg.keywordWeight;
        if (cfg.contextWeight != null) mem3Form.contextWeight.value = cfg.contextWeight;
        if (cfg.qualityWeight != null) mem3Form.qualityWeight.value = cfg.qualityWeight;
        if (cfg.recencyWeight != null) mem3Form.recencyWeight.value = cfg.recencyWeight;
        if (cfg.retrievalCandidates != null) mem3Form.retrievalCandidates.value = cfg.retrievalCandidates;
        if (cfg.rerankingCandidates != null) mem3Form.rerankingCandidates.value = cfg.rerankingCandidates;
        if (cfg.finalMemories != null) mem3Form.finalMemories.value = cfg.finalMemories;
        if (cfg.memoryTokenBudget != null) mem3Form.memoryTokenBudget.value = cfg.memoryTokenBudget;
        if (cfg.semanticDirectThreshold != null) mem3Form.semanticDirectThreshold.value = cfg.semanticDirectThreshold;
        if (cfg.semanticReferenceThreshold != null) mem3Form.semanticReferenceThreshold.value = cfg.semanticReferenceThreshold;
        if (cfg.negativeFeedbackInvalidateThreshold != null) mem3Form.negativeFeedbackInvalidateThreshold.value = cfg.negativeFeedbackInvalidateThreshold;
        if (cfg.scheduledConsolidationEnabled != null) mem3Form.scheduledConsolidationEnabled.checked = !!cfg.scheduledConsolidationEnabled;
    };

    const loadSharedKnowledge = async () => {
        if (!knowBody) return;
        const params = new URLSearchParams({
            keyword: knowSearch?.value?.trim() || "",
            status: knowStatus?.value || "",
            size: "12"
        });
        const data = await safeFetchJson(`/api/admin/ai-cache/knowledge?${params}`);
        if (!data) return;
        const items = data.items || [];
        knowBody.textContent = "";
        if (!items.length) {
            const tr = document.createElement("tr");
            const td = document.createElement("td");
            td.colSpan = 7;
            td.className = "aic-empty";
            td.textContent = "Chưa có mục tri thức ngữ nghĩa nào.";
            tr.appendChild(td);
            knowBody.appendChild(tr);
            return;
        }
        items.forEach((k) => {
            const idNum = String(Number(k.id) || 0);
            const tr = document.createElement("tr");
            const tdId = document.createElement("td");
            tdId.textContent = `#${idNum}`;

            const tdTitle = document.createElement("td");
            tdTitle.className = "aic-q-cell";
            const tag = document.createElement("span");
            tag.className = "aic-tag";
            tag.textContent = k.topic ?? "";
            const strong = document.createElement("strong");
            strong.textContent = k.title ?? "";
            tdTitle.append(tag, " ", strong);

            const tdStatus = document.createElement("td");
            const st = document.createElement("span");
            st.className = `aic-status is-${k.verificationStatus === "VERIFIED" ? "active" : k.verificationStatus === "INVALIDATED" ? "invalidated" : "expired"}`;
            st.textContent = k.verificationStatus ?? "";
            tdStatus.appendChild(st);

            const tdScore = document.createElement("td");
            tdScore.textContent = Number(k.qualityScore || 0).toFixed(2);

            const tdFb = document.createElement("td");
            tdFb.textContent = `+${fmtNum(k.positiveFeedbackCount)} / -${fmtNum(k.negativeFeedbackCount)}`;

            const tdAcc = document.createElement("td");
            tdAcc.textContent = fmtNum(k.accessCount);

            const tdAct = document.createElement("td");
            tdAct.className = "aic-row-actions";
            const mkBtn = (cls, attr, label) => {
                const b = document.createElement("button");
                b.type = "button";
                b.className = cls;
                b.setAttribute(attr, idNum);
                b.textContent = label;
                return b;
            };
            if (k.verificationStatus !== "VERIFIED") {
                tdAct.append(mkBtn("btn-link", "data-aic-know-verify", "Xác minh"), " ");
            }
            tdAct.append(
                mkBtn("btn-link text-warn", "data-aic-know-invalidate", "Hủy"), " ",
                mkBtn("btn-link text-danger", "data-aic-know-delete", "Xóa")
            );
            tr.append(tdId, tdTitle, tdStatus, tdScore, tdFb, tdAcc, tdAct);
            knowBody.appendChild(tr);
        });
    };

    const loadInvalidations = async () => {
        if (!invBody) return;
        const data = await safeFetchJson("/api/admin/ai-cache/invalidations");
        if (!data) return;
        const items = data.items || [];
        invBody.textContent = "";
        if (!items.length) {
            const tr = document.createElement("tr");
            const td = document.createElement("td");
            td.colSpan = 6;
            td.className = "aic-empty";
            td.textContent = "Chưa có bản ghi vô hiệu hóa nào.";
            tr.appendChild(td);
            invBody.appendChild(tr);
            return;
        }
        items.slice(0, 20).forEach((inv) => {
            const tr = document.createElement("tr");
            const tdId = document.createElement("td");
            tdId.textContent = `#${Number(inv.id) || 0}`;

            const tdType = document.createElement("td");
            const tag = document.createElement("span");
            tag.className = "aic-tag";
            tag.textContent = inv.targetType ?? "";
            tdType.appendChild(tag);

            const tdTarget = document.createElement("td");
            tdTarget.textContent = `${inv.targetId ? `#${inv.targetId}` : "—"}${inv.documentId ? ` · Doc#${inv.documentId}` : ""}`;

            const tdReason = document.createElement("td");
            tdReason.textContent = inv.reason ?? "";

            const tdBy = document.createElement("td");
            tdBy.textContent = inv.triggeredBy ?? "";

            const tdAt = document.createElement("td");
            tdAt.textContent = inv.createdAt ? String(inv.createdAt).replace("T", " ").slice(0, 19) : "—";

            tr.append(tdId, tdType, tdTarget, tdReason, tdBy, tdAt);
            invBody.appendChild(tr);
        });
    };

    knowCreateForm?.addEventListener("submit", async (e) => {
        e.preventDefault();
        const payload = {
            topic: knowCreateForm.topic.value.trim(),
            title: knowCreateForm.title.value.trim(),
            keywords: knowCreateForm.keywords.value.trim(),
            sourceReferences: knowCreateForm.sourceReferences.value.trim(),
            content: knowCreateForm.content.value.trim(),
            verified: knowCreateForm.verified.checked
        };
        const res = await fetch("/api/admin/ai-cache/knowledge", {
            method: "POST",
            credentials: "same-origin",
            headers: { "Content-Type": "application/json", ...csrfHeaders() },
            body: JSON.stringify(payload)
        });
        if (res.ok) {
            knowCreateForm.reset();
            await Promise.all([loadAnalytics(), loadSharedKnowledge()]);
        }
    });

    let knowTimer = null;
    knowSearch?.addEventListener("input", () => {
        window.clearTimeout(knowTimer);
        knowTimer = window.setTimeout(() => void loadSharedKnowledge(), 250);
    });
    knowStatus?.addEventListener("change", () => void loadSharedKnowledge());

    let searchTimer = null;
    searchInput?.addEventListener("input", () => {
        window.clearTimeout(searchTimer);
        searchTimer = window.setTimeout(() => {
            currentPage = 0;
            void loadEntries();
        }, 250);
    });
    statusFilter?.addEventListener("change", () => { currentPage = 0; void loadEntries(); });
    scopeFilter?.addEventListener("change", () => { currentPage = 0; void loadEntries(); });

    const setSys = (key, text) => {
        const el = root.querySelector(`[data-sys="${key}"]`);
        if (el) el.textContent = text;
    };

    const renderSystemIntelligence = (data) => {
        const t = data?.telemetry;
        const m = data?.localEmbeddingModel;
        const idx = data?.embeddingIndex;
        if (t) {
            root.querySelectorAll("[data-ai-mode-btn]").forEach((btn) => {
                btn.classList.toggle("is-active", btn.dataset.aiModeBtn === t.processingMode);
            });
            setSys("modeStatus", `Đang chạy: ${t.processingMode} (cập nhật bởi ${t.updatedBy || "system"})`);
            setSys("zeroApiRate", `${t.zeroApiCallRatePercent ?? 100}%`);
            setSys("querySplit", `Cục bộ: ${fmtNum(t.localQueries)} · OpenAI: ${fmtNum(t.openAiQueries)}`);
            setSys("circuitState", t.openAiCircuitOpen ? "OPEN (Hạ cấp cục bộ)" : "CLOSED (Ổn định)");
            setSys("fallbackCount", `Fallback: ${fmtNum(t.fallbackCount)} · Lỗi: ${t.lastOpenAiError || "NONE"}`);
            const cpuText = t.processCpuLoadPercent >= 0 ? ` · CPU ${t.processCpuLoadPercent}%` : "";
            setSys("jvmMemory", `${fmtNum(t.usedMemoryMb)} / ${fmtNum(t.maxMemoryMb)} MB (${t.memoryUsagePercent}%)${cpuText}`);
            setSys("jvmLatency", `P50/P95/P99: ${t.p50LatencyMs} / ${t.p95LatencyMs} / ${t.p99LatencyMs} ms`);
        }
        if (m) {
            setSys("localModelStatus", m.healthy ? "READY (LOCAL)" : "DEGRADED");
            const embCount = t ? fmtNum(t.localEmbeddingCount) : "0";
            const prov = idx?.activeProvider || "LOCAL";
            setSys("localModelDetail", `${m.modelId} (${m.dimensions}d · ${prov}) · ${embCount} lượt`);
        }
        const py = data?.pythonAiService;
        if (py) {
            setSys("pythonStatus", py.status || "DISABLED");
            const rss = py.pythonRssMb ? ` · RSS ${py.pythonRssMb} MB` : "";
            const lat = py.p50LatencyMs ? ` · P50 ${py.p50LatencyMs} ms` : "";
            setSys("pythonDetail", `Profile ${py.resourceProfile || "LIGHT"}${rss}${lat} · Calls: ${fmtNum(py.totalCalls || 0)}`);
        }
    };

    const loadSystemIntelligence = async () => {
        try {
            const res = await fetch("/api/admin/ai-cache/system-intelligence", { credentials: "same-origin" });
            if (res.ok) renderSystemIntelligence(await res.json());
        } catch (_) { /* Non-blocking telemetry panel */ }
    };

    root.querySelectorAll("[data-ai-mode-btn]").forEach((btn) => {
        btn.addEventListener("click", async () => {
            const mode = btn.dataset.aiModeBtn;
            if (!mode) return;
            const res = await fetch("/api/admin/ai-cache/processing-mode", {
                method: "POST",
                credentials: "same-origin",
                headers: { "Content-Type": "application/json", ...csrfHeaders() },
                body: JSON.stringify({ mode })
            });
            if (res.ok) {
                await loadSystemIntelligence();
            }
        });
    });

    window.addEventListener("resize", () => {
        Object.values(charts).forEach((ch) => ch?.resize());
    });

    void Promise.all([loadAnalytics(), loadEntries(), loadMemory3Config(), loadSharedKnowledge(), loadInvalidations(), loadSystemIntelligence()]);
}
