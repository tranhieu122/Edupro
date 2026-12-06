/**
 * Hiệu ứng 3D Perspective Tilt & Specular Glare tương tác theo con trỏ chuột cho Trang chủ EduRepo.
 * Chạy hoàn toàn trên GPU transform (60fps), tự động tắt với prefers-reduced-motion hoặc thiết bị cảm ứng.
 */

export function initHome3DTilt() {
    if (!document.body.classList.contains("home-page")) return;
    if (window.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches) return;
    if (window.matchMedia?.("(hover: none)")?.matches) return;

    const cards = document.querySelectorAll(
        ".home-page .intent-card, .home-page .bento-v3-card, .home-page .coursera-doc-card, .home-page .category-card"
    );

    cards.forEach((card) => {
        if (card.dataset.tilt3dBound === "true") return;
        card.dataset.tilt3dBound = "true";
        card.classList.add("has-3d-tilt");

        const maxTilt = card.classList.contains("bento-v3-card") ? 4.5 : 7;
        let rafId = 0;

        const onMove = (event) => {
            if (rafId) return;
            rafId = requestAnimationFrame(() => {
                rafId = 0;
                const rect = card.getBoundingClientRect();
                if (!rect.width || !rect.height) return;
                const px = (event.clientX - rect.left) / rect.width;
                const py = (event.clientY - rect.top) / rect.height;
                const rotY = ((px - 0.5) * 2 * maxTilt).toFixed(2);
                const rotX = ((0.5 - py) * 2 * maxTilt).toFixed(2);

                card.style.setProperty("--mx", `${(px * 100).toFixed(1)}%`);
                card.style.setProperty("--my", `${(py * 100).toFixed(1)}%`);
                card.style.transform = `perspective(900px) rotateX(${rotX}deg) rotateY(${rotY}deg) translateY(-4px) scale3d(1.01, 1.01, 1.01)`;
            });
        };

        const onLeave = () => {
            if (rafId) {
                cancelAnimationFrame(rafId);
                rafId = 0;
            }
            card.style.transform = "";
        };

        card.addEventListener("pointermove", onMove, { passive: true });
        card.addEventListener("pointerleave", onLeave, { passive: true });
    });
}
