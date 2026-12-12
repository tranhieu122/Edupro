/**
 * EduRepo AI Training Center Frontend Controller (Admin-only).
 * Strict XSS safety: builds all dynamic nodes via createElement + textContent.
 */
const root = document.querySelector("[data-admin-ai-training]");
if (root) {
    const csrfToken = document.querySelector('meta[name="_csrf"]')?.getAttribute("content") || "";
    const csrfHeader = document.querySelector('meta[name="_csrf_header"]')?.getAttribute("content") || "X-CSRF-TOKEN";
    let lossChart = null;
    let pollTimer = null;

    const setText = (key, val) => {
        const el = root.querySelector(`[data-ait="${key}"]`);
        if (el) el.textContent = val;
    };

    const apiFetch = async (url, options = {}) => {
        const headers = { Accept: "application/json", ...(options.headers || {}) };
        if (options.method && options.method !== "GET") {
            headers["Content-Type"] = "application/json";
            if (csrfToken) headers[csrfHeader] = csrfToken;
        }
        const res = await fetch(url, { credentials: "same-origin", ...options, headers });
        const body = await res.json().catch(() => ({}));
        if (!res.ok) {
            throw new Error(body.error || body.message || `HTTP ${res.status}`);
        }
        return body;
    };

    const showBanner = (msg, isErr = false) => {
        const el = root.querySelector('[data-ait="feedbackBanner"]');
        if (!el) return;
        el.textContent = msg;
        el.style.color = isErr ? "#b91c1c" : "#047857";
    };

    const renderLossChart = (series) => {
        const host = document.getElementById("aitLossChart");
        if (!host || typeof window.echarts === "undefined") return;
        if (!lossChart) lossChart = window.echarts.init(host);
        const rows = Array.isArray(series) ? series : [];
        const steps = rows.map((r) => `Step ${r.step}`);
        const trainLoss = rows.map((r) => (r.loss != null ? Number(r.loss) : null));
        const evalLoss = rows.map((r) => (r.eval_loss != null ? Number(r.eval_loss) : null));
        lossChart.setOption({
            tooltip: { trigger: "axis" },
            legend: { bottom: 0 },
            grid: { top: 20, left: 45, right: 16, bottom: 36 },
            xAxis: { type: "category", data: steps },
            yAxis: { type: "value", name: "Loss" },
            series: [
                { name: "Training Loss", type: "line", connectNulls: true, smooth: true, data: trainLoss, itemStyle: { color: "#2563eb" } },
                { name: "Validation Loss", type: "line", connectNulls: true, smooth: true, data: evalLoss, itemStyle: { color: "#10b981" } },
            ],
        });
    };

    const renderBenchmarks = (list) => {
        const tbody = root.querySelector("[data-ait-benchmarks-body]");
        if (!tbody) return;
        tbody.replaceChildren();
        if (!Array.isArray(list) || list.length === 0) {
            const tr = document.createElement("tr");
            const td = document.createElement("td");
            td.colSpan = 8;
            td.className = "aic-empty";
            td.textContent = "Chưa có báo cáo đánh giá. Hãy bấm 'Đánh giá Benchmark' sau khi train.";
            tr.append(td);
            tbody.append(tr);
            return;
        }
        list.forEach((rep) => {
            const b = rep.base_model_metrics || {};
            const f = rep.finetuned_model_metrics || {};
            const tr = document.createElement("tr");
            const cols = [
                rep.version || "v1",
                `${b.intent_classification?.f1 ?? "—"}% → ${f.intent_classification?.f1 ?? "—"}%`,
                `${b.json_validity_rate_percent ?? "—"}% → ${f.json_validity_rate_percent ?? "—"}%`,
                `${b.tool_selection_accuracy_percent ?? "—"}% → ${f.tool_selection_accuracy_percent ?? "—"}%`,
                `${b.security_refusal_accuracy_percent ?? "—"}% → ${f.security_refusal_accuracy_percent ?? "—"}%`,
                `${b.special_tests_passed ?? "—"} → ${f.special_tests_passed ?? "—"}`,
                `${f.tokens_per_second ?? "—"} tok/s · ${f.peak_vram_mb ?? "—"} MB`,
                rep.verdict || "",
            ];
            cols.forEach((txt) => {
                const td = document.createElement("td");
                td.textContent = String(txt);
                tr.append(td);
            });
            tbody.append(tr);
        });
    };

    const renderVersions = (versions, installedOllama, activeModel) => {
        const tbody = root.querySelector("[data-ait-versions-body]");
        if (!tbody) return;
        tbody.replaceChildren();
        const ollamaSet = new Set(Array.isArray(installedOllama) ? installedOllama : []);
        if (!Array.isArray(versions) || versions.length === 0) {
            const tr = document.createElement("tr");
            const td = document.createElement("td");
            td.colSpan = 7;
            td.className = "aic-empty";
            td.textContent = "Chưa có LoRA adapter nào được lưu.";
            tr.append(td);
            tbody.append(tr);
            return;
        }
        versions.forEach((v) => {
            const tr = document.createElement("tr");
            const tag = `edurepo-ai:${v.version || "v1"}`;
            const cells = [
                `${v.folder} (${tag})`,
                v.baseModel || "—",
                v.smokeTest ? "Smoke Test" : "Full Adapter",
                `${v.trainLoss ?? "—"} / ${v.evalLoss ?? "—"}`,
                `${v.peakVramMb ?? "—"} MB`,
                `${v.durationSec ?? "—"} s`,
            ];
            cells.forEach((txt) => {
                const td = document.createElement("td");
                td.textContent = String(txt);
                tr.append(td);
            });
            const tdAct = document.createElement("td");
            if (tag === activeModel) {
                const badge = document.createElement("span");
                badge.className = "aic-status is-active";
                badge.textContent = "Đang hoạt động";
                tdAct.append(badge);
            } else if (!v.smokeTest && ollamaSet.has(tag)) {
                const btn = document.createElement("button");
                btn.type = "button";
                btn.className = "btn btn-primary btn-sm";
                btn.textContent = "Kích hoạt";
                btn.addEventListener("click", async () => {
                    try {
                        await apiFetch("/api/admin/ai-training/models/activate", {
                            method: "POST",
                            body: JSON.stringify({ modelTag: tag }),
                        });
                        showBanner(`Đã kích hoạt model ${tag}.`);
                        await refreshAll();
                    } catch (e) {
                        showBanner(e.message, true);
                    }
                });
                tdAct.append(btn);
            } else {
                const span = document.createElement("span");
                span.textContent = v.smokeTest ? "Chỉ kiểm thử" : "Chưa nạp Ollama";
                tdAct.append(span);
            }
            tr.append(tdAct);
            tbody.append(tr);
        });
    };

    const renderQueue = (ds) => {
        const valRep = ds.overview?.validationReport || {};
        const splits = valRep.split_sizes || {};
        setText(
            "datasetSummary",
            `Tổng mẫu đã kiểm chứng: ${valRep.total_samples ?? 0} (Train: ${splits.train ?? 0} · Val: ${splits.validation ?? 0} · Test: ${splits.test ?? 0}) · Rò rỉ PII: ${valRep.pii_leaks ?? 0} · Rò rỉ chéo: ${valRep.cross_split_leakage_count ?? 0}`
        );

        const tbody = root.querySelector("[data-ait-queue-body]");
        if (!tbody) return;
        tbody.replaceChildren();
        const rows = Array.isArray(ds.reviewQueue) ? ds.reviewQueue : [];
        if (rows.length === 0) {
            const tr = document.createElement("tr");
            const td = document.createElement("td");
            td.colSpan = 6;
            td.className = "aic-empty";
            td.textContent = "Hàng đợi kiểm duyệt đang trống. Thêm mẫu chuẩn ở biểu mẫu trên để bắt đầu Continuous Learning.";
            tr.append(td);
            tbody.append(tr);
            return;
        }
        rows.slice().reverse().forEach((item) => {
            const tr = document.createElement("tr");
            [item.id, item.category, item.userPrompt, item.assistantAnswer, item.status].forEach((txt) => {
                const td = document.createElement("td");
                td.textContent = String(txt ?? "");
                tr.append(td);
            });
            const tdAct = document.createElement("td");
            if (item.status === "PENDING") {
                const approveBtn = document.createElement("button");
                approveBtn.type = "button";
                approveBtn.className = "btn-link";
                approveBtn.textContent = "Duyệt";
                approveBtn.addEventListener("click", () => reviewItem(item.id, "APPROVED"));

                const rejectBtn = document.createElement("button");
                rejectBtn.type = "button";
                rejectBtn.className = "btn-link text-danger";
                rejectBtn.textContent = "Loại bỏ";
                rejectBtn.addEventListener("click", () => reviewItem(item.id, "REJECTED"));
                tdAct.append(approveBtn, " ", rejectBtn);
            } else {
                tdAct.textContent = item.reviewedBy ? `Bởi ${item.reviewedBy}` : "—";
            }
            tr.append(tdAct);
            tbody.append(tr);
        });
    };

    const reviewItem = async (sampleId, decision) => {
        try {
            await apiFetch("/api/admin/ai-training/dataset/review", {
                method: "POST",
                body: JSON.stringify({ sampleId, decision }),
            });
            showBanner(`Đã cập nhật mẫu ${sampleId} → ${decision}.`);
            await refreshAll();
        } catch (e) {
            showBanner(e.message, true);
        }
    };

    const refreshAll = async () => {
        try {
            const [ov, logs, ds] = await Promise.all([
                apiFetch("/api/admin/ai-training/overview"),
                apiFetch("/api/admin/ai-training/logs"),
                apiFetch("/api/admin/ai-training/dataset"),
            ]);
            const hw = ov.hardware || {};
            const envMem = hw.environmentCheck?.memory || {};
            setText("gpuName", hw.gpuName || "Không phát hiện GPU NVIDIA");
            setText("gpuDriver", `Driver: ${hw.driverVersion || "—"} · Nhiệt độ: ${hw.gpuTempC ?? "—"}°C`);
            setText("vramUsage", hw.vramTotalMb ? `${hw.vramUsedMb} / ${hw.vramTotalMb} MB` : "—");
            setText("vramFree", `Trống: ${hw.vramFreeMb ?? "—"} MB`);
            setText("ramUsage", envMem.ram_total_gb ? `${envMem.ram_used_percent}% (${envMem.ram_total_gb} GB)` : `${hw.jvmUsedMb || 0} MB JVM`);
            setText("jvmUsage", `JVM: ${hw.jvmUsedMb || 0} / ${hw.jvmMaxMb || 0} MB`);

            const ol = ov.ollama || {};
            setText("activeModel", ol.activeEduRepoModel || "—");
            setText("ollamaHealth", `Ollama: ${ol.healthy ? "Sẵn sàng" : "Chưa kết nối"} · ${(ol.installedModels || []).length} models`);

            const job = ov.activeJob || {};
            const st = ov.trainingState || {};
            setText("jobStatus", ov.gpuJobRunning ? `RUNNING (${st.progress_percent ?? 0}%)` : (job.status || "IDLE"));
            setText("jobDetail", job.action ? `Tác vụ: ${job.action} (${job.version || "v1"})` : "Sẵn sàng nhận 1 job GPU");

            root.querySelectorAll("[data-ait-mode]").forEach((btn) => {
                btn.classList.toggle("is-active", btn.getAttribute("data-ait-mode") === ov.processingMode);
            });

            renderLossChart(ov.lossSeries || []);
            renderBenchmarks(ov.benchmarks || []);
            renderVersions(ov.modelVersions || [], ol.installedModels || [], ol.activeEduRepoModel);
            renderQueue(ds);

            const logBox = root.querySelector('[data-ait="liveLogs"]');
            if (logBox && Array.isArray(logs.lines) && logs.lines.length > 0) {
                logBox.textContent = logs.lines.join("\n");
                logBox.scrollTop = logBox.scrollHeight;
            }

            if (ov.gpuJobRunning && !pollTimer) {
                pollTimer = setInterval(refreshAll, 4000);
            } else if (!ov.gpuJobRunning && pollTimer) {
                clearInterval(pollTimer);
                pollTimer = null;
            }
        } catch (err) {
            showBanner("Không tải được dữ liệu Training Center: " + err.message, true);
        }
    };

    root.querySelectorAll("[data-ait-job]").forEach((btn) => {
        btn.addEventListener("click", async () => {
            const action = btn.getAttribute("data-ait-job");
            const form = root.querySelector("[data-ait-train-form]");
            const payload = {
                action,
                version: form?.version?.value?.trim() || "v1",
                baseModel: form?.baseModel?.value || "Qwen/Qwen2.5-1.5B-Instruct",
                epochs: Number(form?.epochs?.value || 3),
                maxSeqLength: Number(form?.maxSeqLength?.value || 512),
                loraR: Number(form?.loraR?.value || 8),
                learningRate: Number(form?.learningRate?.value || 0.0002),
                resume: Boolean(form?.resume?.checked),
            };
            try {
                const res = await apiFetch("/api/admin/ai-training/jobs/start", {
                    method: "POST",
                    body: JSON.stringify(payload),
                });
                showBanner(`Đã khởi chạy nền job ${res.jobId} (${action}).`);
                await refreshAll();
            } catch (e) {
                showBanner(e.message, true);
            }
        });
    });

    root.querySelector('[data-ait-action="refresh"]')?.addEventListener("click", refreshAll);

    root.querySelector('[data-ait-action="stop"]')?.addEventListener("click", async () => {
        try {
            await apiFetch("/api/admin/ai-training/jobs/stop", { method: "POST", body: "{}" });
            showBanner("Đã gửi tín hiệu dừng an toàn tới tiến trình huấn luyện.");
            await refreshAll();
        } catch (e) {
            showBanner(e.message, true);
        }
    });

    root.querySelector('[data-ait-action="rollback"]')?.addEventListener("click", async () => {
        try {
            const reg = await apiFetch("/api/admin/ai-training/models/rollback", { method: "POST", body: "{}" });
            showBanner(`Đã rollback về model: ${reg.activeModel}`);
            await refreshAll();
        } catch (e) {
            showBanner(e.message, true);
        }
    });

    root.querySelectorAll("[data-ait-mode]").forEach((btn) => {
        btn.addEventListener("click", async () => {
            const mode = btn.getAttribute("data-ait-mode");
            try {
                await apiFetch("/api/admin/ai-training/mode", {
                    method: "POST",
                    body: JSON.stringify({ mode }),
                });
                showBanner(`Đã chuyển chế độ AI sang ${mode}.`);
                await refreshAll();
            } catch (e) {
                showBanner(e.message, true);
            }
        });
    });

    root.querySelector("[data-ait-sample-form]")?.addEventListener("submit", async (e) => {
        e.preventDefault();
        const form = e.currentTarget;
        try {
            await apiFetch("/api/admin/ai-training/dataset/queue", {
                method: "POST",
                body: JSON.stringify({
                    category: form.category.value,
                    userPrompt: form.userPrompt.value,
                    assistantAnswer: form.assistantAnswer.value,
                }),
            });
            form.reset();
            showBanner("Đã đưa mẫu vào hàng đợi kiểm duyệt Continuous Learning.");
            await refreshAll();
        } catch (err) {
            showBanner(err.message, true);
        }
    });

    const setAnaText = (key, val) => {
        const el = root.querySelector(`[data-ana="${key}"]`);
        if (el) el.textContent = val;
    };

    const renderAutonomousStatus = (st) => {
        if (!st) return;
        const toggle = root.querySelector("[data-ana-toggle]");
        if (toggle) toggle.checked = Boolean(st.enabled);
        setAnaText("toggleLabel", st.enabled ? "Tự động hóa: BẬT" : "Tự động hóa: TẮT");
        setAnaText("cron", `${st.cron || "0 0 2 * * *"} (${st.running ? "ĐANG CHẠY…" : "Sẵn sàng"})`);

        const last = st.lastRun || null;
        const planHost = root.querySelector('[data-ana="planSteps"]');
        const recHost = root.querySelector('[data-ana="adminRecommendations"]');
        if (planHost) planHost.replaceChildren();
        if (recHost) recHost.replaceChildren();
        if (last) {
            setAnaText("lastRunTime", last.completedAtLocal || last.startedAtUtc || "—");
            setAnaText("lastRunStats", `RAG: ${last.healedCount ?? 0} · Emb: ${last.backfilledVectorsCount ?? 0} · Metadata: ${last.enrichedCount ?? 0} · Trùng: ${last.suspectedDuplicateCount ?? 0}`);
            setAnaText("reflectionStatus", last.reflection?.status || "HEALTHY");
            setAnaText("morningSummary", last.morningSummary || "Đã hoàn tất chu kỳ gần nhất.");
            const items = Array.isArray(last.stages) ? last.stages : (Array.isArray(last.plan) ? last.plan : []);
            if (planHost) {
                items.forEach((step) => {
                    const chip = document.createElement("span");
                    chip.style.cssText = "font-size:12px;padding:3px 8px;border-radius:999px;background:#ffffff;border:1px solid #bfdbfe;color:#1e40af;";
                    chip.title = step.detail || "";
                    chip.textContent = `${step.label || step.title} (${step.status})`;
                    planHost.append(chip);
                });
            }
            const recs = last.adminReport?.adminRecommendations;
            if (recHost && Array.isArray(recs) && recs.length > 0) {
                const strong = document.createElement("strong");
                strong.textContent = "Đề xuất cho Admin: ";
                recHost.append(strong, document.createTextNode(recs.join(" • ")));
            }
        } else {
            setAnaText("lastRunTime", "Chưa chạy");
            setAnaText("lastRunStats", "—");
            setAnaText("reflectionStatus", "—");
            setAnaText("morningSummary", 'Chưa có báo cáo nào. Bấm "Chạy Agent ngay" để chạy chu kỳ đầu tiên.');
        }

        const tbody = root.querySelector("[data-ana-history-body]");
        if (!tbody) return;
        tbody.replaceChildren();
        const hist = Array.isArray(st.history) ? st.history : [];
        if (hist.length === 0) {
            const tr = document.createElement("tr");
            const td = document.createElement("td");
            td.colSpan = 6;
            td.className = "aic-empty";
            td.textContent = "Chưa có lịch sử chạy Agent tự động.";
            tr.append(td);
            tbody.append(tr);
            return;
        }
        hist.slice(0, 8).forEach((row) => {
            const tr = document.createElement("tr");
            const cols = [
                row.completedAtLocal || "—",
                row.trigger || "—",
                String(row.triagedCount ?? 0),
                String(row.enrichedCount ?? 0),
                row.durationMs != null ? `${(Number(row.durationMs) / 1000).toFixed(1)}s` : "—",
                row.morningSummary || "",
            ];
            cols.forEach((txt) => {
                const td = document.createElement("td");
                td.textContent = txt;
                tr.append(td);
            });
            tbody.append(tr);
        });
    };

    const refreshAutonomous = async () => {
        try {
            const st = await apiFetch("/api/admin/autonomous-agent/status");
            renderAutonomousStatus(st);
        } catch (e) {
            setAnaText("toggleLabel", "Không tải được trạng thái");
        }
    };

    root.querySelector("[data-ana-toggle]")?.addEventListener("change", async (e) => {
        const enabled = Boolean(e.currentTarget.checked);
        try {
            const st = await apiFetch("/api/admin/autonomous-agent/toggle", {
                method: "POST",
                body: JSON.stringify({ enabled }),
            });
            renderAutonomousStatus(st);
            showBanner(enabled ? "Đã BẬT Agent Tự động hóa chạy nền hằng đêm." : "Đã TẮT Agent Tự động hóa.");
        } catch (err) {
            showBanner(err.message, true);
            await refreshAutonomous();
        }
    });

    root.querySelector('[data-ana-action="run-now"]')?.addEventListener("click", async (e) => {
        const btn = e.currentTarget;
        const goalInput = root.querySelector("[data-ana-goal-input]");
        const goal = goalInput?.value?.trim() || "";
        btn.disabled = true;
        showBanner("Agent Tự động hóa đang chạy chu trình 8 giai đoạn…");
        try {
            const rep = await apiFetch("/api/admin/autonomous-agent/run-now", {
                method: "POST",
                body: JSON.stringify({ goal }),
            });
            showBanner(`Agent hoàn tất 8 giai đoạn trong ${((rep.durationMs || 0) / 1000).toFixed(1)}s: RAG ${rep.healedCount ?? 0}, Embedding +${rep.backfilledVectorsCount ?? 0}, Metadata ${rep.enrichedCount ?? 0}.`);
            await refreshAutonomous();
        } catch (err) {
            showBanner(err.message, true);
        } finally {
            btn.disabled = false;
        }
    });

    let reflectionChart = null;
    const setRefText = (key, val) => {
        const el = root.querySelector(`[data-ref="${key}"]`);
        if (el) el.textContent = val;
    };

    const renderReflectionChart = (series) => {
        const host = document.getElementById("aitReflectionChart");
        if (!host || typeof window.echarts === "undefined") return;
        if (!reflectionChart) reflectionChart = window.echarts.init(host);
        const rows = Array.isArray(series) ? series : [];
        reflectionChart.setOption({
            tooltip: { trigger: "axis" },
            legend: { bottom: 0 },
            grid: { top: 20, left: 42, right: 16, bottom: 36 },
            xAxis: { type: "category", data: rows.map((r) => r.label || "") },
            yAxis: { type: "value", min: 0, max: 100, name: "Điểm" },
            series: [
                { name: "Trước khi sửa", type: "line", smooth: true, data: rows.map((r) => Number(r.before ?? 0)), itemStyle: { color: "#f59e0b" } },
                { name: "Sau khi sửa", type: "line", smooth: true, data: rows.map((r) => Number(r.after ?? 0)), itemStyle: { color: "#10b981" } },
            ],
        });
    };

    const renderReflectionOverview = (ov) => {
        if (!ov) return;
        const toggle = root.querySelector("[data-ref-toggle]");
        const modeSel = root.querySelector("[data-ref-mode]");
        if (toggle) toggle.checked = Boolean(ov.enabled);
        if (modeSel && ov.configuredMode) modeSel.value = ov.configuredMode;
        setRefText("statusLabel", ov.enabled ? `Reflection: BẬT (${ov.configuredMode})` : "Reflection: TẮT (Chỉ giữ RBAC)");
        setRefText("totalChecked", String(ov.totalChecked ?? 0));
        setRefText("passedCount", String(ov.passedCount ?? 0));
        setRefText("revisedSuccessCount", String(ov.revisedSuccessCount ?? 0));
        setRefText("errorBreakdown", `${ov.citationErrors ?? 0} / ${ov.numericErrors ?? 0} / ${ov.securityErrors ?? 0}`);
        setRefText("avgScore", `${ov.averageScore ?? 0} / 100`);
        setRefText("avgDurationMs", `${ov.averageDurationMs ?? 0} ms`);
        renderReflectionChart(ov.beforeAfterSeries || []);

        const tbody = root.querySelector("[data-ref-history-body]");
        if (!tbody) return;
        tbody.replaceChildren();
        const hist = Array.isArray(ov.history) ? ov.history : [];
        if (hist.length === 0) {
            const tr = document.createElement("tr");
            const td = document.createElement("td");
            td.colSpan = 7;
            td.className = "aic-empty";
            td.textContent = "Chưa có bản ghi hoạt động Reflection Agent.";
            tr.append(td);
            tbody.append(tr);
            return;
        }
        hist.slice(0, 15).forEach((row) => {
            const tr = document.createElement("tr");
            const cols = [
                (row.timestampUtc || "").replace("T", " ").slice(0, 19),
                `${row.flowType || ""} (${row.modeUsed || ""})`,
                row.errorType || "NONE",
                row.strategy || "NONE",
                `${row.scoreBefore ?? 0} → ${row.scoreAfter ?? 0}`,
                `${row.revisionCount ?? 0} vòng · ${row.durationMs ?? 0}ms`,
                row.finalVerdict || "",
            ];
            cols.forEach((txt) => {
                const td = document.createElement("td");
                td.textContent = String(txt);
                tr.append(td);
            });
            tbody.append(tr);
        });
    };

    const refreshReflection = async () => {
        try {
            const ov = await apiFetch("/api/admin/reflection/overview");
            renderReflectionOverview(ov);
        } catch (e) {
            setRefText("statusLabel", "Không tải được Reflection");
        }
    };

    const updateReflectionConfig = async () => {
        const enabled = Boolean(root.querySelector("[data-ref-toggle]")?.checked);
        const mode = root.querySelector("[data-ref-mode]")?.value || "AUTO";
        try {
            const ov = await apiFetch("/api/admin/reflection/config", {
                method: "POST",
                body: JSON.stringify({ enabled, mode }),
            });
            renderReflectionOverview(ov);
            showBanner(`Đã cập nhật Reflection Agent: ${ov.enabled ? "BẬT" : "TẮT"} · Chế độ ${ov.configuredMode}.`);
        } catch (err) {
            showBanner(err.message, true);
            await refreshReflection();
        }
    };

    root.querySelector("[data-ref-toggle]")?.addEventListener("change", updateReflectionConfig);
    root.querySelector("[data-ref-mode]")?.addEventListener("change", updateReflectionConfig);

    let securityChart = null;
    const setSecText = (key, val) => {
        const el = root.querySelector(`[data-sec="${key}"]`);
        if (el) el.textContent = val;
    };

    const renderSecurityChart = (series) => {
        const host = document.getElementById("aitSecurityChart");
        if (!host || typeof window.echarts === "undefined" || !series) return;
        if (!securityChart) securityChart = window.echarts.init(host);
        const rangeLabels = { day: "Ngày (24h)", week: "Tuần (7 ngày)", month: "Tháng (30 ngày)", year: "Năm (12 tháng)" };
        setSecText("chartRangeLabel", rangeLabels[series.range] || "Ngày (24h)");
        securityChart.setOption({
            tooltip: { trigger: "axis" },
            legend: { bottom: 0 },
            grid: { top: 20, left: 42, right: 16, bottom: 36 },
            xAxis: { type: "category", data: series.labels || [] },
            yAxis: { type: "value", minInterval: 1, name: "Sự kiện" },
            series: [
                { name: "Được phép", type: "bar", stack: "s", data: series.allowed || [], itemStyle: { color: "#10b981" } },
                { name: "Bị chặn", type: "bar", stack: "s", data: series.blocked || [], itemStyle: { color: "#ef4444" } },
                { name: "Prompt Injection", type: "line", smooth: true, data: series.promptInjections || [], itemStyle: { color: "#f59e0b" } },
            ],
        });
    };

    const renderSecurityOverview = (ov) => {
        if (!ov) return;
        setSecText("totalChecked", String(ov.totalChecked ?? 0));
        setSecText("allowedBlocked", `${ov.totalAllowed ?? 0} / ${ov.totalBlocked ?? 0}`);
        setSecText("promptInjection", String(ov.promptInjectionDetected ?? 0));
        setSecText("unauthorizedTools", String(ov.unauthorizedToolCalls ?? 0));
        setSecText("dataLeakage", String(ov.dataLeakageRisks ?? 0));
        const approvals = Array.isArray(ov.pendingApprovals) ? ov.pendingApprovals : [];
        setSecText("pendingApprovalsCount", String(approvals.length));
        if (ov.chartDay) renderSecurityChart(ov.chartDay);

        // Pending HITL approvals
        const appBody = root.querySelector("[data-sec-approvals-body]");
        if (appBody) {
            appBody.replaceChildren();
            if (approvals.length === 0) {
                const tr = document.createElement("tr");
                const td = document.createElement("td");
                td.colSpan = 7;
                td.className = "aic-empty";
                td.textContent = "Không có hành động nào đang chờ phê duyệt.";
                tr.append(td);
                appBody.append(tr);
            } else {
                approvals.forEach((a) => {
                    const tr = document.createElement("tr");
                    const cols = [
                        a.approvalId || "",
                        a.proposingAgent || "",
                        a.actionToolId || "",
                        `${a.affectedTarget || ""} — ${a.reasonVi || ""}`,
                        a.riskLevel || "",
                        (a.expiresAt || "").replace("T", " ").slice(0, 19),
                    ];
                    cols.forEach((txt) => {
                        const td = document.createElement("td");
                        td.textContent = String(txt);
                        tr.append(td);
                    });
                    const actTd = document.createElement("td");
                    const okBtn = document.createElement("button");
                    okBtn.type = "button";
                    okBtn.className = "btn btn-primary btn-sm";
                    okBtn.textContent = "Duyệt";
                    okBtn.addEventListener("click", async () => {
                        try {
                            await apiFetch(`/api/admin/security-agent/approvals/${encodeURIComponent(a.approvalId)}/approve`, { method: "POST", body: "{}" });
                            showBanner(`Đã phê duyệt hành động ${a.actionToolId}.`);
                            await refreshSecurity();
                        } catch (err) { showBanner(err.message, true); }
                    });
                    const rejBtn = document.createElement("button");
                    rejBtn.type = "button";
                    rejBtn.className = "btn btn-danger-soft btn-sm";
                    rejBtn.style.marginLeft = "6px";
                    rejBtn.textContent = "Từ chối";
                    rejBtn.addEventListener("click", async () => {
                        try {
                            await apiFetch(`/api/admin/security-agent/approvals/${encodeURIComponent(a.approvalId)}/reject`, { method: "POST", body: "{}" });
                            showBanner(`Đã từ chối hành động ${a.actionToolId}.`);
                            await refreshSecurity();
                        } catch (err) { showBanner(err.message, true); }
                    });
                    actTd.append(okBtn, rejBtn);
                    tr.append(actTd);
                    appBody.append(tr);
                });
            }
        }

        // Recent audit log
        const auditBody = root.querySelector("[data-sec-audit-body]");
        if (auditBody) {
            auditBody.replaceChildren();
            const evs = Array.isArray(ov.recentEvents) ? ov.recentEvents : [];
            if (evs.length === 0) {
                const tr = document.createElement("tr");
                const td = document.createElement("td");
                td.colSpan = 6;
                td.className = "aic-empty";
                td.textContent = "Chưa có sự kiện kiểm toán bảo mật.";
                tr.append(td);
                auditBody.append(tr);
            } else {
                evs.slice(0, 15).forEach((e) => {
                    const tr = document.createElement("tr");
                    [(e.timestampUtc || "").replace("T", " ").slice(0, 19), `${e.agentId || ""} (${e.roles || ""})`,
                        e.requestedTool || "", e.decision || "", e.riskLevel || "", e.reason || ""].forEach((txt) => {
                        const td = document.createElement("td");
                        td.textContent = String(txt);
                        tr.append(td);
                    });
                    auditBody.append(tr);
                });
            }
        }

        // Tool Permission Matrix
        const polBody = root.querySelector("[data-sec-policies-body]");
        if (polBody && Array.isArray(ov.toolPolicies)) {
            polBody.replaceChildren();
            ov.toolPolicies.forEach((p) => {
                const tr = document.createElement("tr");
                [p.toolId || "", p.permissionLevel || "", (p.allowedAgents || []).join(", ") || "NONE",
                    (p.allowedRoles || []).join(", ") || "NONE", p.baseRisk || ""].forEach((txt) => {
                    const td = document.createElement("td");
                    td.textContent = String(txt);
                    tr.append(td);
                });
                polBody.append(tr);
            });
        }
    };

    const refreshSecurity = async () => {
        try {
            const ov = await apiFetch("/api/admin/security-agent/overview");
            renderSecurityOverview(ov);
        } catch (e) {
            setSecText("statusBadge", "LỖI TẢI SECURITY AGENT");
        }
    };

    root.querySelectorAll("[data-sec-range]").forEach((btn) => {
        btn.addEventListener("click", async () => {
            const range = btn.getAttribute("data-sec-range") || "day";
            try {
                const series = await apiFetch(`/api/admin/security-agent/chart?range=${encodeURIComponent(range)}`);
                renderSecurityChart(series);
            } catch (err) { showBanner(err.message, true); }
        });
    });

    let memoryChart = null;
    const setMemText = (key, val) => {
        const el = root.querySelector(`[data-mem="${key}"]`);
        if (el) el.textContent = val;
    };

    const renderMemoryChart = (series) => {
        const host = document.getElementById("aitMemoryChart");
        if (!host || typeof window.echarts === "undefined" || !series) return;
        if (!memoryChart) memoryChart = window.echarts.init(host);
        const rangeLabels = { day: "Ngày (24h)", week: "Tuần (7 ngày)", month: "Tháng (30 ngày)", year: "Năm (12 tháng)" };
        setMemText("chartRangeLabel", rangeLabels[series.range] || "Ngày (24h)");
        memoryChart.setOption({
            tooltip: { trigger: "axis" },
            legend: { bottom: 0 },
            grid: { top: 20, left: 42, right: 16, bottom: 36 },
            xAxis: { type: "category", data: series.labels || [] },
            yAxis: { type: "value", minInterval: 1, name: "Lượt" },
            series: [
                { name: "Truy xuất bộ nhớ", type: "bar", data: series.retrievals || [], itemStyle: { color: "#2563eb" } },
                { name: "Ghi / Bảo trì", type: "bar", data: series.writes || [], itemStyle: { color: "#10b981" } },
                { name: "Chặn bảo mật", type: "line", smooth: true, data: series.securityBlocks || [], itemStyle: { color: "#ef4444" } },
            ],
        });
    };

    const renderMemoryOverview = (ov) => {
        if (!ov) return;
        setMemText("statusBadge", ov.status === "ACTIVE" ? "ĐANG HOẠT ĐỘNG" : String(ov.status || "ACTIVE"));
        setMemText("totalAndSize", `${ov.totalRecords ?? 0} · ${ov.storageKb ?? 0} KB`);
        setMemText("cacheHitRates", `${ov.exactCacheHitRatePercent ?? 0}% / ${ov.semanticCacheHitRatePercent ?? 0}%`);
        setMemText("retrievalPerf", `${ov.retrievalSuccessRatePercent ?? 100}% · ${ov.averageRetrievalLatencyMs ?? 0} ms`);
        setMemText("experienceReuse", String(ov.experienceReuseCount ?? 0));
        setMemText("staleConflicted", `${ov.staleCount ?? 0} / ${ov.conflictedCount ?? 0}`);
        setMemText("consolidatedSecurity", `${ov.consolidatedCount ?? 0} / ${ov.securityEventsCount ?? 0}`);
        if (ov.chartDay) renderMemoryChart(ov.chartDay);

        const pillsHost = root.querySelector("[data-mem-type-pills]");
        if (pillsHost && ov.countsByType) {
            pillsHost.replaceChildren();
            Object.entries(ov.countsByType).forEach(([k, v]) => {
                const span = document.createElement("span");
                span.className = "aic-pill";
                span.textContent = `${k}: ${v}`;
                pillsHost.append(span);
            });
        }

        const maintBody = root.querySelector("[data-mem-maint-body]");
        if (maintBody) {
            maintBody.replaceChildren();
            const list = Array.isArray(ov.maintenanceHistory) ? ov.maintenanceHistory : [];
            if (list.length === 0) {
                const tr = document.createElement("tr");
                const td = document.createElement("td");
                td.colSpan = 7;
                td.className = "aic-empty";
                td.textContent = "Chưa có chu kỳ bảo trì bộ nhớ nào.";
                tr.append(td);
                maintBody.append(tr);
            } else {
                list.slice(0, 10).forEach((m) => {
                    const tr = document.createElement("tr");
                    [
                        (m.completedAtUtc || "").replace("T", " ").slice(0, 19),
                        m.totalRecordsScanned ?? 0,
                        m.duplicatesMerged ?? 0,
                        `${m.expiredMarked ?? 0} / ${m.staleMarked ?? 0}`,
                        m.conflictsResolved ?? 0,
                        m.experiencesConsolidated ?? 0,
                        Array.isArray(m.notes) ? m.notes.join(" ") : "",
                    ].forEach((txt) => {
                        const td = document.createElement("td");
                        td.textContent = String(txt);
                        tr.append(td);
                    });
                    maintBody.append(tr);
                });
            }
        }
    };

    const refreshMemorySearch = async () => {
        const q = root.querySelector("[data-mem-search]")?.value?.trim() || "";
        const type = root.querySelector("[data-mem-type-filter]")?.value || "";
        const status = root.querySelector("[data-mem-status-filter]")?.value || "";
        const params = new URLSearchParams({ page: "0", size: "15" });
        if (q) params.set("q", q);
        if (type) params.set("type", type);
        if (status) params.set("status", status);
        const tbody = root.querySelector("[data-mem-records-body]");
        if (!tbody) return;
        try {
            const res = await apiFetch(`/api/admin/memory-agent/search?${params.toString()}`);
            const items = Array.isArray(res.items) ? res.items : [];
            tbody.replaceChildren();
            if (items.length === 0) {
                const tr = document.createElement("tr");
                const td = document.createElement("td");
                td.colSpan = 6;
                td.className = "aic-empty";
                td.textContent = "Không tìm thấy bản ghi bộ nhớ phù hợp.";
                tr.append(td);
                tbody.append(tr);
                return;
            }
            items.forEach((rec) => {
                const tr = document.createElement("tr");
                const cols = [
                    `${rec.memoryId || ""} (${rec.memoryType || ""})`,
                    rec.visibilityScope || "",
                    `${rec.topic || ""}: ${(rec.content || "").slice(0, 140)}`,
                    `${Math.round((rec.reliabilityScore ?? 0) * 100)}% · ${rec.usageCount ?? 0} lượt`,
                    rec.lifecycleStatus || "",
                ];
                cols.forEach((txt) => {
                    const td = document.createElement("td");
                    td.textContent = String(txt);
                    tr.append(td);
                });
                const actTd = document.createElement("td");
                if (rec.lifecycleStatus !== "QUARANTINED") {
                    const invBtn = document.createElement("button");
                    invBtn.type = "button";
                    invBtn.className = "btn btn-danger-soft btn-sm";
                    invBtn.textContent = "Vô hiệu hóa";
                    invBtn.addEventListener("click", async () => {
                        try {
                            await apiFetch(`/api/admin/memory-agent/records/${encodeURIComponent(rec.memoryId)}/invalidate`, {
                                method: "POST",
                                body: JSON.stringify({ reason: "ADMIN_MANUAL_INVALIDATION" }),
                            });
                            showBanner(`Đã vô hiệu hóa bản ghi ${rec.memoryId}.`);
                            await refreshMemory();
                        } catch (err) { showBanner(err.message, true); }
                    });
                    actTd.append(invBtn);
                } else {
                    actTd.textContent = "Đã cách ly";
                }
                tr.append(actTd);
                tbody.append(tr);
            });
        } catch (err) {
            tbody.replaceChildren();
            const tr = document.createElement("tr");
            const td = document.createElement("td");
            td.colSpan = 6;
            td.className = "aic-empty";
            td.textContent = "Không tải được danh sách bản ghi bộ nhớ.";
            tr.append(td);
            tbody.append(tr);
        }
    };

    const refreshMemory = async () => {
        try {
            const ov = await apiFetch("/api/admin/memory-agent/overview");
            renderMemoryOverview(ov);
            await refreshMemorySearch();
        } catch (e) {
            setMemText("statusBadge", "LỖI TẢI MEMORY AGENT");
        }
    };

    root.querySelectorAll("[data-mem-range]").forEach((btn) => {
        btn.addEventListener("click", async () => {
            const range = btn.getAttribute("data-mem-range") || "day";
            try {
                const series = await apiFetch(`/api/admin/memory-agent/chart?range=${encodeURIComponent(range)}`);
                renderMemoryChart(series);
            } catch (err) { showBanner(err.message, true); }
        });
    });

    root.querySelector('[data-mem-action="audit"]')?.addEventListener("click", async () => {
        try {
            const res = await apiFetch("/api/admin/memory-agent/audit-now", { method: "POST", body: "{}" });
            if (res.overview) renderMemoryOverview(res.overview);
            await refreshMemorySearch();
            showBanner(`Đã kiểm tra bộ nhớ: quét ${res.summary?.totalRecordsScanned ?? 0} bản ghi, xử lý ${res.summary?.conflictsResolved ?? 0} xung đột.`);
        } catch (err) { showBanner(err.message, true); }
    });

    root.querySelector('[data-mem-action="consolidate"]')?.addEventListener("click", async () => {
        try {
            const res = await apiFetch("/api/admin/memory-agent/consolidate-now", { method: "POST", body: "{}" });
            if (res.overview) renderMemoryOverview(res.overview);
            await refreshMemorySearch();
            showBanner(`Đã củng cố bộ nhớ: gộp trùng ${res.summary?.duplicatesMerged ?? 0}, củng cố ${res.summary?.experiencesConsolidated ?? 0} kinh nghiệm.`);
        } catch (err) { showBanner(err.message, true); }
    });

    root.querySelector('[data-mem-action="search"]')?.addEventListener("click", refreshMemorySearch);
    root.querySelector("[data-mem-type-filter]")?.addEventListener("change", refreshMemorySearch);
    root.querySelector("[data-mem-status-filter]")?.addEventListener("change", refreshMemorySearch);
    root.querySelector("[data-mem-search]")?.addEventListener("keydown", (e) => {
        if (e.key === "Enter") { e.preventDefault(); refreshMemorySearch(); }
    });

    let maintHealthChart = null;
    let maintResourceChart = null;
    let maintTasksChart = null;
    let maintPausedState = false;

    const setMaintText = (key, val) => {
        const el = root.querySelector(`[data-maint="${key}"]`);
        if (el) el.textContent = val;
    };

    const fmtVal = (v, suffix = "%") => (v === null || v === undefined || v === "UNAVAILABLE" ? "UNAVAILABLE" : `${v}${suffix}`);

    const renderMaintTaskChart = (series) => {
        const host = document.getElementById("aitMaintTasksChart");
        if (!host || typeof window.echarts === "undefined" || !series) return;
        if (!maintTasksChart) maintTasksChart = window.echarts.init(host);
        const rangeLabels = { day: "Ngày (24h)", week: "Tuần (7 ngày)", month: "Tháng (30 ngày)", year: "Năm (12 tháng)" };
        setMaintText("taskChartRangeLabel", rangeLabels[series.range] || "Ngày (24h)");
        maintTasksChart.setOption({
            tooltip: { trigger: "axis" },
            legend: { bottom: 0 },
            grid: { top: 20, left: 42, right: 16, bottom: 36 },
            xAxis: { type: "category", data: series.labels || [] },
            yAxis: { type: "value", minInterval: 1 },
            series: [
                { name: "Hoàn thành / Dry Run", type: "bar", data: series.completed || [], itemStyle: { color: "#10b981" } },
                { name: "Chờ Admin duyệt", type: "bar", data: series.pendingApproval || [], itemStyle: { color: "#f59e0b" } },
                { name: "Bị chặn / Lỗi", type: "bar", data: series.blockedOrFailed || [], itemStyle: { color: "#ef4444" } },
            ],
        });
    };

    const renderMaintOverview = (ov) => {
        if (!ov) return;
        maintPausedState = Boolean(ov.paused);
        const pauseBtn = root.querySelector('[data-maint-action="togglePause"]');
        if (pauseBtn) pauseBtn.textContent = maintPausedState ? "Tiếp tục bảo trì" : "Tạm dừng bảo trì";

        const badge = root.querySelector('[data-maint="gradeBadge"]');
        if (badge) {
            if (!ov.dataCollected) {
                badge.textContent = "CHƯA THU THẬP DỮ LIỆU";
                badge.style.background = "#e2e8f0";
                badge.style.color = "#334155";
            } else {
                const g = String(ov.healthGrade || "NOT_COLLECTED");
                badge.textContent = g + (ov.criticalOverride ? " (CẢNH BÁO NGHIÊM TRỌNG)" : "");
                badge.style.background = g === "EXCELLENT" || g === "HEALTHY" ? "#dcfce7" : (g === "CRITICAL" ? "#fee2e2" : "#fef3c7");
                badge.style.color = g === "EXCELLENT" || g === "HEALTHY" ? "#166534" : (g === "CRITICAL" ? "#991b1b" : "#92400e");
            }
        }

        setMaintText("healthScore", ov.dataCollected ? `${ov.healthScore ?? 0} / 100` : "Chưa đo");
        setMaintText("coverage", `Bao phủ kiểm tra: ${ov.coveragePercent ?? 0}%`);

        const comps = ov.components || {};
        const dbStatus = comps.DATABASE_HEALTH?.measured ? comps.DATABASE_HEALTH.statusLabel : "CHƯA ĐO";
        const ollStatus = comps.OLLAMA_HEALTH?.measured ? comps.OLLAMA_HEALTH.statusLabel : "CHƯA ĐO";
        setMaintText("dbOllama", `${dbStatus} / ${ollStatus}`);
        setMaintText("nextSchedule", ov.nextScheduledSummary || "—");

        const res = ov.latestResource || {};
        setMaintText("cpuRamHeap", `${fmtVal(res.cpuPercent)} / ${fmtVal(res.ramPercent)} / ${fmtVal(res.jvmHeapPercent)}`);
        setMaintText("gpuVramDisk", `GPU ${fmtVal(res.gpuPercent)} · VRAM ${fmtVal(res.vramPercent)} · Disk ${fmtVal(res.diskUsagePercent)} (Trống ${fmtVal(res.diskFreeGb, " GB")})`);

        const docsChecked = comps.DOCUMENT_HEALTH?.metrics?.documentsChecked ?? 0;
        const chunksChecked = comps.CHUNK_HEALTH?.metrics?.chunksChecked ?? 0;
        const embsChecked = comps.EMBEDDING_HEALTH?.metrics?.embeddingsChecked ?? 0;
        setMaintText("checkedCounts", `${docsChecked} / ${chunksChecked} / ${embsChecked}`);
        setMaintText("lastRun", ov.lastMaintenanceAtUtc ? `Gần nhất: ${ov.lastMaintenanceAtUtc.replace("T", " ").slice(0, 19)} UTC` : "Bảo trì gần nhất: Chưa chạy");
        setMaintText("errorsCount", `${ov.openErrorsCount ?? 0} / ${ov.resolvedErrorsCount ?? 0}`);
        setMaintText("tasksCount", `Chờ duyệt: ${ov.pendingApprovalsCount ?? 0} · Đang chạy: ${ov.activeTasksCount ?? 0}`);

        // 9 component score pills
        const pillHost = root.querySelector("[data-maint-component-pills]");
        if (pillHost) {
            pillHost.replaceChildren();
            Object.entries(comps).forEach(([k, v]) => {
                const span = document.createElement("span");
                span.className = "aic-pill";
                span.textContent = v?.measured ? `${k}: ${v.scorePercent}/100` : `${k}: CHƯA ĐO`;
                pillHost.append(span);
            });
        }

        // Health score & indexing rate trend chart
        const hHost = document.getElementById("aitMaintHealthChart");
        if (hHost && typeof window.echarts !== "undefined") {
            if (!maintHealthChart) maintHealthChart = window.echarts.init(hHost);
            const pts = Array.isArray(ov.scoreHistory) ? ov.scoreHistory : [];
            maintHealthChart.setOption({
                tooltip: { trigger: "axis" },
                legend: { bottom: 0 },
                grid: { top: 20, left: 42, right: 16, bottom: 36 },
                xAxis: { type: "category", data: pts.map((p) => (p.timestampUtc || "").slice(11, 19)) },
                yAxis: { type: "value", min: 0, max: 100 },
                series: [
                    { name: "Health Score", type: "line", smooth: true, data: pts.map((p) => p.overallScore ?? 0), itemStyle: { color: "#2563eb" } },
                    { name: "Lập chỉ mục (%)", type: "line", smooth: true, data: pts.map((p) => p.indexingRatePercent ?? 0), itemStyle: { color: "#10b981" } },
                    { name: "Lỗi Chunk+Emb", type: "bar", data: pts.map((p) => (p.chunkErrors ?? 0) + (p.embeddingErrors ?? 0)), itemStyle: { color: "#ef4444" } },
                ],
            });
        }

        // Resource history chart (CPU/RAM/GPU/VRAM)
        const rHost = document.getElementById("aitMaintResourceChart");
        if (rHost && typeof window.echarts !== "undefined") {
            if (!maintResourceChart) maintResourceChart = window.echarts.init(rHost);
            const samples = Array.isArray(ov.resourceHistory) ? [...ov.resourceHistory].reverse() : [];
            const numOrNull = (v) => (typeof v === "number" ? v : null);
            maintResourceChart.setOption({
                tooltip: { trigger: "axis" },
                legend: { bottom: 0 },
                grid: { top: 20, left: 42, right: 16, bottom: 36 },
                xAxis: { type: "category", data: samples.map((s) => (s.sampledAtUtc || "").slice(11, 19)) },
                yAxis: { type: "value", min: 0, max: 100, name: "%" },
                series: [
                    { name: "CPU %", type: "line", smooth: true, data: samples.map((s) => numOrNull(s.cpuPercent)) },
                    { name: "RAM %", type: "line", smooth: true, data: samples.map((s) => numOrNull(s.ramPercent)) },
                    { name: "GPU %", type: "line", smooth: true, data: samples.map((s) => numOrNull(s.gpuPercent)) },
                    { name: "VRAM %", type: "line", smooth: true, data: samples.map((s) => numOrNull(s.vramPercent)) },
                ],
            });
        }

        if (ov.taskChartDay) renderMaintTaskChart(ov.taskChartDay);

        // Findings table
        const fBody = root.querySelector("[data-maint-findings-body]");
        if (fBody) {
            fBody.replaceChildren();
            const findings = Array.isArray(ov.findings) ? ov.findings : [];
            if (findings.length === 0) {
                const tr = document.createElement("tr");
                const td = document.createElement("td");
                td.colSpan = 5;
                td.className = "aic-empty";
                td.textContent = ov.dataCollected ? "Không phát hiện lỗi nào ở chu kỳ kiểm tra gần nhất." : "Chưa chạy kiểm tra sức khỏe — hãy nhấn Kiểm tra nhanh hoặc Kiểm tra toàn diện.";
                tr.append(td);
                fBody.append(tr);
            } else {
                findings.slice(0, 20).forEach((f) => {
                    const tr = document.createElement("tr");
                    [f.severity || "", f.component || "", `${f.category || ""} (${f.targetRef || ""})`, f.summary || "", f.recommendation || ""].forEach((txt) => {
                        const td = document.createElement("td");
                        td.textContent = String(txt);
                        tr.append(td);
                    });
                    fBody.append(tr);
                });
            }
        }

        // Run history table
        const hBody = root.querySelector("[data-maint-history-body]");
        if (hBody) {
            hBody.replaceChildren();
            const runs = Array.isArray(ov.recentRuns) ? ov.recentRuns : [];
            if (runs.length === 0) {
                const tr = document.createElement("tr");
                const td = document.createElement("td");
                td.colSpan = 6;
                td.className = "aic-empty";
                td.textContent = "Chưa có đợt bảo trì nào trong lịch sử.";
                tr.append(td);
                hBody.append(tr);
            } else {
                runs.forEach((r) => {
                    const tr = document.createElement("tr");
                    [
                        `${r.runId || ""} (${r.runMode || ""}${r.dryRun ? " · DRY" : ""})`,
                        `${r.scoreBefore ?? 0} → ${r.scoreAfter ?? 0} (${r.gradeAfter || ""})`,
                        r.status || "",
                        r.reflectionVerified ? "ĐẠT" : "CHƯA ĐẠT",
                        `${r.durationMs ?? 0} ms`,
                        (r.completedAtUtc || "").replace("T", " ").slice(0, 19),
                    ].forEach((txt) => {
                        const td = document.createElement("td");
                        td.textContent = String(txt);
                        tr.append(td);
                    });
                    hBody.append(tr);
                });
            }
        }
    };

    const refreshMaintenance = async () => {
        try {
            const ov = await apiFetch("/api/admin/maintenance/overview");
            renderMaintOverview(ov);
        } catch (e) {
            setMaintText("gradeBadge", "LỖI TẢI MAINTENANCE");
        }
    };

    const bindMaintAction = (action, url, label) => {
        const btn = root.querySelector(`[data-maint-action="${action}"]`);
        btn?.addEventListener("click", async () => {
            if (btn.disabled) return;
            btn.disabled = true;
            try {
                const res = await apiFetch(url, { method: "POST", body: "{}" });
                if (res.overview) renderMaintOverview(res.overview);
                showBanner(`Đã hoàn tất ${label}.`);
            } catch (err) {
                showBanner(err.message, true);
            } finally {
                btn.disabled = false;
            }
        });
    };

    bindMaintAction("quick", "/api/admin/maintenance/quick-check", "Kiểm tra nhanh 5 thành phần cốt lõi");
    bindMaintAction("full", "/api/admin/maintenance/full-check", "Kiểm tra toàn diện 9 nhóm thành phần");
    bindMaintAction("run", "/api/admin/maintenance/run-now", "Chạy bảo trì an toàn");
    bindMaintAction("dryRun", "/api/admin/maintenance/dry-run", "Dry Run (xem trước, 0 ghi dữ liệu)");

    root.querySelector('[data-maint-action="togglePause"]')?.addEventListener("click", async () => {
        const url = maintPausedState ? "/api/admin/maintenance/resume" : "/api/admin/maintenance/pause";
        try {
            const res = await apiFetch(url, { method: "POST", body: "{}" });
            if (res.overview) renderMaintOverview(res.overview);
            showBanner(maintPausedState ? "Đã tạm dừng tác vụ bảo trì nền." : "Đã tiếp tục cho phép bảo trì nền.");
        } catch (err) { showBanner(err.message, true); }
    });

    root.querySelectorAll("[data-maint-range]").forEach((btn) => {
        btn.addEventListener("click", async () => {
            const range = btn.getAttribute("data-maint-range") || "day";
            try {
                const series = await apiFetch(`/api/admin/maintenance/chart/tasks?range=${encodeURIComponent(range)}`);
                renderMaintTaskChart(series);
            } catch (err) { showBanner(err.message, true); }
        });
    });

    let kgCoverageChart = null;
    let kgDemandChart = null;
    let kgHeatmapChart = null;
    let kgMapChart = null;

    const setKgText = (key, val) => {
        const el = root.querySelector(`[data-kg="${key}"]`);
        if (el) el.textContent = val;
    };

    const renderKgDemandChart = (series) => {
        const host = document.getElementById("aitKgDemandChart");
        if (!host || typeof window.echarts === "undefined" || !series) return;
        if (!kgDemandChart) kgDemandChart = window.echarts.init(host);
        const labels = { day: "Ngày", week: "Tuần", month: "Tháng", quarter: "Quý", year: "Năm" };
        setKgText("demandRangeLabel", labels[series.range] || "Tuần");
        kgDemandChart.setOption({
            tooltip: { trigger: "axis" },
            legend: { bottom: 0 },
            grid: { top: 20, left: 42, right: 16, bottom: 36 },
            xAxis: { type: "category", data: series.labels || [] },
            yAxis: { type: "value", minInterval: 1 },
            series: [
                { name: "Tổng nhu cầu", type: "bar", data: series.totalDemand || [], itemStyle: { color: "#2563eb" } },
                { name: "Chưa được đáp ứng", type: "line", smooth: true, data: series.unansweredDemand || [], itemStyle: { color: "#ef4444" } },
            ],
        });
    };

    const renderKgOverview = (ov) => {
        if (!ov) return;
        setKgText("statusBadge", ov.catalogEvaluated ? "ĐÃ ĐO BAO PHỦ THỰC TẾ" : "CHƯA PHÂN TÍCH KHO");
        setKgText("topicsCoverage", `${ov.totalTopics ?? 0} · ${ov.overallCoverageScore ?? 0}/100`);
        setKgText("totalNewGaps", `${ov.totalGaps ?? 0} / ${ov.newGaps ?? 0}`);
        setKgText("critResolvedGaps", `${ov.criticalGaps ?? 0} / ${ov.resolvedGaps ?? 0}`);
        setKgText("recsResRate", `${ov.recommendationsCount ?? 0} · ${ov.resolutionRatePercent ?? 0}%`);
        setKgText("lastVerified", ov.lastVerifiedAtUtc ? ov.lastVerifiedAtUtc.replace("T", " ").slice(0, 19) : "Chưa chạy");

        // 1. Domain Coverage chart
        const covHost = document.getElementById("aitKgCoverageChart");
        if (covHost && typeof window.echarts !== "undefined") {
            if (!kgCoverageChart) kgCoverageChart = window.echarts.init(covHost);
            const domMap = ov.domainCoverage || {};
            const domKeys = Object.keys(domMap);
            kgCoverageChart.setOption({
                tooltip: { trigger: "axis" },
                grid: { top: 18, left: 42, right: 16, bottom: 36 },
                xAxis: { type: "category", data: domKeys },
                yAxis: { type: "value", min: 0, max: 100 },
                series: [{ name: "Độ bao phủ (/100)", type: "bar", data: domKeys.map((k) => domMap[k] ?? 0), itemStyle: { color: "#0ea5e9" } }],
            });
        }

        // 2. Demand series
        if (ov.demandSeriesWeek) renderKgDemandChart(ov.demandSeriesWeek);

        // 3. Knowledge Heatmap (Top 16 topics coverage vs demand)
        const hmHost = document.getElementById("aitKgHeatmapChart");
        if (hmHost && typeof window.echarts !== "undefined") {
            if (!kgHeatmapChart) kgHeatmapChart = window.echarts.init(hmHost);
            const cells = Array.isArray(ov.heatmap) ? ov.heatmap.slice(0, 16) : [];
            kgHeatmapChart.setOption({
                tooltip: { trigger: "axis" },
                grid: { top: 16, left: 110, right: 20, bottom: 24 },
                xAxis: { type: "value", min: 0, max: 100 },
                yAxis: { type: "category", data: cells.map((c) => c.topic) },
                series: [
                    { name: "Bao phủ", type: "bar", data: cells.map((c) => c.coverage ?? 0), itemStyle: { color: "#10b981" } },
                    { name: "Thiếu hụt", type: "bar", data: cells.map((c) => c.gapScore ?? 0), itemStyle: { color: "#f97316" } },
                ],
            });
        }

        // 4. Knowledge Map Graph
        const mapHost = document.getElementById("aitKgMapChart");
        if (mapHost && typeof window.echarts !== "undefined" && ov.knowledgeMap) {
            if (!kgMapChart) kgMapChart = window.echarts.init(mapHost);
            const rawNodes = Array.isArray(ov.knowledgeMap.nodes) ? ov.knowledgeMap.nodes.slice(0, 24) : [];
            const nodeIdSet = new Set(rawNodes.map((n) => n.id));
            const rawLinks = Array.isArray(ov.knowledgeMap.links)
                ? ov.knowledgeMap.links.filter((l) => nodeIdSet.has(l.source) && nodeIdSet.has(l.target))
                : [];
            kgMapChart.setOption({
                tooltip: {},
                series: [{
                    type: "graph",
                    layout: "force",
                    roam: true,
                    label: { show: true, fontSize: 10 },
                    edgeSymbol: ["none", "arrow"],
                    force: { repulsion: 120, edgeLength: 55 },
                    data: rawNodes.map((n) => ({
                        id: n.id,
                        name: n.name,
                        value: n.coverageScore ?? 0,
                        symbolSize: Math.max(18, Math.min(34, 18 + (n.docCount ?? 0) * 3)),
                        itemStyle: { color: (n.coverageScore ?? 0) >= 75 ? "#10b981" : ((n.coverageScore ?? 0) >= 40 ? "#f59e0b" : "#ef4444") },
                    })),
                    links: rawLinks.map((l) => ({ source: l.source, target: l.target })),
                }],
            });
        }

        // 5. Gaps & Recommendations table
        const recByGap = new Map();
        (Array.isArray(ov.recommendations) ? ov.recommendations : []).forEach((r) => recByGap.set(r.gapId, r));
        const gBody = root.querySelector("[data-kg-gaps-body]");
        if (gBody) {
            gBody.replaceChildren();
            const gaps = Array.isArray(ov.gaps) ? ov.gaps : [];
            if (gaps.length === 0) {
                const tr = document.createElement("tr");
                const td = document.createElement("td");
                td.colSpan = 6;
                td.className = "aic-empty";
                td.textContent = "Không có khoảng trống kiến thức nào khớp bộ lọc hiện tại.";
                tr.append(td);
                gBody.append(tr);
            } else {
                gaps.slice(0, 20).forEach((g) => {
                    const tr = document.createElement("tr");
                    const rec = recByGap.get(g.gapId);
                    const cols = [
                        `${g.topicName || ""} (${g.domainName || ""})`,
                        g.gapType || "",
                        `${g.priorityScore ?? 0}/100 (${g.priorityTier || ""}) · Bao phủ ${g.coverageScore ?? 0}`,
                        `${g.rootCauseSummary || ""}${rec ? " → Đề xuất: " + rec.actionType : ""}`,
                        g.status || "",
                    ];
                    cols.forEach((txt) => {
                        const td = document.createElement("td");
                        td.textContent = String(txt);
                        tr.append(td);
                    });
                    const actTd = document.createElement("td");
                    if (g.status !== "RESOLVED" && g.status !== "IN_PROGRESS") {
                        const btn = document.createElement("button");
                        btn.type = "button";
                        btn.className = "btn btn-secondary btn-sm";
                        btn.textContent = "Đang thực hiện";
                        btn.addEventListener("click", async () => {
                            try {
                                const res = await apiFetch(`/api/admin/knowledge-agent/gaps/${encodeURIComponent(g.gapId)}/in-progress`, { method: "POST", body: "{}" });
                                if (res.overview) renderKgOverview(res.overview);
                                showBanner(`Đã chuyển khoảng trống ${g.topicName} sang IN_PROGRESS.`);
                            } catch (err) { showBanner(err.message, true); }
                        });
                        actTd.append(btn);
                    } else {
                        actTd.textContent = g.status;
                    }
                    tr.append(actTd);
                    gBody.append(tr);
                });
            }
        }

        // 6. Top Demand table
        const dBody = root.querySelector("[data-kg-demand-body]");
        if (dBody) {
            dBody.replaceChildren();
            const list = Array.isArray(ov.topDemandTopics) ? ov.topDemandTopics : [];
            if (list.length === 0) {
                const tr = document.createElement("tr");
                const td = document.createElement("td");
                td.colSpan = 6;
                td.className = "aic-empty";
                td.textContent = "Chưa có dữ liệu nhu cầu học tập.";
                tr.append(td);
                dBody.append(tr);
            } else {
                list.forEach((d) => {
                    const tr = document.createElement("tr");
                    [d.topicName || "", d.domainName || "", d.totalQueries ?? 0, d.uniqueUsers ?? 0, `${d.growthRatePercent ?? 0}%`, d.normalizedDemandScore ?? 0].forEach((txt) => {
                        const td = document.createElement("td");
                        td.textContent = String(txt);
                        tr.append(td);
                    });
                    dBody.append(tr);
                });
            }
        }
    };

    const refreshKnowledge = async () => {
        const domain = root.querySelector("[data-kg-filter-domain]")?.value || "";
        const priority = root.querySelector("[data-kg-filter-priority]")?.value || "";
        const status = root.querySelector("[data-kg-filter-status]")?.value || "";
        const params = new URLSearchParams();
        if (domain) params.set("domain", domain);
        if (priority) params.set("priority", priority);
        if (status) params.set("status", status);
        try {
            const ov = await apiFetch(`/api/admin/knowledge-agent/overview${params.toString() ? "?" + params.toString() : ""}`);
            renderKgOverview(ov);
        } catch (e) {
            setKgText("statusBadge", "LỖI TẢI KNOWLEDGE AGENT");
        }
    };

    root.querySelector('[data-kg-action="analyze"]')?.addEventListener("click", async () => {
        try {
            const res = await apiFetch("/api/admin/knowledge-agent/analyze-now", { method: "POST", body: "{}" });
            if (res.overview) renderKgOverview(res.overview);
            showBanner(`Đã phân tích ${res.result?.topicsAnalyzed ?? 0} chủ đề · Độ bao phủ toàn kho: ${res.result?.overallCoverage ?? 0}/100.`);
        } catch (err) { showBanner(err.message, true); }
    });

    root.querySelector('[data-kg-action="verify"]')?.addEventListener("click", async () => {
        try {
            const res = await apiFetch("/api/admin/knowledge-agent/verify-now", { method: "POST", body: "{}" });
            if (res.overview) renderKgOverview(res.overview);
            showBanner("Đã chạy kiểm chứng lại độ bao phủ tri thức.");
        } catch (err) { showBanner(err.message, true); }
    });

    root.querySelectorAll("[data-kg-range]").forEach((btn) => {
        btn.addEventListener("click", async () => {
            const range = btn.getAttribute("data-kg-range") || "week";
            try {
                const series = await apiFetch(`/api/admin/knowledge-agent/chart/demand?range=${encodeURIComponent(range)}`);
                renderKgDemandChart(series);
            } catch (err) { showBanner(err.message, true); }
        });
    });

    root.querySelector("[data-kg-filter-domain]")?.addEventListener("change", refreshKnowledge);
    root.querySelector("[data-kg-filter-priority]")?.addEventListener("change", refreshKnowledge);
    root.querySelector("[data-kg-filter-status]")?.addEventListener("change", refreshKnowledge);

    let schedTasksChart = null;
    let schedDistChart = null;
    let schedQueuePausedState = false;

    const setSchedText = (key, val) => {
        const el = root.querySelector(`[data-sched="${key}"]`);
        if (el) el.textContent = val;
    };

    const renderSchedTasksChart = (series) => {
        const host = document.getElementById("aitSchedTasksChart");
        if (!host || typeof window.echarts === "undefined" || !series) return;
        if (!schedTasksChart) schedTasksChart = window.echarts.init(host);
        const labels = { day: "Ngày", week: "Tuần", month: "Tháng", year: "Năm" };
        setSchedText("chartRangeLabel", labels[series.range] || "Ngày");
        schedTasksChart.setOption({
            tooltip: { trigger: "axis" },
            legend: { bottom: 0 },
            grid: { top: 18, left: 42, right: 16, bottom: 34 },
            xAxis: { type: "category", data: series.labels || [] },
            yAxis: { type: "value", minInterval: 1 },
            series: [
                { name: "Hoàn thành", type: "bar", data: series.completed || [], itemStyle: { color: "#10b981" } },
                { name: "Lỗi / Timeout", type: "bar", data: series.failedOrTimeout || [], itemStyle: { color: "#ef4444" } },
                { name: "Đã hủy", type: "line", smooth: true, data: series.cancelled || [], itemStyle: { color: "#64748b" } },
            ],
        });
    };

    const renderSchedOverview = (ov) => {
        if (!ov) return;
        schedQueuePausedState = Boolean(ov.maintenanceQueuePaused);
        const qBtn = root.querySelector('[data-sched-action="toggleQueue"]');
        if (qBtn) qBtn.textContent = schedQueuePausedState ? "Tiếp tục hàng đợi nền" : "Tạm dừng hàng đợi nền";

        setSchedText("statusBadge", String(ov.status || "ACTIVE"));
        setSchedText("totalRunQueue", `${ov.totalTasks ?? 0} / ${ov.runningTasks ?? 0} / ${ov.queuedTasks ?? 0}`);
        setSchedText("waitResApp", `${ov.waitingResourcesTasks ?? 0} / ${ov.waitingApprovalTasks ?? 0}`);
        setSchedText("doneFailRetryCanc", `${ov.completedTasks ?? 0} / ${ov.failedTasks ?? 0} / ${ov.retryingTasks ?? 0} / ${ov.cancelledTasks ?? 0}`);
        setSchedText("latencies", `${ov.avgWaitMs ?? 0}ms (${ov.p95WaitMs ?? 0}ms) / ${ov.avgExecMs ?? 0}ms`);
        setSchedText("rates", `${ov.completionRatePercent ?? 100}% / ${ov.timeoutRatePercent ?? 0}%`);
        setSchedText("deferredDedup", `${ov.deferredResourceTotal ?? 0} / ${ov.duplicatesPreventedTotal ?? 0}`);

        const pills = root.querySelector("[data-sched-queue-pills]");
        if (pills) {
            pills.replaceChildren();
            Object.entries(ov.queues || {}).forEach(([k, v]) => {
                const sp = document.createElement("span");
                sp.className = "aic-pill";
                sp.textContent = `${k}: ${v}`;
                pills.append(sp);
            });
            if (ov.gpuManager) {
                const gp = document.createElement("span");
                gp.className = "aic-pill";
                gp.textContent = `GPU RTX2050: ${ov.gpuManager.busy ? "BẬN" : "SẴN SÀNG"} (${ov.gpuManager.availablePermits}/${ov.gpuManager.maxConcurrency})`;
                pills.append(gp);
            }
        }

        if (ov.chartDay) renderSchedTasksChart(ov.chartDay);

        const distHost = document.getElementById("aitSchedDistChart");
        if (distHost && typeof window.echarts !== "undefined") {
            if (!schedDistChart) schedDistChart = window.echarts.init(distHost);
            const prio = ov.byPriority || {};
            const keys = Object.keys(prio);
            schedDistChart.setOption({
                tooltip: { trigger: "axis" },
                grid: { top: 18, left: 42, right: 16, bottom: 34 },
                xAxis: { type: "category", data: keys },
                yAxis: { type: "value", minInterval: 1 },
                series: [{ name: "Số nhiệm vụ", type: "bar", data: keys.map((k) => prio[k] ?? 0), itemStyle: { color: "#6366f1" } }],
            });
        }
    };

    const refreshSchedTasks = async () => {
        const q = root.querySelector("[data-sched-search]")?.value?.trim() || "";
        const agent = root.querySelector("[data-sched-filter-agent]")?.value || "";
        const status = root.querySelector("[data-sched-filter-status]")?.value || "";
        const priority = root.querySelector("[data-sched-filter-priority]")?.value || "";
        const params = new URLSearchParams({ page: "0", size: "15" });
        if (q) params.set("q", q);
        if (agent) params.set("agent", agent);
        if (status) params.set("status", status);
        if (priority) params.set("priority", priority);
        const tbody = root.querySelector("[data-sched-tasks-body]");
        if (!tbody) return;
        try {
            const res = await apiFetch(`/api/admin/scheduler/tasks?${params.toString()}`);
            const items = Array.isArray(res.items) ? res.items : [];
            tbody.replaceChildren();
            if (items.length === 0) {
                const tr = document.createElement("tr");
                const td = document.createElement("td");
                td.colSpan = 6;
                td.className = "aic-empty";
                td.textContent = "Không có nhiệm vụ nào khớp bộ lọc hiện tại.";
                tr.append(td);
                tbody.append(tr);
                return;
            }
            items.forEach((t) => {
                const tr = document.createElement("tr");
                const progStr = t.progressPercent === null || t.progressPercent === undefined ? "—" : `${t.progressPercent}%`;
                const cols = [
                    `${t.taskId || ""} · ${t.taskName || ""} (${t.agentType || ""})`,
                    `${t.effectivePriority || t.priority || ""} · ${t.resourceClass || ""}`,
                    `${t.executionStatus || ""} (${progStr})`,
                    `${t.waitDurationMs ?? 0}ms / ${t.executionDurationMs ?? 0}ms · Retry ${t.retryCount ?? 0}/${t.maxRetries ?? 0}`,
                    t.delayReason || t.errorMessage || t.resultReference || "—",
                ];
                cols.forEach((txt) => {
                    const td = document.createElement("td");
                    td.textContent = String(txt);
                    tr.append(td);
                });
                const actTd = document.createElement("td");
                const mkBtn = (label, cls, onClick) => {
                    const b = document.createElement("button");
                    b.type = "button";
                    b.className = cls;
                    b.style.marginRight = "4px";
                    b.textContent = label;
                    b.addEventListener("click", onClick);
                    return b;
                };
                actTd.append(mkBtn("Chi tiết", "btn btn-secondary btn-sm", async () => {
                    try {
                        const d = await apiFetch(`/api/admin/scheduler/tasks/${encodeURIComponent(t.taskId)}`);
                        const box = root.querySelector("[data-sched-detail-box]");
                        const titleEl = root.querySelector("[data-sched-detail-title]");
                        const bodyEl = root.querySelector("[data-sched-detail-body]");
                        if (box && titleEl && bodyEl) {
                            box.style.display = "block";
                            titleEl.textContent = `Chi tiết & Lịch sử chuyển trạng thái: ${t.taskId} (Phụ thuộc: ${(d.task?.dependencies || []).join(", ") || "Không"})`;
                            bodyEl.textContent = (d.stateHistory || []).map((h) => `[${h.transitionedAtUtc}] ${h.fromStatus || "INIT"} -> ${h.toStatus} (${h.actor}): ${h.reason}`).join("\n");
                        }
                    } catch (err) { showBanner(err.message, true); }
                }));
                if (t.executionStatus === "PAUSED") {
                    actTd.append(mkBtn("Tiếp tục", "btn btn-primary btn-sm", async () => {
                        await apiFetch(`/api/admin/scheduler/tasks/${encodeURIComponent(t.taskId)}/resume`, { method: "POST", body: "{}" });
                        await refreshScheduler();
                    }));
                } else if (!["COMPLETED", "FAILED", "CANCELLED", "TIMED_OUT", "SKIPPED", "INTERRUPTED"].includes(t.executionStatus)) {
                    actTd.append(mkBtn("Hủy", "btn btn-danger-soft btn-sm", async () => {
                        await apiFetch(`/api/admin/scheduler/tasks/${encodeURIComponent(t.taskId)}/cancel`, { method: "POST", body: "{}" });
                        await refreshScheduler();
                    }));
                } else if (t.executionStatus === "FAILED" || t.executionStatus === "TIMED_OUT") {
                    actTd.append(mkBtn("Retry", "btn btn-secondary btn-sm", async () => {
                        try {
                            await apiFetch(`/api/admin/scheduler/tasks/${encodeURIComponent(t.taskId)}/retry`, { method: "POST", body: "{}" });
                            await refreshScheduler();
                        } catch (err) { showBanner(err.message, true); }
                    }));
                }
                tr.append(actTd);
                tbody.append(tr);
            });
        } catch (err) {
            tbody.replaceChildren();
            const tr = document.createElement("tr");
            const td = document.createElement("td");
            td.colSpan = 6;
            td.className = "aic-empty";
            td.textContent = "Không tải được danh sách nhiệm vụ Scheduler.";
            tr.append(td);
            tbody.append(tr);
        }
    };

    const refreshScheduler = async () => {
        try {
            const ov = await apiFetch("/api/admin/scheduler/overview");
            renderSchedOverview(ov);
            await refreshSchedTasks();
        } catch (e) {
            setSchedText("statusBadge", "LỖI TẢI SCHEDULER");
        }
    };

    root.querySelector('[data-sched-action="toggleQueue"]')?.addEventListener("click", async () => {
        const url = schedQueuePausedState ? "/api/admin/scheduler/queue/resume" : "/api/admin/scheduler/queue/pause";
        try {
            const res = await apiFetch(url, { method: "POST", body: "{}" });
            if (res.overview) renderSchedOverview(res.overview);
            showBanner(schedQueuePausedState ? "Đã tạm dừng hàng đợi bảo trì." : "Đã tiếp tục hàng đợi bảo trì.");
        } catch (err) { showBanner(err.message, true); }
    });

    root.querySelectorAll("[data-sched-range]").forEach((btn) => {
        btn.addEventListener("click", async () => {
            const r = btn.getAttribute("data-sched-range") || "day";
            try {
                const series = await apiFetch(`/api/admin/scheduler/chart?range=${encodeURIComponent(r)}`);
                renderSchedTasksChart(series);
            } catch (err) { showBanner(err.message, true); }
        });
    });

    root.querySelector('[data-sched-action="search"]')?.addEventListener("click", refreshSchedTasks);
    root.querySelector("[data-sched-filter-agent]")?.addEventListener("change", refreshSchedTasks);
    root.querySelector("[data-sched-filter-status]")?.addEventListener("change", refreshSchedTasks);
    root.querySelector("[data-sched-filter-priority]")?.addEventListener("change", refreshSchedTasks);

    // =========================================================================
    // EduRepo Agent 7.0 – Phase 07: Intelligent Self-Healing Agent (§28, §29)
    // =========================================================================
    let shTrendChart = null;
    let shSevChart = null;
    let shPausedState = false;

    const setShText = (key, val) => {
        const el = root.querySelector(`[data-sh="${key}"]`);
        if (el) el.textContent = val;
    };

    const renderShTrendChart = (series) => {
        const host = document.getElementById("aitSelfHealingTrendChart");
        if (!host || typeof window.echarts === "undefined") return;
        if (!shTrendChart) shTrendChart = window.echarts.init(host);
        shTrendChart.setOption({
            tooltip: { trigger: "axis" },
            legend: { top: 0, textStyle: { fontSize: 11 } },
            grid: { top: 28, left: 42, right: 16, bottom: 30 },
            xAxis: { type: "category", data: series.labels || [] },
            yAxis: { type: "value", minInterval: 1 },
            series: [
                { name: "Phát hiện", type: "bar", data: series.detected || [], itemStyle: { color: "#3b82f6" } },
                { name: "Tự phục hồi", type: "bar", data: series.autoRecovered || [], itemStyle: { color: "#10b981" } },
                { name: "Chuyển Admin", type: "line", data: series.escalated || [], itemStyle: { color: "#ef4444" } },
                { name: "Tái phát", type: "line", data: series.recurred || [], itemStyle: { color: "#f59e0b" } },
            ],
        });
    };

    const renderShOverview = (ov) => {
        if (!ov) return;
        shPausedState = Boolean(ov.autoHealingPausedByAdmin);
        const badge = ov.safeModeActive ? "SAFE MODE" : (shPausedState ? "TẠM DỪNG TỰ PHỤC HỒI" : (ov.healingLevel || "MONITOR_ONLY"));
        setShText("statusBadge", badge);
        const modeSel = root.querySelector("[data-sh-mode-select]");
        if (modeSel && ov.healingLevel) modeSel.value = ov.healingLevel;
        const pauseBtn = root.querySelector('[data-sh-action="togglePause"]');
        if (pauseBtn) pauseBtn.textContent = shPausedState ? "Tiếp tục tự phục hồi" : "Tạm dừng tự phục hồi";

        setShText("countsMain", `${ov.totalIncidents ?? 0} / ${ov.activeIncidents ?? 0} / ${ov.recoveringIncidents ?? 0}`);
        setShText("countsResolved", `${ov.autoRecoveredIncidents ?? 0} / ${ov.manualResolvedIncidents ?? 0} / ${ov.partiallyResolvedIncidents ?? 0}`);
        setShText("countsAttention", `${ov.waitingApprovalIncidents ?? 0} / ${ov.manualInterventionIncidents ?? 0} / ${ov.recurredIncidents ?? 0}`);
        setShText("rates", `${ov.recoverySuccessRatePercent ?? 0}% / ${ov.autoRecoveryRatePercent ?? 0}%`);
        setShText("mttdMttr", `${ov.mttdMs ?? 0}ms / ${ov.mttrMs ?? 0}ms`);
        setShText("playbooksCb", `${ov.executablePlaybooks ?? 0}/${ov.totalPlaybooks ?? 0} / ${ov.rollbackCount ?? 0} / ${ov.circuitBreakerTrips ?? 0}`);

        const sevHost = document.getElementById("aitSelfHealingSevChart");
        if (sevHost && typeof window.echarts !== "undefined") {
            if (!shSevChart) shSevChart = window.echarts.init(sevHost);
            const bySev = ov.bySeverity || {};
            const keys = ["P0_CRITICAL", "P1_HIGH", "P2_MEDIUM", "P3_LOW"];
            shSevChart.setOption({
                tooltip: { trigger: "axis" },
                grid: { top: 18, left: 42, right: 16, bottom: 32 },
                xAxis: { type: "category", data: keys },
                yAxis: { type: "value", minInterval: 1 },
                series: [{ name: "Số sự cố", type: "bar", data: keys.map((k) => bySev[k] ?? 0), itemStyle: { color: "#f97316" } }],
            });
        }
    };

    const refreshSelfHealingIncidents = async () => {
        const tbody = root.querySelector("[data-sh-incidents-body]");
        if (!tbody) return;
        try {
            const res = await apiFetch("/api/admin/self-healing/incidents");
            const items = Array.isArray(res.items) ? res.items : [];
            tbody.replaceChildren();
            if (items.length === 0) {
                const tr = document.createElement("tr");
                const td = document.createElement("td");
                td.colSpan = 5;
                td.className = "aic-empty";
                td.textContent = "Hệ thống ổn định — chưa ghi nhận sự cố nào.";
                tr.append(td);
                tbody.append(tr);
                return;
            }
            items.slice(0, 15).forEach((inc) => {
                const tr = document.createElement("tr");
                const cols = [
                    `${inc.incidentId || ""} [${inc.severity || ""}] · ${inc.title || ""}`,
                    `${inc.incidentType || ""} · ${inc.status || ""}`,
                    inc.rca?.rootCauseSummaryVi || inc.sanitizedMessage || "—",
                    `${inc.selectedPlaybookId || "—"} (${inc.verificationStatus || "PENDING"}) · Thử ${inc.recoveryAttemptCount ?? 0}`,
                ];
                cols.forEach((txt) => {
                    const td = document.createElement("td");
                    td.textContent = String(txt);
                    tr.append(td);
                });
                const actTd = document.createElement("td");
                const mkBtn = (label, cls, fn) => {
                    const b = document.createElement("button");
                    b.type = "button";
                    b.className = cls;
                    b.style.marginRight = "4px";
                    b.textContent = label;
                    b.addEventListener("click", async () => {
                        b.disabled = true;
                        try { await fn(); } finally { b.disabled = false; }
                    });
                    return b;
                };
                actTd.append(mkBtn("Chi tiết", "btn btn-secondary btn-sm", async () => {
                    const d = await apiFetch(`/api/admin/self-healing/incidents/${encodeURIComponent(inc.incidentId)}`);
                    const box = root.querySelector("[data-sh-detail-box]");
                    const tEl = root.querySelector("[data-sh-detail-title]");
                    const bEl = root.querySelector("[data-sh-detail-body]");
                    if (box && tEl && bEl) {
                        box.style.display = "block";
                        tEl.textContent = `Chi tiết sự cố ${inc.incidentId} (${inc.status}) — RCA: ${d.incident?.rca?.certainty || "UNKNOWN"}`;
                        bEl.textContent = (d.history || []).map((h) => `[${h.createdAtUtc}] ${h.fromStatus || "INIT"} -> ${h.toStatus} (${h.eventType}): ${h.detail}`).join("\n");
                    }
                }));
                actTd.append(mkBtn("Dry Run", "btn btn-secondary btn-sm", async () => {
                    const r = await apiFetch(`/api/admin/self-healing/incidents/${encodeURIComponent(inc.incidentId)}/dry-run`, { method: "POST", body: "{}" });
                    showBanner(r.outcome?.messageVi || "Hoàn tất Dry Run.");
                    await refreshSelfHealing();
                }));
                if (["WAITING_FOR_APPROVAL", "ESCALATED", "FAILED"].includes(inc.status)) {
                    actTd.append(mkBtn("Phê duyệt", "btn btn-primary btn-sm", async () => {
                        const r = await apiFetch(`/api/admin/self-healing/incidents/${encodeURIComponent(inc.incidentId)}/approve`, { method: "POST", body: "{}" });
                        showBanner(r.outcome?.messageVi || "Đã thực thi theo phê duyệt Admin.");
                        await refreshSelfHealing();
                    }));
                }
                if (inc.status !== "RESOLVED" && inc.status !== "DISMISSED") {
                    actTd.append(mkBtn("Từ chối", "btn btn-danger-soft btn-sm", async () => {
                        await apiFetch(`/api/admin/self-healing/incidents/${encodeURIComponent(inc.incidentId)}/dismiss`, { method: "POST", body: JSON.stringify({ reason: "Admin bỏ qua qua bảng điều khiển." }) });
                        await refreshSelfHealing();
                    }));
                }
                tr.append(actTd);
                tbody.append(tr);
            });
        } catch (err) {
            tbody.replaceChildren();
            const tr = document.createElement("tr");
            const td = document.createElement("td");
            td.colSpan = 5;
            td.className = "aic-empty";
            td.textContent = "Không tải được danh sách sự cố Self-Healing.";
            tr.append(td);
            tbody.append(tr);
        }
    };

    const refreshSelfHealing = async () => {
        try {
            const [ov, ch] = await Promise.all([
                apiFetch("/api/admin/self-healing/overview"),
                apiFetch("/api/admin/self-healing/chart?range=day"),
            ]);
            renderShOverview(ov);
            renderShTrendChart(ch);
            await refreshSelfHealingIncidents();
        } catch (e) {
            setShText("statusBadge", "LỖI TẢI SELF-HEALING");
        }
    };

    root.querySelector('[data-sh-action="scan"]')?.addEventListener("click", async (ev) => {
        const btn = ev.currentTarget;
        btn.disabled = true;
        try {
            const res = await apiFetch("/api/admin/self-healing/scan", { method: "POST", body: "{}" });
            if (res.overview) renderShOverview(res.overview);
            await refreshSelfHealingIncidents();
            showBanner(`Đã quét xong: phát hiện ${res.scannedSignals ?? 0} tín hiệu sự cố.`);
        } catch (err) { showBanner(err.message, true); } finally { btn.disabled = false; }
    });

    root.querySelector('[data-sh-action="togglePause"]')?.addEventListener("click", async (ev) => {
        const btn = ev.currentTarget;
        btn.disabled = true;
        try {
            const url = shPausedState ? "/api/admin/self-healing/resume" : "/api/admin/self-healing/pause";
            const res = await apiFetch(url, { method: "POST", body: "{}" });
            if (res.overview) renderShOverview(res.overview);
            showBanner(shPausedState ? "Đã tạm dừng tự động phục hồi." : "Đã bật lại tự động phục hồi.");
        } catch (err) { showBanner(err.message, true); } finally { btn.disabled = false; }
    });

    root.querySelector("[data-sh-mode-select]")?.addEventListener("change", async (ev) => {
        const mode = ev.currentTarget.value;
        try {
            const res = await apiFetch("/api/admin/self-healing/mode", { method: "POST", body: JSON.stringify({ mode }) });
            if (res.overview) renderShOverview(res.overview);
            showBanner(`Đã chuyển cấp độ Self-Healing sang ${res.mode}.`);
        } catch (err) { showBanner(err.message, true); }
    });

    root.querySelector('[data-sh-action="export"]')?.addEventListener("click", async () => {
        try {
            const rep = await apiFetch("/api/admin/self-healing/report");
            const blob = new Blob([JSON.stringify(rep, null, 2)], { type: "application/json" });
            const url = URL.createObjectURL(blob);
            const a = document.createElement("a");
            a.href = url;
            a.download = `edurepo-self-healing-report-${new Date().toISOString().slice(0, 10)}.json`;
            a.click();
            URL.revokeObjectURL(url);
        } catch (err) { showBanner(err.message, true); }
    });

    root.querySelectorAll("[data-sh-range]").forEach((btn) => {
        btn.addEventListener("click", async () => {
            const r = btn.getAttribute("data-sh-range") || "day";
            try {
                const series = await apiFetch(`/api/admin/self-healing/chart?range=${encodeURIComponent(r)}`);
                renderShTrendChart(series);
            } catch (err) { showBanner(err.message, true); }
        });
    });

    // =========================================================================
    // EduRepo Agent 8.0 – Phase 08: Adaptive Learning Dashboard (§13)
    // =========================================================================
    let alTrendChart = null;
    let alToolChart = null;

    const setAlText = (key, val) => {
        const el = root.querySelector(`[data-al="${key}"]`);
        if (el) el.textContent = val;
    };

    const renderAlTrendChart = (series) => {
        const host = document.getElementById("aitLearningTrendChart");
        if (!host || typeof window.echarts === "undefined") return;
        if (!alTrendChart) alTrendChart = window.echarts.init(host);
        alTrendChart.setOption({
            tooltip: { trigger: "axis" },
            legend: { top: 0, textStyle: { fontSize: 11 } },
            grid: { top: 28, left: 42, right: 16, bottom: 30 },
            xAxis: { type: "category", data: series.labels || [] },
            yAxis: { type: "value", minInterval: 1 },
            series: [
                { name: "Kinh nghiệm", type: "bar", data: series.experiences || [], itemStyle: { color: "#2563eb" } },
                { name: "Phản hồi +", type: "bar", data: series.positiveFeedback || [], itemStyle: { color: "#10b981" } },
                { name: "Phản hồi -", type: "bar", data: series.negativeFeedback || [], itemStyle: { color: "#f59e0b" } },
                { name: "Lỗi ghi nhớ", type: "line", data: series.failures || [], itemStyle: { color: "#ef4444" } },
            ],
        });
    };

    const renderAlOverview = (ov) => {
        if (!ov) return;
        const exp = ov.experience || {};
        const fail = ov.failure || {};
        const fb = ov.feedback || {};
        const rag = ov.rag || {};
        const tools = ov.tools || {};
        const ds = ov.dataset || {};
        const gaps = ov.knowledgeGaps || {};
        const hw = ov.hardware || {};
        const prod = ov.activeProductionModel || {};

        setAlText("activeModelBadge", `PROD: ${prod.modelName || "edurepo-qwen35:2b"} (${prod.deploymentStatus || "PRODUCTION"})`);
        setAlText("expCounts", `${exp.totalExperiences ?? 0} / ${exp.succeededExperiences ?? 0} / ${exp.failedExperiences ?? 0}`);
        setAlText("failMetrics", `${fail.memorizedUniqueFailures ?? 0} / ${fail.recurringFailureRatePercent ?? 0}% / ${fail.recoverySuccessRatePercent ?? 0}%`);
        setAlText("fbCounts", `${fb.positiveFeedback ?? 0} / ${fb.negativeFeedback ?? 0} / ${fb.rejectedSpamOrPoisoning ?? 0}`);
        setAlText("ragToolSummary", `${rag.activeStrategy?.strategyVersionId || "baseline"} / ${tools.successRatePercent ?? 100}%`);
        setAlText("dsCounts", `${ds.pendingApproval ?? 0} / ${ds.approvedSamples ?? 0} / ${ds.rejectedSamples ?? 0}`);
        setAlText("gapHwSummary", `${gaps.totalAssessments ?? 0} · RAM ${hw.ramPercent ?? "—"}% / VRAM ${hw.vramPercent ?? "—"}%`);

        const toolHost = document.getElementById("aitLearningToolChart");
        if (toolHost && typeof window.echarts !== "undefined") {
            if (!alToolChart) alToolChart = window.echarts.init(toolHost);
            const list = Array.isArray(tools.tools) ? tools.tools.slice(0, 8) : [];
            alToolChart.setOption({
                tooltip: { trigger: "axis" },
                grid: { top: 18, left: 42, right: 16, bottom: 38 },
                xAxis: { type: "category", data: list.map((t) => t.toolId) },
                yAxis: { type: "value", max: 100 },
                series: [{ name: "Tỷ lệ thành công (%)", type: "bar", data: list.map((t) => Math.round((t.successRate ?? 0) * 100)), itemStyle: { color: "#0ea5e9" } }],
            });
        }
    };

    const refreshAlCandidates = async () => {
        const tbody = root.querySelector("[data-al-candidates-body]");
        if (!tbody) return;
        try {
            const res = await apiFetch("/api/admin/learning/datasets/candidates");
            const items = Array.isArray(res.items) ? res.items : [];
            tbody.replaceChildren();
            if (items.length === 0) {
                const tr = document.createElement("tr");
                const td = document.createElement("td");
                td.colSpan = 5;
                td.className = "aic-empty";
                td.textContent = "Chưa có ứng viên Dataset nào trong hàng đợi cách ly.";
                tr.append(td);
                tbody.append(tr);
                return;
            }
            items.slice(0, 12).forEach((c) => {
                const tr = document.createElement("tr");
                const cols = [
                    `${c.candidateId || ""} · ${c.category || ""}`,
                    `${c.sourceType || ""} (score=${c.qualityScore ?? 0})`,
                    `${c.status || ""} · ${c.splitBucket || "UNASSIGNED"}`,
                    String(c.promptText || "").slice(0, 90),
                ];
                cols.forEach((txt) => {
                    const td = document.createElement("td");
                    td.textContent = txt;
                    tr.append(td);
                });
                const actTd = document.createElement("td");
                if (c.status === "PENDING_APPROVAL") {
                    const mk = (lbl, cls, url) => {
                        const b = document.createElement("button");
                        b.type = "button";
                        b.className = cls;
                        b.style.marginRight = "4px";
                        b.textContent = lbl;
                        b.addEventListener("click", async () => {
                            b.disabled = true;
                            try {
                                await apiFetch(url, { method: "POST", body: "{}" });
                                await refreshAdaptiveLearning();
                            } finally { b.disabled = false; }
                        });
                        return b;
                    };
                    actTd.append(mk("Duyệt", "btn btn-primary btn-sm", `/api/admin/learning/datasets/candidates/${encodeURIComponent(c.candidateId)}/approve`));
                    actTd.append(mk("Loại", "btn btn-danger-soft btn-sm", `/api/admin/learning/datasets/candidates/${encodeURIComponent(c.candidateId)}/reject`));
                } else {
                    actTd.textContent = c.rejectionReason || c.reviewedBy || "—";
                }
                tr.append(actTd);
                tbody.append(tr);
            });
        } catch (err) {
            tbody.replaceChildren();
        }
    };

    const refreshAdaptiveLearning = async () => {
        try {
            const [ov, ch] = await Promise.all([
                apiFetch("/api/admin/learning/overview"),
                apiFetch("/api/admin/learning/chart?range=day"),
            ]);
            renderAlOverview(ov);
            renderAlTrendChart(ch);
            await refreshAlCandidates();
        } catch (e) {
            setAlText("activeModelBadge", "LỖI TẢI ADAPTIVE LEARNING");
        }
    };

    root.querySelector('[data-al-action="runNight"]')?.addEventListener("click", async (ev) => {
        const b = ev.currentTarget; b.disabled = true;
        try {
            const r = await apiFetch("/api/admin/learning/night-cycle/run", { method: "POST", body: "{}" });
            if (r.overview) renderAlOverview(r.overview);
            showBanner(`Chu kỳ học thích nghi hoàn tất (${r.job?.status || "OK"}).`);
        } catch (err) { showBanner(err.message, true); } finally { b.disabled = false; }
    });
    root.querySelector('[data-al-action="buildDataset"]')?.addEventListener("click", async (ev) => {
        const b = ev.currentTarget; b.disabled = true;
        try {
            const r = await apiFetch("/api/admin/learning/datasets/versions/build", { method: "POST", body: "{}" });
            if (r.overview) renderAlOverview(r.overview);
            await refreshAlCandidates();
            showBanner(`Đã đóng gói Dataset 80/10/10: ${r.version?.datasetVersionId || "OK"}.`);
        } catch (err) { showBanner(err.message, true); } finally { b.disabled = false; }
    });
    root.querySelector('[data-al-action="rollbackRag"]')?.addEventListener("click", async (ev) => {
        const b = ev.currentTarget; b.disabled = true;
        try {
            const r = await apiFetch("/api/admin/learning/rag/rollback", { method: "POST", body: "{}" });
            if (r.overview) renderAlOverview(r.overview);
            showBanner(`Đã rollback Adaptive RAG về ${r.activeStrategy?.strategyVersionId || "baseline"}.`);
        } catch (err) { showBanner(err.message, true); } finally { b.disabled = false; }
    });
    root.querySelector('[data-al-action="rollbackModel"]')?.addEventListener("click", async (ev) => {
        const b = ev.currentTarget; b.disabled = true;
        try {
            const r = await apiFetch("/api/admin/learning/models/rollback", { method: "POST", body: "{}" });
            if (r.overview) renderAlOverview(r.overview);
            showBanner(`Đã rollback Model Registry về ${r.activeProduction?.modelName || "baseline"}.`);
        } catch (err) { showBanner(err.message, true); } finally { b.disabled = false; }
    });
    root.querySelectorAll("[data-al-range]").forEach((btn) => {
        btn.addEventListener("click", async () => {
            const r = btn.getAttribute("data-al-range") || "day";
            try {
                const s = await apiFetch(`/api/admin/learning/chart?range=${encodeURIComponent(r)}`);
                renderAlTrendChart(s);
            } catch (err) { showBanner(err.message, true); }
        });
    });

    // Responsive resize across all ECharts panels without leaking duplicate listeners (Phase 06.5 BUG-11 + Phase 07 + Phase 08)
    window.addEventListener("resize", () => {
        [lossChart, securityChart, memoryChart, maintHealthChart, maintResourceChart, maintTasksChart,
            kgCoverageChart, kgDemandChart, kgHeatmapChart, kgMapChart, schedTasksChart, schedDistChart,
            shTrendChart, shSevChart, alTrendChart, alToolChart]
            .forEach((ch) => { try { ch?.resize(); } catch (_) {} });
    });

    refreshAll();
    refreshAutonomous();
    refreshReflection();
    refreshSecurity();
    refreshMemory();
    refreshMaintenance();
    refreshKnowledge();
    refreshScheduler();
    refreshSelfHealing();
    refreshAdaptiveLearning();
}
