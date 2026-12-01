package com.example.grokbot.memory.embedding;

import com.example.grokbot.common.util.JsonUtils;
import com.example.grokbot.memory.config.MemoryProperties;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Milvus REST adapter (config gated through {@code grokbot.memory.vector.provider=milvus}).
 *
 * <p>Documented data model: one collection (default {@code bot_memory_vectors}) with fields
 * {@code id} (VARCHAR primary key = memory id), {@code vector} (FLOAT_VECTOR with the embedding
 * dimension) and {@code metadata} (JSON object holding userId, botId, projectId, conversationId,
 * taskId, type and layer). Filters are equality expressions on scalar metadata keys, e.g.
 * {@code metadata["userId"] == "u1"}.</p>
 *
 * <p>Graceful failure: the in-memory document store remains the source of truth, so vector index
 * failures are logged and fail open (upsert becomes a no-op, search returns no matches) instead of
 * breaking recall/remember. All HTTP work runs on the bounded elastic scheduler.</p>
 */
public final class MilvusVectorStore implements VectorStore {

    private static final Logger log = LoggerFactory.getLogger(MilvusVectorStore.class);
    private static final String COLLECTIONS_CREATE = "/v2/vectordb/collections/create";
    private static final String ENTITIES_UPSERT = "/v2/vectordb/entities/upsert";
    private static final String ENTITIES_SEARCH = "/v2/vectordb/entities/search";
    private static final String ENTITIES_DELETE = "/v2/vectordb/entities/delete";
    private static final String ENTITIES_QUERY = "/v2/vectordb/entities/query";

    private final MemoryProperties.Milvus config;
    private final int dimensions;
    private final HttpClient http;
    private volatile boolean collectionReady;

    public MilvusVectorStore(MemoryProperties.Milvus config, int dimensions) {
        this.config = config == null ? new MemoryProperties.Milvus() : config;
        this.dimensions = dimensions <= 0 ? HashingEmbeddingModel.DEFAULT_DIMENSIONS : dimensions;
        this.http = HttpClient.newBuilder().connectTimeout(this.config.getTimeout()).build();
    }

    @Override
    public Mono<Void> upsert(VectorRecord record) {
        return Mono.fromCallable(() -> {
            ensureCollection();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", record.id());
            row.put("vector", toList(record.vector()));
            row.put("metadata", record.metadata());
            post(ENTITIES_UPSERT, Map.of("collectionName", config.getCollection(), "data", List.of(row)));
            return true;
        }).subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(error -> failOpen("upsert", error, Mono.empty()))
                .then();
    }

    @Override
    public Flux<VectorMatch> search(float[] query, int topK, Map<String, Object> filter) {
        if (query == null || query.length == 0) {
            return Flux.empty();
        }
        return Mono.fromCallable(() -> {
            ensureCollection();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("collectionName", config.getCollection());
            body.put("data", List.of(toList(query)));
            body.put("annsField", "vector");
            body.put("limit", topK <= 0 ? 10 : topK);
            body.put("outputFields", List.of("id", "metadata"));
            String filterExpression = filterExpression(filter);
            if (filterExpression != null) {
                body.put("filter", filterExpression);
            }
            JsonNode response = post(ENTITIES_SEARCH, body);
            List<VectorMatch> matches = new ArrayList<>();
            for (JsonNode node : response.path("data")) {
                matches.add(new VectorMatch(node.path("id").asText(), node.path("distance").asDouble(),
                        JsonUtils.convert(node.path("metadata"), Map.class)));
            }
            return matches;
        }).subscribeOn(Schedulers.boundedElastic())
                .flatMapMany(Flux::fromIterable)
                .onErrorResume(error -> {
                    log.warn("Milvus vector store search failed (fail-open={}): {}",
                            config.isFailOpen(), error.toString());
                    return config.isFailOpen() ? Flux.empty() : Flux.error(error);
                });
    }

    @Override
    public Mono<Void> deleteByFilter(Map<String, Object> filter) {
        return Mono.fromCallable(() -> {
            ensureCollection();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("collectionName", config.getCollection());
            body.put("filter", filterExpression(filter) == null ? "id != ''" : filterExpression(filter));
            post(ENTITIES_DELETE, body);
            return true;
        }).subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(error -> failOpen("delete", error, Mono.empty()))
                .then();
    }

    @Override
    public Mono<Long> count() {
        return Mono.fromCallable(() -> {
            ensureCollection();
            Map<String, Object> body = Map.of(
                    "collectionName", config.getCollection(),
                    "filter", "id != ''",
                    "outputFields", List.of("count(*)"));
            JsonNode response = post(ENTITIES_QUERY, body);
            JsonNode data = response.path("data");
            if (data.isArray() && !data.isEmpty()) {
                return data.get(0).path("count(*)").asLong(data.get(0).path("count").asLong(0));
            }
            return 0L;
        }).subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(error -> failOpen("count", error, Mono.just(0L)));
    }

    private void ensureCollection() throws IOException, InterruptedException {
        if (collectionReady) {
            return;
        }
        synchronized (this) {
            if (collectionReady) {
                return;
            }
            try {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("collectionName", config.getCollection());
                body.put("dimension", dimensions);
                body.put("metricType", config.getMetricType());
                body.put("primaryFieldName", "id");
                body.put("vectorFieldName", "vector");
                post(COLLECTIONS_CREATE, body);
            } catch (IOException alreadyExists) {
                if (!String.valueOf(alreadyExists.getMessage()).contains("already")) {
                    throw alreadyExists;
                }
            }
            collectionReady = true;
        }
    }

    private JsonNode post(String path, Map<String, Object> body) throws IOException, InterruptedException {
        String endpoint = config.getEndpoint() == null ? "http://localhost:19530" : config.getEndpoint();
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(stripTrailingSlash(endpoint) + path))
                .timeout(config.getTimeout())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.write(body)));
        if (config.getToken() != null && !config.getToken().isBlank()) {
            builder.header("Authorization", "Bearer " + config.getToken());
        }
        HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode node = response.body() == null || response.body().isBlank()
                ? JsonUtils.read("{}") : JsonUtils.read(response.body());
        int code = node.path("code").asInt(0);
        if (response.statusCode() >= 400 || code != 0) {
            throw new IOException("Milvus REST " + path + " failed with HTTP " + response.statusCode()
                    + ": " + JsonUtils.write(node));
        }
        return node;
    }

    private <T> Mono<T> failOpen(String operation, Throwable error, Mono<T> fallback) {
        log.warn("Milvus vector store {} failed (fail-open={}): {}", operation, config.isFailOpen(),
                error.toString());
        return config.isFailOpen() ? fallback : Mono.error(error);
    }

    private String filterExpression(Map<String, Object> filter) {
        if (filter == null || filter.isEmpty()) {
            return null;
        }
        List<String> clauses = new ArrayList<>();
        for (Map.Entry<String, Object> entry : filter.entrySet()) {
            Object value = entry.getValue();
            if (value == null) {
                continue;
            }
            clauses.add("metadata[\"" + entry.getKey() + "\"] == " + literal(value));
        }
        return clauses.isEmpty() ? null : String.join(" and ", clauses);
    }

    private static String literal(Object value) {
        if (value instanceof Number || value instanceof Boolean) {
            return String.valueOf(value);
        }
        return "\"" + String.valueOf(value).replace("\"", "\\\"") + "\"";
    }

    private static List<Float> toList(float[] vector) {
        List<Float> values = new ArrayList<>(vector.length);
        for (float value : vector) {
            values.add(value);
        }
        return values;
    }

    private static String stripTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
