/**
 * Module xử lý các thao tác nhanh trên tài liệu (Document Actions Script).
 * Thao tác bật/tắt yêu thích (Bookmark), sao chép liên kết chia sẻ, và hiển thị hộp thoại báo cáo vi phạm.
 */

import { Toast, showToast } from "./core.js?v=3.6";
import { formatCitation, renderQrSvg } from "./citation-share.js";

const copyText = async (value) => {
    if (navigator.clipboard && window.isSecureContext) {
        await navigator.clipboard.writeText(value);
        return;
    }

    const helper = document.createElement("textarea");
    helper.value = value;
    helper.style.position = "fixed";
    helper.style.opacity = "0";
    document.body.appendChild(helper);
    helper.focus();
    helper.select();
    let copied;
    try { copied = document.execCommand("copy"); }
    finally { helper.remove(); }
    if (!copied) throw new Error("Clipboard copy failed");
};

const setupSharing = () => {
    document.querySelectorAll("[data-share-link]").forEach((button) => {
        button.addEventListener("click", async () => {
            const title = button.dataset.shareTitle || document.title;
            const shareData = {
                title,
                text: `Xem tài liệu “${title}” trên EduRepo`,
                url: window.location.href
            };

            try {
                if (navigator.share) {
                    await navigator.share(shareData);
                    return;
                }

                await copyText(window.location.href);
                showToast("Đã sao chép liên kết tài liệu");
            } catch (error) {
                if (error && error.name === "AbortError") return;
                showToast("Chưa thể chia sẻ liên kết. Vui lòng thử lại.", "error");
            }
        });
    });
};

const setupCitations = () => {
    const box = document.querySelector("[data-citation-box]");
    if (!box) return;
    const output = box.querySelector("[data-cite-output]");
    const tabs = Array.from(box.querySelectorAll("[data-cite-style]"));
    const copyBtn = box.querySelector("[data-cite-copy]");
    const copyLabel = box.querySelector("[data-cite-copy-label]");
    const badge = box.querySelector("[data-cite-badge]");
    const downloadBibBtn = box.querySelector("[data-cite-download-bib]");
    if (!output) return;

    const meta = {
        id: box.dataset.citeId || "",
        title: box.dataset.citeTitle || document.title,
        author: box.dataset.citeAuthor || "",
        publishedAt: box.dataset.citePublished || "",
        department: box.dataset.citeDepartment || "",
        url: box.dataset.citeUrl || window.location.href
    };

    const STYLE_LABELS = {
        apa: "Chuẩn APA 7th",
        ieee: "Chuẩn IEEE",
        bibtex: "Định dạng BibTeX (.bib)"
    };

    let activeStyle = "apa";
    let copiedTimer = null;
    const render = () => {
        output.textContent = formatCitation(meta, activeStyle);
        output.setAttribute("data-cite-mode", activeStyle);
        if (badge) badge.textContent = STYLE_LABELS[activeStyle] || activeStyle.toUpperCase();
        if (downloadBibBtn) downloadBibBtn.hidden = activeStyle !== "bibtex";
        tabs.forEach((tab) => {
            const active = tab.dataset.citeStyle === activeStyle;
            tab.classList.toggle("is-active", active);
            tab.setAttribute("aria-selected", String(active));
        });
    };

    tabs.forEach((tab) => {
        tab.addEventListener("click", () => {
            activeStyle = tab.dataset.citeStyle || "apa";
            render();
        });
    });

    copyBtn?.addEventListener("click", async () => {
        try {
            await copyText(output.textContent || "");
            copyBtn.classList.add("is-copied");
            if (copyLabel) copyLabel.textContent = "Đã sao chép";
            clearTimeout(copiedTimer);
            copiedTimer = setTimeout(() => {
                copyBtn.classList.remove("is-copied");
                if (copyLabel) copyLabel.textContent = "Sao chép";
            }, 1800);
            showToast(`Đã sao chép trích dẫn (${activeStyle.toUpperCase()})`);
        } catch {
            showToast("Không thể sao chép trích dẫn. Vui lòng thử lại.", "error");
        }
    });

    downloadBibBtn?.addEventListener("click", () => {
        const bibContent = formatCitation(meta, "bibtex") + "\n";
        const blob = new Blob([bibContent], { type: "application/x-bibtex;charset=utf-8" });
        const url = URL.createObjectURL(blob);
        const link = document.createElement("a");
        link.href = url;
        link.download = `edurepo-doc-${meta.id || "citation"}.bib`;
        document.body.appendChild(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
        showToast("Đã tải tệp trích dẫn BibTeX (.bib)");
    });

    render();
};

const setupQrShare = () => {
    const toggle = document.querySelector("[data-qr-toggle]");
    const panel = document.querySelector("[data-qr-panel]");
    const host = document.querySelector("[data-qr-host]");
    if (!toggle || !panel || !host) return;

    let rendered = false;
    toggle.addEventListener("click", () => {
        const nextVisible = panel.hidden;
        panel.hidden = !nextVisible;
        toggle.setAttribute("aria-expanded", String(nextVisible));
        if (nextVisible && !rendered) {
            const url = toggle.dataset.qrUrl || window.location.href;
            host.textContent = "";
            host.appendChild(renderQrSvg(document, url, 168));
            rendered = true;
        }
    });
};

const setupReviewForm = () => {
    const form = document.querySelector("[data-review-form]");
    if (!form) return;

    const starInputs = Array.from(form.querySelectorAll('input[name="rating"]'));
    const starPicker = form.querySelector("[data-star-picker]");
    const legendText = form.querySelector("[data-criteria-legend]");
    const placeholder = form.querySelector("[data-criteria-placeholder]");
    const positiveGroup = form.querySelector('[data-criteria-group="positive"]');
    const negativeGroup = form.querySelector('[data-criteria-group="negative"]');
    const commentField = form.querySelector('textarea[name="comment"]');

    const syncCriteria = () => {
        const selected = starInputs.find((input) => input.checked);
        const rating = selected ? Number(selected.value) : 0;

        if (rating >= 4) {
            if (placeholder) placeholder.hidden = true;
            if (positiveGroup) positiveGroup.hidden = false;
            if (negativeGroup) {
                negativeGroup.hidden = true;
                negativeGroup.querySelectorAll("input[type='checkbox']").forEach((cb) => { cb.checked = false; });
            }
            if (legendText) legendText.textContent = "Điểm bạn hài lòng";
            starPicker?.classList.remove("is-invalid");
        } else if (rating >= 1) {
            if (placeholder) placeholder.hidden = true;
            if (positiveGroup) {
                positiveGroup.hidden = true;
                positiveGroup.querySelectorAll("input[type='checkbox']").forEach((cb) => { cb.checked = false; });
            }
            if (negativeGroup) negativeGroup.hidden = false;
            if (legendText) legendText.textContent = "Điểm cần cải thiện";
            starPicker?.classList.remove("is-invalid");
        } else {
            if (placeholder) placeholder.hidden = false;
            if (positiveGroup) positiveGroup.hidden = true;
            if (negativeGroup) negativeGroup.hidden = true;
            if (legendText) legendText.textContent = "Tiêu chí phù hợp";
        }
    };

    starInputs.forEach((input) => input.addEventListener("change", syncCriteria));
    syncCriteria();

    const submitReviewAjax = async (targetForm, pendingLabel) => {
        const submitBtn = targetForm.querySelector('button[type="submit"]');
        const originalText = submitBtn ? submitBtn.textContent : "";
        if (submitBtn) {
            submitBtn.disabled = true;
            submitBtn.textContent = pendingLabel;
        }
        try {
            const response = await fetch(targetForm.action, {
                method: "POST",
                body: new FormData(targetForm),
                credentials: "same-origin",
                headers: { "X-Requested-With": "XMLHttpRequest" }
            });
            if (response.redirected && response.url.includes("/login")) {
                window.location.href = response.url;
                return;
            }
            const html = await response.text();
            const parsed = new DOMParser().parseFromString(html, "text/html");

            const freshSection = parsed.querySelector("#document-reviews");
            const currentSection = document.querySelector("#document-reviews");
            if (freshSection && currentSection) {
                currentSection.replaceWith(freshSection);
            }

            const flashToasts = parsed.querySelectorAll("[data-flash-toast]");
            let showedToast = false;
            flashToasts.forEach((node) => {
                const type = (node.dataset.toastType || "info").toLowerCase();
                const title = node.dataset.toastTitle || "";
                const message = node.dataset.toastMessage || "";
                if (!title && !message) return;
                showedToast = true;
                if (type === "error" && Toast.error) Toast.error(title || "Không thể gửi", message);
                else if (type === "warning" && Toast.warning) Toast.warning(title || "Lưu ý", message);
                else if (type === "success" && Toast.success) Toast.success(title || "Thành công", message);
                else if (Toast.info) Toast.info(title || "Thông báo", message);
                else showToast(message || title, type);
            });
            if (!showedToast) {
                showToast("Đã cập nhật nhận xét của bạn.");
            }

            setupReviewForm();
        } catch (err) {
            Toast.error("Lỗi kết nối", "Chưa thể gửi đánh giá lúc này. Vui lòng thử lại.");
            if (submitBtn) {
                submitBtn.disabled = false;
                submitBtn.textContent = originalText;
            }
        }
    };

    form.addEventListener("submit", (event) => {
        event.preventDefault();
        const selected = starInputs.find((input) => input.checked);
        if (!selected) {
            starPicker?.classList.add("is-invalid");
            Toast.error("Chưa chọn số sao", "Vui lòng chọn từ 1 đến 5 sao trước khi gửi đánh giá.");
            return;
        }

        const rating = Number(selected.value);
        if (rating <= 3 && negativeGroup && commentField) {
            const tags = Array.from(negativeGroup.querySelectorAll("input[data-negative-tag]:checked"))
                .map((cb) => cb.value.trim())
                .filter(Boolean);
            if (tags.length > 0) {
                const prefix = `[Cần cải thiện: ${tags.join(", ")}]`;
                const current = commentField.value.trim();
                const cleaned = current.replace(/^\[Cần cải thiện:[^\]]*\]\s*/u, "").trim();
                const merged = cleaned ? `${prefix} ${cleaned}` : prefix;
                commentField.value = merged.slice(0, 500);
            }
        }

        void submitReviewAjax(form, "Đang gửi...");
    });

    const deleteForm = document.querySelector("#document-reviews .review-delete-form");
    if (deleteForm && deleteForm.dataset.ajaxBound !== "true") {
        deleteForm.dataset.ajaxBound = "true";
        deleteForm.addEventListener("submit", (event) => {
            event.preventDefault();
            void submitReviewAjax(deleteForm, "Đang xóa...");
        });
    }
};

export const initDocumentActions = () => {
    setupSharing();
    setupCitations();
    setupQrShare();
    setupReviewForm();
};
