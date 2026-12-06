import test from "node:test";
import assert from "node:assert/strict";
import { ALLOWED_STRUCTURED_TYPES, validateStructuredBlock } from "../../main/resources/static/js/assistant-mentor.js";

test("validateStructuredBlock accepts whitelisted mentor block types and rejects arbitrary/unsafe types", () => {
    assert.ok(ALLOWED_STRUCTURED_TYPES.has("learning_roadmap"));
    assert.ok(ALLOWED_STRUCTURED_TYPES.has("career_comparison"));
    assert.ok(ALLOWED_STRUCTURED_TYPES.has("skill_chart"));
    assert.ok(ALLOWED_STRUCTURED_TYPES.has("memory_confirmation"));

    assert.equal(validateStructuredBlock({ type: "learning_roadmap", title: "PHP", payload: { phases: [] } }), true);
    assert.equal(validateStructuredBlock({ type: "quiz", title: "Test", payload: { questions: [] } }), true);
    assert.equal(validateStructuredBlock({ type: "raw_html", title: "XSS", payload: "<script>alert(1)</script>" }), false);
    assert.equal(validateStructuredBlock({ type: "learning_roadmap", payload: "invalid-non-object" }), false);
    assert.equal(validateStructuredBlock(null), false);
});
