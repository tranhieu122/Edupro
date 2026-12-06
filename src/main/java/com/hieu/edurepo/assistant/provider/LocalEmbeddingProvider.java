package com.hieu.edurepo.assistant.provider;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.hieu.edurepo.assistant.cache.LocalEmbeddingService;
import com.hieu.edurepo.assistant.cache.MultilingualLocalEmbeddingService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProvider;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Local-First Multilingual (VI + EN) Embedding Provider.
 * <ul>
 *   <li>Zero external API calls and zero API key dependency.</li>
 *   <li>CPU-native, bounded concurrency via {@link Semaphore}, Caffeine vector cache, and lazy warm-up.</li>
 *   <li>Never auto-downloads unapproved external models; verifies SHA-256 if an optional local model file is configured.</li>
 *   <li>Reports explicit model ID, version, dimension, license, and health status.</li>
 * </ul>
 */
@Component("localEmbeddingProvider")
public class LocalEmbeddingProvider implements EmbeddingProvider {

    private static final Logger log = LoggerFactory.getLogger(LocalEmbeddingProvider.class);
    public static final String MODEL_VERSION = "1.0.0";
    public static final String MODEL_LICENSE = "EduRepo Internal (Apache-2.0 compatible, zero external weights)";

    public record ModelHealth(
            boolean healthy,
            boolean warmedUp,
            String modelId,
            String modelVersion,
            int dimensions,
            String license,
            String checksumStatus,
            String lastError
    ) {}

    private final LocalEmbeddingService localEngine;
    private final AssistantProperties properties;
    private final AiProcessingPolicyService policyService;
    private final Semaphore slots;
    private final Cache<String, float[]> embeddingCache;
    private final AtomicBoolean warmedUp = new AtomicBoolean(false);
    private final AtomicBoolean healthyFlag = new AtomicBoolean(true);
    private final AtomicReference<String> lastError = new AtomicReference<>("NONE");
    private final AtomicReference<String> checksumStatus = new AtomicReference<>("BUILT_IN_VERIFIED");

    @Autowired
    public LocalEmbeddingProvider(
            LocalEmbeddingService localEngine,
            AssistantProperties properties,
            @Autowired(required = false) AiProcessingPolicyService policyService
    ) {
        this.localEngine = localEngine;
        this.properties = properties;
        this.policyService = policyService;
        this.slots = new Semaphore(Math.max(1, properties.getLocalEmbeddingMaxConcurrent()));
        this.embeddingCache = Caffeine.newBuilder()
                .maximumSize(Math.max(256, properties.getEmbeddingQueryCacheMaxEntries() * 2L))
                .expireAfterWrite(Duration.ofMinutes(Math.max(15, properties.getEmbeddingQueryCacheTtlMinutes())))
                .recordStats()
                .build();
        verifyOptionalModelArtifact();
        if (properties.isLocalEmbeddingWarmupEnabled() && properties.isLocalEmbeddingEnabled()) {
            warmUp();
        }
    }

    @Override
    public boolean configured() {
        return properties.isEnabled()
                && properties.isEmbeddingEnabled()
                && properties.isLocalEmbeddingEnabled()
                && healthyFlag.get();
    }

    @Override
    public String providerType() {
        return "LOCAL";
    }

    @Override
    public String modelId() {
        return localEngine != null ? localEngine.modelName() : MultilingualLocalEmbeddingService.MODEL_NAME;
    }

    @Override
    public int dimensions() {
        return localEngine != null ? localEngine.dimension() : MultilingualLocalEmbeddingService.DIMENSION;
    }

    @Override
    public boolean healthy() {
        return configured() && healthyFlag.get();
    }

    public ModelHealth health() {
        return new ModelHealth(
                healthy(),
                warmedUp.get(),
                modelId(),
                MODEL_VERSION,
                dimensions(),
                MODEL_LICENSE,
                checksumStatus.get(),
                lastError.get()
        );
    }

    /** Lazy / startup warm-up to verify deterministic vector output without reloading per request. */
    public void warmUp() {
        if (warmedUp.get()) return;
        try {
            float[] probe = localEngine.embed("EduRepo local multilingual embedding warmup kiểm tra tiếng Việt");
            if (probe == null || probe.length != dimensions()) {
                markUnhealthy("LOCAL_EMBEDDING_DIMENSION_MISMATCH");
                return;
            }
            warmedUp.set(true);
            healthyFlag.set(true);
            lastError.set("NONE");
        } catch (Exception ex) {
            markUnhealthy("LOCAL_EMBEDDING_WARMUP_FAILED");
            log.warn("LocalEmbeddingProvider warm-up failed: {}", ex.getMessage());
        }
    }

    @Override
    public List<float[]> embedDocuments(List<Input> inputs) {
        if (inputs == null || inputs.isEmpty()) return List.of();
        requireHealthy();
        if (!slots.tryAcquire()) {
            throw new EmbeddingProviderException("LOCAL_EMBEDDING_BUSY");
        }
        try {
            List<float[]> vectors = new ArrayList<>(inputs.size());
            for (Input input : inputs) {
                String text = formatDocumentInput(input);
                vectors.add(embedCached("passage: " + text));
            }
            if (policyService != null) {
                policyService.recordLocalEmbeddings(vectors.size());
            }
            return List.copyOf(vectors);
        } catch (EmbeddingProviderException ex) {
            throw ex;
        } catch (Exception ex) {
            markUnhealthy("LOCAL_EMBEDDING_FAILED");
            throw new EmbeddingProviderException("LOCAL_EMBEDDING_FAILED");
        } finally {
            slots.release();
        }
    }

    @Override
    public float[] embedQuery(String query) {
        requireHealthy();
        if (query == null || query.isBlank()) {
            throw new EmbeddingProviderException("EMBEDDING_INVALID_INPUT");
        }
        String trimmed = query.strip();
        if (trimmed.length() > properties.getEmbeddingMaxInputChars()) {
            trimmed = trimmed.substring(0, properties.getEmbeddingMaxInputChars());
        }
        if (!slots.tryAcquire()) {
            throw new EmbeddingProviderException("LOCAL_EMBEDDING_BUSY");
        }
        try {
            float[] vec = embedCached("query: " + trimmed);
            if (policyService != null) {
                policyService.recordLocalEmbeddings(1);
            }
            return vec;
        } catch (EmbeddingProviderException ex) {
            throw ex;
        } catch (Exception ex) {
            markUnhealthy("LOCAL_EMBEDDING_FAILED");
            throw new EmbeddingProviderException("LOCAL_EMBEDDING_FAILED");
        } finally {
            slots.release();
        }
    }

    public void markUnhealthy(String errorCode) {
        healthyFlag.set(false);
        lastError.set(errorCode != null ? errorCode : "LOCAL_EMBEDDING_ERROR");
        if (policyService != null) {
            policyService.recordProviderError("local-embedding", lastError.get());
        }
    }

    public void recover() {
        healthyFlag.set(true);
        lastError.set("NONE");
        warmedUp.set(false);
        warmUp();
    }

    private float[] embedCached(String prefixedText) {
        String key = sha256Hex(modelId() + "|" + prefixedText);
        float[] cached = embeddingCache.get(key, k -> {
            float[] raw = localEngine.embed(prefixedText);
            if (raw == null || raw.length != dimensions()) {
                throw new EmbeddingProviderException("EMBEDDING_DIMENSION_MISMATCH");
            }
            return ensureNonZeroNormalized(raw);
        });
        return cached.clone();
    }

    private String formatDocumentInput(Input input) {
        if (input == null || input.text() == null || input.text().isBlank()) {
            throw new EmbeddingProviderException("EMBEDDING_INVALID_INPUT");
        }
        String combined = (input.title() != null && !input.title().isBlank())
                ? input.title().strip() + "\n" + input.text().strip()
                : input.text().strip();
        if (combined.length() > properties.getEmbeddingMaxInputChars()) {
            return combined.substring(0, properties.getEmbeddingMaxInputChars());
        }
        return combined;
    }

    private void requireHealthy() {
        if (!configured()) {
            throw new EmbeddingProviderException("LOCAL_EMBEDDING_UNAVAILABLE");
        }
        if (!warmedUp.get()) {
            warmUp();
        }
    }

    /**
     * If an admin explicitly configured a local ONNX model artifact path + expected SHA-256,
     * verify its integrity without ever auto-downloading unapproved models.
     */
    private void verifyOptionalModelArtifact() {
        String onnxPath = properties.getLocalEmbeddingOnnxPath();
        if (onnxPath == null || onnxPath.isBlank()) {
            checksumStatus.set("BUILT_IN_VERIFIED");
            return;
        }
        Path path = Path.of(onnxPath);
        if (!Files.isRegularFile(path)) {
            checksumStatus.set("ARTIFACT_NOT_FOUND_USING_BUILTIN");
            log.warn("Configured local embedding artifact not found at {}; using built-in multilingual engine.", onnxPath);
            return;
        }
        String expected = properties.getLocalEmbeddingExpectedSha256();
        if (expected == null || expected.isBlank()) {
            checksumStatus.set("ARTIFACT_PRESENT_NO_CHECKSUM");
            return;
        }
        try (InputStream in = Files.newInputStream(path)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            String actual = HexFormat.of().formatHex(md.digest());
            if (actual.equalsIgnoreCase(expected.strip())) {
                checksumStatus.set("SHA256_VERIFIED");
            } else {
                checksumStatus.set("SHA256_MISMATCH_REJECTED");
                markUnhealthy("MODEL_CHECKSUM_MISMATCH");
                log.error("Local embedding artifact SHA-256 mismatch for {}; refusing unverified artifact.", onnxPath);
            }
        } catch (Exception ex) {
            checksumStatus.set("SHA256_CHECK_ERROR");
            log.warn("Could not verify local embedding artifact checksum: {}", ex.getMessage());
        }
    }

    private static float[] ensureNonZeroNormalized(float[] vec) {
        double normSq = 0.0;
        for (float v : vec) {
            if (!Float.isFinite(v)) {
                throw new EmbeddingProviderException("EMBEDDING_INVALID_RESPONSE");
            }
            normSq += (double) v * v;
        }
        if (normSq == 0.0) {
            // Deterministic fallback unit vector for pure punctuation/whitespace tokens
            float[] fallback = new float[vec.length];
            fallback[0] = 1.0f;
            return fallback;
        }
        float invNorm = (float) (1.0 / Math.sqrt(normSq));
        float[] out = new float[vec.length];
        for (int i = 0; i < vec.length; i++) {
            out[i] = vec[i] * invNorm;
        }
        return out;
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
