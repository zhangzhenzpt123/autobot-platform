package com.example.grokbot.common.util;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/** Shared, thread safe JSON helper for infrastructure code that has no injected mapper. */
public final class JsonUtils {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private JsonUtils() {
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }

    public static JsonNode tree(Object value) {
        return MAPPER.valueToTree(value);
    }

    /** Convert a value to a JSON object node (document store requires object documents). */
    public static com.fasterxml.jackson.databind.node.ObjectNode objectNode(Object value) {
        JsonNode node = MAPPER.valueToTree(value);
        if (node instanceof com.fasterxml.jackson.databind.node.ObjectNode objectNode) {
            return objectNode;
        }
        throw new IllegalArgumentException("Value is not a JSON object: " + (value == null ? "null" : value.getClass()));
    }

    public static String write(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to serialize value", e);
        }
    }

    public static <T> T convert(Object value, Class<T> type) {
        try {
            return MAPPER.convertValue(value, type);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to convert value to " + type.getSimpleName(), e);
        }
    }

    public static <T> T convert(Object value, TypeReference<T> type) {
        try {
            return MAPPER.convertValue(value, type);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to convert value", e);
        }
    }

    public static <T> T convert(Object value, JavaType type) {
        try {
            return MAPPER.convertValue(value, type);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to convert value", e);
        }
    }

    public static JsonNode read(String value) {
        try {
            return MAPPER.readTree(value);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to parse json", e);
        }
    }
}
