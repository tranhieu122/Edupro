package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CorrectedMemoryContextTest {
    @Test void editedAndDeletedValuesCannotReturnFromHistoricalTextOrSummary() {
        var items = mock(UserMemoryItemRepository.class);
        var settings = mock(UserMemorySettingsRepository.class);
        var summaries = mock(MemorySummaryRepository.class);
        var indexes = mock(AiMemoryIndexRepository.class);
        var service = new MemoryConsolidationService(settings,items,summaries,indexes,new QuestionNormalizer(),mock(HybridMemoryRetrievalEngine.class));
        List<UserMemoryItemEntity> db = new ArrayList<>();
        var item = new UserMemoryItemEntity();
        item.setUserId(7L); item.setId(71L); item.setContent("QA_VERIFY_BLUE"); db.add(item);
        when(items.findByIdAndUserId(71L,7L)).thenReturn(Optional.of(item));
        when(items.findByUserIdAndStatusOrderByUpdatedAtDesc(anyLong(),anyString())).thenAnswer(i -> db.stream()
                .filter(m -> Objects.equals(m.getUserId(),i.getArgument(0)) && Objects.equals(m.getStatus(),i.getArgument(1))).toList());
        when(items.save(any())).thenAnswer(i -> { UserMemoryItemEntity m=i.getArgument(0); if(!db.contains(m))db.add(m);return m; });
        String transcript = "Thông tin được xác nhận trước đó: QA_VERIFY_BLUE";
        service.editUserMemory(7,71,"QA_VERIFY_GREEN",null);
        assertEquals("QA_VERIFY_GREEN",item.getContent());
        assertEquals("",service.filterHistoricalContext(7,transcript));
        assertEquals(transcript,service.filterHistoricalContext(8,transcript));
        assertEquals("QA_VERIFY_GREEN",service.filterHistoricalContext(7,"QA_VERIFY_GREEN"));
        service.deleteUserMemoryItem(7,71);
        assertEquals("",service.filterHistoricalContext(7,"Tóm tắt: QA_VERIFY_GREEN"));
        assertEquals("Thông tin được xác nhận trước đó: QA_VERIFY_BLUE",transcript,"Transcript itself is retained");
        assertFalse(service.deleteUserMemoryItem(8,71));
    }
}
