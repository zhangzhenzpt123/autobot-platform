package com.example.grokbot.infrastructure.persistence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Shared filter matching / update application for both document store adapters. Keeping it here
 * means the in-memory adapter behaves like MongoDB for the operator subset the platform uses.
 */
public final class QuerySupport {

    private QuerySupport() {
    }

    public static boolean matches(ObjectNode document, Map<String, Object> filter) {
        if (filter == null || filter.isEmpty()) {
            return true;
        }
        for (Map.Entry<String, Object> entry : filter.entrySet()) {
            String key = entry.getKey();
            Object condition = entry.getValue();
            if ("$and".equals(key)) {
                for (Object clause : asList(condition)) {
                    if (!matches(document, asMap(clause))) {
                        return false;
                    }
                }
                continue;
            }
            if ("$or".equals(key)) {
                boolean any = false;
                for (Object clause : asList(condition)) {
                    if (matches(document, asMap(clause))) {
                        any = true;
                        break;
                    }
                }
                if (!any) {
                    return false;
                }
                continue;
            }
            JsonNode value = readPath(document, key);
            if (!matchValue(value, condition)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchValue(JsonNode value, Object condition) {
        if (!(condition instanceof Map<?, ?> operatorMap)) {
            return equalsValue(value, condition);
        }
        if (operatorMap.containsKey("$in") || operatorMap.containsKey("$nin")) {
            List<?> candidates = asList(operatorMap.containsKey("$in")
                    ? operatorMap.get("$in") : operatorMap.get("$nin"));
            boolean found = candidates.stream().anyMatch(c -> equalsValue(value, c));
            return operatorMap.containsKey("$in") == found;
        }
        for (Map.Entry<?, ?> op : operatorMap.entrySet()) {
            String operator = String.valueOf(op.getKey());
            Object operand = op.getValue();
            switch (operator) {
                case "$eq" -> {
                    if (!equalsValue(value, operand)) {
                        return false;
                    }
                }
                case "$ne" -> {
                    if (equalsValue(value, operand)) {
                        return false;
                    }
                }
                case "$gt" -> {
                    if (compare(value, operand) <= 0) {
                        return false;
                    }
                }
                case "$gte" -> {
                    if (compare(value, operand) < 0) {
                        return false;
                    }
                }
                case "$lt" -> {
                    if (compare(value, operand) >= 0) {
                        return false;
                    }
                }
                case "$lte" -> {
                    if (compare(value, operand) > 0) {
                        return false;
                    }
                }
                case "$exists" -> {
                    boolean exists = value != null && !value.isNull();
                    if (exists != Boolean.TRUE.equals(operand)) {
                        return false;
                    }
                }
                case "$regex" -> {
                    if (value == null || value.isNull()
                            || !Pattern.compile(String.valueOf(operand)).matcher(value.asText()).find()) {
                        return false;
                    }
                }
                case "$all" -> {
                    for (Object candidate : asList(operand)) {
                        if (value == null || !value.isArray()
                                || !containsValue(value, candidate)) {
                            return false;
                        }
                    }
                }
                case "$size" -> {
                    if (value == null || !value.isArray()
                            || value.size() != ((Number) operand).intValue()) {
                        return false;
                    }
                }
                default -> throw new IllegalArgumentException("Unsupported query operator: " + operator);
            }
        }
        return true;
    }

    private static boolean containsValue(JsonNode array, Object candidate) {
        for (JsonNode node : array) {
            if (equalsValue(node, candidate)) {
                return true;
            }
        }
        return false;
    }

    private static boolean equalsValue(JsonNode value, Object expected) {
        if (expected == null) {
            return value == null || value.isNull();
        }
        if (value == null || value.isNull()) {
            return false;
        }
        if (expected instanceof Number number) {
            return value.isNumber() && value.asDouble() == number.doubleValue();
        }
        if (expected instanceof Boolean bool) {
            return value.isBoolean() && value.asBoolean() == bool;
        }
        if (expected instanceof List<?> list) {
            if (!value.isArray()) {
                return false;
            }
            if (value.size() != list.size()) {
                return false;
            }
            for (int i = 0; i < list.size(); i++) {
                if (!equalsValue(value.get(i), list.get(i))) {
                    return false;
                }
            }
            return true;
        }
        if (expected instanceof Map<?, ?> map) {
            return value.isObject() && value.equals(JsonSupport.MAPPER.valueToTree(map));
        }
        return value.isValueNode() && value.asText().equals(String.valueOf(expected));
    }

    private static int compare(JsonNode value, Object expected) {
        if (value == null || value.isNull()) {
            return -1;
        }
        if (expected instanceof Number number) {
            return Double.compare(value.asDouble(), number.doubleValue());
        }
        return value.asText().compareTo(String.valueOf(expected));
    }

    private static JsonNode readPath(ObjectNode document, String path) {
        JsonNode current = document;
        for (String segment : path.split("\\.")) {
            if (current == null || !current.isObject()) {
                return null;
            }
            current = current.get(segment);
        }
        return current;
    }

    public static void applyUpdate(ObjectNode document, Map<String, Object> update) {
        for (Map.Entry<String, Object> entry : update.entrySet()) {
            String operator = entry.getKey();
            if (!operator.startsWith("$")) {
                setPath(document, operator, JsonSupport.MAPPER.valueToTree(entry.getValue()));
                continue;
            }
            Map<String, Object> fields = asMap(entry.getValue());
            switch (operator) {
                case "$set" -> fields.forEach((field, value) ->
                        setPath(document, field, JsonSupport.MAPPER.valueToTree(value)));
                case "$unset" -> fields.keySet().forEach(field -> removePath(document, field));
                case "$inc" -> fields.forEach((field, value) -> {
                    JsonNode current = readPath(document, field);
                    long base = current == null || current.isNull() ? 0 : current.asLong();
                    setPath(document, field, JsonSupport.MAPPER.valueToTree(base + ((Number) value).longValue()));
                });
                case "$push" -> fields.forEach((field, value) -> {
                    JsonNode current = readPath(document, field);
                    com.fasterxml.jackson.databind.node.ArrayNode array = current != null && current.isArray()
                            ? (com.fasterxml.jackson.databind.node.ArrayNode) current.deepCopy()
                            : JsonSupport.MAPPER.createArrayNode();
                    array.add(JsonSupport.MAPPER.valueToTree(value));
                    setPath(document, field, array);
                });
                case "$addToSet" -> fields.forEach((field, value) -> {
                    JsonNode current = readPath(document, field);
                    com.fasterxml.jackson.databind.node.ArrayNode array = current != null && current.isArray()
                            ? (com.fasterxml.jackson.databind.node.ArrayNode) current.deepCopy()
                            : JsonSupport.MAPPER.createArrayNode();
                    boolean present = false;
                    for (JsonNode node : array) {
                        if (node.equals(JsonSupport.MAPPER.valueToTree(value))) {
                            present = true;
                            break;
                        }
                    }
                    if (!present) {
                        array.add(JsonSupport.MAPPER.valueToTree(value));
                    }
                    setPath(document, field, array);
                });
                case "$max" -> fields.forEach((field, value) -> {
                    JsonNode current = readPath(document, field);
                    if (current == null || compare(current, value) < 0) {
                        setPath(document, field, JsonSupport.MAPPER.valueToTree(value));
                    }
                });
                case "$min" -> fields.forEach((field, value) -> {
                    JsonNode current = readPath(document, field);
                    if (current == null || compare(current, value) > 0) {
                        setPath(document, field, JsonSupport.MAPPER.valueToTree(value));
                    }
                });
                default -> throw new IllegalArgumentException("Unsupported update operator: " + operator);
            }
        }
    }

    private static void setPath(ObjectNode document, String path, JsonNode value) {
        String[] segments = path.split("\\.");
        ObjectNode current = document;
        for (int i = 0; i < segments.length - 1; i++) {
            JsonNode next = current.get(segments[i]);
            if (next == null || !next.isObject()) {
                ObjectNode created = JsonSupport.MAPPER.createObjectNode();
                current.set(segments[i], created);
                current = created;
            } else {
                current = (ObjectNode) next;
            }
        }
        current.set(segments[segments.length - 1], value);
    }

    private static void removePath(ObjectNode document, String path) {
        String[] segments = path.split("\\.");
        ObjectNode current = document;
        for (int i = 0; i < segments.length - 1; i++) {
            JsonNode next = current.get(segments[i]);
            if (next == null || !next.isObject()) {
                return;
            }
            current = (ObjectNode) next;
        }
        current.remove(segments[segments.length - 1]);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object value) {
        return (List<Object>) value;
    }

    /** JSON mapper used by both adapters. */
    public static final class JsonSupport {
        public static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
                com.example.grokbot.common.util.JsonUtils.mapper();
        private JsonSupport() {
        }
    }
}
