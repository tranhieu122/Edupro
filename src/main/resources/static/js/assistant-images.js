import { openManagedRichModal, closeActiveRichModal } from './assistant-modal-manager.js';

function imageSource(value) {
    const src = String(value || '').trim();
    if (/[\u0000-\u001f\u007f\\]/.test(src)) return null;
    if (/^\/repository\/[1-9]\d*\/cover(?:\?[^#]*)?$/.test(src)) return src;
    try {
        const url = new URL(src);
        return url.protocol === 'https:' && !url.username && !url.password ? url.href : null;
    } catch { return null; }
}

export function openResponseImage(doc, src, caption, trigger) {
    src = imageSource(src);
    if (!src) return false;
    const modal = doc.createElement('div');
    modal.className = 'assistant-image-modal';
    modal.setAttribute('role', 'dialog');
    modal.setAttribute('aria-modal', 'true');
    modal.setAttribute('aria-label', caption || 'Xem ảnh');
    const panel = doc.createElement('div');
    panel.className = 'assistant-image-modal-panel';
    const close = doc.createElement('button');
    close.className = 'assistant-image-close';
    close.type = 'button'; close.textContent = '×';
    close.setAttribute('aria-label', 'Đóng ảnh');
    close.addEventListener('click', closeActiveRichModal);
    const image = doc.createElement('img');
    image.alt = caption || 'Ảnh minh họa';
    image.referrerPolicy = 'no-referrer'; image.decoding = 'async';
    const viewport = doc.createElement('div');
    viewport.className = 'assistant-image-viewport';
    viewport.tabIndex = 0;
    viewport.setAttribute('aria-label', 'Vùng xem ảnh, dùng phím mũi tên để cuộn');
    const toolbar = doc.createElement('div');
    toolbar.className = 'assistant-image-toolbar';
    toolbar.setAttribute('role', 'group');
    toolbar.setAttribute('aria-label', 'Điều chỉnh kích thước ảnh');
    const status = doc.createElement('span');
    status.setAttribute('role', 'status');
    status.setAttribute('aria-live', 'polite');
    status.textContent = 'Đang tải ảnh…';
    let zoom = 1, baseWidth = 0;
    const applyZoom = next => {
        zoom = Math.min(4, Math.max(0.5, next));
        if (baseWidth) image.style.width = `${Math.round(baseWidth * zoom)}px`;
        status.textContent = `${Math.round(zoom * 100)}%`;
        smaller.disabled = !baseWidth || zoom <= 0.5;
        larger.disabled = !baseWidth || zoom >= 4;
    };
    const button = (label, action) => {
        const control = doc.createElement('button');
        control.type = 'button'; control.textContent = label;
        control.addEventListener('click', action); toolbar.append(control); return control;
    };
    const smaller = button('Thu nhỏ', () => applyZoom(zoom - 0.25));
    const fit = button('Vừa khung', () => { applyZoom(1); viewport.scrollTop = 0; viewport.scrollLeft = 0; });
    const larger = button('Phóng to', () => applyZoom(zoom + 0.25));
    smaller.disabled = larger.disabled = fit.disabled = true;
    const original = doc.createElement('a');
    original.href = src; original.textContent = 'Mở ảnh gốc';
    original.target = '_blank'; original.rel = 'noopener noreferrer';
    toolbar.append(status, original, close);
    image.addEventListener('load', () => {
        const availableWidth = viewport.clientWidth || 640;
        const availableHeight = Math.max(160, (doc.defaultView?.innerHeight || 800) * 0.65);
        const ratio = Math.min(1, availableWidth / image.naturalWidth, availableHeight / image.naturalHeight);
        baseWidth = Math.max(1, Math.round(image.naturalWidth * ratio));
        fit.disabled = false; applyZoom(1);
    });
    image.addEventListener('error', () => {
        image.hidden = true;
        smaller.disabled = larger.disabled = fit.disabled = true;
        baseWidth = 0; status.textContent = 'Không tải được ảnh. Bạn có thể thử mở ảnh gốc.';
    });
    modal.addEventListener('keydown', event => {
        if (!baseWidth || event.ctrlKey || event.metaKey || event.altKey || event.isComposing) return;
        if (['+', '=', '-', '0'].includes(event.key)) {
            event.preventDefault();
            if (event.key === '0') { applyZoom(1); viewport.scrollTop = viewport.scrollLeft = 0; }
            else applyZoom(zoom + (event.key === '-' ? -0.25 : 0.25));
        }
    });
    viewport.append(image);
    panel.append(toolbar, viewport);
    if (caption) {
        const label = doc.createElement('p'); label.textContent = caption; panel.append(label);
    }
    modal.append(panel);
    modal.addEventListener('click', event => { if (event.target === modal) closeActiveRichModal(); });
    openManagedRichModal(doc, { modal, triggerBtn: trigger, initialFocusEl: close });
    image.src = src;
    return true;
}

/** No HTML, data URLs or invented placeholders. Broken images leave no empty frame.
 *  Internal EduRepo document covers render as clean image-only inline previews without duplicate captions. */
export function createResponseImage(doc, token) {
    const src = imageSource(token.href);
    if (!src) return null;
    const isInternalDocCover = /^\/repository\/[1-9]\d*\/cover(?:\?[^#]*)?$/.test(src);
    const caption = String(token.title || token.text || '').slice(0, 400);
    const wrap = doc.createElement('span');
    wrap.className = isInternalDocCover
        ? 'assistant-response-image assistant-response-doc-cover-only'
        : 'assistant-response-image';
    wrap.hidden = true;
    const trigger = doc.createElement('button');
    trigger.type = 'button'; trigger.className = 'assistant-response-image-trigger';
    trigger.setAttribute('aria-label', caption ? `Phóng to: ${caption}` : 'Phóng to ảnh');
    trigger.title = 'Bấm để xem ảnh lớn';
    const image = doc.createElement('img');
    image.alt = String(token.text || '').slice(0, 400);
    image.decoding = 'async'; image.referrerPolicy = 'no-referrer';
    // Eager loading is intentional: the wrapper stays hidden until real pixels load.
    image.loading = 'eager';
    image.addEventListener('load', () => { wrap.hidden = false; });
    image.addEventListener('error', () => wrap.remove());
    trigger.addEventListener('click', event => {
        event.stopPropagation();
        openResponseImage(doc, src, caption, trigger);
    });
    trigger.append(image); wrap.append(trigger);
    if (!isInternalDocCover) {
        if (caption) {
            const label = doc.createElement('span');
            label.className = 'assistant-response-image-caption'; label.textContent = caption;
            wrap.append(label);
        }
        const source = doc.createElement('a');
        source.className = 'assistant-response-image-source';
        source.href = src; source.textContent = src.startsWith('/') ? 'EduRepo' : new URL(src).hostname;
        source.target = '_blank'; source.rel = 'noopener noreferrer';
        wrap.append(source);
    }
    image.src = src;
    return wrap;
}
