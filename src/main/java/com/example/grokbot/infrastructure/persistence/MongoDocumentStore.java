package com.example.grokbot.infrastructure.persistence;

import com.example.grokbot.common.util.JsonUtils;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.UpdateResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.Document;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.BasicQuery;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * MongoDB adapter of {@link DocumentStore}. Documents are stored as extended JSON documents
 * produced from the same Jackson mapping used by the in-memory adapter, so both adapters behave
 * identically for the operators the platform relies on.
 */
public class MongoDocumentStore implements DocumentStore {

    private final ReactiveMongoTemplate mongo;

    public MongoDocumentStore(ReactiveMongoTemplate mongo) {
        this.mongo = mongo;
    }

    @Override
    public <T> Mono<T> save(String collection, String id, T document) {
        ObjectNode node = JsonUtils.objectNode(document);
        node.put("_id", id);
        Document bson = Document.parse(JsonUtils.write(node));
        return mongo.save(bson, collection)
                .map(saved -> JsonUtils.convert(JsonUtils.read(saved.toJson()), (Class<T>) document.getClass()));
    }

    @Override
    public <T> Mono<Optional<T>> findById(String collection, String id, Class<T> type) {
        Query query = new Query(Criteria.where("_id").is(id));
        return mongo.findOne(query, Document.class, collection)
                .map(doc -> Optional.of(JsonUtils.convert(JsonUtils.read(doc.toJson()), type)))
                .defaultIfEmpty(Optional.empty());
    }

    @Override
    public <T> Flux<T> find(String collection, Map<String, Object> filter, Map<String, Object> sort,
            int limit, int offset, Class<T> type) {
        Document filterBson = filter == null || filter.isEmpty()
                ? new Document() : Document.parse(JsonUtils.write(filter));
        Query query = new BasicQuery(filterBson);
        if (sort != null) {
            for (Map.Entry<String, Object> entry : sort.entrySet()) {
                query.with(org.springframework.data.domain.Sort.by(
                        ((Number) entry.getValue()).intValue() < 0
                                ? org.springframework.data.domain.Sort.Direction.DESC
                                : org.springframework.data.domain.Sort.Direction.ASC,
                        entry.getKey()));
            }
        }
        if (limit > 0) {
            query.limit(limit);
        }
        if (offset > 0) {
            query.skip(offset);
        }
        return mongo.find(query, Document.class, collection)
                .map(doc -> JsonUtils.convert(JsonUtils.read(doc.toJson()), type));
    }

    @Override
    public Mono<Long> count(String collection, Map<String, Object> filter) {
        Document filterBson = filter == null || filter.isEmpty()
                ? new Document() : Document.parse(JsonUtils.write(filter));
        return mongo.count(new BasicQuery(filterBson), collection);
    }

    @Override
    public Mono<Boolean> updateFirst(String collection, Map<String, Object> filter, Map<String, Object> update) {
        Query query = new BasicQuery(Document.parse(JsonUtils.write(filter)));
        Update updateBson = Update.fromDocument(Document.parse(JsonUtils.write(update)));
        return mongo.updateFirst(query, updateBson, collection)
                .map(result -> result.getMatchedCount() > 0);
    }

    @Override
    public Mono<Long> updateMany(String collection, Map<String, Object> filter, Map<String, Object> update) {
        Query query = new BasicQuery(Document.parse(JsonUtils.write(filter)));
        Update updateBson = Update.fromDocument(Document.parse(JsonUtils.write(update)));
        return mongo.updateMulti(query, updateBson, collection).map(UpdateResult::getModifiedCount);
    }

    @Override
    public Mono<Long> delete(String collection, Map<String, Object> filter) {
        Query query = new BasicQuery(Document.parse(JsonUtils.write(filter)));
        return mongo.remove(query, collection).map(DeleteResult::getDeletedCount);
    }

    @Override
    public Mono<Boolean> exists(String collection, Map<String, Object> filter) {
        return count(collection, filter).map(count -> count > 0);
    }

    @Override
    public Mono<Long> nextSequence(String counter) {
        Query query = new Query(Criteria.where("_id").is(counter));
        Update update = new Update().inc("seq", 1L);
        return mongo.findAndModify(query, update,
                        org.springframework.data.mongodb.core.FindAndModifyOptions.options().upsert(true).returnNew(true),
                        Document.class, "counters")
                .map(doc -> doc.getLong("seq") == null ? 0L : doc.getLong("seq"));
    }
}
