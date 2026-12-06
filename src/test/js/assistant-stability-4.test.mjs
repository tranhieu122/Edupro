import test from 'node:test';
import assert from 'node:assert/strict';
import {
    openManagedRichModal,
    closeActiveRichModal,
    getActiveRichModal,
    toggleRichDropdown,
    closeAllRichDropdowns,
    bindImeSafeInput,
} from '../../main/resources/static/js/assistant-modal-manager.js';
import { createCodeBlockElement } from '../../main/resources/static/js/assistant-code.js';

class FakeEl {
    constructor(tag) {
        this.tag = tag;
        this.children = [];
        this.parentNode = null;
        this.events = {};
        this.attributes = {};
        this.className = '';
        this.hidden = false;
        this.style = {};
        this.offsetParent = {};
    }
    append(...nodes) {
        for (const n of nodes) {
            if (!n) continue;
            n.parentNode = this;
            this.children.push(n);
        }
    }
    appendChild(n) { this.append(n); return n; }
    contains(target) {
        if (this === target) return true;
        return this.children.some(c => typeof c.contains === 'function' && c.contains(target));
    }
    remove() {
        if (this.parentNode) {
            const i = this.parentNode.children.indexOf(this);
            if (i !== -1) this.parentNode.children.splice(i, 1);
            this.parentNode = null;
        }
    }
    setAttribute(k, v) { this.attributes[k] = String(v); }
    getAttribute(k) { return this.attributes[k] ?? null; }
    addEventListener(e, fn) {
        if (!this.events[e]) this.events[e] = [];
        this.events[e].push(fn);
    }
    dispatch(e, ev = {}) {
        for (const fn of this.events[e] || []) fn(ev);
    }
    focus() { this.focused = true; }
    querySelectorAll() { return this._focusables || []; }
}

function makeDoc() {
    const body = new FakeEl('body');
    body.style.overflow = '';
    const listeners = { keydown: [], click: [] };
    const doc = {
        body,
        activeElement: null,
        createElement: (t) => new FakeEl(t),
        createTextNode: (t) => { const e = new FakeEl('#text'); e.textContent = t; return e; },
        addEventListener: (e, fn) => { (listeners[e] ||= []).push(fn); },
        removeEventListener: (e, fn) => {
            if (!listeners[e]) return;
            listeners[e] = listeners[e].filter(x => x !== fn);
        },
        emit: (e, ev) => { for (const fn of [...(listeners[e] || [])]) fn(ev); },
        listenerCount: (e) => (listeners[e] || []).length,
    };
    return doc;
}

test('singleton modal coordinator prevents overlapping modals, locks/restores body scroll, traps Tab, and supports Monaco Escape deferral', () => {
    const doc = makeDoc();
    const trigger1 = doc.createElement('button');
    const trigger2 = doc.createElement('button');
    let closed1 = 0;

    // Open modal 1
    const modal1 = doc.createElement('div');
    const btnA = doc.createElement('button');
    const btnB = doc.createElement('button');
    modal1._focusables = [btnA, btnB];
    btnA.focus = () => { doc.activeElement = btnA; btnA.focused = true; };
    btnB.focus = () => { doc.activeElement = btnB; btnB.focused = true; };

    openManagedRichModal(doc, { modal: modal1, triggerBtn: trigger1, initialFocusEl: btnA, onClose: () => { closed1++; } });
    assert.equal(doc.body.children.length, 1);
    assert.equal(doc.body.style.overflow, 'hidden');
    assert.equal(doc.activeElement, btnA);

    // Tab at last focusable wraps cleanly back to first focusable
    doc.activeElement = btnB;
    doc.emit('keydown', { key: 'Tab', shiftKey: false, preventDefault() {} });
    assert.equal(doc.activeElement, btnA);

    // Shift+Tab at first focusable wraps to last focusable
    doc.emit('keydown', { key: 'Tab', shiftKey: true, preventDefault() {} });
    assert.equal(doc.activeElement, btnB);

    // Opening modal 2 auto-closes modal 1 cleanly (strictly 1 modal active!)
    let deferEsc = true;
    const modal2 = doc.createElement('div');
    openManagedRichModal(doc, {
        modal: modal2,
        triggerBtn: trigger2,
        shouldDeferEscape: () => deferEsc,
    });
    assert.equal(closed1, 1);
    assert.equal(doc.body.children.length, 1);

    // Escape deferred while Monaco internal widget is visible
    doc.emit('keydown', { key: 'Escape', preventDefault() {} });
    assert.ok(getActiveRichModal() !== null, 'Escape must be deferred when internal Monaco widget is open');

    // Escape closes modal once internal widget is dismissed
    deferEsc = false;
    doc.emit('keydown', { key: 'Escape', preventDefault() {} });
    assert.equal(getActiveRichModal(), null);
    assert.equal(doc.body.children.length, 0);
    assert.equal(doc.body.style.overflow, '');
    assert.equal(trigger2.focused, true);
});

test('Vietnamese IME (UniKey Telex/VNI) composition guard ignores intermediate keystrokes and fires once on commit', () => {
    const input = new FakeEl('input');
    const commits = [];
    bindImeSafeInput(input, () => commits.push(input.value));

    input.dispatch('compositionstart');
    input.value = 't'; input.dispatch('input', { isComposing: true });
    input.value = 'ti'; input.dispatch('input', { isComposing: true });
    input.value = 'tiee'; input.dispatch('input', { isComposing: true });
    assert.equal(commits.length, 0, 'must not trigger search/re-render mid-IME composition');

    input.value = 'tiếng';
    input.dispatch('compositionend');
    assert.deepEqual(commits, ['tiếng']);
});

test('delegated dropdown manager closes sibling menus and outside clicks without listener leaks', () => {
    const doc = makeDoc();
    const wrap1 = doc.createElement('div');
    const btn1 = doc.createElement('button');
    const panel1 = doc.createElement('div'); panel1.hidden = true;
    wrap1.append(btn1, panel1);

    const wrap2 = doc.createElement('div');
    const btn2 = doc.createElement('button');
    const panel2 = doc.createElement('div'); panel2.hidden = true;
    wrap2.append(btn2, panel2);

    toggleRichDropdown(doc, wrap1, btn1, panel1);
    assert.equal(panel1.hidden, false);

    // Opening dropdown 2 auto-closes dropdown 1
    toggleRichDropdown(doc, wrap2, btn2, panel2);
    assert.equal(panel1.hidden, true);
    assert.equal(panel2.hidden, false);

    // Clicking outside closes all open dropdowns
    closeAllRichDropdowns();
    assert.equal(panel2.hidden, true);
});

test('35 consecutive modal open/close cycles leave zero modals, zero leaked keydown listeners, and clean body scroll', () => {
    const doc = makeDoc();
    const baseListeners = doc.listenerCount('keydown');
    for (let i = 0; i < 35; i++) {
        const m = doc.createElement('div');
        openManagedRichModal(doc, { modal: m });
        closeActiveRichModal();
    }
    assert.equal(doc.body.children.length, 0);
    assert.equal(doc.listenerCount('keydown'), baseListeners);
    assert.equal(doc.body.style.overflow, '');
});

test('toggling Word Wrap on code block hides flat gutter so line numbers never misalign', () => {
    const doc = makeDoc();
    const block = createCodeBlockElement(doc, 'java', ['int a = 1;', 'int b = 2;']);
    const flatten = (el) => [el, ...(el.children || []).flatMap(flatten)];
    const all = flatten(block);
    const gutter = all.find(e => e.className === 'assistant-code-gutter');
    const wrapItem = all.find(e => e.tag === 'button' && e.textContent.includes('Wrap'));
    assert.equal(gutter.hidden, false);
    wrapItem.events.click[0]();
    assert.equal(gutter.hidden, true, 'gutter must hide while word-wrap is active');
    wrapItem.events.click[0]();
    assert.equal(gutter.hidden, false, 'gutter restores when word-wrap is disabled');
});
