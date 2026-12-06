import test from "node:test";
import assert from "node:assert/strict";
import {
    computeScrollProgress,
    isEditableElement,
    shouldTriggerSearchShortcut
} from "../../main/resources/static/js/modules/ux-polish.js";

test("computeScrollProgress clamps ratio between 0 and 1 safely", () => {
    assert.equal(computeScrollProgress(0, 2000, 1000), 0);
    assert.equal(computeScrollProgress(500, 2000, 1000), 0.5);
    assert.equal(computeScrollProgress(1000, 2000, 1000), 1);
    assert.equal(computeScrollProgress(1500, 2000, 1000), 1);
    assert.equal(computeScrollProgress(-50, 2000, 1000), 0);
    assert.equal(computeScrollProgress(100, 800, 1000), 0);
});

test("isEditableElement detects form inputs and contentEditable nodes", () => {
    assert.equal(isEditableElement({ tagName: "INPUT" }), true);
    assert.equal(isEditableElement({ tagName: "textarea" }), true);
    assert.equal(isEditableElement({ tagName: "SELECT" }), true);
    assert.equal(isEditableElement({ tagName: "DIV", isContentEditable: true }), true);
    assert.equal(isEditableElement({ tagName: "DIV", isContentEditable: false }), false);
    assert.equal(isEditableElement(null), false);
});

test("shouldTriggerSearchShortcut supports Ctrl/Cmd+K everywhere and slash outside inputs", () => {
    assert.equal(shouldTriggerSearchShortcut({ key: "k", ctrlKey: true, target: { tagName: "INPUT" } }), true);
    assert.equal(shouldTriggerSearchShortcut({ key: "K", metaKey: true, target: { tagName: "BODY" } }), true);
    assert.equal(shouldTriggerSearchShortcut({ key: "/", target: { tagName: "BODY" } }), true);
    assert.equal(shouldTriggerSearchShortcut({ key: "/", target: { tagName: "INPUT" } }), false);
    assert.equal(shouldTriggerSearchShortcut({ key: "/", target: { tagName: "TEXTAREA" } }), false);
    assert.equal(shouldTriggerSearchShortcut({ key: "k", ctrlKey: true, altKey: true, target: { tagName: "BODY" } }), false);
});
