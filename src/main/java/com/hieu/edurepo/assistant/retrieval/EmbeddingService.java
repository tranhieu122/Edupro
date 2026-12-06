package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/** Điều phối embedding. Mọi lỗi provider đều hạ cấp sang keyword, không làm hỏng index/chat. */
@Service
public class EmbeddingService {
    public record Outcome(Map<String,byte[]> vectors,String status,String model,String errorCode) {
        public static Outcome fallback(String code) {return new Outcome(Map.of(),"FALLBACK",null,code);}
    }
    private static final Logger log=LoggerFactory.getLogger(EmbeddingService.class);
    private final EmbeddingProvider provider;
    private final AssistantProperties properties;
    private final AssistantMonitoringService monitoring;
    private final Cache<QueryKey, float[]> queryCache;
    private final AtomicReference<String> runtimeMode=new AtomicReference<>("HYBRID");
    private static final String QUERY_PREPROCESSING_VERSION = "strip-v1";
    private record QueryKey(long owner, String authorities, String provider, String endpoint,
                            String model, int dimensions, String preprocessing, String textHash) {}

    public EmbeddingService(EmbeddingProvider provider,AssistantProperties properties) {
        this(provider,properties,AssistantMonitoringService.noop());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public EmbeddingService(EmbeddingProvider provider,AssistantProperties properties,
                            @org.springframework.beans.factory.annotation.Autowired(required = false) AssistantMonitoringService monitoring) {
        this.provider=provider;this.properties=properties;
        this.monitoring=monitoring!=null?monitoring:AssistantMonitoringService.noop();
        this.queryCache=Caffeine.newBuilder()
                .maximumSize(properties.getEmbeddingQueryCacheMaxEntries())
                .expireAfterWrite(Duration.ofMinutes(properties.getEmbeddingQueryCacheTtlMinutes()))
                .recordStats().build();
    }

    public String activeModel() {
        String id = provider.modelId();
        return (id != null && !id.isBlank()) ? id : properties.getEmbeddingModel();
    }

    public int activeDimensions() {
        int dim = provider.dimensions();
        return dim > 0 ? dim : properties.getEmbeddingDimensions();
    }

    public String activeProviderType() {
        return provider.providerType();
    }

    public Outcome documents(List<Chunk> chunks) {
        String model = activeModel();
        int dims = activeDimensions();
        if(chunks==null || chunks.isEmpty()) {
            monitoring.recordEmbedding(model,dims,0,0,0,"FAILED","NO_CHUNKS");
            return Outcome.fallback("NO_CHUNKS");
        }
        if(!provider.configured()) {
            runtimeMode.set("KEYWORD_FALLBACK");
            monitoring.recordEmbedding(model,dims,chunks.size(),0,chunks.size(),"KEYWORD_FALLBACK","EMBEDDING_NOT_CONFIGURED");
            return Outcome.fallback("EMBEDDING_NOT_CONFIGURED");
        }
        int validCount=0;
        int invalidCount=0;
        try {
            var inputs=chunks.stream().map(c->new EmbeddingProvider.Input(c.section(),c.content())).toList();
            var vectors=provider.embedDocuments(inputs);
            if(vectors==null || vectors.size()!=chunks.size()) {
                invalidCount=chunks.size();
                throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
            }
            var encoded=new LinkedHashMap<String,byte[]>();
            String firstError=null;
            for(int i=0;i<chunks.size();i++) {
                try {
                    validateVector(vectors.get(i),dims);
                    encoded.put(chunks.get(i).id(),encode(vectors.get(i)));
                    validCount++;
                } catch(EmbeddingProviderException validationError) {
                    invalidCount++;
                    if(firstError==null) firstError=validationError.code;
                }
            }
            if(invalidCount>0 || encoded.size()!=chunks.size()) {
                throw new EmbeddingProviderException(firstError!=null?firstError:"EMBEDDING_INVALID_RESPONSE");
            }
            runtimeMode.set("HYBRID");
            monitoring.recordEmbedding(model,dims,chunks.size(),validCount,0,"READY","NONE");
            return new Outcome(Map.copyOf(encoded),"READY",model,null);
        } catch(Exception e) {
            String code=code(e);runtimeMode.set("KEYWORD_FALLBACK");
            int failedVectors=invalidCount>0?invalidCount:Math.max(0,chunks.size()-validCount);
            monitoring.recordEmbedding(model,dims,chunks.size(),validCount,failedVectors,"KEYWORD_FALLBACK",code);
            log.warn("Assistant semantic indexing unavailable; fallback to keyword ({})",code);
            return Outcome.fallback(code);
        }
    }
    public record QueryOutcome(Optional<float[]> vector, String errorCode) {}

    public Optional<float[]> query(String text) { return queryWithOutcome(text).vector(); }

    /** Per-call diagnostic; never infer this request's failure from the shared runtimeMode field. */
    public QueryOutcome queryWithOutcome(String text) {
        String model = activeModel();
        int dims = activeDimensions();
        if(!provider.configured()) {
            runtimeMode.set("KEYWORD_FALLBACK");
            monitoring.recordEmbedding(model,dims,1,0,1,"KEYWORD_FALLBACK","EMBEDDING_NOT_CONFIGURED");
            return new QueryOutcome(Optional.empty(), "EMBEDDING_NOT_CONFIGURED");
        }
        try {
            float[] vector;
            QueryKey key = properties.isEmbeddingQueryCacheEnabled() ? queryKey(text) : null;
            if (key == null) {
                vector=provider.embedQuery(text);
                validateVector(vector,dims);
            } else {
                AtomicBoolean loaded = new AtomicBoolean();
                vector=queryCache.get(key, ignored -> {
                    loaded.set(true);
                    float[] generated=provider.embedQuery(text.strip());
                    validateVector(generated,dims);
                    return generated.clone();
                }).clone();
                monitoring.recordCacheAccess("embedding_query", !loaded.get());
            }
            runtimeMode.set("HYBRID");
            monitoring.recordEmbedding(model,dims,1,1,0,"READY","NONE");
            return new QueryOutcome(Optional.of(vector), null);
        } catch(Exception e) {
            String code=e instanceof com.hieu.edurepo.assistant.model.AssistantFailure failure ? failure.code : code(e);
            runtimeMode.set("KEYWORD_FALLBACK");
            monitoring.recordEmbedding(model,dims,1,0,1,"KEYWORD_FALLBACK",code);
            log.warn("Assistant semantic query unavailable; fallback to keyword ({})",code);
            return new QueryOutcome(Optional.empty(), code);
        }
    }
    public String mode() {
        if(!properties.isEmbeddingEnabled() || !"HYBRID".equalsIgnoreCase(properties.getRetrievalMode()) || !provider.configured())
            return "KEYWORD_FALLBACK";
        return runtimeMode.get();
    }
    public com.github.benmanes.caffeine.cache.stats.CacheStats queryCacheStats() {
        return queryCache.stats();
    }
    public long queryCacheSize() { queryCache.cleanUp(); return queryCache.estimatedSize(); }
    private QueryKey queryKey(String text) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof CustomUserPrincipal principal)
                || principal.getId() == null || text == null || text.isBlank()) return null;
        String authorities = authentication.getAuthorities().stream().map(a -> a.getAuthority())
                .sorted().reduce((left,right) -> left + "," + right).orElse("");
        String normalized = text.strip();
        try {
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8));
            return new QueryKey(principal.getId(), authorities, provider.providerType() + ":" + provider.getClass().getName(),
                    properties.getOpenAiBaseUrl(), activeModel(),
                    activeDimensions(), QUERY_PREPROCESSING_VERSION,
                    HexFormat.of().formatHex(digest));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
    public static byte[] encode(float[] vector) {
        validate(vector);var buffer=ByteBuffer.allocate(vector.length*Float.BYTES);
        for(float value:vector) buffer.putFloat(value);return buffer.array();
    }
    static float[] decode(byte[] bytes) {
        if(bytes==null || bytes.length==0 || bytes.length%Float.BYTES!=0) return new float[0];
        var buffer=ByteBuffer.wrap(bytes);float[] result=new float[bytes.length/Float.BYTES];
        for(int i=0;i<result.length;i++) result[i]=buffer.getFloat();return result;
    }
    static double cosine(float[] left,float[] right) {
        if(left.length==0 || left.length!=right.length) return -1;
        double dot=0,a=0,b=0;for(int i=0;i<left.length;i++){dot+=(double)left[i]*right[i];a+=(double)left[i]*left[i];b+=(double)right[i]*right[i];}
        return a==0 || b==0?-1:dot/(Math.sqrt(a)*Math.sqrt(b));
    }
    public static void validateVector(float[] vector,int dimensions) {
        if(dimensions<=0) throw new EmbeddingProviderException("EMBEDDING_DIMENSION_MISMATCH");
        validate(vector);
        if(vector.length!=dimensions) throw new EmbeddingProviderException("EMBEDDING_DIMENSION_MISMATCH");
    }
    public static void validateEncodedVector(byte[] bytes,int dimensions) {
        if(bytes==null || bytes.length==0) throw new EmbeddingProviderException("EMBEDDING_EMPTY_VECTOR");
        if(bytes.length%Float.BYTES!=0) throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
        validateVector(decode(bytes),dimensions);
    }
    private static void validate(float[] vector) {
        if(vector==null || vector.length==0) throw new EmbeddingProviderException("EMBEDDING_EMPTY_VECTOR");
        double norm=0;
        for(float value:vector) {
            if(!Float.isFinite(value)) throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
            norm+=(double)value*value;
        }
        if(norm==0 || !Double.isFinite(norm)) throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
    }
    private static String code(Exception e) {return e instanceof EmbeddingProviderException p?p.code:"EMBEDDING_UNAVAILABLE";}
}
