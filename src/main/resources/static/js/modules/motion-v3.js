/**
 * EduRepo 3.0 Motion & 3D Micro-Interaction Engine
 * - Subtle GPU-composited 3D mouse-tracking tilt + specular glare on document cards (desktop only)
 * - Smooth GSAP + ScrollTrigger entrance reveals (loaded locally from /js/vendor/)
 * - Count-up animation for real KPI numbers
 * - Strictly respects prefers-reduced-motion: reduce
 */

const loadScriptOnce = (src) => {
    const existing = document.querySelector(`script[src="${src}"]`);
    if (existing) {
        return existing.dataset.loaded === "true"
            ? Promise.resolve()
            : new Promise((res, rej) => {
                existing.addEventListener("load", res, { once: true });
                existing.addEventListener("error", rej, { once: true });
            });
    }
    return new Promise((resolve, reject) => {
        const script = document.createElement("script");
        script.src = src;
        script.async = true;
        script.onload = () => {
            script.dataset.loaded = "true";
            resolve();
        };
        script.onerror = reject;
        document.head.appendChild(script);
    });
};

function initCard3DTilt() {
    const canHover = window.matchMedia && window.matchMedia("(hover: hover) and (pointer: fine)").matches;
    if (!canHover) return;

    const cards = document.querySelectorAll(
        ".edurepo-doc-card, .repository-shelf-card, .shelf-doc-card, .library-document-card"
    );
    cards.forEach((card) => {
        if (card.dataset.tiltBound === "true") return;
        card.dataset.tiltBound = "true";

        let raf = 0;
        card.addEventListener("pointermove", (e) => {
            if (raf) return;
            raf = requestAnimationFrame(() => {
                raf = 0;
                const rect = card.getBoundingClientRect();
                if (!rect.width || !rect.height) return;
                const px = (e.clientX - rect.left) / rect.width;
                const py = (e.clientY - rect.top) / rect.height;
                const rx = (0.5 - py) * 6; // subtle max ±3deg
                const ry = (px - 0.5) * 6;
                card.style.setProperty("--tilt-rx", `${rx.toFixed(2)}deg`);
                card.style.setProperty("--tilt-ry", `${ry.toFixed(2)}deg`);
                card.style.setProperty("--glare-x", `${(px * 100).toFixed(1)}%`);
                card.style.setProperty("--glare-y", `${(py * 100).toFixed(1)}%`);
            });
        }, { passive: true });

        card.addEventListener("pointerleave", () => {
            card.style.setProperty("--tilt-rx", "0deg");
            card.style.setProperty("--tilt-ry", "0deg");
            card.style.setProperty("--glare-x", "50%");
            card.style.setProperty("--glare-y", "35%");
        }, { passive: true });
    });
}

function initKpiCountUp() {
    const counters = [...document.querySelectorAll("[data-count-up]")];
    if (!counters.length) return;

    const animateCounter = (el) => {
        if (el.dataset.counted === "true") return;
        el.dataset.counted = "true";
        const raw = el.getAttribute("data-count-up") || el.textContent || "0";
        const target = Number(String(raw).replace(/[^\d.-]/g, ""));
        if (!Number.isFinite(target) || target <= 0) return;

        const duration = 650;
        const start = performance.now();
        const step = (now) => {
            const progress = Math.min(1, (now - start) / duration);
            const eased = 1 - Math.pow(1 - progress, 3);
            el.textContent = Math.round(target * eased).toLocaleString("vi-VN");
            if (progress < 1) requestAnimationFrame(step);
        };
        requestAnimationFrame(step);
    };

    const io = new IntersectionObserver((entries) => {
        entries.forEach((entry) => {
            if (entry.isIntersecting) {
                animateCounter(entry.target);
                io.unobserve(entry.target);
            }
        });
    }, { threshold: 0.2 });

    counters.forEach((el) => io.observe(el));
}

async function initGsapMotion() {
    const targets = document.querySelectorAll(".bento-v3-card, .dashboard-kpi, .dashboard-echarts-card, .library-quick-links > a");
    if (!targets.length) return;

    try {
        await loadScriptOnce("/js/vendor/gsap.min.js");
        await loadScriptOnce("/js/vendor/ScrollTrigger.min.js");
        if (!window.gsap) return;
        if (window.ScrollTrigger) {
            window.gsap.registerPlugin(window.ScrollTrigger);
        }

        const groups = [
            { sel: ".bento-v3-card", trigger: ".home-bento-v3" },
            { sel: ".dashboard-kpi", trigger: ".dashboard-v2-metrics" },
            { sel: ".dashboard-echarts-card", trigger: ".dashboard-echarts-v3-grid" },
            { sel: ".library-quick-links > a", trigger: ".library-quick-links" }
        ];

        groups.forEach(({ sel, trigger }) => {
            const nodes = document.querySelectorAll(sel);
            if (!nodes.length) return;
            window.gsap.from(nodes, {
                opacity: 0,
                y: 18,
                duration: 0.34,
                stagger: 0.055,
                ease: "power2.out",
                clearProps: "transform,opacity",
                scrollTrigger: window.ScrollTrigger && document.querySelector(trigger)
                    ? { trigger, start: "top 88%", once: true }
                    : undefined
            });
        });
    } catch {
        // Progressive enhancement: elements remain fully visible if GSAP fails
    }
}

export function initMotionV3() {
    const reducedMotion = window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    if (reducedMotion) return;

    initCard3DTilt();
    initKpiCountUp();
    void initGsapMotion();
}
