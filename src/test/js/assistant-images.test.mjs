import test from 'node:test';
import assert from 'node:assert/strict';
import { createResponseImage, openResponseImage } from '../../main/resources/static/js/assistant-images.js';
import { closeActiveRichModal, getActiveRichModal } from '../../main/resources/static/js/assistant-modal-manager.js';

class Element {
    constructor(tag) { this.tag = tag; this.children = []; this.events = {}; this.attributes = {}; this.style = {}; this.textContent = ''; }
    append(...nodes) { for (const node of nodes) { node.parent = this; this.children.push(node); } }
    appendChild(node) { this.append(node); }
    setAttribute(key, value) { this.attributes[key] = value; }
    addEventListener(key, callback) { (this.events[key] ||= []).push(callback); }
    removeEventListener(key, callback) { this.events[key] = (this.events[key] || []).filter(fn => fn !== callback); }
    fire(key, event = {}) { for (const fn of this.events[key] || []) fn(event); }
    remove() { this.removed = true; }
    focus() { this.focused = true; }
}
const flatten = node => [node, ...node.children.flatMap(flatten)];
const document = () => Object.assign(new Element('document'), {
    body: Object.assign(new Element('body'), { style: { overflow: '' } }), createElement: tag => new Element(tag), defaultView: { innerHeight: 800 }
});
function viewer() {
    const doc = document(), trigger = new Element('button');
    openResponseImage(doc, 'https://example.test/image.png', '<script>Caption</script>', trigger);
    const modal = getActiveRichModal().modal;
    const nodes = flatten(modal), image = nodes.find(node => node.tag === 'img');
    image.naturalWidth = 1600; image.naturalHeight = 800; image.fire('load');
    return { doc, trigger, modal, nodes, image, button: text => nodes.find(node => node.tag === 'button' && node.textContent === text) };
}
test('viewer validates URLs at its public entry point', () => {
    for (const src of ['javascript:alert(1)', 'data:image/svg+xml,test', '//evil.test/x', 'https://u:p@example.test/a']) {
        assert.equal(openResponseImage(document(), src, '', null), false);
    }
});
test('inline images appear only after load and broken images remove their frame', () => {
    const wrap = createResponseImage(document(), { href: '/repository/12/cover', text: 'Java' });
    assert.equal(wrap.hidden, true);
    const image = flatten(wrap).find(node => node.tag === 'img');
    image.fire('load'); assert.equal(wrap.hidden, false);
    image.fire('error'); assert.equal(wrap.removed, true);
});
test('viewer zooms within bounds and resets to fit', () => {
    const v = viewer();
    const initial = v.image.style.width;
    for (let i = 0; i < 30; i++) v.button('Phóng to').fire('click');
    assert.equal(v.image.style.width, `${parseInt(initial) * 4}px`);
    assert.equal(v.button('Phóng to').disabled, true);
    v.button('Vừa khung').fire('click'); assert.equal(v.image.style.width, initial);
    for (let i = 0; i < 30; i++) v.button('Thu nhỏ').fire('click');
    assert.equal(v.button('Thu nhỏ').disabled, true);
    closeActiveRichModal();
});
test('keyboard shortcuts preserve browser zoom and Escape restores focus', () => {
    const v = viewer(), initial = v.image.style.width;
    v.modal.fire('keydown', { key: '+', preventDefault() {} });
    assert.notEqual(v.image.style.width, initial);
    v.modal.fire('keydown', { key: '0', preventDefault() {} });
    assert.equal(v.image.style.width, initial);
    v.modal.fire('keydown', { key: '+', ctrlKey: true });
    assert.equal(v.image.style.width, initial);
    v.doc.fire('keydown', { key: 'Escape', preventDefault() {} });
    assert.equal(getActiveRichModal(), null);
    assert.equal(v.trigger.focused, true);
    assert.equal(v.doc.body.style.overflow, '');
});
test('viewer uses private referrer policy, safe caption and visible failure recovery', () => {
    const v = viewer();
    assert.equal(v.image.referrerPolicy, 'no-referrer');
    assert.ok(v.nodes.some(node => node.tag === 'p' && node.textContent === '<script>Caption</script>'));
    const source = v.nodes.find(node => node.tag === 'a');
    assert.equal(source.rel, 'noopener noreferrer');
    v.image.fire('error'); assert.equal(v.image.hidden, true);
    assert.equal(v.button('Phóng to').disabled, true);
    assert.ok(v.nodes.some(node => node.textContent.includes('Không tải được ảnh')));
    closeActiveRichModal();
});
