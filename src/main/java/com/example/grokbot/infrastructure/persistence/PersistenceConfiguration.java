package com.example.grokbot.infrastructure.persistence;

import com.example.grokbot.infrastructure.config.AutoBotProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;

/** Selects the document store adapter by configuration (memory for phase 1, mongo for phase 2+). */
@Configuration
public class PersistenceConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "grokbot.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public DocumentStore inMemoryDocumentStore() {
        return new InMemoryDocumentStore();
    }

    @Bean
    @ConditionalOnProperty(prefix = "grokbot.persistence", name = "mode", havingValue = "mongo")
    public DocumentStore mongoDocumentStore(ReactiveMongoTemplate mongoTemplate) {
        return new MongoDocumentStore(mongoTemplate);
    }
}
