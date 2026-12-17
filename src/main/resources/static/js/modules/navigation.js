/**
 * Module thanh điều hướng và menu hệ thống (Navigation Script).
 * Xử lý co giãn menu trên thiết bị di động (Mobile Hamburger Menu), thanh tìm kiếm nhanh và dropdown menu người dùng.
 */

const markBestRouteMatch = (selector) => {
    const currentPath = window.location.pathname.replace(/\/$/, "") || "/";
    const links = Array.from(document.querySelectorAll(selector));
    links.forEach((link) => {
        link.classList.remove("active");
        link.removeAttribute("aria-current");
    });
    const candidates = links
        .map((link) => {
            const path = new URL(link.href, window.location.origin)
                .pathname
                .replace(/\/$/, "") || "/";
            const exact = currentPath === path;
            const section = path !== "/" && currentPath.startsWith(`${path}/`);

            return { link, path, matches: exact || section };
        })
        .filter((item) => item.matches)
        .sort((first, second) => second.path.length - first.path.length);

    if (candidates.length === 0) return;
    candidates[0].link.classList.add("active");
    candidates[0].link.setAttribute("aria-current", "page");
};

export const markActiveNavigation = () => {
    markBestRouteMatch("[data-sidebar-link]");
    markBestRouteMatch("[data-nav-link]");
};

const setupMobileNavigation = () => {
    const toggle = document.querySelector("[data-nav-toggle]");
    const navigation = document.querySelector("[data-primary-nav]");
    const backdrop = document.querySelector("[data-nav-backdrop]");

    if (!toggle || !navigation || !backdrop) return;
    if (toggle.dataset.navToggleBound === "true") return;
    toggle.dataset.navToggleBound = "true";

    let previousFocus = null;
    const focusableElements = () => Array.from(navigation.querySelectorAll(
        'a[href]:not([hidden]), button:not([disabled]):not([hidden]), [tabindex]:not([tabindex="-1"])'
    )).filter(element => element.getClientRects().length > 0);

    const setOpen = (open, restoreFocus = true) => {
        if (open) previousFocus = document.activeElement;
        document.body.classList.toggle("nav-open", open);
        navigation.classList.toggle("is-open", open);
        toggle.setAttribute("aria-expanded", String(open));

        const label = toggle.querySelector(".sr-only");
        if (label) {
            label.textContent = open
                ? "Đóng menu điều hướng"
                : "Mở menu điều hướng";
        }

        if (open) {
            window.requestAnimationFrame(() => focusableElements()[0]?.focus());
        } else if (restoreFocus && previousFocus instanceof HTMLElement) {
            previousFocus.focus({ preventScroll: true });
            previousFocus = null;
        }
    };

    toggle.addEventListener("click", () => {
        setOpen(toggle.getAttribute("aria-expanded") !== "true");
    });

    backdrop.addEventListener("click", () => setOpen(false));
    navigation.querySelectorAll("a").forEach((link) => {
        link.addEventListener("click", () => setOpen(false, false));
    });

    document.addEventListener("keydown", (event) => {
        if (toggle.getAttribute("aria-expanded") !== "true") return;

        if (event.key === "Escape") {
            event.preventDefault();
            setOpen(false);
            return;
        }

        if (event.key !== "Tab") return;
        const focusable = focusableElements();
        if (focusable.length === 0) return;
        const first = focusable[0];
        const last = focusable[focusable.length - 1];
        if (event.shiftKey && document.activeElement === first) {
            event.preventDefault();
            last.focus();
        } else if (!event.shiftKey && document.activeElement === last) {
            event.preventDefault();
            first.focus();
        }
    });

    window.matchMedia("(max-width: 1060px)").addEventListener("change", (event) => {
        if (!event.matches) setOpen(false, false);
    });
};

const setupAccountMenu = () => {
    const menu = document.querySelector("[data-account-menu]");
    const toggle = menu?.querySelector("[data-account-toggle]");
    const panel = menu?.querySelector("[data-account-panel]");
    if (!menu || !toggle || !panel) return;
    if (menu.dataset.accountMenuBound === "true") return;
    menu.dataset.accountMenuBound = "true";
    const close = (restoreFocus = false) => {
        panel.hidden = true;
        toggle.setAttribute("aria-expanded", "false");
        if (restoreFocus) toggle.focus({ preventScroll: true });
    };
    toggle.addEventListener("click", () => {
        const opening = panel.hidden;
        panel.hidden = !opening;
        toggle.setAttribute("aria-expanded", String(opening));
    });
    document.addEventListener("click", (event) => { if (!menu.contains(event.target)) close(); });
    document.addEventListener("keydown", (event) => {
        if (event.key === "Escape" && !panel.hidden) {
            event.preventDefault();
            close(true);
        }
    });
};

const setupHeaderLinkPrefetch = () => {
    const header = document.querySelector(".site-header");
    if (!header || header.dataset.prefetchBound === "true") return;
    header.dataset.prefetchBound = "true";

    const connection = navigator.connection || navigator.mozConnection || navigator.webkitConnection;
    if (connection && (connection.saveData || /2g/.test(connection.effectiveType || ""))) {
        return;
    }

    // Native Chrome/Edge Speculation Rules API (prefetch only, zero JS side effects)
    if (typeof HTMLScriptElement !== "undefined"
            && typeof HTMLScriptElement.supports === "function"
            && HTMLScriptElement.supports("speculationrules")
            && !document.querySelector('script[data-edurepo-speculation]')) {
        const spec = document.createElement("script");
        spec.type = "speculationrules";
        spec.dataset.edurepoSpeculation = "true";
        spec.textContent = JSON.stringify({
            prefetch: [{
                source: "document",
                where: {
                    and: [
                        { selector_matches: ".site-header a[href]" },
                        { not: { href_matches: "/logout*" } },
                        { not: { href_matches: "/download/*" } },
                        { not: { href_matches: "/view/*" } }
                    ]
                },
                eagerness: "moderate"
            }]
        });
        document.head.appendChild(spec);
    }

    // Fallback hover/pointerdown prefetch for browsers without Speculation Rules
    const prefetched = new Set();
    let hoverTimer = null;

    const canPrefetch = (link) => {
        if (!(link instanceof HTMLAnchorElement) || !link.href) return false;
        if (link.target && link.target !== "_self") return false;
        if (link.hasAttribute("download")) return false;
        try {
            const url = new URL(link.href, window.location.origin);
            if (url.origin !== window.location.origin) return false;
            if (url.pathname === window.location.pathname && url.search === window.location.search) return false;
            if (url.pathname.startsWith("/logout") || url.pathname.startsWith("/download/") || url.pathname.startsWith("/view/")) {
                return false;
            }
            return !prefetched.has(url.href) && prefetched.size < 12;
        } catch {
            return false;
        }
    };

    const triggerPrefetch = (link) => {
        if (!canPrefetch(link)) return;
        const url = new URL(link.href, window.location.origin).href;
        prefetched.add(url);
        const hint = document.createElement("link");
        hint.rel = "prefetch";
        hint.as = "document";
        hint.href = url;
        document.head.appendChild(hint);
    };

    header.addEventListener("pointerenter", (event) => {
        const link = event.target instanceof Element ? event.target.closest("a[href]") : null;
        if (!link) return;
        clearTimeout(hoverTimer);
        hoverTimer = setTimeout(() => triggerPrefetch(link), 65);
    }, true);

    header.addEventListener("pointerleave", () => {
        clearTimeout(hoverTimer);
    }, true);

    header.addEventListener("pointerdown", (event) => {
        const link = event.target instanceof Element ? event.target.closest("a[href]") : null;
        if (link) triggerPrefetch(link);
    }, true);

    header.addEventListener("focusin", (event) => {
        const link = event.target instanceof Element ? event.target.closest("a[href]") : null;
        if (link) triggerPrefetch(link);
    });
};

export const initNavigation = () => {
    markActiveNavigation();
    setupMobileNavigation();
    setupAccountMenu();
    setupHeaderLinkPrefetch();
};
