package com.example.grokbot.tool.support;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ToolResultCompressorTest {

    @Test
    void stripsMarkupAndCapsWebResults() {
        String html = "<html><head><title>T</title><script>secret()</script></head><body><h1>Hello</h1>"
                + "<p>" + "word ".repeat(5000) + "</p><p>Tail conclusion</p></body></html>";
        String compressed = ToolResultCompressor.compress("http.fetch", html, 2000);
        assertTrue(compressed.length() <= 2000 + 80, "length=" + compressed.length());
        assertFalse(compressed.contains("<script>"));
        assertFalse(compressed.contains("secret()"));
        assertTrue(compressed.contains("Hello"));
        assertTrue(compressed.contains("Tail conclusion"));
    }

    @Test
    void keepsErrorLinesFromLongShellOutput() {
        String output = "startup line\n" + "noise line\n".repeat(4000)
                + "ERROR: database migration failed\n"
                + "shutdown complete line\n";
        String compressed = ToolResultCompressor.compress("shell.exec", output, 3000);
        assertTrue(compressed.length() <= 3000 + 120, "length=" + compressed.length());
        assertTrue(compressed.contains("ERROR: database migration failed"));
        assertTrue(compressed.contains("startup line"));
        assertTrue(compressed.contains("shutdown complete line"));
    }
}
