import test from "node:test";
import assert from "node:assert/strict";
import { formatQueueWaitBadge, normalizeDensityMode } from "../../main/resources/static/js/modules/review-queue.js";

test("formatQueueWaitBadge computes relative SLA badges and priority flags accurately", () => {
    const now = Date.parse("2026-12-06T12:00:00Z");

    // Just submitted (< 5 min)
    assert.deepEqual(
        formatQueueWaitBadge("2026-12-06T11:58:00Z", "SUBMITTED", now),
        { label: "Vừa gửi", priority: false }
    );

    // Waiting 3 hours
    assert.deepEqual(
        formatQueueWaitBadge("2026-12-06T09:00:00Z", "SUBMITTED", now),
        { label: "Chờ 3 giờ", priority: false }
    );

    // Waiting 1 day: RESUBMITTED flagged as priority, SUBMITTED normal
    assert.deepEqual(
        formatQueueWaitBadge("2026-12-05T10:00:00Z", "SUBMITTED", now),
        { label: "Chờ 1 ngày", priority: false }
    );
    assert.deepEqual(
        formatQueueWaitBadge("2026-12-05T10:00:00Z", "RESUBMITTED", now),
        { label: "Chờ 1 ngày", priority: true }
    );

    // Waiting >= 3 days -> urgent priority
    assert.deepEqual(
        formatQueueWaitBadge("2026-12-02T10:00:00Z", "UNDER_REVIEW", now),
        { label: "Chờ 4 ngày · Ưu tiên", priority: true }
    );

    // APPROVED documents do not show wait SLA badge
    assert.deepEqual(
        formatQueueWaitBadge("2026-12-01T10:00:00Z", "APPROVED", now),
        { label: "", priority: false }
    );

    // Invalid/missing timestamps fail safely
    assert.deepEqual(formatQueueWaitBadge("", "SUBMITTED", now), { label: "", priority: false });
    assert.deepEqual(formatQueueWaitBadge("not-a-date", "SUBMITTED", now), { label: "", priority: false });
});

test("normalizeDensityMode only permits compact or comfortable", () => {
    assert.equal(normalizeDensityMode("compact"), "compact");
    assert.equal(normalizeDensityMode("comfortable"), "comfortable");
    assert.equal(normalizeDensityMode("invalid"), "comfortable");
    assert.equal(normalizeDensityMode(null), "comfortable");
});
