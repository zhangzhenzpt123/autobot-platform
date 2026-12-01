package com.example.grokbot.memory.config;

import com.example.grokbot.memory.embedding.EmbeddingModel;
import com.example.grokbot.memory.embedding.HashingEmbeddingModel;
import com.example.grokbot.memory.embedding.InMemoryVectorStore;
import com.example.grokbot.memory.embedding.MilvusVectorStore;
import com.example.grokbot.memory.embedding.SpringAiEmbeddingAdapter;
import com.example.grokbot.memory.embedding.VectorStore;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import com.example.grokbot.memory.working.DocumentWorkingMemoryStore;
import com.example.grokbot.memory.working.InMemoryWorkingMemoryStore;
import com.example.grokbot.memory.working.WorkingMemoryStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the memory engine adapters by configuration. Defaults are fully offline: deterministic
 * hashing embeddings, an in-memory cosine index and in-memory L1 working memory. The Spring AI and
 * Milvus adapters are only selected through explicit configuration; every bean can be overridden
 * by another module/test through {@code @ConditionalOnMissingBean}.
 */
@Configuration
public class MemoryConfiguration {

    private static final Logger log = LoggerFactory.getLogger(MemoryConfiguration.class);

    @Bean
    @ConditionalOnMissingBean(EmbeddingModel.class)
    public EmbeddingModel memoryEmbeddingModel(
            ObjectProvider<org.springframework.ai.embedding.EmbeddingModel> springAiEmbeddingModels,
            MemoryProperties properties) {
        String provider = properties.getEmbedding().getProvider();
        boolean auto = provider == null || provider.isBlank() || "auto".equalsIgnoreCase(provider);
        boolean springAiRequested = "spring-ai".equalsIgnoreCase(provider);
        if (auto || springAiRequested) {
            boolean available = springAiEmbeddingModels.getIfAvailable() != null;
            if (available) {
                log.info("Memory embedding adapter: spring-ai provider (multilingual semantic vectors)");
                return new SpringAiEmbeddingAdapter(springAiEmbeddingModels, properties.getEmbedding());
            }
            if (springAiRequested) {
                log.warn("grokbot.memory.embedding.provider=spring-ai but no Spring AI EmbeddingModel bean "
                        + "is available; falling back to deterministic hashing embeddings");
            } else {
                log.info("Memory embedding adapter: hashing fallback (no Spring AI EmbeddingModel bean)");
            }
        }
        return new HashingEmbeddingModel(properties.getEmbedding().getDimensions());
    }

    @Bean
    @ConditionalOnMissingBean(VectorStore.class)
    public VectorStore memoryVectorStore(MemoryProperties properties) {
        MemoryProperties.Vector vector = properties.getVector();
        if ("milvus".equalsIgnoreCase(vector.getProvider())) {
            log.info("Memory vector store: Milvus REST adapter at {}", vector.getMilvus().getEndpoint());
            return new MilvusVectorStore(vector.getMilvus(), properties.getEmbedding().getDimensions());
        }
        return new InMemoryVectorStore();
    }

    @Bean
    @ConditionalOnMissingBean(WorkingMemoryStore.class)
    public WorkingMemoryStore workingMemoryStore(MemoryProperties properties,
            ObjectProvider<DocumentStore> documents,
            ObjectProvider<AutoBotProperties> autoBotProperties) {
        MemoryProperties.Working working = properties.getWorking();
        String provider = working.getProvider() == null ? "auto" : working.getProvider();
        boolean documentBacked = "document".equalsIgnoreCase(provider);
        if ("auto".equalsIgnoreCase(provider)) {
            AutoBotProperties root = autoBotProperties.getIfAvailable();
            documentBacked = root != null
                    && "mongo".equalsIgnoreCase(root.getPersistence().getMode());
        }
        DocumentStore store = documents.getIfAvailable();
        if (documentBacked && store != null) {
            log.info("L1 working memory: document store (persistent/shared)");
            return new DocumentWorkingMemoryStore(store, working.getMaxItems(), working.getTtl());
        }
        return new InMemoryWorkingMemoryStore(working.getMaxItems(), working.getTtl());
    }
}
