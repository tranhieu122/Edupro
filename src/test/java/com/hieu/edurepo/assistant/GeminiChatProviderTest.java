package com.hieu.edurepo.assistant;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class GeminiChatProviderTest {
    HttpServer server;
    AssistantProperties properties;
    AtomicInteger calls;
    String requestBody, keyHeader;
    @BeforeEach void setup() throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        properties=new AssistantProperties();properties.setProvider("gemini");properties.setApiKey("test-key-not-real");
        properties.setBaseUrl("http://127.0.0.1:"+server.getAddress().getPort());
        calls=new AtomicInteger();
    }
    @AfterEach void stop(){server.stop(0);}
    GeminiChatProvider provider(){return new GeminiChatProvider(properties,JsonMapper.builder().build());}
    void respond(int code,String body) {
        server.createContext("/",exchange->{
            calls.incrementAndGet();requestBody=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
            keyHeader=exchange.getRequestHeaders().getFirst("x-goog-api-key");
            byte[] bytes=body.getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(code,bytes.length);
            try(var stream=exchange.getResponseBody()){stream.write(bytes);}
        });server.start();
    }
    @Test void sendsContextWithSecretInHeaderAndParsesStructuredAnswer() {
        respond(200,"{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"{\\\"answer\\\":\\\"Đa hình [S1]\\\",\\\"status\\\":\\\"ANSWER\\\"}\"}]}}]}");
        var answer=provider().generate("Đa hình là gì?","Lượt trước","[S1] Nhiều cách triển khai.");
        assertEquals("ANSWER",answer.status());assertEquals("test-key-not-real",keyHeader);
        assertTrue(requestBody.contains("systemInstruction"));assertTrue(requestBody.contains("CONTEXT"));assertFalse(requestBody.contains("test-key-not-real"));
    }
    @Test void noKeyDoesNotCallNetwork() {
        respond(200,"{}");properties.setApiKey("");
        assertEquals("PROVIDER_NOT_CONFIGURED",assertThrows(AssistantFailure.class,()->provider().generate("q","","s")).code);assertEquals(0,calls.get());
    }
    @Test void permanentFailureIsNotRetried() {
        respond(400,"{\"error\":\"sensitive upstream details\"}");
        var error=assertThrows(AssistantFailure.class,()->provider().generate("q","","s"));
        assertEquals("PROVIDER_ERROR",error.code);assertEquals(1,calls.get());assertFalse(error.getMessage().contains("sensitive"));
    }
    @Test void transientFailureHasOnlyOneRetry() {
        respond(503,"{}");assertThrows(AssistantFailure.class,()->provider().generate("q","","s"));assertEquals(2,calls.get());
    }
    @Test void incompleteOutputIsRejected() {
        respond(200,"{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\"}]}");
        assertEquals("PROVIDER_INCOMPLETE",assertThrows(AssistantFailure.class,()->provider().generate("q","","s")).code);
    }
    @Test void timeoutHasBoundedDeadline() {
        properties.setTimeoutSeconds(1);
        server.createContext("/",exchange->{try{Thread.sleep(1600);}catch(InterruptedException e){Thread.currentThread().interrupt();}exchange.close();});server.start();
        long start=System.nanoTime();
        assertEquals("PROVIDER_TIMEOUT",assertThrows(AssistantFailure.class,()->provider().generate("q","","s")).code);
        assertTrue(System.nanoTime()-start<3_000_000_000L);
    }
    @Test void citationValidatorRejectsFabricatedAndMissingReferences() {
        var validator=new CitationValidationService();
        assertEquals("Đa hình [1]",validator.validate("Đa hình [S1]",1).answer());
        assertEquals("Đa hình [1] [2]",validator.validate("Đa hình [S1, S2]",2).answer());
        for(String invalid:new String[]{"Sai [S2]","Sai [S1, S2]","Không nguồn","Sai [999]","Link https://evil.test [S1]","Sai [S99999999999999999999]"})
            assertThrows(AssistantFailure.class,()->validator.validate(invalid,1));
    }
}
