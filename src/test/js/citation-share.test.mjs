import test from 'node:test';
import assert from 'node:assert/strict';
import { formatCitation, generateQrMatrix, renderQrSvg } from '../../main/resources/static/js/modules/citation-share.js';

test('formatCitation produces accurate APA 7, IEEE, and BibTeX without fabricating missing metadata', () => {
    const fullMeta = {
        id: '42',
        title: 'Kiến trúc Microservices với Spring Boot',
        author: 'Nguyễn Văn An',
        publishedAt: '2026-09-15T10:30:00',
        department: 'Khoa Công nghệ Thông tin',
        url: 'https://edurepo.edu.vn/repository/42'
    };

    const apa = formatCitation(fullMeta, 'apa');
    assert.ok(apa.includes('Nguyễn Văn An. (2026). Kiến trúc Microservices với Spring Boot.'));
    assert.ok(apa.includes('https://edurepo.edu.vn/repository/42'));

    const ieee = formatCitation(fullMeta, 'ieee');
    assert.ok(ieee.includes('Nguyễn Văn An, "Kiến trúc Microservices với Spring Boot"'));
    assert.ok(ieee.includes('2026'));

    const bib = formatCitation(fullMeta, 'bibtex');
    assert.ok(bib.startsWith('@misc{an2026_doc42,'));
    assert.ok(bib.includes('author = {Nguyễn Văn An}'));
    assert.ok(bib.includes('year = {2026}'));

    // Missing author and year must NOT be fabricated
    const minimalMeta = { id: '99', title: 'Tài liệu chưa rõ tác giả', author: 'Chưa cập nhật', publishedAt: '' };
    const minimalApa = formatCitation(minimalMeta, 'apa');
    assert.ok(minimalApa.includes('(n.d.)'));
    assert.ok(!minimalApa.includes('Chưa cập nhật'));
    const minimalBib = formatCitation(minimalMeta, 'bibtex');
    assert.ok(!minimalBib.includes('author ='));
    assert.ok(!minimalBib.includes('year ='));
    assert.ok(!minimalBib.includes('doi ='));
});

test('generateQrMatrix and renderQrSvg produce valid square SVG QR codes without innerHTML', () => {
    const matrix = generateQrMatrix('https://edurepo.edu.vn/repository/42');
    assert.ok(matrix.length >= 25 && matrix.length <= 41);
    assert.equal(matrix.length, matrix[0].length);
    // Top-left finder pattern corner must be dark
    assert.equal(matrix[0][0], true);
    assert.equal(matrix[0][6], true);
    assert.equal(matrix[6][0], true);

    const created = [];
    const mockDoc = {
        createElementNS: (_ns, tag) => {
            const node = {
                tag,
                attrs: {},
                children: [],
                setAttribute(k, v) { this.attrs[k] = v; },
                appendChild(c) { this.children.push(c); return c; }
            };
            created.push(node);
            return node;
        }
    };
    const svg = renderQrSvg(mockDoc, 'https://edurepo.edu.vn/repository/42', 168);
    assert.equal(svg.tag, 'svg');
    assert.equal(svg.attrs.width, '168');
    assert.ok(svg.children.length > 100);
});
