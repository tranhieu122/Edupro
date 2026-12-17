/**
 * Dynamic Structured UI Renderer cho AI Learning Mentor (EduRepo).
 * - Chỉ render các component đã được hệ thống định nghĩa và kiểm soát (whitelist).
 * - Tuyệt đối không dùng innerHTML cho dữ liệu từ AI (chống XSS).
 * - Tự động fallback sang text thuần nếu dữ liệu structured không hợp lệ.
 */

import { renderEnhancedTable } from "./assistant-table.js?v=12.1";

export const ALLOWED_STRUCTURED_TYPES = new Set([
    "text", "table", "learning_roadmap", "learning_timeline",
    "career_comparison", "skill_assessment", "skill_chart",
    "resource_list", "learning_task", "tutor_lesson_card", "quiz", "checklist",
    "progress", "suggested_actions", "memory_confirmation", "agent_trace", "study_guide"
]);

export function validateStructuredBlock(block) {
    if (!block || typeof block !== "object") return false;
    if (typeof block.type !== "string" || !ALLOWED_STRUCTURED_TYPES.has(block.type)) return false;
    if (block.payload !== undefined && block.payload !== null && typeof block.payload !== "object") return false;
    return true;
}

function el(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined && text !== null) node.textContent = String(text);
    return node;
}

function isSafeInternalUrl(url) {
    return typeof url === "string" && /^\/(?:view|repository|download)\/[0-9]+(?:#page=[0-9]+)?$/.test(url);
}

function renderActions(actions, handlers) {
    const wrap = el("div", "mentor-actions-row");
    (actions || []).forEach((act) => {
        if (!act || !act.label) return;
        const btn = el("button", act.actionType === "DISMISS_RECOMMENDATION"
            ? "mentor-action-btn is-secondary"
            : "mentor-action-btn", act.label);
        btn.type = "button";
        btn.addEventListener("click", () => {
            if (act.actionType === "SEND_PROMPT" && act.prompt) {
                handlers.onSendPrompt?.(act.prompt, act.params || {});
            } else if (act.actionType === "COMPLETE_TASK" && act.params?.taskId) {
                btn.disabled = true;
                handlers.onCompleteTask?.(act.params.taskId, btn);
            } else if (act.actionType === "DISMISS_RECOMMENDATION" && act.params?.recommendationId) {
                btn.disabled = true;
                handlers.onDismissRecommendation?.(act.params.recommendationId, wrap.closest(".mentor-card"));
            } else if (act.actionType === "OPEN_MENTOR_PANEL") {
                handlers.onOpenMentorPanel?.(act.params || {});
            }
        });
        wrap.append(btn);
    });
    return wrap;
}

function renderProgressCard(title, payload) {
    const card = el("section", "mentor-card mentor-progress-card");
    const head = el("div", "mentor-card-head");
    head.append(el("h4", "mentor-card-title", title || payload.roadmapTitle || "Tiến độ học tập"));
    const pct = Math.max(0, Math.min(100, Number(payload.progressPercent) || 0));
    head.append(el("span", "mentor-badge", `${pct}% hoàn thành`));
    card.append(head);

    const track = el("div", "mentor-progress-track");
    const fill = el("div", "mentor-progress-fill");
    fill.style.width = `${pct}%`;
    track.append(fill);
    card.append(track);

    const meta = [];
    if (payload.hoursPerWeek) meta.push(`Quỹ thời gian: ${payload.hoursPerWeek} giờ/tuần`);
    if (payload.estimatedWeeks) meta.push(`Ước tính: ~${payload.estimatedWeeks} tuần`);
    if (meta.length) card.append(el("p", "mentor-card-meta", meta.join(" · ")));
    return card;
}

function renderRoadmapCard(title, payload, handlers) {
    const card = el("section", "mentor-card mentor-roadmap-card");
    const head = el("div", "mentor-card-head");
    head.append(el("h4", "mentor-card-title", title || payload.title || "Lộ trình học tập cá nhân hóa"));
    const pct = Math.max(0, Math.min(100, Number(payload.progressPercent) || 0));
    head.append(el("span", "mentor-badge", `v${payload.version || 1} · ${pct}%`));
    card.append(head);

    if (payload.targetGoal) card.append(el("p", "mentor-card-subtitle", payload.targetGoal));
    const stats = el("div", "mentor-roadmap-stats");
    stats.append(
        el("span", "mentor-stat-chip", `~${payload.estimatedWeeks || "?"} tuần`),
        el("span", "mentor-stat-chip", `~${payload.estimatedTotalHours || "?"} giờ`),
        el("span", "mentor-stat-chip", `${payload.hoursPerWeek || "?"} giờ/tuần`)
    );
    card.append(stats);

    const phasesWrap = el("div", "mentor-phases");
    (payload.phases || []).forEach((phase) => {
        const pEl = el("div", "mentor-phase");
        pEl.append(el("h5", "mentor-phase-title", phase.title));
        if (phase.objective) pEl.append(el("p", "mentor-phase-obj", phase.objective));
        const taskList = el("ul", "mentor-task-list");
        (phase.tasks || []).forEach((task) => {
            const li = el("li", `mentor-task-item is-${String(task.status || "NOT_STARTED").toLowerCase()}`);
            const check = document.createElement("input");
            check.type = "checkbox";
            check.checked = task.status === "COMPLETED" || task.status === "QUIZ_PASSED";
            check.addEventListener("change", () => {
                handlers.onToggleTask?.(task.id, check.checked ? "COMPLETED" : "IN_PROGRESS", li);
            });
            const labelWrap = el("div", "mentor-task-body");
            labelWrap.append(
                el("strong", "mentor-task-name", `Tuần ${task.weekNumber || 1}: ${task.title}`),
                el("span", "mentor-task-meta", `${task.taskType || "LESSON"} · ~${task.estimatedHours || 2}h · ${task.status || "NOT_STARTED"}`)
            );
            li.append(check, labelWrap);
            taskList.append(li);
        });
        pEl.append(taskList);
        if (phase.completionCriteria) {
            pEl.append(el("small", "mentor-phase-criteria", `Tiêu chí hoàn thành: ${phase.completionCriteria}`));
        }
        phasesWrap.append(pEl);
    });
    card.append(phasesWrap);
    if (payload.estimateDisclaimer) {
        card.append(el("small", "mentor-disclaimer", payload.estimateDisclaimer));
    }
    return card;
}

function renderResourceList(title, payload) {
    const card = el("section", "mentor-card mentor-resources-card");
    const rawTitle = String(title || "Học liệu EduRepo đề xuất");
    const badgeMatch = rawTitle.match(/\(([^)]+)\)\s*$/);
    const cleanTitle = badgeMatch ? rawTitle.slice(0, badgeMatch.index).trim() : rawTitle;
    const head = el("div", "mentor-card-head mentor-resources-head");
    head.append(el("h4", "mentor-card-title", cleanTitle));
    const resources = payload.resources || [];
    const badgeText = badgeMatch ? badgeMatch[1].trim() : `${resources.length} tài liệu`;
    head.append(el("span", "mentor-badge", badgeText));
    card.append(head);

    if (!resources.length) {
        card.append(el("p", "mentor-empty-note", payload.emptyMessage || "Chưa có tài liệu phù hợp trong kho EduRepo."));
        return card;
    }
    const list = el("div", "mentor-resource-grid");
    resources.forEach((res) => {
        const item = el("article", "mentor-resource-item");
        const itemHead = el("div", "mentor-resource-head");
        if (isSafeInternalUrl(res.url)) {
            const a = el("a", "mentor-resource-link", res.title || `Tài liệu #${res.documentId}`);
            a.href = res.url;
            a.target = "_blank";
            a.rel = "noopener noreferrer";
            itemHead.append(a);
        } else {
            itemHead.append(el("strong", "mentor-resource-link", res.title || "Tài liệu EduRepo"));
        }
        const meta = [];
        const pageLabel = res.pageNumber ? `Trang ${res.pageNumber}` : "";
        if (pageLabel) meta.push(pageLabel);
        if (res.section && String(res.section).trim().toLowerCase() !== pageLabel.toLowerCase()) {
            meta.push(String(res.section).trim());
        }
        if (meta.length) {
            itemHead.append(el("span", "mentor-resource-meta", meta.join(" · ")));
        }
        item.append(itemHead);
        if (res.snippet) item.append(el("p", "mentor-resource-snippet", res.snippet));
        list.append(item);
    });
    card.append(list);
    return card;
}

function renderSkillChart(title, payload) {
    const card = el("section", "mentor-card mentor-skills-card");
    card.append(el("h4", "mentor-card-title", title || "Biểu đồ năng lực"));
    const skills = payload.skills || [];
    if (!skills.length) {
        card.append(el("p", "mentor-empty-note", "Chưa có kỹ năng nào được đánh giá. Hãy làm bài kiểm tra ngắn để cập nhật hồ sơ."));
        return card;
    }
    const list = el("div", "mentor-skill-bars");
    skills.forEach((sk) => {
        const row = el("div", "mentor-skill-row");
        const head = el("div", "mentor-skill-head");
        head.append(
            el("strong", "", sk.skillName),
            el("span", "mentor-skill-level", `${sk.levelLabel || sk.level} · ${sk.evidenceLabel || sk.evidenceSource}`)
        );
        const track = el("div", "mentor-progress-track");
        const fill = el("div", "mentor-progress-fill");
        fill.style.width = `${Math.max(0, Math.min(100, Number(sk.scorePercent) || 0))}%`;
        track.append(fill);
        row.append(head, track);
        list.append(row);
    });
    card.append(list);
    if (payload.note) card.append(el("small", "mentor-disclaimer", payload.note));
    return card;
}

function renderCareerComparison(title, payload) {
    const card = el("section", "mentor-card mentor-table-card");
    const columns = Array.isArray(payload.columns) && payload.columns.length
        ? payload.columns
        : ["Hướng đi", "Công việc", "Kỹ năng", "Thời gian", "Dự án"];
    const rows = (payload.rows || []).map((r) => {
        if (Array.isArray(r)) return r.map((v) => (v == null ? "" : String(v)));
        if (r && typeof r === "object") {
            if ("track" in r || "dailyWork" in r) {
                return [
                    r.track || "",
                    r.dailyWork || "",
                    r.coreSkills || "",
                    r.estimatedTime || "",
                    r.projectIdea || "",
                ];
            }
            return columns.map((c) => (r[c] == null ? "" : String(r[c])));
        }
        return [];
    });
    const smartTable = renderEnhancedTable(document, {
        title: title || "So sánh định hướng nghề nghiệp",
        headers: columns,
        rows,
        schema: payload.schema || null,
    });
    card.append(smartTable);
    if (payload.disclaimer) card.append(el("small", "mentor-disclaimer", payload.disclaimer));
    return card;
}

function renderAgentTraceCard(title, payload) {
    const steps = Array.isArray(payload.steps) ? payload.steps : [];
    if (!steps.length) return null;
    const details = document.createElement("details");
    details.className = "mentor-agent-trace";

    const finalState = String(payload.finalState || "COMPLETED");
    const stateCls = finalState === "WAITING_FOR_CONFIRMATION" || finalState === "PARTIALLY_COMPLETED" || finalState === "CANCELLED"
        ? "is-warn"
        : (finalState === "FAILED" || finalState === "BLOCKED" || finalState === "TIMED_OUT")
            ? "is-error"
            : "is-done";
    details.classList.add(stateCls);

    const summary = document.createElement("summary");
    summary.className = "mentor-agent-trace-summary";
    const dot = el("span", "mentor-trace-dot");
    dot.setAttribute("aria-hidden", "true");
    const ms = Number(payload.totalDurationMs) || 0;
    const timeLabel = ms >= 1000 ? `${(ms / 1000).toFixed(1)}s` : `${ms}ms`;
    const stateLabel = finalState === "WAITING_FOR_CONFIRMATION"
        ? "Chờ xác nhận"
        : finalState === "BLOCKED"
            ? "Đã chặn theo quyền"
            : finalState === "PARTIALLY_COMPLETED"
                ? "Hoàn tất một phần"
                : "Hoàn tất";
    summary.append(
        dot,
        el("span", "mentor-trace-title", title || "Quá trình xử lý của AI Agent"),
        el("span", "mentor-trace-meta", `${steps.length} bước · ${timeLabel} · ${stateLabel}`)
    );
    details.append(summary);

    const list = el("ol", "mentor-agent-trace-list");
    steps.forEach((st) => {
        if (!st) return;
        const stStatus = String(st.status || "SUCCESS").toUpperCase();
        const itemCls = (stStatus === "SUCCESS" || stStatus === "PARTIAL")
            ? "is-done"
            : (stStatus === "WAITING_CONFIRMATION" || stStatus === "SKIPPED")
                ? "is-warn"
                : "is-error";
        const li = el("li", `mentor-agent-trace-step ${itemCls}`);
        const sDot = el("span", "mentor-trace-step-dot");
        sDot.setAttribute("aria-hidden", "true");
        const main = el("div", "mentor-trace-step-main");
        main.append(el("span", "mentor-trace-step-label", st.labelVi || st.toolId || "Bước xử lý"));
        const chips = [];
        if (typeof st.resultCount === "number" && st.resultCount > 0) chips.push(`${st.resultCount} kết quả`);
        if (st.source) chips.push(String(st.source));
        if (typeof st.durationMs === "number") chips.push(`${st.durationMs}ms`);
        if (chips.length) {
            main.append(el("span", "mentor-trace-step-meta", chips.join(" · ")));
        }
        li.append(sDot, main);
        list.append(li);
    });
    details.append(list);
    return details;
}

function renderStudyGuideCard(title, payload) {
    const card = el("section", "mentor-card mentor-study-guide-card");
    const head = el("div", "mentor-card-head");
    head.append(el("h4", "mentor-card-title", title || `Đề cương tổng hợp: ${payload.topic || "EduRepo"}`));
    const sources = Array.isArray(payload.sources) ? payload.sources : [];
    const badgeLabel = payload.mode === "exam_guide"
        ? `Đề cương · ${sources.length} nguồn`
        : `${sources.length} tài liệu tổng hợp`;
    head.append(el("span", "mentor-badge", badgeLabel));
    card.append(head);

    if (sources.length) {
        const orderWrap = el("ol", "mentor-guide-sources");
        sources.forEach((src) => {
            if (!src) return;
            const li = el("li", "mentor-guide-source-item");
            const topRow = el("div", "mentor-guide-source-top");
            topRow.append(el("span", "mentor-guide-ref", src.refTag || `D${src.order || 1}`));
            if (isSafeInternalUrl(src.url)) {
                const a = el("a", "mentor-resource-link", src.title || `Tài liệu #${src.documentId}`);
                a.href = src.url;
                a.target = "_blank";
                a.rel = "noopener noreferrer";
                topRow.append(a);
            } else {
                topRow.append(el("strong", "mentor-resource-link", src.title || "Tài liệu EduRepo"));
            }
            if (src.stageLabel) {
                topRow.append(el("span", "mentor-guide-stage", src.stageLabel));
            }
            li.append(topRow);
            if (src.excerpt) {
                li.append(el("p", "mentor-guide-excerpt", src.excerpt));
            }
            orderWrap.append(li);
        });
        card.append(orderWrap);
    }

    const checklist = Array.isArray(payload.checklist) ? payload.checklist : [];
    if (checklist.length) {
        const checkWrap = el("div", "mentor-guide-checklist-wrap");
        let doneCount = 0;
        const statusLine = el("p", "mentor-card-meta", `Tiến độ ôn tập: 0/${checklist.length} mục (0%)`);
        const track = el("div", "mentor-progress-track");
        const fill = el("div", "mentor-progress-fill");
        fill.style.width = "0%";
        track.append(fill);

        const ul = el("ul", "mentor-tutor-checklist");
        checklist.forEach((itemText) => {
            if (!itemText) return;
            const li = el("li", "mentor-tutor-item");
            const label = document.createElement("label");
            label.className = "mentor-tutor-check-label";
            const cb = document.createElement("input");
            cb.type = "checkbox";
            cb.addEventListener("change", () => {
                if (cb.checked) {
                    doneCount = Math.min(checklist.length, doneCount + 1);
                    li.classList.add("is-done");
                } else {
                    doneCount = Math.max(0, doneCount - 1);
                    li.classList.remove("is-done");
                }
                const pct = Math.round((doneCount * 100) / checklist.length);
                fill.style.width = `${pct}%`;
                statusLine.textContent = `Tiến độ ôn tập: ${doneCount}/${checklist.length} mục (${pct}%)`;
            });
            label.append(cb, el("span", "", String(itemText)));
            li.append(label);
            ul.append(li);
        });
        checkWrap.append(ul, track, statusLine);
        card.append(checkWrap);
    }

    return card;
}

function renderQuizCard(title, payload, handlers) {
    const card = el("section", "mentor-card mentor-quiz-card");
    const head = el("div", "mentor-card-head");
    head.append(el("h4", "mentor-card-title", title || "Bài kiểm tra nhanh"));
    const questions = Array.isArray(payload.questions) ? payload.questions : [];
    const isPractice = payload.mode === "practice"
        || questions.some((q) => q && typeof q.correctIndex === "number");
    if (isPractice && questions.length) {
        head.append(el("span", "mentor-badge", `${questions.length} câu thực hành`));
    }
    card.append(head);

    const answers = new Map();
    const questionEls = [];
    const quizUid = `${payload.skillName || "s"}-${Date.now()}-${Math.floor(Math.random() * 10000)}`;

    questions.forEach((q, idx) => {
        const qBox = el("div", "mentor-quiz-question");
        const promptRow = el("div", "mentor-quiz-prompt-row");
        promptRow.append(el("p", "mentor-quiz-prompt", `${idx + 1}. ${q.question}`));
        if (q.sourceTitle && isSafeInternalUrl(q.sourceUrl)) {
            const srcLink = el("a", "mentor-quiz-source-link", q.sourceTitle);
            srcLink.href = q.sourceUrl;
            srcLink.target = "_blank";
            srcLink.rel = "noopener noreferrer";
            promptRow.append(srcLink);
        }
        qBox.append(promptRow);

        const opts = el("div", "mentor-quiz-options");
        const optNodes = [];
        (q.options || []).forEach((optText, oIdx) => {
            const label = el("label", "mentor-quiz-option");
            const radio = document.createElement("input");
            radio.type = "radio";
            radio.name = `mentor-q-${quizUid}-${idx}`;
            radio.addEventListener("change", () => {
                if (isPractice) {
                    answers.set(idx, oIdx);
                } else {
                    const weight = Array.isArray(q.weights) ? Number(q.weights[oIdx] ?? 50) : 50;
                    answers.set(idx, weight);
                }
            });
            label.append(radio, el("span", "", optText));
            opts.append(label);
            optNodes.push({ label, radio });
        });
        qBox.append(opts);
        const explainEl = el("p", "mentor-quiz-explain", "");
        explainEl.hidden = true;
        qBox.append(explainEl);
        card.append(qBox);
        questionEls.push({ q, optNodes, explainEl });
    });

    const actionRow = el("div", "mentor-actions-row");
    const submitBtn = el("button", "mentor-action-btn", isPractice ? "Chấm điểm & lưu kết quả" : "Nộp đánh giá trình độ");
    submitBtn.type = "button";
    actionRow.append(submitBtn);
    const resultEl = el("p", "mentor-quiz-result", "");
    resultEl.hidden = true;

    submitBtn.addEventListener("click", async () => {
        if (!questions.length || answers.size < questions.length) {
            resultEl.textContent = "Vui lòng chọn câu trả lời cho tất cả câu hỏi.";
            resultEl.hidden = false;
            return;
        }
        submitBtn.disabled = true;
        if (isPractice) {
            let correctCount = 0;
            const missedTopics = [];
            questionEls.forEach(({ q, optNodes, explainEl }, idx) => {
                const chosen = answers.get(idx);
                const expected = Number(q.correctIndex);
                const isRight = chosen === expected;
                if (isRight) {
                    correctCount++;
                } else {
                    missedTopics.push(q.concept || q.question);
                }
                optNodes.forEach(({ label, radio }, oIdx) => {
                    radio.disabled = true;
                    if (oIdx === expected) label.classList.add("is-correct");
                    else if (oIdx === chosen && !isRight) label.classList.add("is-wrong");
                });
                const prefix = isRight ? "✓ Chính xác. " : "✕ Chưa chính xác. ";
                explainEl.textContent = prefix + (q.explanation || "");
                explainEl.classList.add(isRight ? "is-correct" : "is-wrong");
                explainEl.hidden = false;
            });
            const pct = Math.round((correctCount * 100) / questions.length);
            const ok = await handlers.onSubmitQuiz?.(payload.skillName || "Chuyên môn", pct);
            resultEl.textContent = ok
                ? `Kết quả: ${correctCount}/${questions.length} (${pct}%) — Đã lưu vào hồ sơ kỹ năng & bộ nhớ cá nhân.`
                : `Kết quả: ${correctCount}/${questions.length} (${pct}%).`;
            resultEl.hidden = false;
            if (missedTopics.length && handlers.onSendPrompt) {
                const reviewBtn = el("button", "mentor-action-btn is-secondary", "Ôn lại phần vừa làm sai");
                reviewBtn.type = "button";
                reviewBtn.addEventListener("click", () => {
                    handlers.onSendPrompt(
                        `Giải thích lại ngắn gọn kèm ví dụ cho các câu tôi làm sai về ${payload.skillName || "chủ đề trên"}: ${missedTopics.slice(0, 2).join("; ")}`
                    );
                });
                actionRow.append(reviewBtn);
            }
            return;
        }

        let sum = 0;
        answers.forEach((v) => { sum += v; });
        const avg = Math.round(sum / answers.size);
        const ok = await handlers.onSubmitQuiz?.(payload.skillName || "Chuyên môn", avg);
        resultEl.textContent = ok
            ? `Đã ghi nhận đánh giá (${avg}/100) vào hồ sơ kỹ năng của bạn.`
            : `Điểm tự đánh giá của bạn: ${avg}/100.`;
        resultEl.hidden = false;
    });
    card.append(actionRow, resultEl);
    if (payload.note) card.append(el("small", "mentor-disclaimer", payload.note));
    return card;
}

export function renderStructuredBlocks(blocks, handlers = {}) {
    if (!Array.isArray(blocks) || !blocks.length) return null;
    const container = el("div", "mentor-structured-stack");
    let rendered = 0;

    blocks.forEach((block) => {
        if (!validateStructuredBlock(block)) return;
        const payload = block.payload || {};
        let node = null;
        switch (block.type) {
            case "learning_roadmap":
            case "learning_timeline":
                node = renderRoadmapCard(block.title, payload, handlers);
                break;
            case "progress":
                node = renderProgressCard(block.title, payload);
                break;
            case "resource_list":
                node = renderResourceList(block.title, payload);
                break;
            case "skill_chart":
            case "skill_assessment":
                node = renderSkillChart(block.title, payload);
                break;
            case "career_comparison":
            case "table":
                node = renderCareerComparison(block.title, payload);
                break;
            case "agent_trace":
                node = renderAgentTraceCard(block.title, payload);
                break;
            case "quiz":
                node = renderQuizCard(block.title, payload, handlers);
                break;
            case "tutor_lesson_card": {
                const c = el("section", "mentor-card mentor-tutor-card");
                const head = el("div", "mentor-card-head");
                head.append(
                    el("h4", "mentor-card-title", block.title || payload.roadmapTitle || "AI Learning Mentor"),
                    el("span", "mentor-badge", `${payload.weekLabel || "Đang học"}${payload.totalWeeks ? ` / ${payload.totalWeeks} tuần` : ""}`)
                );
                c.append(head);

                if (payload.currentLessonTitle) {
                    c.append(el("p", "mentor-tutor-current", `Đang học: ${payload.currentLessonTitle}`));
                }

                const items = Array.isArray(payload.checklist) ? payload.checklist : [];
                let doneCount = items.filter(it => it && it.completed).length;
                const progressText = el("p", "mentor-card-meta", `Hoàn thành ${doneCount}/${items.length} nội dung`);
                const track = el("div", "mentor-progress-track");
                const fill = el("div", "mentor-progress-fill");
                const updateBar = () => {
                    const pct = items.length ? Math.round((doneCount * 100) / items.length) : 0;
                    fill.style.width = `${pct}%`;
                    progressText.textContent = `Hoàn thành ${doneCount}/${items.length} nội dung (${pct}%)`;
                };
                track.append(fill);

                if (items.length > 0) {
                    const ul = el("ul", "mentor-tutor-checklist");
                    items.forEach((it) => {
                        if (!it || !it.title) return;
                        const li = el("li", `mentor-tutor-item${it.current ? " is-current" : ""}${it.completed ? " is-done" : ""}`);
                        const label = document.createElement("label");
                        label.className = "mentor-tutor-check-label";
                        const cb = document.createElement("input");
                        cb.type = "checkbox";
                        cb.checked = !!it.completed;
                        cb.addEventListener("change", () => {
                            if (cb.checked) {
                                doneCount = Math.min(items.length, doneCount + 1);
                                li.classList.add("is-done");
                                if (it.taskId) {
                                    handlers.onCompleteTask?.(it.taskId, cb);
                                }
                            } else {
                                doneCount = Math.max(0, doneCount - 1);
                                li.classList.remove("is-done");
                            }
                            updateBar();
                        });
                        label.append(cb, el("span", "", it.title));
                        if (it.current) label.append(el("span", "mentor-tutor-now-tag", "Hiện tại"));
                        li.append(label);
                        ul.append(li);
                    });
                    c.append(ul);
                }
                updateBar();
                c.append(track, progressText);
                node = c;
                break;
            }
            case "learning_task": {
                const c = el("section", "mentor-card mentor-task-card");
                c.append(
                    el("h4", "mentor-card-title", block.title || payload.title || "Bài học hiện tại"),
                    el("p", "mentor-card-subtitle", payload.objective || ""),
                    el("small", "mentor-card-meta", `Tuần ${payload.weekNumber || 1} · ${payload.taskType || "LESSON"} · ~${payload.estimatedHours || 2}h · Trạng thái: ${payload.status || "NOT_STARTED"}`)
                );
                node = c;
                break;
            }
            case "suggested_actions":
            case "memory_confirmation": {
                const c = el("section", block.type === "suggested_actions"
                    ? "mentor-card mentor-proactive-card mentor-learning-options"
                    : "mentor-card mentor-proactive-card");
                if (block.title) c.append(el("h4", "mentor-card-title", block.title));
                if (payload.message) c.append(el("p", "mentor-card-subtitle", payload.message));
                c.append(renderActions(payload.actions, handlers));
                node = c;
                break;
            }
            case "checklist": {
                const c = el("section", "mentor-card");
                c.append(el("h4", "mentor-card-title", block.title || "Danh sách kiểm tra"));
                const ul = el("ul", "mentor-task-list");
                (payload.items || []).forEach((it) => ul.append(el("li", "mentor-task-item", String(it))));
                c.append(ul);
                node = c;
                break;
            }
            case "study_guide":
                node = renderStudyGuideCard(block.title, payload);
                break;
            case "text":
            default: {
                const c = el("section", "mentor-card");
                if (block.title) c.append(el("h4", "mentor-card-title", block.title));
                if (payload.text) c.append(el("p", "mentor-card-subtitle", payload.text));
                node = c;
                break;
            }
        }
        if (node) {
            container.append(node);
            rendered++;
        }
    });

    return rendered > 0 ? container : null;
}
