import test from 'node:test';
import assert from 'node:assert/strict';
import { buildChartCsv, formatChartNumber } from '../../main/resources/static/js/modules/chart-viewer.js';

test('buildChartCsv formats UTF-8 BOM, headers, and properly escapes commas/quotes/newlines', () => {
    assert.equal(buildChartCsv([]), '');

    const csv = buildChartCsv([
        { 'Thời gian': 'Thg 1', 'Lượt xem': 1200, 'Ghi chú': 'Bình thường' },
        { 'Thời gian': 'Thg 2, 2026', 'Lượt xem': 2450, 'Ghi chú': 'Có "nháy kép"\nvà xuống dòng' }
    ]);

    assert.ok(csv.startsWith('\ufeff'), 'CSV should start with UTF-8 BOM for Vietnamese Excel compatibility');
    const lines = csv.slice(1).split('\n');
    assert.equal(lines[0], 'Thời gian,Lượt xem,Ghi chú');
    assert.equal(lines[1], 'Thg 1,1200,Bình thường');
    assert.equal(lines[2], '"Thg 2, 2026",2450,"Có ""nháy kép""');
    assert.equal(lines[3], 'và xuống dòng"');
});

test('formatChartNumber formats Vietnamese numbers safely', () => {
    assert.equal(formatChartNumber(0), '0');
    assert.equal(formatChartNumber(null), '0');
    assert.equal(formatChartNumber(12345), (12345).toLocaleString('vi-VN'));
});
