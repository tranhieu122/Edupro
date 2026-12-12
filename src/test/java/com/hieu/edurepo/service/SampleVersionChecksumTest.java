package com.hieu.edurepo.service;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentVersion;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.repository.DocumentVersionRepository;
import com.hieu.edurepo.service.impl.SampleDataServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.Clock;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class SampleVersionChecksumTest {
    @Test
    void sampleVersionUsesStoredFileChecksumAndFailsWhenFileCannotBeRead() throws Exception {
        var ctor = SampleDataServiceImpl.class.getConstructors()[0];
        Object[] args = new Object[ctor.getParameterCount()];
        var versions = mock(DocumentVersionRepository.class);
        for (int i = 0; i < args.length; i++) {
            var type = ctor.getParameterTypes()[i];
            if (type == String.class) args[i] = "Asia/Ho_Chi_Minh";
            else if (type == Clock.class) args[i] = Clock.systemUTC();
            else if (type == DocumentVersionRepository.class) args[i] = versions;
        }
        var service = (SampleDataServiceImpl) ctor.newInstance(args);
        var storage = mock(FileStorageService.class);
        ReflectionTestUtils.setField(service, "fileStorageService", storage);
        var doc = new Document();
        doc.setTitle("Sample title");
        doc.setFilePath("sample.pdf");
        when(storage.checksum("sample.pdf")).thenReturn("a".repeat(64));
        ReflectionTestUtils.invokeMethod(service, "saveVersion", doc, 1, true, "Sample", new User());
        verify(versions).save(argThat((DocumentVersion v) -> "a".repeat(64).equals(v.getChecksum())));
        clearInvocations(versions);
        when(storage.checksum("sample.pdf")).thenThrow(new IllegalStateException("Missing file"));
        assertThrows(IllegalStateException.class, () -> ReflectionTestUtils.invokeMethod(
                service, "saveVersion", doc, 2, true, "Sample", new User()));
        verifyNoInteractions(versions);
    }
}
