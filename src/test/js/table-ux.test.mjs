import test from 'node:test';
import assert from 'node:assert/strict';
import {
    computeScrollState,
    shouldIgnoreDragTarget,
    applyRowStagger
} from '../../main/resources/static/js/modules/table-ux.js';

test('computeScrollState accurately reports horizontal overflow and left/right edge shadows', () => {
    assert.deepEqual(
        computeScrollState({ scrollLeft: 0, scrollWidth: 600, clientWidth: 600 }),
        { isScrollable: false, hasLeft: false, hasRight: false }
    );

    assert.deepEqual(
        computeScrollState({ scrollLeft: 0, scrollWidth: 900, clientWidth: 600 }),
        { isScrollable: true, hasLeft: false, hasRight: true }
    );

    assert.deepEqual(
        computeScrollState({ scrollLeft: 120, scrollWidth: 900, clientWidth: 600 }),
        { isScrollable: true, hasLeft: true, hasRight: true }
    );

    assert.deepEqual(
        computeScrollState({ scrollLeft: 300, scrollWidth: 900, clientWidth: 600 }),
        { isScrollable: true, hasLeft: true, hasRight: false }
    );
});

test('shouldIgnoreDragTarget skips interactive controls inside table cells', () => {
    const interactive = { closest: (sel) => sel.includes('button') ? {} : null };
    const plainCell = { closest: () => null };

    assert.equal(shouldIgnoreDragTarget(interactive), true);
    assert.equal(shouldIgnoreDragTarget(plainCell), false);
    assert.equal(shouldIgnoreDragTarget(null), false);
});

test('applyRowStagger caps stagger index and respects reduced motion', () => {
    const rows = Array.from({ length: 16 }, () => {
        const props = new Map();
        return {
            props,
            style: { setProperty: (k, v) => props.set(k, v) }
        };
    });
    const classes = new Set();
    const table = {
        querySelectorAll: () => rows,
        classList: { add: (c) => classes.add(c) }
    };

    assert.equal(applyRowStagger(table, { reducedMotion: true }), 0);
    assert.equal(classes.has('is-table-animated'), false);

    assert.equal(applyRowStagger(table, { reducedMotion: false, maxRows: 12 }), 16);
    assert.equal(classes.has('is-table-animated'), true);
    assert.equal(rows[0].props.get('--row-idx'), '0');
    assert.equal(rows[5].props.get('--row-idx'), '5');
    assert.equal(rows[15].props.get('--row-idx'), '12');
});
