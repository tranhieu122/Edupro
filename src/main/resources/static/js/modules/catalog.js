/**
 * Module quản lý tra cứu và lọc học liệu (Catalog & Search Script).
 * Xử lý bộ lọc đa tiêu chí (Faceted Search), sắp xếp kết quả, tìm kiếm không đồng bộ và phân trang.
 */

import { normalizeText, safeStorage } from "./core.js";
import { splitDocumentTitle } from "../assistant-markdown.js";

let repositoryNavigationReady = false;
let repositoryRequest = null;
let failedRepositoryUrl = null;
let searchShortcutReady = false;

const isRepositoryUrl = (url) => url.origin === window.location.origin
    && /\/repository\/?$/.test(url.pathname);

const refreshRepository = async (url, { updateHistory = true, showResults = false } = {}) => {
    const currentMain = document.querySelector(".repository-page main#main-content");
    if (!currentMain) return;
    repositoryRequest?.abort();
    const request = new AbortController();
    repositoryRequest = request;
    currentMain.setAttribute("aria-busy", "true");
    currentMain.querySelector("[data-repository-error]")?.setAttribute("hidden", "");
    const status = currentMain.querySelector("[data-filter-status]");
    if (status) status.textContent = "Đang cập nhật tài liệu…";

    try {
        const response = await fetch(url, {
            headers: { Accept: "text/html" },
            credentials: "same-origin",
            signal: request.signal
        });
        if (!response.ok) throw new Error("Không tải được kết quả tìm kiếm");
        const page = new DOMParser().parseFromString(await response.text(), "text/html");
        const nextMain = page.querySelector(".repository-page main#main-content");
        if (!nextMain || !nextMain.querySelector("#latest-documents")) {
            throw new Error("Phản hồi trang kho không hợp lệ");
        }
        if (request !== repositoryRequest) return;
        currentMain.replaceWith(nextMain);
        failedRepositoryUrl = null;
        if (updateHistory) window.history.pushState({ repository: true }, "", url);
        initCatalog();
        if (showResults) nextMain.querySelector("#latest-documents")?.scrollIntoView({ block: "start" });
    } catch (error) {
        if (error.name !== "AbortError" && request === repositoryRequest) {
            failedRepositoryUrl = url;
            const errorBanner = currentMain.querySelector("[data-repository-error]");
            if (errorBanner) {
                errorBanner.removeAttribute("hidden");
                errorBanner.querySelector("[data-repository-retry]")?.focus();
            }
            if (status) status.textContent = "Không thể cập nhật danh sách tài liệu";
        }
    } finally {
        currentMain.removeAttribute("aria-busy");
        if (request === repositoryRequest) repositoryRequest = null;
    }
};

const setupRepositoryNavigation = () => {
    if (repositoryNavigationReady || !document.body.classList.contains("repository-page")) return;
    repositoryNavigationReady = true;

    document.addEventListener("submit", event => {
        const form = event.target;
        if (!(form instanceof HTMLFormElement) || !form.closest(".repository-page main#main-content")) return;
        const url = new URL(form.action, window.location.href);
        if (!isRepositoryUrl(url)) return;
        event.preventDefault();
        const params = new URLSearchParams();
        for (const [key, value] of new FormData(form).entries()) {
            const text = typeof value === "string" ? value.trim() : "";
            if (text !== "") params.append(key, text);
        }
        url.search = params.toString();
        void refreshRepository(url, { showResults: !form.classList.contains("sort-control") });
    });

    document.addEventListener("click", event => {
        if (event.target.closest?.("[data-repository-retry]")) {
            if (failedRepositoryUrl) void refreshRepository(failedRepositoryUrl, { showResults: true });
            return;
        }
        const link = event.target.closest?.(".repository-page main#main-content a[href]");
        if (!link || event.defaultPrevented || event.button !== 0
                || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey
                || link.target === "_blank" || link.hasAttribute("download")) return;
        const url = new URL(link.href, window.location.href);
        if (!isRepositoryUrl(url)) return;
        event.preventDefault();
        void refreshRepository(url, { showResults: true });
    });

    window.addEventListener("popstate", () => {
        const url = new URL(window.location.href);
        if (isRepositoryUrl(url)) void refreshRepository(url, { updateHistory: false });
    });
};

const setupDocumentTitles = () => {
    document.querySelectorAll('[data-document-title]').forEach(link => {
        const original = link.textContent;
        const display = splitDocumentTitle(original);
        if (!display.subtitle) return;
        link.textContent = display.title;
        link.setAttribute('title', original);
        const subtitle = document.createElement('p');
        subtitle.className = 'assistant-document-subtitle';
        subtitle.textContent = display.subtitle;
        link.closest('h3').after(subtitle);
        link.removeAttribute('data-document-title');
    });
};

const setupCategoryFilters = () => {
    const filters = Array.from(document.querySelectorAll("[data-category-filter]"));
    const cards = Array.from(document.querySelectorAll("[data-document-card]"));
    const status = document.querySelector("[data-filter-status]");
    const visibleCount = document.querySelector("[data-visible-count]");
    const emptyState = document.querySelector("[data-filter-empty]");
    const resetButton = document.querySelector("[data-reset-filter]");
    const searchInput = document.querySelector("[data-search-input]");

    if (filters.length === 0 || cards.length === 0) return;

    const state = {
        category: "",
        categoryLabel: "Tất cả",
        // Text search is performed by the server across all metadata and pages.
        query: ""
    };

    const getSearchText = (card) => normalizeText([
        card.dataset.title,
        card.dataset.category,
        card.textContent
    ].join(" "));

    const applyFilter = () => {
        const normalizedFilter = normalizeText(state.category);
        const normalizedQuery = normalizeText(state.query);
        let count = 0;

        cards.forEach((card) => {
            const categoryMatches = !normalizedFilter
                || normalizeText(card.dataset.category) === normalizedFilter;
            const searchMatches = !normalizedQuery
                || getSearchText(card).includes(normalizedQuery);
            const matches = categoryMatches && searchMatches;

            card.hidden = !matches;
            if (matches) count += 1;
        });

        filters.forEach((button) => {
            const active = normalizeText(button.dataset.categoryFilter) === normalizedFilter;
            button.classList.toggle("active", active);
            button.setAttribute("aria-pressed", String(active));
        });

        if (visibleCount) visibleCount.textContent = String(count);
        if (status) {
            const details = [];
            if (normalizedFilter) details.push(`danh mục: ${state.categoryLabel}`);
            if (normalizedQuery) details.push(`từ khóa: ${state.query}`);

            status.textContent = details.length > 0
                ? `Đang lọc ${details.join(", ")} (${count} tài liệu trong trang)`
                : "Đang hiển thị tất cả tài liệu";
        }
        if (emptyState) emptyState.hidden = count !== 0;
    };

    filters.forEach((button) => {
        button.addEventListener("click", () => {
            state.category = button.dataset.categoryFilter || "";
            state.categoryLabel = button.textContent.trim() || "Tất cả";
            applyFilter();
        });
    });

    if (resetButton) {
        resetButton.addEventListener("click", () => {
            state.category = "";
            state.categoryLabel = "Tất cả";
            state.query = "";
            if (searchInput) searchInput.value = "";
            applyFilter();
            filters[0].focus();
        });
    }

    applyFilter();
};

const setupDocumentSorting = () => {
    const select = document.querySelector("[data-document-sort]");
    if (!select) return;

    select.addEventListener("change", () => {
        if (select.form) {
            select.form.requestSubmit();
            return;
        }
        const url = new URL(window.location.href);
        url.searchParams.set("sort", select.value);
        url.searchParams.delete("page");
        void refreshRepository(url);
    });
};

const setupViewSwitcher = () => {
    const grid = document.querySelector("[data-document-grid]");
    const buttons = Array.from(document.querySelectorAll("[data-view]"));
    if (!grid || buttons.length === 0) return;

    const applyView = (view, persist = true) => {
        const nextView = view === "list" ? "list" : "grid";
        grid.classList.toggle("is-list-view", nextView === "list");

        buttons.forEach((button) => {
            const active = button.dataset.view === nextView;
            button.classList.toggle("active", active);
            button.setAttribute("aria-pressed", String(active));
        });

        if (persist) safeStorage.set("edurepo-document-view", nextView);
    };

    buttons.forEach((button) => {
        button.addEventListener("click", () => applyView(button.dataset.view));
    });

    applyView(safeStorage.get("edurepo-document-view") || "grid", false);
};

const setupSearchShortcut = () => {
    const input = document.querySelector("[data-search-input]");
    if (!input || searchShortcutReady) return;
    searchShortcutReady = true;

    document.addEventListener("keydown", (event) => {
        const target = event.target;
        const editing = target instanceof HTMLInputElement
            || target instanceof HTMLTextAreaElement
            || target instanceof HTMLSelectElement
            || target?.isContentEditable;

        if (event.key !== "/" || editing || event.ctrlKey || event.metaKey || event.altKey) {
            return;
        }

        event.preventDefault();
        document.querySelector("[data-search-input]")?.focus();
    });
};

export const initCatalog = () => {
    setupRepositoryNavigation();
    setupDocumentTitles();
    setupCategoryFilters();
    setupDocumentSorting();
    setupViewSwitcher();
    setupSearchShortcut();
};
