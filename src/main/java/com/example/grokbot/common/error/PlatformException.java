package com.example.grokbot.common.error;

import java.util.Map;

/** Base class for all domain errors carrying a stable machine readable code. */
public class PlatformException extends RuntimeException {

    private final String code;
    private final transient Map<String, Object> details;

    public PlatformException(String code, String message) {
        this(code, message, Map.of(), null);
    }

    public PlatformException(String code, String message, Map<String, Object> details) {
        this(code, message, details, null);
    }

    public PlatformException(String code, String message, Map<String, Object> details, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.details = details == null ? Map.of() : Map.copyOf(details);
    }

    public String code() {
        return code;
    }

    public Map<String, Object> details() {
        return details;
    }
}
