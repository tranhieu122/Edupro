import test from 'node:test';
import assert from 'node:assert/strict';
import { insertResourceCard } from '../../main/resources/static/js/assistant-resource-layout.js';

class Element {
    constructor(tag, className = '') { this.tag = tag; this.className = className; this.children = []; this.attributes = {}; }
    addEventListener(name, handler) { (this.events ??= {})[name] = handler; }
    get ownerDocument() { return { createElement: tag => new Element(tag) }; }
    append(...nodes) { for (const node of nodes) { node.remove(); node.parentElement = this; this.children.push(node); } }
    remove() {
        if (this.parentElement) this.parentElement.children.splice(this.parentElement.children.indexOf(this), 1);
        this.parentElement = undefined;
    }
    replaceChildren(...nodes) { [...this.children].forEach(node => node.remove()); this.append(...nodes); }
    setAttribute(name, value) { this.attributes[name] = value; }
    getAttribute(name) { return this.attributes[name]; }
    querySelectorAll(selectors) {
        const descendants = this.children.flatMap(child => [child, ...child.querySelectorAll('*')]);
        return descendants.filter(node => selectors.split(',').some(selector => {
            const value = selector.trim();
            return value === '*' || (value.startsWith('.') ? node.className.split(' ').includes(value.slice(1)) : node.tag === value);
        }));
    }
    querySelector(selector) { return this.querySelectorAll(selector)[0] || null; }
    closest(selector) {
        for (let node = this; node; node = node.parentElement) {
            if (selector.startsWith('.') ? node.className.split(' ').includes(selector.slice(1)) : node.tag === selector) return node;
        }
        return null;
    }
    insertAdjacentElement(position, node) {
        assert.equal(position, 'beforebegin');
        const parent = this.parentElement;
        parent.children.splice(parent.children.indexOf(this), 0, node);
        node.parentElement = parent;
    }
}

test('table citations keep thumbnails beside their titles, without adding rows or cards below', () => {
    const body = new Element('div');
    const wrapper = new Element('section', 'assistant-table-card');
    const table = new Element('table');
    const row = new Element('tr');
    const cell = new Element('td');
    const list = new Element('ul');
    const item = new Element('li');
    const link = new Element('a'); link.textContent = 'Tài liệu một';
    body.append(wrapper); wrapper.append(table); table.append(row); row.append(cell);
    cell.append(list); list.append(item); item.append(link);
    const first = new Element('article');
    const preview = new Element('span', 'assistant-web-resource-image');
    const image = new Element('img'); const zoom = new Element('button');
    preview.append(image, zoom); first.append(preview);
    const placements = new WeakMap();
    assert.equal(insertResourceCard(link, first, placements), true);
    assert.equal(body.children.length, 1);
    assert.equal(link.children[0], preview);
    assert.equal(link.children[1].textContent, 'Tài liệu một');
    assert.equal(preview.querySelector('button'), null);
    assert.equal(preview.querySelector('img'), image);
    assert.equal(insertResourceCard(link, first, placements), true);
    assert.equal(link.children.length, 2);
    assert.deepEqual(row.children, [cell]);
    assert.deepEqual(cell.children, [list]);
});

test('plain tables render widget thumbnails inline and preserve the original href', () => {
    const body = new Element('div'); const table = new Element('table');
    const cell = new Element('td'); const link = new Element('a'); const card = new Element('article');
    const preview = new Element('span', 'assistant-widget-research-preview'); card.append(preview);
    link.textContent = 'Nguồn'; link.setAttribute('href', 'https://example.org/paper');
    body.append(table); table.append(cell); cell.append(link);
    insertResourceCard(link, card, new WeakMap());
    assert.equal(preview.parentElement, link);
    assert.equal(link.getAttribute('href'), 'https://example.org/paper');
    assert.equal(body.children.length, 1);
    assert.deepEqual(table.children, [cell]);
});

test('inline internal covers replace the legacy cover without duplicating it', () => {
    const body = new Element('div'); const table = new Element('table'); const cell = new Element('td');
    const wrap = new Element('div', 'at-doc-cell'); const oldCover = new Element('a', 'at-doc-cover-link');
    const link = new Element('a'); const card = new Element('article');
    const preview = new Element('span', 'assistant-web-resource-image'); card.append(preview);
    link.textContent = 'Sách'; link.setAttribute('href', '/view/42'); oldCover.setAttribute('href', '/view/42');
    body.append(table); table.append(cell); cell.append(wrap); wrap.append(oldCover, link);
    insertResourceCard(link, card, new WeakMap());
    assert.equal(wrap.querySelector('.at-doc-cover-link'), null);
    assert.ok(wrap.className.includes('has-inline-resources'));
    assert.equal(preview.parentElement, link);
});

test('ordinary prose keeps citations compact without an illustration and detached citations safely fail', () => {
    const body = new Element('div'); const p = new Element('p'); const link = new Element('a');
    const first = new Element('article'); const second = new Element('article'); const placements = new WeakMap();
    body.append(p); p.append(link);
    insertResourceCard(link, first, placements); insertResourceCard(link, second, placements);
    assert.deepEqual(body.children, [p]);
    assert.equal(link.textContent, 'Nguồn');
    assert.match(link.className, /assistant-compact-source/);
    assert.equal(insertResourceCard(new Element('a'), new Element('article'), placements), false);
});

test('illustrated sources share a passage and keep citation order', () => {
    const body = new Element('div');
    const p = new Element('p');
    body.append(p);
    const placements = new WeakMap();
    for (const id of [12, 17]) {
        const citation = new Element('a');
        citation.textContent = 'Source ' + id;
        citation.setAttribute('data-research-source-id', String(id));
        p.append(citation);
        const card = new Element('article');
        const preview = new Element('span', 'assistant-web-resource-image');
        const image = new Element('img');
        image.setAttribute('src', '/repository/' + id + '/cover');
        preview.append(image);
        card.append(preview);
        assert.equal(insertResourceCard(citation, card, placements), true);
        assert.equal(citation.textContent, '[' + id + ']');
    }
    assert.equal(body.children.length, 1);
    assert.equal(body.querySelector('.assistant-cited-text').children[0], p);
    assert.deepEqual(body.querySelectorAll('img').map(img => img.getAttribute('src')),
        ['/repository/12/cover', '/repository/17/cover']);
});
