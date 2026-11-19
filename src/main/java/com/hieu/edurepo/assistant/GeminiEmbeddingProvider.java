package com.hieu.edurepo.assistant;

import java.io.InputStream;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Gemini embedContent/batchEmbedContents adapter. Không log key, prompt hay vector. */
@Component
public class GeminiEmbeddingProvider implements EmbeddingProvider {
    private static final int MAX_RESPONSE_BYTES=8*1024*1024;
    private final AssistantProperties properties;
    private final ObjectMapper json;
    private volatile HttpClient client;
    private final Semaphore slots;

    public GeminiEmbeddingProvider(AssistantProperties properties,ObjectMapper json) {
        this.properties=properties;this.json=json;
        this.slots=new Semaphore(Math.max(1,properties.getMaxConcurrent()));
    }
    @Override public boolean configured() {
        return properties.isEmbeddingEnabled() && "HYBRID".equalsIgnoreCase(properties.getRetrievalMode())
            && !properties.getApiKey().isBlank() && validConfiguration();
    }
    @Override public List<float[]> embedDocuments(List<Input> inputs) {
        if(inputs.isEmpty()) return List.of();
        requireConfigured();
        var result=new ArrayList<float[]>(inputs.size());
        int batch=Math.max(1,Math.min(32,properties.getEmbeddingBatchSize()));
        for(int start=0;start<inputs.size();start+=batch) {
            var requests=new ArrayList<Map<String,Object>>();
            for(Input input:inputs.subList(start,Math.min(inputs.size(),start+batch))) {
                requests.add(request(input.text(),"RETRIEVAL_DOCUMENT",input.title()));
            }
            var root=post("batchEmbedContents",Map.of("requests",requests));
            for(var embedding:root.path("embeddings")) result.add(vector(embedding.path("values")));
        }
        if(result.size()!=inputs.size()) throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
        return List.copyOf(result);
    }
    @Override public float[] embedQuery(String query) {
        requireConfigured();
        return vector(post("embedContent",request(query,"RETRIEVAL_QUERY",null)).path("embedding").path("values"));
    }
    private Map<String,Object> request(String text,String task,String title) {
        var request=new LinkedHashMap<String,Object>();
        request.put("model","models/"+properties.getEmbeddingModel());
        request.put("content",Map.of("parts",List.of(Map.of("text",text))));
        request.put("taskType",task);
        request.put("outputDimensionality",properties.getEmbeddingDimensions());
        if(title!=null && !title.isBlank()) request.put("title",title.substring(0,Math.min(200,title.length())));
        return request;
    }
    private tools.jackson.databind.JsonNode post(String action,Object body) {
        if(!slots.tryAcquire()) throw new EmbeddingProviderException("EMBEDDING_BUSY");
        try {
            String endpoint=properties.getBaseUrl().replaceAll("/+$","")+"/v1beta/models/"
                +properties.getEmbeddingModel()+":"+action;
            var request=HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofSeconds(Math.max(1,properties.getTimeoutSeconds())))
                .header("Content-Type","application/json").header("x-goog-api-key",properties.getApiKey())
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            var response=client().send(request,HttpResponse.BodyHandlers.ofInputStream());
            try(InputStream stream=response.body()) {
                byte[] bytes=stream.readNBytes(MAX_RESPONSE_BYTES+1);
                if(bytes.length>MAX_RESPONSE_BYTES) throw new EmbeddingProviderException("EMBEDDING_RESPONSE_TOO_LARGE");
                if(response.statusCode()!=200) throw new EmbeddingProviderException(
                    response.statusCode()==429?"EMBEDDING_QUOTA":"EMBEDDING_PROVIDER_ERROR");
                return json.readTree(bytes);
            }
        } catch(EmbeddingProviderException e) {throw e;}
        catch(InterruptedException e) {Thread.currentThread().interrupt();throw new EmbeddingProviderException("EMBEDDING_INTERRUPTED");}
        catch(Exception e) {throw new EmbeddingProviderException("EMBEDDING_UNAVAILABLE");}
        finally {slots.release();}
    }
    private HttpClient client() {
        HttpClient current=client;
        if(current!=null) return current;
        synchronized(this) {
            if(client==null) {
                client=HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
            }
            return client;
        }
    }
    private float[] vector(tools.jackson.databind.JsonNode values) {
        int expected=properties.getEmbeddingDimensions();
        if(!values.isArray() || values.size()!=expected) throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
        float[] vector=new float[expected];double norm=0;
        for(int i=0;i<expected;i++) {vector[i]=(float)values.get(i).asDouble();norm+=(double)vector[i]*vector[i];}
        if(norm==0 || !Double.isFinite(norm)) throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
        float divisor=(float)Math.sqrt(norm);for(int i=0;i<vector.length;i++) vector[i]/=divisor;
        return vector;
    }
    private boolean validConfiguration() {
        try {
            URI base=URI.create(properties.getBaseUrl());
            boolean local=Set.of("localhost","127.0.0.1","[::1]").contains(base.getHost());
            return ("https".equals(base.getScheme()) || local) && base.getUserInfo()==null && base.getQuery()==null
                && base.getFragment()==null && properties.getEmbeddingModel().matches("[A-Za-z0-9._-]{1,100}")
                && properties.getEmbeddingDimensions()>=128 && properties.getEmbeddingDimensions()<=3072;
        } catch(Exception e) {return false;}
    }
    private void requireConfigured() {if(!configured()) throw new EmbeddingProviderException("EMBEDDING_NOT_CONFIGURED");}
}

final class EmbeddingProviderException extends RuntimeException {
    final String code;
    EmbeddingProviderException(String code) {super(code);this.code=code;}
}
