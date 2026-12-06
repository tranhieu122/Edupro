package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.AuditAction;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditDashboardSnapshotTest {
    @Test
    void suppliedFixtureUsesCorrectPercentagesAndDoesNotDoubleCountOther() {
        List<AuditActionMetric> actions = new ArrayList<>(List.of(
                new AuditActionMetric(AuditAction.REPOSITORY_VIEWED, 857),
                new AuditActionMetric(AuditAction.DOCUMENT_DETAIL_VIEWED, 679),
                new AuditActionMetric(AuditAction.HOME_VIEWED, 669),
                new AuditActionMetric(AuditAction.ADMIN_DASHBOARD_VIEWED, 468),
                new AuditActionMetric(AuditAction.LOGIN_SUCCESS, 320),
                new AuditActionMetric(AuditAction.REVIEW_QUEUE_VIEWED, 276),
                new AuditActionMetric(AuditAction.DOCUMENT_PUBLISHED, 179),
                new AuditActionMetric(AuditAction.REVIEW_DOCUMENT_VIEWED, 134)));
        AuditAction[] remaining = {AuditAction.LOGOUT, AuditAction.USER_CREATED, AuditAction.USER_UPDATED,
                AuditAction.DOCUMENT_CREATED, AuditAction.DOCUMENT_UPDATED, AuditAction.CATEGORY_CREATED,
                AuditAction.CATEGORY_UPDATED, AuditAction.DEPARTMENT_CREATED, AuditAction.FACULTY_CREATED,
                AuditAction.BOOKMARK_SAVED};
        for (int index = 0; index < remaining.length; index++) {
            actions.add(new AuditActionMetric(remaining[index], index < 5 ? 65 : 64));
        }
        var snapshot = new AuditDashboardSnapshot(4227, 4191, 36, 0, 0, 0,
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 4), actions,
                List.of(), List.of(), List.of());
        assertEquals(4227, actions.stream().mapToLong(AuditActionMetric::count).sum());
        assertEquals(99.15, snapshot.successPercentage(), .005);
        assertEquals(.85, snapshot.failurePercentage(), .005);
        var top = snapshot.topActionCounts();
        assertEquals(857, top.stream().filter(item -> item.label().equals("Xem kho tài liệu")).findFirst().orElseThrow().count());
        assertEquals(645, top.stream().filter(AuditActionCount::aggregate).findFirst().orElseThrow().count());
        assertEquals(4227, top.stream().mapToLong(AuditActionCount::count).sum());
        assertEquals(20.27, 857 * 100.0 / snapshot.total(), .005);
        assertTrue(top.stream().filter(item -> !item.aggregate()).noneMatch(item -> item.label().equals("Các hành động khác")));
    }
}
