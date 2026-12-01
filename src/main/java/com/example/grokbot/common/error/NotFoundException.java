package com.example.grokbot.common.error;

import java.util.Map;

/** Requested aggregate does not exist (or is not visible to the tenant). */
public class NotFoundException extends PlatformException {

    public NotFoundException(String resource, String id) {
        super("NOT_FOUND", resource + " not found: " + id, Map.of("resource", resource, "id", id));
    }
}
