package com.hieu.edurepo.assistant;

import com.hieu.edurepo.service.FileStorageService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PrivateChatServiceTest {

    @TempDir Path tempDir;

    @Test
    void privateFileTokenIsOwnerScopedAndNeverCallsProviderForAnotherUser() throws Exception {
        Path text = tempDir.resolve("private.txt");
        Files.writeString(text, "Dependency Injection thuộc riêng nội dung tệp cá nhân của người dùng.");

        FileStorageService storage = mock(FileStorageService.class);
        ChatGenerationProvider provider = mock(ChatGenerationProvider.class);
        AssistantProperties properties = new AssistantProperties();
        when(storage.store(any())).thenReturn("stored-private.txt");
        when(storage.load("stored-private.txt")).thenReturn(new FileSystemResource(text));

        PrivateChatService service = new PrivateChatService(storage, properties, provider);
        var uploaded = service.upload(10L, new MockMultipartFile(
                "file", "private.txt", "text/plain", Files.readAllBytes(text)));

        AssistantFailure failure = assertThrows(AssistantFailure.class,
                () -> service.ask(20L, uploaded.token(),
                        new AssistantData.Ask("Tệp nói gì?", UUID.randomUUID().toString())));

        assertEquals(404, failure.status);
        assertEquals("PRIVATE_FILE_EXPIRED", failure.code);
        verifyNoInteractions(provider);
        verify(storage).delete("stored-private.txt");
    }
}
