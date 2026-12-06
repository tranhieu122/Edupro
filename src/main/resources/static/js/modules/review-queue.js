/**
 * Module hàng đợi kiểm duyệt học liệu của Giảng viên (Review Queue Script - UX/UI 3.5).
 * Hỗ trợ:
 *  - Tính nhãn thời gian chờ tương đối (SLA wait-time badge, tô đỏ ưu tiên khi chờ >= 3 ngày).
 *  - Chuyển mật độ hiển thị Thoải mái / Thu gọn (lưu trong localStorage).
 *  - Phím tắt điều hướng nhanh: `/` tìm kiếm, `j`/`k` di chuyển qua từng hồ sơ, `Enter` mở hồ sơ.
 *  - Tự động gửi bộ lọc khi đổi trạng thái & nháy nhẹ khi SSE cập nhật danh sách thời gian thực.
 *  - Giữ nguyên tương thích chế độ lọc client-side khi không có [data-review-server-filter].
 */

const DENSITY_STORAGE_KEY = "edurepo.reviewQueue.density";

/**
 * Pure helper tính nhãn thời gian chờ & mức ưu tiên cho một hồ sơ.
 * Tách hàm thuần để dễ kiểm thử đơn vị (node --test).
 */
export const formatQueueWaitBadge = (submittedAtIso, status, nowMs = Date.now()) => {
    if (!submittedAtIso || status === "APPROVED") {
        return { label: "", priority: false };
    }
    const parsed = Date.parse(submittedAtIso);
    if (!Number.isFinite(parsed)) {
        return { label: "", priority: false };
    }
    const diffMs = Math.max(0, nowMs - parsed);
    const diffMins = Math.floor(diffMs / 60_000);
    const diffHours = Math.floor(diffMs / 3_600_000);
    const diffDays = Math.floor(diffMs / 86_400_000);

    if (diffDays >= 3) {
        return { label: `Chờ ${diffDays} ngày · Ưu tiên`, priority: true };
    }
    if (diffDays >= 1) {
        return { label: `Chờ ${diffDays} ngày`, priority: status === "RESUBMITTED" };
    }
    if (diffHours >= 1) {
        return { label: `Chờ ${diffHours} giờ`, priority: false };
    }
    if (diffMins >= 5) {
        return { label: `Chờ ${diffMins} phút`, priority: false };
    }
    return { label: "Vừa gửi", priority: false };
};

export const normalizeDensityMode = (raw) => (raw === "compact" ? "compact" : "comfortable");

const isTypingTarget = (el) => {
    if (!el) return false;
    const tag = el.tagName?.toUpperCase();
    return tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT" || el.isContentEditable;
};

const hydrateWaitBadges = (list) => {
    const nowMs = Date.now();
    list.querySelectorAll("[data-review-item]").forEach((card) => {
        const badge = card.querySelector("[data-queue-wait-badge]");
        if (!badge) return;
        const { label, priority } = formatQueueWaitBadge(
            card.dataset.submittedAt,
            card.dataset.status,
            nowMs
        );
        if (!label) {
            badge.hidden = true;
            badge.textContent = "";
            badge.classList.remove("is-priority");
            return;
        }
        badge.hidden = false;
        badge.textContent = label;
        badge.classList.toggle("is-priority", priority);
    });
};

const initDensityToggle = (list) => {
    const group = document.querySelector("[data-review-density-group]");
    if (!group) return;
    const buttons = [...group.querySelectorAll("[data-review-density]")];
    const apply = (mode, persist) => {
        const safeMode = normalizeDensityMode(mode);
        list.classList.toggle("is-compact", safeMode === "compact");
        buttons.forEach((btn) => {
            const active = btn.dataset.reviewDensity === safeMode;
            btn.classList.toggle("is-active", active);
            btn.setAttribute("aria-pressed", String(active));
        });
        if (persist) {
            try {
                window.localStorage.setItem(DENSITY_STORAGE_KEY, safeMode);
            } catch {
                // Ignore storage restrictions
            }
        }
    };

    let saved = "comfortable";
    try {
        saved = normalizeDensityMode(window.localStorage.getItem(DENSITY_STORAGE_KEY));
    } catch {
        saved = "comfortable";
    }
    apply(saved, false);

    buttons.forEach((btn) => {
        btn.addEventListener("click", () => apply(btn.dataset.reviewDensity, true));
    });
};

const initKeyboardNavigation = (list) => {
    if (document.body.dataset.reviewQueueKeysBound) return;
    document.body.dataset.reviewQueueKeysBound = "true";

    const keywordInput = document.querySelector("[data-review-keyword-input]");
    document.addEventListener("keydown", (event) => {
        if (event.ctrlKey || event.metaKey || event.altKey) return;

        if (event.key === "/" && !isTypingTarget(document.activeElement) && keywordInput) {
            event.preventDefault();
            keywordInput.focus();
            keywordInput.select();
            return;
        }

        if (event.key === "Escape" && document.activeElement === keywordInput) {
            keywordInput.blur();
            return;
        }

        if (isTypingTarget(document.activeElement)) return;

        const cards = [...list.querySelectorAll("[data-review-item]:not([hidden])")];
        if (!cards.length) return;

        const activeCard = document.activeElement?.closest?.("[data-review-item]");
        const currentIndex = activeCard ? cards.indexOf(activeCard) : -1;

        if (event.key === "j" || event.key === "J") {
            event.preventDefault();
            const next = cards[Math.min(cards.length - 1, currentIndex + 1)];
            next?.focus();
        } else if (event.key === "k" || event.key === "K") {
            event.preventDefault();
            const prev = cards[Math.max(0, currentIndex <= 0 ? 0 : currentIndex - 1)];
            prev?.focus();
        } else if (event.key === "Enter" && activeCard && document.activeElement === activeCard) {
            const openLink = activeCard.querySelector(".queue-review-button");
            if (openLink) {
                event.preventDefault();
                openLink.click();
            }
        }
    });
};

export const initReviewQueue = () => {
    const list = document.querySelector("[data-review-list]");
    if (!list || list.dataset.initialized) return;
    list.dataset.initialized = "true";

    // Progressive UX upgrades active for BOTH server-filtered and client-filtered views
    hydrateWaitBadges(list);
    initDensityToggle(list);
    initKeyboardNavigation(list);

    list.addEventListener("realtime:updated", () => {
        hydrateWaitBadges(list);
        list.classList.remove("is-realtime-flash");
        void list.offsetWidth;
        list.classList.add("is-realtime-flash");
    });

    // Server-side filter form: auto-submit when status dropdown changes for instant 1-step filtering
    const serverForm = document.querySelector("[data-review-server-filter]");
    if (serverForm) {
        const statusSelect = serverForm.querySelector("[data-review-status-select]");
        statusSelect?.addEventListener("change", () => {
            if (typeof serverForm.requestSubmit === "function") {
                serverForm.requestSubmit();
            } else {
                serverForm.submit();
            }
        });
        return;
    }

    // Legacy client-side filter mode (preserved for compatibility)
    const search = document.querySelector("[data-review-search]");
    const status = document.querySelector("[data-review-status]");
    const count = document.querySelector("[data-review-count]");
    const empty = document.querySelector("[data-review-empty]");
    const reset = document.querySelector("[data-review-reset]");

    const normalize = (value) => value.trim().toLocaleLowerCase("vi");

    const applyFilters = () => {
        const keyword = normalize(search?.value ?? "");
        const selectedStatus = status?.value ?? "all";
        let visible = 0;

        list.querySelectorAll("[data-review-item]").forEach((card) => {
            const haystack = normalize(`${card.dataset.title ?? ""} ${card.dataset.owner ?? ""}`);
            const matchesText = !keyword || haystack.includes(keyword);
            const matchesStatus = selectedStatus === "all" || card.dataset.status === selectedStatus;
            card.hidden = !(matchesText && matchesStatus);
            if (!card.hidden) visible += 1;
        });

        if (count) count.textContent = `${visible} tài liệu`;
        if (empty) empty.hidden = visible !== 0;
        list.hidden = visible === 0;
    };

    list.addEventListener("realtime:updated", applyFilters);
    applyFilters();

    search?.addEventListener("input", applyFilters);
    status?.addEventListener("change", applyFilters);
    reset?.addEventListener("click", () => {
        if (search) search.value = "";
        if (status) status.value = "all";
        applyFilters();
        search?.focus();
    });
};
