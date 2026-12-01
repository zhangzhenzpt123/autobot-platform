package com.example.grokbot.tool.executor;

import com.example.grokbot.common.error.InvalidRequestException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Strict argument extraction helpers shared by the built-in tool executors. */
public final class Args {

    private Args() {
    }

    public static String requireString(Map<String, Object> arguments, String key) {
        String value = string(arguments, key, null);
        if (value == null || value.isBlank()) {
            throw new InvalidRequestException("Tool argument '" + key + "' is required");
        }
        return value;
    }

    public static String string(Map<String, Object> arguments, String key, String defaultValue) {
        if (arguments == null) {
            return defaultValue;
        }
        Object value = arguments.get(key);
        return value == null ? defaultValue : String.valueOf(value);
    }

    public static int intValue(Map<String, Object> arguments, String key, int defaultValue) {
        if (arguments == null) {
            return defaultValue;
        }
        Object value = arguments.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.parseInt(text.strip());
            } catch (NumberFormatException error) {
                throw new InvalidRequestException("Tool argument '" + key + "' must be an integer");
            }
        }
        return defaultValue;
    }

    public static double doubleValue(Map<String, Object> arguments, String key, double defaultValue) {
        if (arguments == null) {
            return defaultValue;
        }
        Object value = arguments.get(key);
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Double.parseDouble(text.strip());
            } catch (NumberFormatException error) {
                throw new InvalidRequestException("Tool argument '" + key + "' must be a number");
            }
        }
        return defaultValue;
    }

    public static boolean boolValue(Map<String, Object> arguments, String key, boolean defaultValue) {
        if (arguments == null) {
            return defaultValue;
        }
        Object value = arguments.get(key);
        if (value instanceof Boolean bool) {
            return bool;
        }
        return value == null ? defaultValue : Boolean.parseBoolean(String.valueOf(value));
    }

    public static List<String> stringList(Map<String, Object> arguments, String key) {
        if (arguments == null) {
            return List.of();
        }
        Object value = arguments.get(key);
        if (value instanceof List<?> list) {
            List<String> result = new ArrayList<>();
            for (Object item : list) {
                if (item != null) {
                    result.add(String.valueOf(item));
                }
            }
            return List.copyOf(result);
        }
        if (value instanceof String text && !text.isBlank()) {
            return List.of(text);
        }
        return List.of();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Map<String, Object> arguments, String key) {
        if (arguments == null) {
            return Map.of();
        }
        Object value = arguments.get(key);
        if (value instanceof Map<?, ?> raw) {
            Map<String, Object> result = new LinkedHashMap<>();
            raw.forEach((mapKey, mapValue) -> result.put(String.valueOf(mapKey), mapValue));
            return result;
        }
        return Map.of();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, String> stringMap(Map<String, Object> arguments, String key) {
        Map<String, Object> raw = map(arguments, key);
        Map<String, String> result = new LinkedHashMap<>();
        raw.forEach((mapKey, mapValue) -> result.put(mapKey, mapValue == null ? "" : String.valueOf(mapValue)));
        return result;
    }

    /** UTF-8 or base64 content decoding shared by fs.write / artifact.create. */
    public static byte[] bytes(Map<String, Object> arguments) {
        String base64 = string(arguments, "base64Content", null);
        if (base64 != null && !base64.isBlank()) {
            try {
                return java.util.Base64.getDecoder().decode(base64);
            } catch (IllegalArgumentException error) {
                throw new InvalidRequestException("Tool argument 'base64Content' is not valid base64");
            }
        }
        String content = string(arguments, "content", null);
        if (content == null) {
            throw new InvalidRequestException("Tool argument 'content' (or 'base64Content') is required");
        }
        return content.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }
}
