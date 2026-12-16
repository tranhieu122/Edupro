package com.hieu.edurepo.assistant.collaboration;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.provider.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LocalOnlyScopeTest {
    @Test void explicitOpenAiConfigurationCannotLeakIntoCollaboration() {
        var local=mock(LocalEmbeddingProvider.class);var remote=mock(OpenAiEmbeddingProvider.class);
        var config=mock(AssistantProperties.class);var policy=mock(AiProcessingPolicyService.class);
        when(config.getEmbeddingProviderMode()).thenReturn("OPENAI");when(remote.configured()).thenReturn(true);
        var router=new RoutingEmbeddingProvider(local,remote,config,policy);
        assertSame(remote,router.activeDelegate());
        try(var scope=LocalOnlyScope.open()) {
            assertSame(local,router.activeDelegate());
            try(var nested=LocalOnlyScope.open()) {assertSame(local,router.activeDelegate());}
            assertTrue(LocalOnlyScope.active());
        }
        assertFalse(LocalOnlyScope.active());assertSame(remote,router.activeDelegate());
        verify(remote,never()).embedQuery(anyString());
    }
    @Test void scopeIsClearedAfterExceptions() {
        assertThrows(IllegalStateException.class,()->{try(var ignored=LocalOnlyScope.open()){throw new IllegalStateException("test");}});
        assertFalse(LocalOnlyScope.active());
    }
    @Test void remotePythonRerankingOrEmbeddingIsBlockedBeforeAnyHttpAttempt() {
        var config=new com.hieu.edurepo.assistant.python.PythonAiProperties();config.setEnabled(true);config.setBaseUrl("https://example.test");
        var client=new com.hieu.edurepo.assistant.python.PythonAiClient(config,new tools.jackson.databind.ObjectMapper());
        try(var scope=LocalOnlyScope.open()) {
            var error=assertThrows(com.hieu.edurepo.assistant.python.PythonAiClient.PythonAiException.class,()->client.post("/v1/embedding",java.util.Map.of("text","public fixture"),1000));
            assertEquals("LOCAL_ONLY_ENDPOINT_REQUIRED",error.code);assertEquals(0,client.totalCalls());
        }
    }
    @Test void loopbackWithEmbeddedCredentialsIsRejected() {
        var config=new com.hieu.edurepo.assistant.python.PythonAiProperties();config.setEnabled(true);config.setBaseUrl("http://user@127.0.0.1:8001");
        var client=new com.hieu.edurepo.assistant.python.PythonAiClient(config,new tools.jackson.databind.ObjectMapper());
        try(var scope=LocalOnlyScope.open()) {assertThrows(com.hieu.edurepo.assistant.python.PythonAiClient.PythonAiException.class,()->client.post("/v1/rerank",java.util.Map.of(),1000));assertEquals(0,client.totalCalls());}
    }
    @Test void loopbackPythonServiceRemainsUsableInLocalScope() throws Exception {
        var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/v1/embedding",exchange->{var bytes="{\"ok\":true}".getBytes(java.nio.charset.StandardCharsets.UTF_8);exchange.sendResponseHeaders(200,bytes.length);try(var out=exchange.getResponseBody()){out.write(bytes);}});server.start();
        try {
            var config=new com.hieu.edurepo.assistant.python.PythonAiProperties();config.setEnabled(true);config.setBaseUrl("http://127.0.0.1:"+server.getAddress().getPort());
            var client=new com.hieu.edurepo.assistant.python.PythonAiClient(config,new tools.jackson.databind.ObjectMapper());
            try(var scope=LocalOnlyScope.open()){assertTrue(client.post("/v1/embedding",java.util.Map.of(),1000).path("ok").asBoolean());}
        } finally {server.stop(0);}
    }
}
