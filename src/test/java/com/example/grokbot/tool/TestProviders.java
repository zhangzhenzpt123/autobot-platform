package com.example.grokbot.tool;

import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;

/** Minimal {@link ObjectProvider} stubs for plain JUnit tests (no Spring context). */
public final class TestProviders {

    private TestProviders() {
    }

    public static <T> ObjectProvider<T> provider(T value) {
        return new ObjectProvider<T>() {
            @Override
            public T getObject() {
                return value;
            }

            @Override
            public Stream<T> stream() {
                return value == null ? Stream.empty() : Stream.of(value);
            }
        };
    }

    public static <T> ObjectProvider<T> empty() {
        return provider(null);
    }
}
