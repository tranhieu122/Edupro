/**
 * EduRepo Homepage Interactive Engine.
 * Features:
 * - Real-time Autocomplete with debounce & keyboard navigation (Arrow Up/Down, Enter, Esc)
 * - LocalStorage Recent Searches management
 * - Global '/' shortcut to focus search bar
 */

(function () {
    "use strict";

    const RECENT_KEY = "edurepo_recent_searches";
    const MAX_RECENT = 5;

    document.addEventListener("DOMContentLoaded", () => {
        initStickyHeader();
        initHeroSearch();
        initGlobalShortcuts();
        initHomeTabs();
        initAiPromptButtons();
        initStatsCountUp();
        initFeaturedCarousel();
        initDiscoveryShelves();
        initScrollReveal();
        initQuickBookmarks();
    });

    function initStickyHeader() {
        const header = document.querySelector("body.home-v2 .site-header");
        if (!header) return;
        const onScroll = () => header.classList.toggle("is-scrolled", window.scrollY > 12);
        onScroll();
        window.addEventListener("scroll", onScroll, { passive: true });
    }

    /**
     * Quản lý tìm kiếm Hero, Autocomplete và lịch sử tìm kiếm gần đây.
     */
    function initHeroSearch() {
        const wrapper = document.querySelector("[data-hero-search-wrapper]");
        if (!wrapper) return;

        const form = wrapper.querySelector("[data-hero-search-form]");
        const input = wrapper.querySelector("[data-hero-search-input]");
        const clearBtn = wrapper.querySelector("[data-search-clear]");
        const kbdHint = wrapper.querySelector("[data-search-kbd]");
        const panel = wrapper.querySelector("[data-autocomplete-panel]");
        const sectionRecent = wrapper.querySelector("[data-section-recent]");
        const listRecent = wrapper.querySelector("[data-list-recent]");
        const clearRecentBtn = wrapper.querySelector("[data-clear-recent]");
        const sectionDocs = wrapper.querySelector("[data-section-docs]");
        const listDocs = wrapper.querySelector("[data-list-docs]");
        const sectionCats = wrapper.querySelector("[data-section-cats]");
        const listCats = wrapper.querySelector("[data-list-cats]");

        let debounceTimer = null;
        const status = panel.querySelector("[data-suggestion-status]");
        const retry = panel.querySelector("[data-suggestion-retry]");
        let selectedIndex = -1;
        let controller;
        let requestVersion = 0;

        function cancelSuggestions() {
            clearTimeout(debounceTimer);
            controller?.abort();
            return ++requestVersion;
        }

        function setStatus(message = "", canRetry = false) {
            status.textContent = message;
            retry.hidden = !canRetry;
        }

        // Load recent searches
        function getRecentSearches() {
            try {
                const stored = localStorage.getItem(RECENT_KEY);
                const items = stored ? JSON.parse(stored) : [];
                return Array.isArray(items) ? items.filter(item => typeof item === "string") : [];
            } catch (e) {
                return [];
            }
        }

        function saveRecentSearch(keyword) {
            if (!keyword || !keyword.trim()) return;
            const clean = keyword.trim();
            let recent = getRecentSearches().filter(k => k.toLowerCase() !== clean.toLowerCase());
            recent.unshift(clean);
            if (recent.length > MAX_RECENT) recent = recent.slice(0, MAX_RECENT);
            try {
                localStorage.setItem(RECENT_KEY, JSON.stringify(recent));
            } catch (e) {}
        }

        function renderRecentSearches() {
            const recent = getRecentSearches();
            listRecent.textContent = "";
            if (recent.length === 0) {
                sectionRecent.hidden = true;
                return;
            }
            const svgNs = "http://www.w3.org/2000/svg";
            recent.forEach(kw => {
                const li = document.createElement("li");
                const link = document.createElement("a");
                const repoUrl = new URL(form.action, location.href);
                repoUrl.searchParams.set("keyword", kw);
                link.href = repoUrl.toString();
                link.className = "autocomplete-link";

                const titleSpan = document.createElement("span");
                titleSpan.className = "autocomplete-item-title";
                const svg = document.createElementNS(svgNs, "svg");
                svg.setAttribute("class", "autocomplete-recent-icon");
                svg.setAttribute("viewBox", "0 0 24 24");
                svg.setAttribute("fill", "none");
                svg.setAttribute("stroke", "currentColor");
                svg.setAttribute("stroke-width", "2");
                svg.setAttribute("stroke-linecap", "round");
                svg.setAttribute("stroke-linejoin", "round");
                svg.setAttribute("aria-hidden", "true");
                const circle = document.createElementNS(svgNs, "circle");
                circle.setAttribute("cx", "12");
                circle.setAttribute("cy", "12");
                circle.setAttribute("r", "10");
                const poly = document.createElementNS(svgNs, "polyline");
                poly.setAttribute("points", "12 6 12 12 16 14");
                svg.append(circle, poly);
                titleSpan.append(svg, document.createTextNode(` ${kw}`));

                const badge = document.createElement("span");
                badge.className = "autocomplete-badge";
                badge.textContent = "Gần đây";

                link.append(titleSpan, badge);
                li.appendChild(link);
                listRecent.appendChild(li);
            });
            sectionRecent.hidden = false;
        }

        function openPanel() {
            panel.hidden = false;
            input.setAttribute("aria-expanded", "true");
        }

        function closePanel() {
            panel.hidden = true;
            input.setAttribute("aria-expanded", "false");
            cancelSuggestions();
            selectedIndex = -1;
            removeActiveItem();
        }

        function removeActiveItem() {
            panel.querySelectorAll(".autocomplete-link").forEach(el => el.classList.remove("active"));
        }

        function updateActiveItem(links) {
            removeActiveItem();
            if (selectedIndex >= 0 && selectedIndex < links.length) {
                const active = links[selectedIndex];
                active.classList.add("active");
                active.scrollIntoView({ block: "nearest" });
            }
        }

        function refreshSuggestions(delay = 300) {
            const query = input.value.trim();
            const version = cancelSuggestions();
            clearBtn.hidden = !query;
            if (kbdHint) kbdHint.hidden = Boolean(query);
            selectedIndex = -1;
            removeActiveItem();
            sectionDocs.hidden = true;
            sectionCats.hidden = true;
            sectionRecent.hidden = Boolean(query);
            openPanel();
            if (!query) {
                setStatus();
                renderRecentSearches();
                return;
            }
            setStatus("Đang tải gợi ý…");
            debounceTimer = setTimeout(() => fetchSuggestions(query, version), delay);
        }

        input.addEventListener("input", event => {
            if (!event.isComposing) refreshSuggestions();
        });
        input.addEventListener("compositionend", () => refreshSuggestions());
        input.addEventListener("focus", () => refreshSuggestions());
        input.addEventListener("click", () => {
            if (panel.hidden) refreshSuggestions();
        });
        retry.addEventListener("click", () => {
            input.focus();
            refreshSuggestions(0);
        });
        clearBtn.addEventListener("click", () => {
            input.value = "";
            input.focus();
            refreshSuggestions();
        });

        // Xóa toàn bộ lịch sử
        if (clearRecentBtn) {
            clearRecentBtn.addEventListener("click", (e) => {
                e.stopPropagation();
                try {
                    localStorage.removeItem(RECENT_KEY);
                } catch (err) {}
                renderRecentSearches();
            });
        }

        // Đóng panel khi bấm ra ngoài
        document.addEventListener("click", (e) => {
            if (!wrapper.contains(e.target)) {
                closePanel();
            }
        });

        wrapper.addEventListener("focusout", event => {
            if (!wrapper.contains(event.relatedTarget)) closePanel();
        });
        wrapper.addEventListener("keydown", event => {
            if (event.key === "Escape" && !event.isComposing && !panel.hidden) {
                event.preventDefault();
                input.focus({ preventScroll: true });
                closePanel();
            }
        });

        // Xử lý submit form
        form.addEventListener("submit", () => {
            closePanel();
            const query = input.value.trim();
            if (query) {
                saveRecentSearch(query);
            }
        });

        // Keyboard Navigation trong Dropdown
        input.addEventListener("keydown", event => {
            if (event.isComposing) return;

            const links = [...panel.querySelectorAll(".autocomplete-link")]
                .filter(link => !link.closest("[hidden]"));
            if (event.key === "Enter") {
                event.preventDefault();
                const suggestion = panel.hidden ? null : links[selectedIndex];
                if (suggestion) suggestion.click();
                else form.requestSubmit();
                return;
            }
            if (panel.hidden || !links.length) return;

            if (event.key === "ArrowDown" || event.key === "ArrowUp") {
                event.preventDefault();
                selectedIndex = event.key === "ArrowDown"
                    ? (selectedIndex + 1) % links.length
                    : (selectedIndex <= 0 ? links.length - 1 : selectedIndex - 1);
                updateActiveItem(links);
            }
        });

        async function fetchSuggestions(keyword, version) {
            controller = new AbortController();
            const url = new URL(wrapper.dataset.suggestionsUrl, location.href);
            url.searchParams.set("keyword", keyword);
            try {
                const response = await fetch(url, { signal: controller.signal });
                if (!response.ok) throw new Error("Suggestions unavailable");
                const data = await response.json();
                if (version !== requestVersion) return;

                const docs = data.documents || [];
                const categories = data.categories || [];
                listDocs.textContent = "";
                docs.forEach(doc => {
                    const li = document.createElement("li");
                    const link = document.createElement("a");
                    const baseAction = form.action.replace(/\/+$/, "");
                    link.href = `${baseAction}/${encodeURIComponent(doc.id)}`;
                    link.className = "autocomplete-link";
                    const titleSpan = document.createElement("span");
                    titleSpan.className = "autocomplete-item-title";
                    titleSpan.textContent = doc.title ?? "";
                    const badge = document.createElement("span");
                    badge.className = "autocomplete-badge";
                    badge.textContent = doc.category || doc.fileType || "";
                    link.append(titleSpan, badge);
                    li.appendChild(link);
                    listDocs.appendChild(li);
                });
                listCats.textContent = "";
                categories.forEach(cat => {
                    const li = document.createElement("li");
                    const link = document.createElement("a");
                    const catUrl = new URL(form.action, location.href);
                    catUrl.searchParams.set("categoryId", String(cat.id));
                    link.href = catUrl.toString();
                    link.className = "autocomplete-link";
                    const titleSpan = document.createElement("span");
                    titleSpan.className = "autocomplete-item-title";
                    titleSpan.textContent = cat.name ?? "";
                    link.appendChild(titleSpan);
                    li.appendChild(link);
                    listCats.appendChild(li);
                });
                sectionDocs.hidden = !docs.length;
                sectionCats.hidden = !categories.length;
                setStatus(docs.length || categories.length ? "" : "Không có gợi ý phù hợp.");
            } catch (error) {
                if (version === requestVersion && error.name !== "AbortError") {
                    setStatus("Không tải được gợi ý. Bạn vẫn có thể tìm kiếm bằng Enter.", true);
                }
            }
        }
    }

    /**
     * Phím tắt toàn cục: Nhấn '/' để focus ngay vào thanh tìm kiếm Hero.
     */
    function initGlobalShortcuts() {
        document.addEventListener("keydown", (e) => {
            if (e.ctrlKey || e.metaKey || e.altKey) return;
            const active = document.activeElement;
            const editing = active instanceof HTMLInputElement
                || active instanceof HTMLTextAreaElement
                || active instanceof HTMLSelectElement
                || active?.isContentEditable;
            if (e.key === "/" && !editing) {
                e.preventDefault();
                const searchInput = document.querySelector("[data-hero-search-input]");
                if (searchInput) {
                    searchInput.focus();
                    searchInput.select();
                }
            }
        });
    }

    function initFeaturedCarousel() {
        const carousel = document.querySelector("[data-carousel]");
        if (!carousel) return;

        const stage = carousel.querySelector("[data-carousel-stage]");
        const track = carousel.querySelector("[data-carousel-track]");
        const cards = [...track.querySelectorAll(".featured-slide")];
        const indicators = carousel.querySelector("[data-carousel-indicators]");
        const dots = [...indicators.querySelectorAll("[data-slide-target]")];
        const previous = carousel.querySelector("[data-carousel-prev]");
        const next = carousel.querySelector("[data-carousel-next]");
        const count = carousel.querySelector("[data-carousel-count]");
        const desktop = window.matchMedia("(min-width: 1025px)");
        let first = 0;
        let touchStart;
        let suppressTap = false;

        const visibleCount = () => Math.min(cards.length, desktop.matches ? 2 : 1);
        const lastStart = () => cards.length - visibleCount();

        function show(index) {
            first = Math.max(0, Math.min(index, lastStart()));
            const last = first + visibleCount();
            const canMove = lastStart() > 0;
            if (!canMove && (document.activeElement === previous
                || document.activeElement === next || indicators.contains(document.activeElement))) {
                stage.focus({ preventScroll: true });
            }
            previous.hidden = next.hidden = indicators.hidden = !canMove;
            track.style.transform = `translateX(-${cards[first].offsetLeft}px)`;
            cards.forEach((card, position) => {
                const visible = position >= first && position < last;
                if (!visible && card.contains(document.activeElement)) {
                    (canMove ? next : stage).focus({ preventScroll: true });
                }
                card.inert = !visible;
                card.setAttribute("aria-hidden", String(!visible));
                card.classList.toggle("is-active", position === first);
            });
            dots.forEach((dot, position) => {
                if (position > lastStart() && document.activeElement === dot) {
                    next.focus({ preventScroll: true });
                }
                dot.hidden = position > lastStart();
                dot.classList.toggle("is-active", position === first);
                dot.setAttribute("aria-current", String(position === first));
            });
            count.textContent = last === first + 1
                ? `Tài liệu ${last} trên ${cards.length}`
                : `Tài liệu ${first + 1} đến ${last} trên ${cards.length}`;
        }

        function step(direction) {
            const positions = lastStart() + 1;
            show((first + direction + positions) % positions);
        }

        previous.addEventListener("click", () => step(-1));
        next.addEventListener("click", () => step(1));
        dots.forEach((dot, index) => dot.addEventListener("click", () => show(index)));
        stage.addEventListener("keydown", event => {
            if (event.altKey || event.ctrlKey || event.metaKey || !lastStart()) return;
            if (event.key !== "ArrowLeft" && event.key !== "ArrowRight") return;
            event.preventDefault();
            step(event.key === "ArrowRight" ? 1 : -1);
        });
        track.addEventListener("pointerdown", event => {
            suppressTap = false;
            if (event.pointerType === "touch" && event.isPrimary) {
                touchStart = { x: event.clientX, y: event.clientY };
            }
        });
        track.addEventListener("pointerup", event => {
            if (!touchStart || !event.isPrimary) return;
            const dx = event.clientX - touchStart.x;
            const dy = event.clientY - touchStart.y;
            touchStart = undefined;
            if (Math.abs(dx) > 40 && Math.abs(dx) > Math.abs(dy)) {
                suppressTap = true;
                step(dx < 0 ? 1 : -1);
            }
        });
        track.addEventListener("pointercancel", () => { touchStart = undefined; });
        track.addEventListener("click", event => {
            if (suppressTap && event.detail > 0) event.preventDefault();
            suppressTap = false;
        }, true);
        const resize = new ResizeObserver(() => show(first));
        resize.observe(track);
        desktop.addEventListener("change", () => show(first));
        show(0);
    }

    function initDiscoveryShelves() {
        const shelves = document.querySelectorAll("[data-doc-shelf]");
        if (!shelves.length) return;

        const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)");

        shelves.forEach((shelf) => {
            const stage = shelf.querySelector("[data-shelf-stage]");
            const track = shelf.querySelector("[data-shelf-track]");
            const prevBtn = shelf.querySelector("[data-shelf-prev]");
            const nextBtn = shelf.querySelector("[data-shelf-next]");
            if (!track || !prevBtn || !nextBtn) return;

            function getStepDistance() {
                const firstCard = track.querySelector(".shelf-doc-card");
                if (!firstCard) return track.clientWidth * 0.85;
                const styles = window.getComputedStyle(track);
                const gap = parseFloat(styles.columnGap || styles.gap || "20") || 20;
                const cardSpan = firstCard.getBoundingClientRect().width + gap;
                const visibleCards = Math.max(1, Math.floor((track.clientWidth + gap) / cardSpan));
                return Math.max(cardSpan, visibleCards * cardSpan);
            }

            function syncControls() {
                const maxScroll = Math.max(0, track.scrollWidth - track.clientWidth);
                const left = track.scrollLeft;
                const canLeft = left > 4;
                const canRight = maxScroll - left > 4;

                prevBtn.disabled = !canLeft;
                nextBtn.disabled = !canRight;
                prevBtn.setAttribute("aria-disabled", String(!canLeft));
                nextBtn.setAttribute("aria-disabled", String(!canRight));

                if (stage) {
                    stage.classList.toggle("can-scroll-left", canLeft);
                    stage.classList.toggle("can-scroll-right", canRight);
                }
            }

            function scrollShelf(direction) {
                const distance = getStepDistance() * direction;
                track.scrollBy({
                    left: distance,
                    behavior: reducedMotion.matches ? "auto" : "smooth"
                });
            }

            prevBtn.addEventListener("click", () => scrollShelf(-1));
            nextBtn.addEventListener("click", () => scrollShelf(1));

            track.addEventListener("keydown", (event) => {
                if (event.altKey || event.ctrlKey || event.metaKey) return;
                if (event.key === "ArrowLeft") {
                    event.preventDefault();
                    scrollShelf(-1);
                } else if (event.key === "ArrowRight") {
                    event.preventDefault();
                    scrollShelf(1);
                }
            });

            let rafId = 0;
            track.addEventListener("scroll", () => {
                if (rafId) return;
                rafId = window.requestAnimationFrame(() => {
                    rafId = 0;
                    syncControls();
                });
            }, { passive: true });

            if (typeof ResizeObserver === "function") {
                const observer = new ResizeObserver(syncControls);
                observer.observe(track);
            } else {
                window.addEventListener("resize", syncControls);
            }

            syncControls();
        });
    }

    function initHomeTabs() {
        const root = document.querySelector("[data-home-tabs]");
        if (!root) return;
        const tabs = [...root.querySelectorAll("[data-tab-target]")];
        const panels = [...root.querySelectorAll("[data-tab-panel]")];
        if (!tabs.length || !panels.length) return;

        const activate = (targetKey, focusTab = false) => {
            tabs.forEach((tab) => {
                const isSelected = tab.dataset.tabTarget === targetKey;
                tab.classList.toggle("is-active", isSelected);
                tab.setAttribute("aria-selected", String(isSelected));
                tab.setAttribute("tabindex", isSelected ? "0" : "-1");
                if (isSelected && focusTab) tab.focus();
            });
            panels.forEach((panel) => {
                const isMatch = panel.dataset.tabPanel === targetKey;
                panel.hidden = !isMatch;
                panel.classList.toggle("is-active", isMatch);
            });
        };

        tabs.forEach((tab, index) => {
            tab.addEventListener("click", () => activate(tab.dataset.tabTarget, false));
            tab.addEventListener("keydown", (event) => {
                if (event.key === "ArrowRight") {
                    event.preventDefault();
                    activate(tabs[(index + 1) % tabs.length].dataset.tabTarget, true);
                } else if (event.key === "ArrowLeft") {
                    event.preventDefault();
                    activate(tabs[(index - 1 + tabs.length) % tabs.length].dataset.tabTarget, true);
                } else if (event.key === "Home") {
                    event.preventDefault();
                    activate(tabs[0].dataset.tabTarget, true);
                } else if (event.key === "End") {
                    event.preventDefault();
                    activate(tabs[tabs.length - 1].dataset.tabTarget, true);
                }
            });
        });
    }

    function openChatbotWithPrompt(promptText) {
        const triggerBtn = document.querySelector("[data-assistant-trigger]");
        const panel = document.querySelector("[data-assistant-popover]");
        if (!triggerBtn || !panel) return false;

        if (panel.hidden) {
            triggerBtn.click();
        }
        const textarea = panel.querySelector("#assistant-widget-question");
        if (textarea) {
            if (typeof promptText === "string" && promptText.trim()) {
                textarea.value = promptText.trim();
                textarea.dispatchEvent(new Event("input", { bubbles: true }));
            }
            window.requestAnimationFrame(() => {
                textarea.focus();
                textarea.setSelectionRange(textarea.value.length, textarea.value.length);
            });
        }
        return true;
    }

    function initAiPromptButtons() {
        document.querySelectorAll("[data-ai-prompt]").forEach((btn) => {
            btn.addEventListener("click", () => {
                const promptText = btn.dataset.aiPrompt || "";
                if (!openChatbotWithPrompt(promptText)) {
                    window.location.href = "/assistant";
                }
            });
        });

        document.querySelectorAll("[data-open-assistant]").forEach((link) => {
            link.addEventListener("click", (event) => {
                if (openChatbotWithPrompt("")) {
                    event.preventDefault();
                }
            });
        });
    }

    function initStatsCountUp() {
        const nodes = [...document.querySelectorAll("[data-count-target]")];
        if (!nodes.length) return;
        const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
        if (reducedMotion || typeof IntersectionObserver !== "function") return;

        const formatVi = (num) => Math.round(num).toString().replace(/\B(?=(\d{3})+(?!\d))/g, ".");

        const animateNode = (el) => {
            const target = Number(el.dataset.countTarget);
            if (!Number.isFinite(target) || target <= 0) return;
            const duration = 550;
            const start = performance.now();
            const step = (now) => {
                const progress = Math.min(1, (now - start) / duration);
                const eased = 1 - Math.pow(1 - progress, 3);
                el.textContent = formatVi(target * eased);
                if (progress < 1) {
                    window.requestAnimationFrame(step);
                } else {
                    el.textContent = formatVi(target);
                }
            };
            window.requestAnimationFrame(step);
        };

        const observer = new IntersectionObserver((entries, obs) => {
            entries.forEach((entry) => {
                if (entry.isIntersecting) {
                    animateNode(entry.target);
                    obs.unobserve(entry.target);
                }
            });
        }, { threshold: 0.25 });

        nodes.forEach((el) => observer.observe(el));
    }

    function initScrollReveal() {
        const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
        if (reducedMotion || typeof IntersectionObserver !== "function") return;

        const targets = document.querySelectorAll("[data-reveal]");
        if (!targets.length) return;

        document.body.classList.add("js-reveal-ready");

        const observer = new IntersectionObserver((entries, obs) => {
            entries.forEach((entry) => {
                if (entry.isIntersecting) {
                    entry.target.classList.add("is-visible", "is-revealed");
                    obs.unobserve(entry.target);
                }
            });
        }, { rootMargin: "0px 0px -40px 0px", threshold: 0.06 });

        targets.forEach((el) => observer.observe(el));
    }

    function initQuickBookmarks() {
        document.addEventListener("submit", async (event) => {
            const form = event.target.closest?.(".h2-doc-save-form");
            if (!form) return;
            const btn = form.querySelector(".h2-doc-save-btn");
            if (!btn || btn.dataset.busy === "1") return;
            event.preventDefault();
            event.stopPropagation();
            delete btn.dataset.submitting;
            form.classList.remove("is-submitting");
            form.removeAttribute("aria-busy");

            const actionUrl = form.getAttribute("action");
            if (!actionUrl) return;
            const nextSaved = !btn.classList.contains("is-saved");
            const matchingForms = Array.from(document.querySelectorAll(".h2-doc-save-form"))
                .filter((f) => f.getAttribute("action") === actionUrl);

            const applyState = (saved, animate) => {
                matchingForms.forEach((f) => {
                    const b = f.querySelector(".h2-doc-save-btn");
                    if (!b) return;
                    b.classList.toggle("is-saved", saved);
                    b.setAttribute("aria-pressed", String(saved));
                    b.setAttribute("aria-label", saved ? "Bỏ lưu tài liệu khỏi thư viện" : "Lưu tài liệu vào thư viện");
                    b.title = saved ? "Đã lưu trong thư viện" : "Lưu tài liệu";
                    if (animate) {
                        b.classList.remove("is-popping");
                        void b.offsetWidth;
                        b.classList.add("is-popping");
                    }
                });
            };

            btn.dataset.busy = "1";
            applyState(nextSaved, true);
            try {
                const resp = await fetch(actionUrl, {
                    method: "POST",
                    body: new FormData(form),
                    credentials: "same-origin",
                    headers: { "X-Requested-With": "XMLHttpRequest" }
                });
                if (!resp.ok) throw new Error("HTTP " + resp.status);
                showBookmarkToast(nextSaved ? "Đã lưu tài liệu vào thư viện" : "Đã bỏ tài liệu khỏi thư viện", nextSaved);
            } catch (_) {
                applyState(!nextSaved, false);
                showBookmarkToast("Chưa thể cập nhật thư viện. Vui lòng thử lại.", false, true);
            } finally {
                delete btn.dataset.busy;
            }
        }, true);
    }

    let bookmarkToastTimer = 0;
    function showBookmarkToast(message, saved, isError = false) {
        let toast = document.getElementById("h2-bookmark-toast");
        if (!toast) {
            toast = document.createElement("div");
            toast.id = "h2-bookmark-toast";
            toast.className = "h2-bookmark-toast";
            toast.setAttribute("role", "status");
            toast.setAttribute("aria-live", "polite");
            document.body.appendChild(toast);
        }
        toast.textContent = message;
        toast.classList.toggle("is-saved", Boolean(saved) && !isError);
        toast.classList.toggle("is-error", Boolean(isError));
        toast.classList.add("is-visible");
        clearTimeout(bookmarkToastTimer);
        bookmarkToastTimer = setTimeout(() => toast.classList.remove("is-visible"), 2600);
    }

    function escapeHtml(str) {
        if (!str) return "";
        return str
            .replace(/&/g, "&amp;")
            .replace(/</g, "&lt;")
            .replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;")
            .replace(/'/g, "&#039;");
    }

})();
