package com.example.grokbot.common.util;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;

/** Identifier helpers: prefixed, sortable-ish, URL safe. */
public final class Ids {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyz".toCharArray();

    private Ids() {
    }

    public static String newId(String prefix) {
        return prefix + "_" + compact(UUID.randomUUID()) + randomSuffix(6);
    }

    public static String eventId() {
        return "evt_" + Instant.now().toEpochMilli() + "_" + randomSuffix(8);
    }

    public static String requestId() {
        return "req_" + compact(UUID.randomUUID());
    }

    private static String compact(UUID uuid) {
        return uuid.toString().replace("-", "");
    }

    private static String randomSuffix(int length) {
        char[] chars = new char[length];
        for (int i = 0; i < length; i++) {
            chars[i] = ALPHABET[RANDOM.nextInt(ALPHABET.length)];
        }
        return new String(chars);
    }
}
