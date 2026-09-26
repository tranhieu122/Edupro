/**
 * EduRepo Homepage Interactive Engine.
 * Features:
 * - Real-time Autocomplete with debounce & keyboard navigation (Arrow Up/Down, Enter, Esc)
 * - LocalStorage Recent Searches management
 * - Global '/' shortcut to focus search bar
 * - Interactive AI Assistant prompt pills & trigger integration
 */

(function () {
    "use strict";

    const RECENT_KEY = "edurepo_recent_searches";
    const MAX_RECENT = 5;

    document.addEventListener("DOMContentLoaded", () => {
        initFeaturedCarousel();
        initHeroSearch();
        initAiAssistantBridge();
        initGlobalShortcuts();
    });

    /**
     * Quản lý tìm kiếm Hero, Autocomplete và lịch sử tìm kiếm gần đây.
     */
    function initHeroSearch() {
        const wrapper = document.querySelector("[data-hero-search-wrapper]");
        if (!wrapper) return;

        const form = wrapper.querySelector("[data-hero-search-form]");
        const input = wrapper.querySelector("[data-hero-search-input]");
        const clearBtn = wrapper.querySelector("[data-search-clear]");
        const panel = wrapper.querySelector("[data-autocomplete-panel]");
        const sectionRecent = wrapper.querySelector("[data-section-recent]");
        const listRecent = wrapper.querySelector("[data-list-recent]");
        const clearRecentBtn = wrapper.querySelector("[data-clear-recent]");
        const sectionDocs = wrapper.querySelector("[data-section-docs]");
        const listDocs = wrapper.querySelector("[data-list-docs]");
        const sectionCats = wrapper.querySelector("[data-section-cats]");
        const listCats = wrapper.querySelector("[data-list-cats]");

        let debounceTimer = null;
        let selectedIndex = -1;

        // Load recent searches
        function getRecentSearches() {
            try {
                const stored = localStorage.getItem(RECENT_KEY);
                return stored ? JSON.parse(stored) : [];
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
            if (recent.length === 0) {
                sectionRecent.hidden = true;
                listRecent.innerHTML = "";
                return;
            }
            listRecent.innerHTML = recent.map(kw => `
                <li>
                    <a href="/repository?keyword=${encodeURIComponent(kw)}" class="autocomplete-link">
                        <span class="autocomplete-item-title">🕒 ${escapeHtml(kw)}</span>
                        <span class="autocomplete-badge">Gần đây</span>
                    </a>
                </li>
            `).join("");
            sectionRecent.hidden = false;
        }

        function openPanel() {
            panel.hidden = false;
        }

        function closePanel() {
            panel.hidden = true;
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

        // Lắng nghe sự kiện input
        input.addEventListener("input", () => {
            const query = input.value.trim();
            clearBtn.hidden = !query;

            clearTimeout(debounceTimer);
            if (!query) {
                sectionDocs.hidden = true;
                sectionCats.hidden = true;
                renderRecentSearches();
                openPanel();
                return;
            }

            debounceTimer = setTimeout(() => {
                fetchSuggestions(query);
            }, 180);
        });

        // Focus & Click
        input.addEventListener("focus", () => {
            if (!input.value.trim()) {
                renderRecentSearches();
            }
            openPanel();
        });

        // Nút xóa chữ
        clearBtn.addEventListener("click", () => {
            input.value = "";
            clearBtn.hidden = true;
            renderRecentSearches();
            input.focus();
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

        // Xử lý submit form
        form.addEventListener("submit", () => {
            const query = input.value.trim();
            if (query) {
                saveRecentSearch(query);
            }
        });

        // Keyboard Navigation trong Dropdown
        input.addEventListener("keydown", (e) => {
            if (panel.hidden) return;

            const links = Array.from(panel.querySelectorAll(".autocomplete-link"));
            if (links.length === 0) return;

            if (e.key === "ArrowDown") {
                e.preventDefault();
                selectedIndex = (selectedIndex + 1) % links.length;
                updateActiveItem(links);
            } else if (e.key === "ArrowUp") {
                e.preventDefault();
                selectedIndex = (selectedIndex - 1 + links.length) % links.length;
                updateActiveItem(links);
            } else if (e.key === "Enter") {
                if (selectedIndex >= 0 && selectedIndex < links.length) {
                    e.preventDefault();
                    links[selectedIndex].click();
                }
            } else if (e.key === "Escape") {
                closePanel();
            }
        });

        // Fetch API gợi ý
        function fetchSuggestions(keyword) {
            fetch(`/api/search/suggestions?keyword=${encodeURIComponent(keyword)}`)
                .then(res => res.json())
                .then(data => {
                    // Render documents
                    if (data.documents && data.documents.length > 0) {
                        listDocs.innerHTML = data.documents.map(doc => `
                            <li>
                                <a href="/repository/${doc.id}" class="autocomplete-link">
                                    <span class="autocomplete-item-title">${escapeHtml(doc.title)}</span>
                                    <span class="autocomplete-badge">${escapeHtml(doc.category || doc.fileType)}</span>
                                </a>
                            </li>
                        `).join("");
                        sectionDocs.hidden = false;
                    } else {
                        sectionDocs.hidden = true;
                        listDocs.innerHTML = "";
                    }

                    // Render categories
                    if (data.categories && data.categories.length > 0) {
                        listCats.innerHTML = data.categories.map(cat => `
                            <li>
                                <a href="/repository?categoryId=${cat.id}" class="autocomplete-link">
                                    <span class="autocomplete-item-title">📁 ${escapeHtml(cat.name)}</span>
                                    <span class="autocomplete-badge">Lĩnh vực</span>
                                </a>
                            </li>
                        `).join("");
                        sectionCats.hidden = false;
                    } else {
                        sectionCats.hidden = true;
                        listCats.innerHTML = "";
                    }

                    openPanel();
                })
                .catch(() => {
                    sectionDocs.hidden = true;
                    sectionCats.hidden = true;
                });
        }
    }

    /**
     * Tích hợp các Prompt gợi ý của AI Assistant trên trang chủ với EduBot Widget.
     */
    function initAiAssistantBridge() {
        // Nút mở AI trên Homepage
        const homeAiTriggers = document.querySelectorAll("[data-home-ai-open]");
        homeAiTriggers.forEach(btn => {
            btn.addEventListener("click", () => {
                openEduBot();
            });
        });

        // Các prompt pill bấm là hỏi
        const promptPills = document.querySelectorAll("[data-ask-prompt]");
        promptPills.forEach(pill => {
            pill.addEventListener("click", () => {
                const prompt = pill.dataset.askPrompt;
                if (!prompt) return;
                openEduBotWithPrompt(prompt);
            });
        });
    }

    function openEduBot() {
        const fab = document.querySelector("[data-assistant-open]");
        if (fab) {
            fab.click();
        }
    }

    function openEduBotWithPrompt(promptText) {
        const fab = document.querySelector("[data-assistant-open]");
        if (fab) {
            fab.click();
        }

        setTimeout(() => {
            const input = document.querySelector("[data-assistant-input]");
            const submitBtn = document.querySelector("[data-assistant-submit]");
            if (input) {
                input.value = promptText;
                input.dispatchEvent(new Event("input", { bubbles: true }));
                input.focus();
                // Tự động kích hoạt nút gửi sau khi điền
                if (submitBtn) {
                    submitBtn.disabled = false;
                }
            }
        }, 150);
    }

    /**
     * Phím tắt toàn cục: Nhấn '/' để focus ngay vào thanh tìm kiếm Hero.
     */
    function initGlobalShortcuts() {
        document.addEventListener("keydown", (e) => {
            if (e.key === "/" && !["INPUT", "TEXTAREA"].includes(document.activeElement.tagName)) {
                e.preventDefault();
                const searchInput = document.querySelector("[data-hero-search-input]");
                if (searchInput) {
                    searchInput.focus();
                    searchInput.select();
                }
            }
        });
    }

    /**
     * Featured Showcase Carousel Interactive Controller.
     * WCAG 2.1 AA compliant, Native ES6+, Zero external dependencies.
     */
    function initFeaturedCarousel() {
        const carousel = document.querySelector("[data-carousel]");
        if (!carousel) return;

        const stage = carousel.querySelector("[data-carousel-stage]");
        const track = carousel.querySelector("[data-carousel-track]");
        const slides = carousel.querySelectorAll(".featured-slide");
        const prevBtn = carousel.querySelector("[data-carousel-prev]");
        const nextBtn = carousel.querySelector("[data-carousel-next]");
        const dots = carousel.querySelectorAll("[data-slide-target]");

        if (!track || slides.length === 0) return;

        const AUTOPLAY_INTERVAL = 6000;
        const SWIPE_THRESHOLD = 40;
        const totalSlides = slides.length;

        let currentIndex = 0;
        let autoplayTimer = null;
        let isPaused = false;
        let hasUserInteracted = false;

        function updateSlide(index) {
            // Chuẩn hóa index vòng tròn
            currentIndex = (index + totalSlides) % totalSlides;

            // Chuyển vị trí track theo offset thực tế của slide đích trong slider
            const targetSlide = slides[currentIndex];
            if (targetSlide) {
                track.style.transform = `translateX(-${targetSlide.offsetLeft}px)`;
            } else {
                track.style.transform = `translateX(-${currentIndex * 100}%)`;
            }

            // Cập nhật trạng thái trợ năng (Accessibility states)
            slides.forEach((slide, idx) => {
                const isActive = idx === currentIndex;
                slide.classList.toggle("is-active", isActive);
                slide.setAttribute("aria-hidden", isActive ? "false" : "true");
            });

            // Cập nhật chỉ số phân trang: trên desktop hiển thị 2 thẻ thì đồng bộ cả 2 dot thành viên thuốc (capsule) giống hệt ảnh 1
            const isDesktopMulti = window.innerWidth > 640 && totalSlides > 1;
            const secondVisibleIndex = (currentIndex + 1) % totalSlides;

            dots.forEach((dot, idx) => {
                const isDotActive = idx === currentIndex || (isDesktopMulti && idx === secondVisibleIndex);
                dot.classList.toggle("is-active", isDotActive);
                dot.setAttribute("aria-current", idx === currentIndex ? "true" : "false");
            });
        }

        function nextSlide() {
            updateSlide(currentIndex + 1);
        }

        function prevSlide() {
            updateSlide(currentIndex - 1);
        }

        function stopAutoplay() {
            if (autoplayTimer) {
                clearInterval(autoplayTimer);
                autoplayTimer = null;
            }
        }

        function startAutoplay() {
            stopAutoplay();
            if (prefersReducedMotion.matches || totalSlides <= 1 || isPaused) return;
            autoplayTimer = setInterval(() => {
                nextSlide();
            }, AUTOPLAY_INTERVAL);
        }

        function pauseTemporarily() {
            stopAutoplay();
            if (resumeTimeout) clearTimeout(resumeTimeout);
            resumeTimeout = setTimeout(() => {
                if (!isPaused) {
                    startAutoplay();
                }
            }, 10000);
        }

        // Điều hướng nút Trước / Sau
        if (prevBtn) {
            prevBtn.addEventListener("click", (e) => {
                e.preventDefault();
                prevSlide();
                pauseTemporarily();
            });
        }

        if (nextBtn) {
            nextBtn.addEventListener("click", (e) => {
                e.preventDefault();
                nextSlide();
                pauseTemporarily();
            });
        }

        // Chỉ số phân trang (Dots)
        dots.forEach((dot) => {
            dot.addEventListener("click", (e) => {
                e.preventDefault();
                const targetIdx = parseInt(dot.getAttribute("data-slide-target"), 10);
                if (!isNaN(targetIdx)) {
                    updateSlide(targetIdx);
                    pauseTemporarily();
                }
            });
        });

        // Tạm dừng khi rê chuột và focus bàn phím
        if (stage) {
            stage.addEventListener("mouseenter", () => {
                isPaused = true;
                stopAutoplay();
            });

            stage.addEventListener("mouseleave", () => {
                isPaused = false;
                startAutoplay();
            });

            stage.addEventListener("focusin", () => {
                isPaused = true;
                stopAutoplay();
            });

            stage.addEventListener("focusout", (e) => {
                if (!stage.contains(e.relatedTarget)) {
                    isPaused = false;
                    startAutoplay();
                }
            });

            // Điều khiển bàn phím (ArrowLeft / ArrowRight)
            stage.addEventListener("keydown", (e) => {
                if (e.key === "ArrowLeft") {
                    e.preventDefault();
                    prevSlide();
                    pauseTemporarily();
                } else if (e.key === "ArrowRight") {
                    e.preventDefault();
                    nextSlide();
                    pauseTemporarily();
                }
            });

            // Hỗ trợ cảm ứng vuốt qua Pointer Events
            let startX = 0;
            let startY = 0;
            let isPointerDown = false;

            stage.addEventListener("pointerdown", (e) => {
                startX = e.clientX;
                startY = e.clientY;
                isPointerDown = true;
            }, { passive: true });

            stage.addEventListener("pointerup", (e) => {
                if (!isPointerDown) return;
                isPointerDown = false;
                const deltaX = e.clientX - startX;
                const deltaY = e.clientY - startY;

                // Xác định vuốt ngang ưu thế hơn cuộn dọc
                if (Math.abs(deltaX) > Math.abs(deltaY) && Math.abs(deltaX) > SWIPE_THRESHOLD) {
                    if (deltaX < 0) {
                        nextSlide();
                    } else {
                        prevSlide();
                    }
                    pauseTemporarily();
                }
            }, { passive: true });

            stage.addEventListener("pointercancel", () => {
                isPointerDown = false;
            }, { passive: true });
        }

        // Tạm dừng khi chuyển tab trình duyệt
        document.addEventListener("visibilitychange", () => {
            if (document.hidden) {
                stopAutoplay();
            } else if (!isPaused) {
                startAutoplay();
            }
        });

        // Theo dõi thay đổi cấu hình Reduce Motion
        if (typeof prefersReducedMotion.addEventListener === "function") {
            prefersReducedMotion.addEventListener("change", () => {
                if (prefersReducedMotion.matches) {
                    stopAutoplay();
                } else {
                    startAutoplay();
                }
            });
        }

        // Lắng nghe thay đổi kích thước màn hình để căn chỉnh lại peek slider
        window.addEventListener("resize", () => {
            updateSlide(currentIndex);
        }, { passive: true });

        // Khởi tạo trạng thái ban đầu
        updateSlide(0);
        startAutoplay();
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
