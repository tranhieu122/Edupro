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
    const modal = doc.createElement('div');
    modal.className = 'assistant-image-modal';
    modal.setAttribute('role', 'dialog');
    modal.setAttribute('aria-modal', 'true');
    modal.setAttribute('aria-label', caption || 'Xem ảnh');
    const panel = doc.createElement('div');
    panel.className = 'assistant-image-modal-panel';
    const close = doc.createElement('button');
    close.type = 'button'; close.textContent = '×';
    close.setAttribute('aria-label', 'Đóng ảnh');
    close.addEventListener('click', closeActiveRichModal);
    const image = doc.createElement('img');
    image.src = src; image.alt = caption;
    panel.append(close, image);
    if (caption) {
        const label = doc.createElement('p'); label.textContent = caption; panel.append(label);
    }
    modal.append(panel);
    modal.addEventListener('click', event => { if (event.target === modal) closeActiveRichModal(); });
    openManagedRichModal(doc, { modal, triggerBtn: trigger, initialFocusEl: close });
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
