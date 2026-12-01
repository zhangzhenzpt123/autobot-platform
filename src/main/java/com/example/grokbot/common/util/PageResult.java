package com.example.grokbot.common.util;

import java.util.List;

/** Lightweight paging envelope for list APIs. */
public record PageResult<T>(List<T> items, long total, Integer nextOffset) {

    public static <T> PageResult<T> of(List<T> items) {
        return new PageResult<>(items, items.size(), null);
    }

    public static <T> PageResult<T> of(List<T> items, long total, Integer nextOffset) {
        return new PageResult<>(items, total, nextOffset);
    }
}
