import { openResponseImage } from './assistant-images.js?v=11.0';

/** Keep citations compact in prose; place document previews directly below the cited passage, left-aligned, with no duplicate caption. */
export function insertResourceCard(citation, card, placements) {
    if (!citation || !card) return false;
    const table = citation.closest('table');
    const block = table
        ? (table.closest('.assistant-table-card') || table)
        : (citation.closest('p') || citation.closest('li')?.parentElement || citation.parentElement);
    if (!block?.parentElement) return false;
    const resourceTitle = card.querySelector('.assistant-web-resource-title, .assistant-widget-resource-title')?.textContent || citation.textContent;
    if (table) {
        if (citation.querySelector('.assistant-inline-resource-title')) return true;
        citation.textContent = resourceTitle;
        const preview = card.querySelector('.assistant-web-resource-image, .assistant-widget-research-preview');
        if (!preview) return true;
        const label = card.ownerDocument.createElement('span');
        label.className = 'assistant-inline-resource-title';
        label.textContent = citation.textContent;
        // The citation is already a link: avoid nesting zoom buttons inside it.
        preview.querySelectorAll('button').forEach(button => button.remove());
        preview.className += ' assistant-inline-resource-image';
        citation.className += ' assistant-inline-resource-link';
        const documentCell = citation.closest('.at-doc-cell');
        const legacyCover = documentCell?.querySelector('.at-doc-cover-link');
        if (legacyCover && legacyCover.getAttribute('href') === citation.getAttribute('href')) {
            legacyCover.remove();
            documentCell.className += ' has-inline-resources';
        }
        citation.replaceChildren(preview, label);
    } else {
        const referenceId = citation.getAttribute('data-research-source-id');
        citation.textContent = referenceId ? `[${referenceId}]` : 'Nguồn';
        citation.className += ' assistant-compact-source';
        const preview = card.querySelector('.assistant-web-resource-image, .assistant-widget-research-preview');
        const image = preview?.querySelector('img');
        const rawImageSrc = String(image?.getAttribute('src') || image?.src || '').trim();
        const internalCover = /^\/repository\/[1-9]\d*\/cover/.test(rawImageSrc);
        const hasRealImage = image && !image.hidden && !(image.complete && !image.naturalWidth)
            && (internalCover || preview.classList.contains('has-resource-image')
            || image.classList.contains('assistant-external-book-cover'));
        // A favicon identifies a source; it is not an illustration for the answer.
        if (!hasRealImage) return true;
        const doc = card.ownerDocument;
        let passage = placements.get(block);
        if (!passage) {
            const row = doc.createElement('div'); row.className = 'assistant-cited-passage';
            const text = doc.createElement('div'); text.className = 'assistant-cited-text';
            const images = doc.createElement('div'); images.className = 'assistant-cited-images';
            block.insertAdjacentElement('beforebegin', row);
            text.append(block); row.append(text, images);
            passage = { row, images, seenImages: new Set() };
            placements.set(block, passage);
        }
        // Deduplicate identical cover/preview images within the same cited passage
        const dedupSrc = rawImageSrc.toLowerCase();
        if (dedupSrc && passage.seenImages?.has(dedupSrc)) {
            return true;
        }
        if (dedupSrc) passage.seenImages?.add(dedupSrc);

        preview.querySelectorAll('button').forEach(button => button.remove());
        const figure = doc.createElement('figure');
        figure.className = 'assistant-cited-image assistant-inline-doc-preview';
        const trigger = doc.createElement('button');
        trigger.type = 'button';
        trigger.className = 'assistant-cited-image-button';
        trigger.setAttribute('aria-label', `Phóng to ảnh: ${resourceTitle}`);
        trigger.setAttribute('title', resourceTitle);
        trigger.addEventListener('click', event => {
            event.stopPropagation();
            if (!image.hidden && !preview.classList.contains('is-logo-icon')) {
                openResponseImage(doc, image.src, resourceTitle, trigger);
            }
        });
        // Image ONLY below the analyzed text: no duplicate title or caption underneath the cover
        trigger.append(preview);
        figure.append(trigger);
        passage.images.append(figure);
        image.addEventListener('error', () => {
            figure.remove();
            if (passage.images.children && passage.images.children.length === 0) {
                passage.images.hidden = true;
            }
        });
    }
    return true;
}

// Decode labels as text only. Never turn resource metadata into HTML.
export function decodeResourceText(value) {
    const named = { amp: '&', quot: '"', apos: "'", lt: '<', gt: '>', nbsp: ' ', ndash: '\u2013', mdash: '\u2014', rsquo: '\u2019', lsquo: '\u2018', hellip: '\u2026' };
    return String(value ?? '').replace(/&(#x[0-9a-f]+|#\d+|[a-z]+);/gi, (entity, code) => {
        if (code[0] !== '#') return named[code.toLowerCase()] ?? entity;
        const hex = /^#x/i.test(code);
        const point = Number.parseInt(code.slice(hex ? 2 : 1), hex ? 16 : 10);
        return point > 0 && point <= 0x10ffff && !(point >= 0xd800 && point <= 0xdfff)
            ? String.fromCodePoint(point) : entity;
    });
}
