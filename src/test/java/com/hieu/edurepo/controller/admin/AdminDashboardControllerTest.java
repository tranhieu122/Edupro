package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.dto.AuditDashboardSnapshot;
import com.hieu.edurepo.repository.ApprovalHistoryRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.SubmitterRequestRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.AuditLogService;
import org.junit.jupiter.api.Test;
import org.springframework.ui.ExtendedModelMap;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminDashboardControllerTest {

    @Test
    void pendingDocumentDoesNotShowOneHundredPercentProcessed() {
        DocumentRepository documents = mock(DocumentRepository.class);
        when(documents.count()).thenReturn(295L);
        when(documents.countByStatus(DocumentStatus.DRAFT)).thenReturn(1L);
        when(documents.countByStatus(DocumentStatus.PUBLISHED)).thenReturn(293L);
        when(documents.countByStatus(DocumentStatus.SUBMITTED)).thenReturn(1L);
        when(documents.findDashboardAttentionDocuments(anyList(), any())).thenReturn(List.of());
        AdminDashboardController controller = new AdminDashboardController(documents,
                mock(ApprovalHistoryRepository.class), mock(UserRepository.class),
                mock(SubmitterRequestRepository.class), auditLogs());
        ExtendedModelMap model = new ExtendedModelMap();

        assertThat(controller.dashboard(model)).isEqualTo("admin/dashboard");
        assertThat(model.get("pendingCount")).isEqualTo(1L);
        assertThat(model.get("reviewRate")).isEqualTo(99L);
    }

    @Test
    void resubmittedAndUnderReviewDocumentsAreCountedInQueue() {
        DocumentRepository documents = mock(DocumentRepository.class);
        when(documents.count()).thenReturn(3L);
        when(documents.countByStatus(DocumentStatus.RESUBMITTED)).thenReturn(1L);
        when(documents.countByStatus(DocumentStatus.UNDER_REVIEW)).thenReturn(1L);
        when(documents.countByStatus(DocumentStatus.PUBLISHED)).thenReturn(1L);
        when(documents.findDashboardAttentionDocuments(anyList(), any())).thenReturn(List.of());
        AdminDashboardController controller = new AdminDashboardController(documents,
                mock(ApprovalHistoryRepository.class), mock(UserRepository.class),
                mock(SubmitterRequestRepository.class), auditLogs());
        ExtendedModelMap model = new ExtendedModelMap();

        controller.dashboard(model);
        assertThat(model.get("pendingCount")).isEqualTo(2L);
        assertThat(model.get("reviewRate")).isEqualTo(33L);
    }

    private static AuditLogService auditLogs() {
        AuditLogService auditLogs = mock(AuditLogService.class);
        when(auditLogs.dashboardSnapshot(any())).thenReturn(new AuditDashboardSnapshot(
                0, 0, 0, 0, 0, 0, null, null,
                List.of(), List.of(), List.of(), List.of()));
        return auditLogs;
    }
}
