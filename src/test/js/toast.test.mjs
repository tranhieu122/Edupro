import test from 'node:test';
import assert from 'node:assert/strict';
import { createToastManager, consumeFlashToasts, truncateSafe } from '../../main/resources/static/js/modules/toast.js';

function createFakeDom() {
    class FakeElement {
        constructor(tagName) {
            this.tagName = tagName.toUpperCase();
            this.children = [];
            this.parentNode = null;
            this.attributes = new Map();
            this.dataset = {};
            this.style = {};
            this.hidden = false;
            this.tabIndex = 0;
            this._text = '';
            this._classList = new Set();
            this.listeners = new Map();
            this.classList = {
                add: (...names) => names.forEach((n) => this._classList.add(n)),
                remove: (...names) => names.forEach((n) => this._classList.delete(n)),
                contains: (n) => this._classList.has(n)
            };
        }
        get className() { return Array.from(this._classList).join(' '); }
        set className(val) { this._classList = new Set(String(val).split(/\s+/).filter(Boolean)); }
        get textContent() { return this._text; }
        set textContent(val) { this._text = String(val ?? ''); }
        get offsetWidth() { return 360; }
        get firstChild() { return this.children[0] || null; }
        setAttribute(k, v) { this.attributes.set(k, String(v)); }
        getAttribute(k) { return this.attributes.get(k) ?? null; }
        removeAttribute(k) { this.attributes.delete(k); }
        appendChild(child) {
            if (child.parentNode) child.parentNode.children = child.parentNode.children.filter((c) => c !== child);
            child.parentNode = this;
            this.children.push(child);
            return child;
        }
        append(...nodes) { nodes.forEach((n) => this.appendChild(n)); }
        replaceChildren(...nodes) {
            this.children.forEach((c) => { c.parentNode = null; });
            this.children = [];
            this.append(...nodes);
        }
        remove() {
            if (!this.parentNode) return;
            this.parentNode.children = this.parentNode.children.filter((c) => c !== this);
            this.parentNode = null;
        }
        contains(target) {
            if (target === this) return true;
            return this.children.some((c) => c.contains(target));
        }
        addEventListener(type, fn, opts = {}) {
            if (!this.listeners.has(type)) this.listeners.set(type, new Set());
            const set = this.listeners.get(type);
            set.add(fn);
            if (opts && opts.signal) {
                opts.signal.addEventListener('abort', () => set.delete(fn), { once: true });
            }
        }
        dispatch(type, event = {}) {
            const set = this.listeners.get(type);
            if (set) [...set].forEach((fn) => fn(event));
        }
    }

    const body = new FakeElement('body');
    const region = new FakeElement('div');
    region.setAttribute('data-toast-region', '');
    body.appendChild(region);

    const flashNodes = [];
    const doc = {
        body,
        createElement: (tag) => new FakeElement(tag),
        createElementNS: (_ns, tag) => new FakeElement(tag),
        querySelector: (sel) => (sel === '[data-toast-region]' ? region : null),
        querySelectorAll: (sel) => sel === '[data-flash-toast]' ? [...flashNodes]
            : sel === '[data-toast-region]' ? [region] : [],
        addFlashNode: (attrs) => {
            const el = new FakeElement('div');
            el.dataset = { ...attrs };
            el.remove = () => {
                const idx = flashNodes.indexOf(el);
                if (idx >= 0) flashNodes.splice(idx, 1);
            };
            flashNodes.push(el);
            return el;
        }
    };
    return { doc, region };
}

test('Toast renders title, message, role, and XSS-safe textContent', () => {
    const { doc, region } = createFakeDom();
    const toast = createToastManager(doc);

    const xssTitle = '<img src=x onerror=alert(1)>';
    const id = toast.success('Đã bắt đầu tải tài liệu', 'Cảm ơn bạn đã tải về tài liệu!', {
        icon: 'download',
        detail: xssTitle,
        duration: 0
    });

    assert.ok(id);
    assert.equal(region.children.length, 1);
    const card = region.children[0];
    assert.equal(card.getAttribute('role'), 'status');
    assert.equal(card.dataset.toastType, 'success');
    const bodyEl = card.children[1];
    assert.equal(bodyEl.children[0].textContent, 'Đã bắt đầu tải tài liệu');
    assert.equal(bodyEl.children[1].textContent, 'Cảm ơn bạn đã tải về tài liệu!');
    assert.equal(bodyEl.children[2].textContent, xssTitle);
    assert.equal(bodyEl.children[2].children.length, 0);
    toast.clear();
});

test('Toast enforces max 3 visible and queues overflow', async () => {
    const { doc, region } = createFakeDom();
    const toast = createToastManager(doc);

    const id1 = toast.info('T1', 'M1', { duration: 0 });
    toast.info('T2', 'M2', { duration: 0 });
    toast.info('T3', 'M3', { duration: 0 });
    toast.info('T4', 'M4', { duration: 0 });

    assert.equal(region.children.length, 3);
    assert.deepEqual(toast._state(), { activeCount: 3, queuedCount: 1 });

    toast.dismiss(id1);
    await new Promise((r) => setTimeout(r, 260));
    assert.equal(region.children.length, 3);
    assert.deepEqual(toast._state(), { activeCount: 3, queuedCount: 0 });
    toast.clear();
});

test('Toast deduplicates by operation key without merging independent operations', () => {
    const { doc, region } = createFakeDom();
    const toast = createToastManager(doc);

    const id1 = toast.error('Không thể tải tài liệu', 'Bạn không có quyền tải tài liệu này.', { duration: 0, dedupeKey: 'download-1' });
    const id2 = toast.error('Không thể tải tài liệu', 'Bạn không có quyền tải tài liệu này.', { duration: 0, dedupeKey: 'download-1' });

    assert.equal(id1, id2);
    assert.equal(region.children.length, 1);
    assert.equal(region.children[0].getAttribute('role'), 'alert');
    toast.error('Không thể tải tài liệu', 'Bạn không có quyền tải tài liệu này.', { duration: 0, dedupeKey: 'download-2' });
    assert.equal(region.children.length, 2);
    toast.clear();
});

test('Toast supports object API and showToast-compatible duration options', () => {
    const { doc, region } = createFakeDom();
    const toast = createToastManager(doc);
    toast.success({ title: 'Đã lưu', message: 'Hồ sơ đã cập nhật', duration: 0 });
    toast.success('Đã sao chép', undefined, { duration: 0 });
    assert.equal(region.children[0].children[1].children[0].textContent, 'Đã lưu');
    assert.equal(region.children[0].children[1].children[1].textContent, 'Hồ sơ đã cập nhật');
    assert.equal(region.children[1].children[1].children[1].textContent, 'Đã sao chép');
    assert.equal(region.children[1].children[3].hidden, true);
    toast.clear();
});

test('Toast queue is bounded and errors overtake informational work', async () => {
    const { doc, region } = createFakeDom();
    const toast = createToastManager(doc);
    for (let i = 0; i < 3; i++) toast.info(`Visible ${i}`, '', { duration: 0 });
    for (let i = 0; i < 30; i++) toast.info(`Queued ${i}`, '', { duration: 0 });
    assert.equal(toast._state().queuedCount, 20);
    toast.error('Important error', '', { duration: 0 });
    assert.equal(toast._state().queuedCount, 20);
    await new Promise((resolve) => setTimeout(resolve, 260));
    assert.equal(region.children[2].children[1].children[0].textContent, 'Important error');
    toast.clear();
});

test('Toast updates loading toast to success and dismisses via close button', async () => {
    const { doc, region } = createFakeDom();
    const toast = createToastManager(doc);

    const id = toast.loading('Đang chuẩn bị tài liệu', 'Vui lòng chờ...');
    assert.equal(region.children[0].dataset.toastType, 'loading');

    toast.update(id, {
        type: 'success',
        title: 'Đã bắt đầu tải tài liệu',
        message: 'Cảm ơn bạn đã tải về tài liệu!',
        icon: 'download',
        duration: 0
    });
    assert.equal(region.children[0].dataset.toastType, 'success');

    const closeBtn = region.children[0].children[2];
    closeBtn.dispatch('click');
    await new Promise((r) => setTimeout(r, 260));
    assert.equal(region.children.length, 0);
    toast.clear();
});

test('Toast pauses auto-dismiss on hover and resumes on mouseleave', async () => {
    const { doc, region } = createFakeDom();
    const toast = createToastManager(doc);

    toast.success('Tạm dừng', 'Hover test', { duration: 120 });
    await new Promise((r) => setTimeout(r, 20));
    const card = region.children[0];
    card.dispatch('mouseenter');
    await new Promise((r) => setTimeout(r, 150));
    assert.equal(region.children.length, 1, 'Toast should stay visible while hovered');

    card.dispatch('mouseleave');
    await new Promise((r) => setTimeout(r, 400));
    assert.equal(region.children.length, 0, 'Toast should dismiss after mouse leaves');
    toast.clear();
});

test('consumeFlashToasts displays once and removes flash node to prevent replay', () => {
    const { doc, region } = createFakeDom();
    const toast = createToastManager(doc);
    doc.addFlashNode({
        toastType: 'success',
        toastTitle: 'Đánh giá thành công!',
        toastMessage: 'Cảm ơn bạn đã đánh giá tài liệu.',
        toastIcon: 'check'
    });

    consumeFlashToasts(toast, doc);
    assert.equal(region.children.length, 1);
    assert.equal(doc.querySelectorAll('[data-flash-toast]').length, 0);

    // Calling again (e.g. BFCache / re-init) must not replay.
    consumeFlashToasts(toast, doc);
    assert.equal(region.children.length, 1);
    toast.clear();
});

test('truncateSafe trims long titles safely', () => {
    const longTitle = 'A'.repeat(120);
    const out = truncateSafe(longTitle, 50);
    assert.equal(out.length, 50);
    assert.ok(out.endsWith('…'));
});
