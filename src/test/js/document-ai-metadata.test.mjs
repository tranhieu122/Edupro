import test from "node:test";
import assert from "node:assert/strict";
import { isFieldEmptyOrDefault, computeAutoFillPlan } from "../../main/resources/static/js/modules/document-ai-metadata.js";

test("isFieldEmptyOrDefault respects manually edited fields and default select values", () => {
    const touched = new Set(["title", "languageCode"]);
    assert.equal(isFieldEmptyOrDefault("title", "Tiêu đề tự nhập", touched), false);
    assert.equal(isFieldEmptyOrDefault("languageCode", "vi", touched), false);
    assert.equal(isFieldEmptyOrDefault("learningResourceType", "OTHER", touched), true);
    assert.equal(isFieldEmptyOrDefault("description", "", touched), true);
});

test("computeAutoFillPlan fills only empty/default fields and preserves manual input until confirmed", () => {
    const aiResult = {
        title: "AI Proposed Title",
        authors: "Nguyen Van A",
        description: "AI Generated Detailed Description",
        categoryId: 2,
        facultyId: 10,
        departmentId: 101,
        materialType: "TEXTBOOK",
        licenseType: null,
        academicLevel: "INTERMEDIATE",
        language: "en"
    };
    const currentValues = {
        title: "Tiêu đề người dùng đã nhập tay",
        authorName: "",
        description: "",
        categoryId: "",
        facultyId: "",
        departmentId: "",
        learningResourceType: "OTHER",
        licenseType: "ALL_RIGHTS_RESERVED",
        educationLevel: "ALL_LEVELS",
        languageCode: "vi"
    };
    const touched = new Set(["title"]);

    const safePlan = computeAutoFillPlan(aiResult, currentValues, touched, false);
    assert.equal(safePlan.skippedManual.length, 1);
    assert.equal(safePlan.skippedManual[0].formName, "title");
    assert.ok(safePlan.toApply.some((f) => f.formName === "authorName" && f.value === "Nguyen Van A"));
    assert.ok(safePlan.toApply.some((f) => f.formName === "description"));
    assert.ok(!safePlan.toApply.some((f) => f.formName === "licenseType"), "Null licenseType must never overwrite existing value");

    const overwritePlan = computeAutoFillPlan(aiResult, currentValues, touched, true);
    assert.equal(overwritePlan.skippedManual.length, 0);
    assert.ok(overwritePlan.toApply.some((f) => f.formName === "title" && f.value === "AI Proposed Title"));
});
