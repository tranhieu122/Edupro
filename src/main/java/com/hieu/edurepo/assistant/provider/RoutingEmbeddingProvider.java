package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.python.PythonEmbeddingProvider;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProvider;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProviderException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Primary {@link EmbeddingProvider} router supporting clean switching between LOCAL and OPENAI
 * without ever mixing vectors across incompatible models and without calling OpenAI in LOCAL mode.
 */
@Primary
@Component
public class RoutingEmbeddingProvider implements EmbeddingProvider {

    private final LocalEmbeddingProvider localProvider;
    private final OpenAiEmbeddingProvider openAiProvider;
    private final AssistantProperties properties;
    private final AiProcessingPolicyService policyService;
    private final PythonEmbeddingProvider pythonProvider;
    private volatile OllamaEmbeddingProvider ollamaProvider;

    @Autowired(required = false)
    public void setOllamaProvider(@Qualifier("ollamaEmbeddingProvider") OllamaEmbeddingProvider ollamaProvider) {
        this.ollamaProvider = ollamaProvider;
    }

    /** Backward-compatible 4-arg constructor for unit tests without Python provider. */
    public RoutingEmbeddingProvider(
            @Qualifier("localEmbeddingProvider") LocalEmbeddingProvider localProvider,
            OpenAiEmbeddingProvider openAiProvider,
            AssistantProperties properties,
            AiProcessingPolicyService policyService
    ) {
        this(localProvider, openAiProvider, properties, policyService, null);
    }

    @Autowired
    public RoutingEmbeddingProvider(
            @Qualifier("localEmbeddingProvider") LocalEmbeddingProvider localProvider,
            OpenAiEmbeddingProvider openAiProvider,
            AssistantProperties properties,
            AiProcessingPolicyService policyService,
            @Autowired(required = false) @Qualifier("pythonEmbeddingProvider") PythonEmbeddingProvider pythonProvider
    ) {
        this.localProvider = localProvider;
        this.openAiProvider = openAiProvider;
        this.properties = properties;
        this.policyService = policyService;
        this.pythonProvider = pythonProvider;
    }

    public EmbeddingProvider activeDelegate() {
        if (LocalOnlyScope.active()) {
            if (pythonProvider != null && pythonProvider.configured()) return pythonProvider;
            return localProvider;
        }
        String mode = properties.getEmbeddingProviderMode();
        if ("OLLAMA".equalsIgnoreCase(mode) && ollamaProvider != null && ollamaProvider.configured()) {
            return ollamaProvider;
        }
        boolean strictLocal = policyService.isStrictLocal() || "LOCAL".equalsIgnoreCase(mode);
        if (strictLocal) {
            if (pythonProvider != null && pythonProvider.configured()) {
                return pythonProvider;
            }
            return localProvider;
        }
        if ("OPENAI".equalsIgnoreCase(mode)) {
            if (openAiProvider.configured() && !policyService.isOpenAiCircuitOpen()) {
                return openAiProvider;
            }
            if (pythonProvider != null && pythonProvider.configured()) {
                return pythonProvider;
            }
            return localProvider.configured() ? localProvider : openAiProvider;
        }
        // HYBRID (default): Python local first if enabled & healthy -> Java local -> OpenAI only if allowed
        if (pythonProvider != null && pythonProvider.configured()) {
            return pythonProvider;
        }
        if (localProvider.configured()) {
            return localProvider;
        }
        if (policyService.isOpenAiAllowed() && openAiProvider.configured() && !policyService.isOpenAiCircuitOpen()) {
            return openAiProvider;
        }
        return localProvider;
    }

    @Override
    public boolean configured() {
        return activeDelegate().configured();
    }

    @Override
    public String providerType() {
        return activeDelegate().providerType();
    }

    @Override
    public String modelId() {
        EmbeddingProvider delegate = activeDelegate();
        String id = delegate.modelId();
        return (id != null && !id.isBlank()) ? id : properties.getEmbeddingModel();
    }

    @Override
    public int dimensions() {
        EmbeddingProvider delegate = activeDelegate();
        int dim = delegate.dimensions();
        return dim > 0 ? dim : properties.getEmbeddingDimensions();
    }

    @Override
    public boolean healthy() {
        return activeDelegate().healthy();
    }

    @Override
    public List<float[]> embedDocuments(List<Input> inputs) {
        EmbeddingProvider delegate = activeDelegate();
        if (!delegate.configured()) {
            throw new EmbeddingProviderException("EMBEDDING_NOT_CONFIGURED");
        }
        return delegate.embedDocuments(inputs);
    }

    @Override
    public float[] embedQuery(String query) {
        EmbeddingProvider delegate = activeDelegate();
        if (!delegate.configured()) {
            throw new EmbeddingProviderException("EMBEDDING_NOT_CONFIGURED");
        }
        return delegate.embedQuery(query);
    }
}
