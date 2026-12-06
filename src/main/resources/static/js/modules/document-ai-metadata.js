/**
 * Module AI Auto-Fill Document Metadata cho trang đăng tải học liệu EduRepo.
 * - Gửi tệp PDF lên /api/documents/ai-metadata/analyze (bất đồng bộ) và poll trạng thái thực tế từ server.
 * - Không dùng phần trăm hay trạng thái giả: thanh tiến trình phản ánh đúng bước hoàn thành từ backend.
 * - Tự động điền các trường còn trống, KHÔNG ghi đè dữ liệu người dùng đã nhập thủ công nếu chưa xác nhận.
 * - Hỗ trợ áp dụng toàn bộ, áp dụng từng trường, hoàn tác, nhãn "AI đề xuất", cảnh báo kiểm tra và bằng chứng trang/chunk.
 */

import { showToast } from "./core.js";

export const AI_FIELD_MAP = [
    { key: "title", formName: "title", label: "Tiêu đề tài liệu", type: "text" },
    { key: "authors", formName: "authorName", label: "Tác giả", type: "text" },
    { key: "categoryId", formName: "categoryId", label: "Danh mục", type: "select", displayKey: "categoryName" },
    { key: "description", formName: "description", label: "Mô tả chi tiết", type: "text" },
    { key: "academicSummary", formName: "summary", label: "Tóm tắt học thuật", type: "text" },
    { key: "keywords", formName: "keywords", label: "Từ khóa", type: "text" },
    { key: "materialType", formName: "learningResourceType", label: "Loại học liệu", type: "select" },
    { key: "licenseType", formName: "licenseType", label: "Giấy phép", type: "select" },
    { key: "academicLevel", formName: "educationLevel", label: "Trình độ", type: "select" },
    { key: "language", formName: "languageCode", label: "Ngôn ngữ", type: "select" },
    { key: "departmentId", formName: "departmentId", label: "Chuyên ngành", type: "select", displayKey: "departmentName" }
];

const DEFAULT_VALUES = {
    learningResourceType: "OTHER",
    educationLevel: "ALL_LEVELS",
    languageCode: "vi",
    licenseType: "ALL_RIGHTS_RESERVED"
};

/**
 * Pure helper (export để unit test bằng node --test):
 * Kiểm tra xem một trường có đang chứa dữ liệu người dùng nhập thủ công hay không.
 */
export const isFieldEmptyOrDefault = (formName, currentValue, touchedSet) => {
    const val = String(currentValue ?? "").trim();
    if (!val) return true;
    if (touchedSet && touchedSet.has(formName)) return false;
    return DEFAULT_VALUES[formName] !== undefined && DEFAULT_VALUES[formName] === val;
};

/**
 * Pure helper (export để unit test):
 * Tính toán các trường sẽ được tự động áp dụng mà không ghi đè dữ liệu người dùng đã nhập thủ công.
 */
export const computeAutoFillPlan = (result, currentValues, touchedSet, overwriteConfirmed = false) => {
    const toApply = [];
    const skippedManual = [];
    for (const def of AI_FIELD_MAP) {
        const proposed = result?.[def.key];
        if (proposed === null || proposed === undefined || String(proposed).trim() === "") continue;
        const proposedStr = String(proposed);
        const currentStr = String(currentValues?.[def.formName] ?? "");
        if (currentStr === proposedStr) continue;
        if (overwriteConfirmed || isFieldEmptyOrDefault(def.formName, currentStr, touchedSet)) {
            toApply.push({ ...def, value: proposedStr });
        } else {
            skippedManual.push({ ...def, value: proposedStr, currentValue: currentStr });
        }
    }
    return { toApply, skippedManual };
};

const formatElapsed = (ms) => {
    const seconds = Math.max(0, ms / 1000);
    return seconds < 10 ? `${seconds.toFixed(1)}s` : `${Math.round(seconds)}s`;
};

const getCsrfHeaders = (form) => {
    const header = form.dataset.csrfHeader || document.querySelector("[data-csrf-header]")?.dataset.csrfHeader || "X-CSRF-TOKEN";
    const token = form.dataset.csrfToken
        || form.querySelector("input[name='_csrf']")?.value
        || document.querySelector("[data-csrf-token]")?.dataset.csrfToken
        || "";
    return token ? { [header]: token } : {};
};

const getFieldWrapper = (form, formName) => {
    const field = form.elements.namedItem(formName);
    return field?.closest?.(".submission-field") || null;
};

const setFieldBadge = (form, formName, state) => {
    const wrapper = getFieldWrapper(form, formName);
    if (!wrapper) return;
    const label = wrapper.querySelector(".field-label");
    if (!label) return;
    let badge = label.querySelector(".ai-field-badge");
    if (!state) {
        badge?.remove();
        wrapper.classList.remove("is-ai-suggested", "is-ai-review-required");
        return;
    }
    if (!badge) {
        badge = document.createElement("span");
        badge.className = "ai-field-badge";
        label.appendChild(badge);
    }
    if (state === "suggested") {
        badge.textContent = "AI đề xuất";
        badge.className = "ai-field-badge is-suggested";
        wrapper.classList.add("is-ai-suggested");
        wrapper.classList.remove("is-ai-review-required");
    } else if (state === "review") {
        badge.textContent = "Cần kiểm tra";
        badge.className = "ai-field-badge is-review";
        wrapper.classList.add("is-ai-review-required");
        wrapper.classList.remove("is-ai-suggested");
    }
};

export const setupAiMetadataAutofill = (form) => {
    const analyzeUrl = form.dataset.aiAnalyzeUrl;
    const jobsBaseUrl = form.dataset.aiJobsUrl;
    const fileInput = form.querySelector("[data-submission-file]");
    const triggerBar = form.querySelector("[data-ai-trigger-bar]");
    const analyzeBtn = form.querySelector("[data-ai-analyze-btn]");
    const panel = form.querySelector("[data-ai-panel]");
    if (!analyzeUrl || !jobsBaseUrl || !fileInput || !triggerBar || !analyzeBtn || !panel) return;

    const statusTextEl = panel.querySelector("[data-ai-status-text]");
    const stepperEl = panel.querySelector("[data-ai-stepper]");
    const progressBarEl = panel.querySelector("[data-ai-progress-bar]");
    const progressStepEl = panel.querySelector("[data-ai-progress-step]");
    const fileNameEl = panel.querySelector("[data-ai-file-name]");
    const pagesEl = panel.querySelector("[data-ai-pages]");
    const extractedEl = panel.querySelector("[data-ai-extracted-chunks]");
    const selectedEl = panel.querySelector("[data-ai-selected-chunks]");
    const elapsedEl = panel.querySelector("[data-ai-elapsed]");
    const usageEl = panel.querySelector("[data-ai-usage]");
    const privacyEl = panel.querySelector("[data-ai-privacy]");
    const warningsBox = panel.querySelector("[data-ai-warnings]");
    const fieldsList = panel.querySelector("[data-ai-fields-list]");
    const errorBox = panel.querySelector("[data-ai-error]");
    const cancelBtn = panel.querySelector("[data-ai-cancel-btn]");
    const retryBtn = panel.querySelector("[data-ai-retry-btn]");
    const applyAllBtn = panel.querySelector("[data-ai-apply-all-btn]");
    const undoBtn = panel.querySelector("[data-ai-undo-btn]");

    const manualTouched = new Set();
    let currentJobId = null;
    let pollTimer = null;
    let elapsedTimer = null;
    let startedAtMs = 0;
    let isRunning = false;
    let latestResult = null;
    let undoSnapshot = null;

    // Theo dõi trường người dùng tự nhập tay để không tự ý ghi đè
    AI_FIELD_MAP.forEach(({ formName }) => {
        const el = form.elements.namedItem(formName);
        if (!el) return;
        const onUserEdit = (event) => {
            if (event.detail?.fromAi) return;
            manualTouched.add(formName);
            const wrapper = getFieldWrapper(form, formName);
            if (wrapper?.classList.contains("is-ai-suggested")) {
                setFieldBadge(form, formName, null);
            }
        };
        el.addEventListener("input", onUserEdit);
        el.addEventListener("change", onUserEdit);
    });

    const stopTimers = () => {
        if (pollTimer) { clearTimeout(pollTimer); pollTimer = null; }
        if (elapsedTimer) { clearInterval(elapsedTimer); elapsedTimer = null; }
    };

    const readCurrentValues = () => {
        const values = {};
        for (const { formName } of AI_FIELD_MAP) {
            values[formName] = form.elements.namedItem(formName)?.value ?? "";
        }
        return values;
    };

    const captureSnapshot = () => ({
        values: readCurrentValues(),
        touched: new Set(manualTouched)
    });

    const applySingleFieldValue = (formName, value, markSuggested = true) => {
        const el = form.elements.namedItem(formName);
        if (!el) return false;
        if (formName === "departmentId") {
            const opt = Array.from(el.options || []).find((o) => o.value === String(value) && !o.hidden && !o.disabled);
            if (!opt) return false;
        }
        el.value = String(value);
        el.dispatchEvent(new CustomEvent("input", { bubbles: true, detail: { fromAi: true } }));
        el.dispatchEvent(new CustomEvent("change", { bubbles: true, detail: { fromAi: true } }));
        if (markSuggested) {
            setFieldBadge(form, formName, "suggested");
        }
        return true;
    };

    const applyFieldsList = (items) => {
        if (!items.length) return 0;
        if (!undoSnapshot) {
            undoSnapshot = captureSnapshot();
        }
        // Đảm bảo facultyId được áp dụng TRƯỚC departmentId để bộ lọc khoa->bộ môn hoạt động chính xác
        const ordered = [...items].sort((a, b) => {
            if (a.formName === "facultyId") return -1;
            if (b.formName === "facultyId") return 1;
            return 0;
        });
        let applied = 0;
        for (const item of ordered) {
            if (applySingleFieldValue(item.formName, item.value, true)) {
                applied++;
            }
        }
        if (applied > 0) {
            undoBtn.hidden = false;
            form.dispatchEvent(new Event("submission:changed"));
        }
        return applied;
    };

    const highlightReviewFields = (result) => {
        const reviewSet = new Set(result?.reviewRequiredFields || []);
        for (const def of AI_FIELD_MAP) {
            if (reviewSet.has(def.key) || reviewSet.has(def.formName)) {
                const wrapper = getFieldWrapper(form, def.formName);
                if (!wrapper?.classList.contains("is-ai-suggested")) {
                    setFieldBadge(form, def.formName, "review");
                }
            }
        }
    };

    const renderWarnings = (warnings) => {
        warningsBox.replaceChildren();
        if (!warnings || !warnings.length) {
            warningsBox.hidden = true;
            return;
        }
        warningsBox.hidden = false;
        const title = document.createElement("strong");
        title.textContent = "Lưu ý cần kiểm tra:";
        const list = document.createElement("ul");
        warnings.forEach((msg) => {
            const li = document.createElement("li");
            li.textContent = msg;
            list.appendChild(li);
        });
        warningsBox.append(title, list);
    };

    const formatDisplayValue = (def, result) => {
        const raw = result?.[def.key];
        if (raw === null || raw === undefined || String(raw).trim() === "") return null;
        if (def.displayKey && result?.[def.displayKey]) {
            return String(result[def.displayKey]);
        }
        if (def.type === "select") {
            const el = form.elements.namedItem(def.formName);
            const opt = Array.from(el?.options || []).find((o) => o.value === String(raw));
            if (opt) return opt.textContent.trim();
        }
        return String(raw);
    };

    const renderFieldSuggestions = (result) => {
        fieldsList.replaceChildren();
        const evidenceMap = result?.fieldEvidence || {};
        const reviewSet = new Set(result?.reviewRequiredFields || []);
        let hasAny = false;

        AI_FIELD_MAP.forEach((def) => {
            const display = formatDisplayValue(def, result);
            const needsReview = reviewSet.has(def.key) || reviewSet.has(def.formName);
            if (!display && !needsReview) return;
            hasAny = true;

            const row = document.createElement("div");
            row.className = `ai-suggestion-row${needsReview ? " is-review" : ""}`;

            const info = document.createElement("div");
            info.className = "ai-suggestion-info";

            const head = document.createElement("div");
            head.className = "ai-suggestion-head";
            const label = document.createElement("span");
            label.className = "ai-suggestion-label";
            label.textContent = def.label;
            head.appendChild(label);

            if (needsReview) {
                const tag = document.createElement("span");
                tag.className = "ai-field-badge is-review";
                tag.textContent = "Cần kiểm tra";
                head.appendChild(tag);
            }

            const valueEl = document.createElement("p");
            valueEl.className = "ai-suggestion-value";
            valueEl.textContent = display || "Không tìm thấy rõ trong PDF — vui lòng tự kiểm tra/bổ sung.";

            info.append(head, valueEl);

            const ev = evidenceMap[def.key];
            if (ev && (ev.pageNumber || ev.chunkIndex !== null || ev.quote)) {
                const evEl = document.createElement("small");
                evEl.className = "ai-suggestion-evidence";
                const parts = [];
                if (ev.pageNumber) parts.push(`Trang ${ev.pageNumber}`);
                if (ev.chunkIndex !== null && ev.chunkIndex !== undefined) parts.push(`Chunk #${ev.chunkIndex}`);
                if (ev.quote) parts.push(`“${ev.quote}”`);
                evEl.textContent = `Nguồn: ${parts.join(" · ")}`;
                info.appendChild(evEl);
            }

            row.appendChild(info);

            if (display) {
                const btn = document.createElement("button");
                btn.type = "button";
                btn.className = "button button-secondary ai-apply-one-btn";
                btn.textContent = "Áp dụng";
                btn.addEventListener("click", () => {
                    const currentVal = String(form.elements.namedItem(def.formName)?.value ?? "");
                    const proposedStr = String(result[def.key]);
                    if (!isFieldEmptyOrDefault(def.formName, currentVal, manualTouched) && currentVal !== proposedStr) {
                        if (!window.confirm(`Ghi đè giá trị bạn đã nhập ở mục "${def.label}"?`)) return;
                    }
                    const batch = [];
                    if (def.formName === "departmentId" && result.facultyId) {
                        batch.push({ formName: "facultyId", value: String(result.facultyId) });
                    }
                    batch.push({ formName: def.formName, value: proposedStr });
                    const count = applyFieldsList(batch);
                    if (count > 0) {
                        showToast(`Đã áp dụng đề xuất AI cho "${def.label}".`, "success");
                    }
                });
                row.appendChild(btn);
            }

            fieldsList.appendChild(row);
        });

        fieldsList.hidden = !hasAny;
    };

    const MAX_ANALYSIS_CHUNKS = 10;

    const mapStageIndex = (job) => {
        if (job.status === "COMPLETED") return 6;
        const stage = String(job.stage || "").toUpperCase();
        if (stage === "VALIDATING_FILE") return 1;
        if (stage === "EXTRACTING_TEXT") return 2;
        if (stage === "SELECTING_CHUNKS") return 3;
        if (stage === "ANALYZING_AI") return 4;
        if (stage === "SYNTHESIZING" || stage === "VALIDATING_RESULT") return 5;
        if (stage === "COMPLETED") return 6;
        const step = Number(job.completedSteps || 1);
        return Math.max(1, Math.min(6, step >= 6 ? 5 : step));
    };

    const updateStepper = (job) => {
        if (!stepperEl) return;
        const activeIdx = mapStageIndex(job);
        const failed = job.status === "FAILED" || job.status === "CANCELLED";
        const doneAll = job.status === "COMPLETED";
        stepperEl.querySelectorAll("[data-stage-step]").forEach((item) => {
            const idx = Number(item.dataset.stageStep);
            const dot = item.querySelector(".ai-stage-dot");
            item.classList.remove("is-done", "is-active", "is-failed");
            if (doneAll || idx < activeIdx) {
                item.classList.add("is-done");
                if (dot) dot.textContent = "✓";
            } else if (idx === activeIdx) {
                item.classList.add(failed ? "is-failed" : "is-active");
                if (dot) dot.textContent = failed ? "!" : String(idx);
            } else {
                if (dot) dot.textContent = String(idx);
            }
        });
    };

    const updatePanelFromJob = (job) => {
        panel.hidden = false;
        panel.dataset.status = job.status || "RUNNING";
        fileNameEl.textContent = job.fileName || fileInput.files?.[0]?.name || "Tệp PDF";
        pagesEl.textContent = job.totalPages != null ? `${job.totalPages} trang` : "—";
        extractedEl.textContent = job.extractedChunkCount != null ? `${job.extractedChunkCount} chunk` : "—";
        selectedEl.textContent = job.analyzedChunkCount != null ? `${job.analyzedChunkCount}/${MAX_ANALYSIS_CHUNKS} chunk` : "—";
        statusTextEl.textContent = job.stageLabel || "Đang xử lý";
        updateStepper(job);

        const total = Math.max(1, job.totalSteps || 7);
        const completed = Math.max(0, Math.min(total, job.completedSteps || 0));
        const ratio = job.status === "COMPLETED" ? 100 : Math.round((completed / total) * 100);
        if (progressBarEl) progressBarEl.style.width = `${ratio}%`;
        if (progressStepEl) {
            progressStepEl.textContent = job.status === "RUNNING"
                ? `Giai đoạn ${mapStageIndex(job)}/6`
                : (job.status === "COMPLETED" ? (job.cacheHit ? "Hoàn tất (từ bộ nhớ đệm)" : "Hoàn tất phân tích") : "");
        }

        if (job.elapsedMs != null && job.status !== "RUNNING") {
            elapsedEl.textContent = formatElapsed(job.elapsedMs);
        }

        cancelBtn.hidden = job.status !== "RUNNING";
        retryBtn.hidden = job.status === "RUNNING";
        retryBtn.disabled = job.status === "RUNNING";
        applyAllBtn.hidden = job.status !== "COMPLETED";
    };

    const finishJob = (job) => {
        stopTimers();
        isRunning = false;
        analyzeBtn.disabled = false;
        updatePanelFromJob(job);

        if (job.status === "COMPLETED" && job.result) {
            latestResult = job.result;
            errorBox.hidden = true;
            if (privacyEl && job.result.privacyNotice) {
                privacyEl.textContent = job.result.privacyNotice;
            }
            if (usageEl && job.result.usage) {
                const u = job.result.usage;
                usageEl.textContent = u.cacheHit
                    ? `Cache hit · Model: ${u.model || "OpenAI"} · 0 token mới`
                    : `Model: ${u.model || "OpenAI"} · Token: ${u.inputTokens ?? "—"} in / ${u.outputTokens ?? "—"} out · Ước tính: $${Number(u.estimatedCostUsd || 0).toFixed(5)}`;
                usageEl.hidden = false;
            }
            renderWarnings(job.result.warnings);
            renderFieldSuggestions(job.result);

            // Tự động điền các trường đang trống, KHÔNG ghi đè trường người dùng đã tự nhập
            const plan = computeAutoFillPlan(job.result, readCurrentValues(), manualTouched, false);
            undoSnapshot = null;
            const appliedCount = applyFieldsList(plan.toApply);
            highlightReviewFields(job.result);

            if (appliedCount > 0 && plan.skippedManual.length > 0) {
                showToast(`AI đã điền ${appliedCount} trường trống và giữ nguyên ${plan.skippedManual.length} trường bạn đã nhập.`, "success");
            } else if (appliedCount > 0) {
                showToast(`AI đã tự động điền ${appliedCount} thông tin học liệu. Hãy kiểm tra lại trước khi nộp.`, "success");
            } else {
                showToast("AI đã phân tích xong. Các trường bạn đã nhập được giữ nguyên.", "info");
            }
        } else if (job.status === "CANCELLED") {
            errorBox.hidden = true;
            showToast("Đã hủy phân tích AI.", "info");
        } else {
            const msg = job.errorMessage || "Không thể phân tích tài liệu bằng AI. Bạn vẫn có thể nhập thông tin thủ công.";
            errorBox.textContent = msg;
            errorBox.hidden = false;
            showToast(msg, "error");
        }
    };

    const pollStatus = async (jobId) => {
        try {
            const response = await fetch(`${jobsBaseUrl}/${encodeURIComponent(jobId)}`, {
                method: "GET",
                headers: { Accept: "application/json" },
                credentials: "same-origin"
            });
            const data = await response.json().catch(() => null);
            if (!response.ok || !data) {
                throw new Error(data?.detail || data?.message || "Không thể kiểm tra tiến trình phân tích.");
            }
            if (currentJobId !== jobId) return;
            updatePanelFromJob(data);
            if (data.status === "RUNNING") {
                pollTimer = window.setTimeout(() => pollStatus(jobId), 750);
            } else {
                finishJob(data);
            }
        } catch (err) {
            if (currentJobId !== jobId) return;
            finishJob({
                jobId,
                status: "FAILED",
                stageLabel: "Mất kết nối khi theo dõi tiến trình",
                completedSteps: 0,
                totalSteps: 7,
                elapsedMs: Date.now() - startedAtMs,
                errorMessage: err.message || "Không thể theo dõi tiến trình AI. Bạn vẫn có thể nhập thủ công."
            });
        }
    };

    const startAnalysis = async (forceRefresh = false) => {
        if (isRunning) return;
        const file = fileInput.files?.[0];
        if (!file) {
            showToast("Vui lòng chọn tệp PDF trước khi phân tích.", "error");
            return;
        }
        if (!file.name.toLowerCase().endsWith(".pdf")) {
            showToast("Tính năng AI hiện chỉ hỗ trợ phân tích tệp PDF (.pdf).", "error");
            return;
        }

        isRunning = true;
        analyzeBtn.disabled = true;
        errorBox.hidden = true;
        warningsBox.hidden = true;
        fieldsList.hidden = true;
        usageEl.hidden = true;
        latestResult = null;
        startedAtMs = Date.now();

        updatePanelFromJob({
            status: "RUNNING",
            stageLabel: "Đang kiểm tra tài liệu",
            completedSteps: 1,
            totalSteps: 7,
            fileName: file.name
        });
        elapsedEl.textContent = "0.0s";
        elapsedTimer = window.setInterval(() => {
            elapsedEl.textContent = formatElapsed(Date.now() - startedAtMs);
        }, 250);

        try {
            const formData = new FormData();
            formData.append("file", file);
            const url = forceRefresh ? `${analyzeUrl}?forceRefresh=true` : analyzeUrl;
            const response = await fetch(url, {
                method: "POST",
                headers: { Accept: "application/json", ...getCsrfHeaders(form) },
                credentials: "same-origin",
                body: formData
            });
            const data = await response.json().catch(() => null);
            if (!response.ok || !data) {
                throw new Error(data?.detail || data?.message || `Không thể khởi chạy phân tích AI (${response.status}).`);
            }
            currentJobId = data.jobId;
            updatePanelFromJob(data);
            if (data.status === "RUNNING") {
                pollTimer = window.setTimeout(() => pollStatus(data.jobId), 600);
            } else {
                finishJob(data);
            }
        } catch (err) {
            finishJob({
                status: "FAILED",
                stageLabel: "Không thể bắt đầu phân tích",
                completedSteps: 0,
                totalSteps: 7,
                elapsedMs: Date.now() - startedAtMs,
                fileName: file.name,
                errorMessage: err.message || "Không thể kết nối dịch vụ AI. Bạn vẫn có thể nhập thủ công."
            });
        }
    };

    const syncTriggerVisibility = () => {
        const file = fileInput.files?.[0];
        const isPdf = Boolean(file && file.name.toLowerCase().endsWith(".pdf"));
        triggerBar.hidden = !isPdf;
        if (!isPdf) {
            if (isRunning && currentJobId) {
                cancelBtn.click();
            }
            panel.hidden = true;
        }
    };

    analyzeBtn.addEventListener("click", () => startAnalysis(false));
    retryBtn.addEventListener("click", () => startAnalysis(true));

    cancelBtn.addEventListener("click", async () => {
        if (!currentJobId) return;
        const jobId = currentJobId;
        stopTimers();
        isRunning = false;
        analyzeBtn.disabled = false;
        try {
            await fetch(`${jobsBaseUrl}/${encodeURIComponent(jobId)}/cancel`, {
                method: "POST",
                headers: { Accept: "application/json", ...getCsrfHeaders(form) },
                credentials: "same-origin"
            });
        } catch { /* ignore */ }
        finishJob({
            jobId,
            status: "CANCELLED",
            stageLabel: "Đã hủy phân tích",
            completedSteps: 0,
            totalSteps: 7,
            elapsedMs: Date.now() - startedAtMs
        });
    });

    applyAllBtn.addEventListener("click", () => {
        if (!latestResult) return;
        const plan = computeAutoFillPlan(latestResult, readCurrentValues(), manualTouched, false);
        let overwrite = false;
        if (plan.skippedManual.length > 0) {
            const names = plan.skippedManual.map((i) => i.label).join(", ");
            overwrite = window.confirm(`Áp dụng toàn bộ sẽ ghi đè dữ liệu bạn đã nhập ở: ${names}. Bạn có chắc chắn muốn tiếp tục?`);
            if (!overwrite && plan.toApply.length === 0) return;
        }
        const finalPlan = overwrite
            ? computeAutoFillPlan(latestResult, readCurrentValues(), manualTouched, true)
            : plan;
        undoSnapshot = captureSnapshot();
        const applied = applyFieldsList(finalPlan.toApply);
        if (applied > 0) {
            showToast(`Đã áp dụng ${applied} trường thông tin từ AI.`, "success");
        } else {
            showToast("Tất cả các trường đề xuất đã khớp với biểu mẫu hiện tại.", "info");
        }
    });

    undoBtn.addEventListener("click", () => {
        if (!undoSnapshot) return;
        const { values, touched } = undoSnapshot;
        // Khôi phục faculty trước department
        const keys = Object.keys(values).sort((a, b) => (a === "facultyId" ? -1 : b === "facultyId" ? 1 : 0));
        keys.forEach((formName) => {
            applySingleFieldValue(formName, values[formName], false);
            setFieldBadge(form, formName, null);
        });
        manualTouched.clear();
        touched.forEach((k) => manualTouched.add(k));
        undoSnapshot = null;
        undoBtn.hidden = true;
        form.dispatchEvent(new Event("submission:changed"));
        showToast("Đã hoàn tác thông tin AI vừa áp dụng.", "info");
    });

    fileInput.addEventListener("change", syncTriggerVisibility);
    form.addEventListener("submission:changed", syncTriggerVisibility);
    syncTriggerVisibility();
};
