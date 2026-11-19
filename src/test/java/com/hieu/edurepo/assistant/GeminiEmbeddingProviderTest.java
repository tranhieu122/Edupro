package com.hieu.edurepo.assistant;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class GeminiEmbeddingProviderTest {
    HttpServer server;AssistantProperties properties;String body,key;
    @BeforeEach void setup() throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        properties=new AssistantProperties();properties.setApiKey("embedding-test-key");properties.setEmbeddingDimensions(128);
        properties.setBaseUrl("http://127.0.0.1:"+server.getAddress().getPort());
    }
    @AfterEach void stop(){server.stop(0);}
    GeminiEmbeddingProvider provider(){return new GeminiEmbeddingProvider(properties,JsonMapper.builder().build());}
    String vector(int position,float value) {
        var values=new ArrayList<Float>();for(int i=0;i<128;i++) values.add(i==position?value:0f);
        return values.toString();
    }
    void respond(String single,String batch) {
        server.createContext("/",exchange->{
            body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
            key=exchange.getRequestHeaders().getFirst("x-goog-api-key");
            byte[] bytes=(exchange.getRequestURI().toString().contains("batchEmbedContents")?batch:single).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,bytes.length);try(var out=exchange.getResponseBody()){out.write(bytes);}
        });server.start();
    }
    @Test void queryUsesRetrievalTaskAndNormalizesVector() {
        respond("{\"embedding\":{\"values\":"+vector(1,4)+"}}","{}");
        float[] vector=provider().embedQuery("giao tiếp nghề nghiệp");
        assertEquals(128,vector.length);assertEquals(1f,vector[1],0.0001f);
        assertTrue(body.contains("RETRIEVAL_QUERY"));assertFalse(body.contains("embedding-test-key"));assertEquals("embedding-test-key",key);
    }
    @Test void documentBatchPreservesOrderAndUsesDocumentTask() {
        respond("{}","{\"embeddings\":[{\"values\":"+vector(0,1)+"},{\"values\":"+vector(1,2)+"}]}");
        var vectors=provider().embedDocuments(List.of(new EmbeddingProvider.Input("A","alpha"),new EmbeddingProvider.Input("B","beta")));
        assertEquals(2,vectors.size());assertEquals(1f,vectors.get(1)[1],0.0001f);
        assertTrue(body.contains("RETRIEVAL_DOCUMENT"));assertTrue(body.contains("outputDimensionality"));
    }
    @Test void missingConfigurationReportsFallbackSafeCode() {
        properties.setApiKey("");
        assertFalse(provider().configured());
        assertEquals("EMBEDDING_NOT_CONFIGURED",assertThrows(EmbeddingProviderException.class,()->provider().embedQuery("q")).code);
    }
}
