package com.hieu.edurepo.assistant;

import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.*;
import org.springframework.stereotype.Service;
import static com.hieu.edurepo.assistant.AssistantData.*;

/** Điều phối embedding. Mọi lỗi provider đều hạ cấp sang keyword, không làm hỏng index/chat. */
@Service
public class EmbeddingService {
    public record Outcome(Map<String,byte[]> vectors,String status,String model,String errorCode) {
        static Outcome fallback(String code) {return new Outcome(Map.of(),"FALLBACK",null,code);}
    }
    private static final Logger log=LoggerFactory.getLogger(EmbeddingService.class);
    private final EmbeddingProvider provider;
    private final AssistantProperties properties;
    private final AtomicReference<String> runtimeMode=new AtomicReference<>("KEYWORD_FALLBACK");
    public EmbeddingService(EmbeddingProvider provider,AssistantProperties properties) {
        this.provider=provider;this.properties=properties;
    }
    public Outcome documents(List<Chunk> chunks) {
        if(!provider.configured()) return Outcome.fallback("EMBEDDING_NOT_CONFIGURED");
        try {
            var inputs=chunks.stream().map(c->new EmbeddingProvider.Input(c.section(),c.content())).toList();
            var vectors=provider.embedDocuments(inputs);
            if(vectors.size()!=chunks.size()) throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
            var encoded=new LinkedHashMap<String,byte[]>();
            for(int i=0;i<chunks.size();i++) encoded.put(chunks.get(i).id(),encode(vectors.get(i)));
            runtimeMode.set("HYBRID");
            return new Outcome(Map.copyOf(encoded),"READY",properties.getEmbeddingModel(),null);
        } catch(Exception e) {
            String code=code(e);runtimeMode.set("KEYWORD_FALLBACK");
            log.warn("Assistant semantic indexing unavailable; fallback to keyword ({})",code);
            return Outcome.fallback(code);
        }
    }
    public Optional<float[]> query(String text) {
        if(!provider.configured()) {runtimeMode.set("KEYWORD_FALLBACK");return Optional.empty();}
        try {
            float[] vector=provider.embedQuery(text);validate(vector);
            runtimeMode.set("HYBRID");return Optional.of(vector);
        } catch(Exception e) {
            String code=code(e);runtimeMode.set("KEYWORD_FALLBACK");
            log.warn("Assistant semantic query unavailable; fallback to keyword ({})",code);
            return Optional.empty();
        }
    }
    public String mode() {
        if(!properties.isEmbeddingEnabled() || !"HYBRID".equalsIgnoreCase(properties.getRetrievalMode()) || !provider.configured())
            return "KEYWORD_FALLBACK";
        return runtimeMode.get();
    }
    static byte[] encode(float[] vector) {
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
    private static void validate(float[] vector) {
        if(vector==null || vector.length==0) throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
        for(float value:vector) if(!Float.isFinite(value)) throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
    }
    private static String code(Exception e) {return e instanceof EmbeddingProviderException p?p.code:"EMBEDDING_UNAVAILABLE";}
}
