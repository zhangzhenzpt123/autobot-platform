package com.example.grokbot.approval.policy;

import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.error.PolicyDeniedException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Detects filesystem paths inside tool arguments and verifies that they stay inside the allowed
 * workspace roots. System/credential paths are forbidden, everything outside the jail is escalated
 * to human approval.
 */
public final class PathScopeAnalyzer {

    private static final Set<String> SYSTEM_PATHS = Set.of(
            "/etc", "/bin", "/sbin", "/usr", "/boot", "/sys", "/proc", "/dev", "/root", "/System");

    private static final Set<String> SENSITIVE_PATHS = Set.of(
            ".ssh", ".aws", ".gnupg", ".kube", ".config/gcloud", ".netrc", "id_rsa", "id_ed25519");

    private static final List<String> PATH_KEY_HINTS = List.of(
            "path", "file", "dir", "folder", "workspace", "target", "output", "destination", "cwd", "root");

    private static final List<String> WRITE_KEY_HINTS = List.of(
            "content", "data", "bytes", "base64", "payload", "body", "text");

    private PathScopeAnalyzer() {
    }

    /** Analyze a single path argument. */
    public static Finding analyze(String raw, List<Path> allowedRoots, boolean writeIntent) {
        if (raw == null || raw.isBlank()) {
            return Finding.safe();
        }
        String value = raw.strip();
        if (value.contains("://") || value.startsWith("git@")) {
            return Finding.safe();
        }
        if (value.indexOf('\0') >= 0) {
            return Finding.forbidden("path contains a null byte");
        }
        String expanded = value.startsWith("~/") ? System.getProperty("user.home") + value.substring(1) : value;
        Path path;
        try {
            path = Path.of(expanded);
        } catch (InvalidPathException ex) {
            return Finding.forbidden("invalid path: " + value);
        }
        Path normalized = path.normalize();
        if (!path.isAbsolute()) {
            if (normalized.startsWith("..")) {
                return Finding.sensitive(RiskLevel.HIGH, "relative path escapes the workspace: " + value);
            }
            return Finding.safe();
        }
        String asText = normalized.toString().replace('\\', '/');
        for (String sensitive : SENSITIVE_PATHS) {
            if (asText.equals("/" + sensitive) || asText.contains("/" + sensitive + "/")
                    || asText.endsWith("/" + sensitive)) {
                return Finding.sensitive(RiskLevel.HIGH, "credential or key material path: " + asText);
            }
        }
        // An allowed workspace root wins over the generic system path policy (temp dirs often live
        // below OS directories such as /var on macOS).
        for (Path root : allowedRoots) {
            if (normalized.startsWith(root)) {
                return Finding.safe();
            }
        }
        for (String systemPath : SYSTEM_PATHS) {
            if (asText.equals(systemPath) || asText.startsWith(systemPath + "/")) {
                return writeIntent
                        ? Finding.forbidden("write to protected system path: " + asText)
                        : Finding.sensitive(RiskLevel.HIGH, "access to protected system path: " + asText);
            }
        }
        return Finding.sensitive(RiskLevel.HIGH, "path outside the allowed workspace roots: " + asText);
    }

    /**
     * Extract candidate filesystem paths from a tool invocation's arguments (nested maps/lists are
     * walked). URLs are ignored because they are handled by the network policy.
     */
    public static List<String> extractPathArguments(Map<String, Object> arguments) {
        Set<String> paths = new LinkedHashSet<>();
        if (arguments != null) {
            collect(arguments, "", paths, 0);
        }
        return List.copyOf(paths);
    }

    private static void collect(Object node, String keyHint, Set<String> paths, int depth) {
        if (node == null || depth > 5) {
            return;
        }
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey()).toLowerCase(Locale.ROOT);
                collect(entry.getValue(), keyHint.isBlank() ? key : keyHint + "." + key, paths, depth + 1);
            }
            return;
        }
        if (node instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                collect(item, keyHint, paths, depth + 1);
            }
            return;
        }
        if (!(node instanceof String value) || value.isBlank()) {
            return;
        }
        String trimmed = value.strip();
        boolean pathKey = PATH_KEY_HINTS.stream().anyMatch(keyHint::contains);
        boolean absolute = (trimmed.startsWith("/") && !trimmed.startsWith("//"))
                || trimmed.startsWith("~/") || trimmed.equals("~");
        if (pathKey || absolute) {
            if (!trimmed.contains("://")) {
                paths.add(trimmed);
            }
        }
    }

    /** Heuristic: does this invocation mutate files? */
    public static boolean looksLikeWrite(Map<String, Object> arguments) {
        if (arguments == null) {
            return false;
        }
        for (Map.Entry<String, Object> entry : arguments.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().toLowerCase(Locale.ROOT);
            for (String hint : WRITE_KEY_HINTS) {
                if (key.contains(hint)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Resolve a path argument against a jail root, rejecting traversal. */
    public static Path resolveInsideJail(Path jail, String raw) {
        if (raw == null || raw.isBlank()) {
            throw new PolicyDeniedException("empty sandbox path");
        }
        if (raw.indexOf('\0') >= 0) {
            throw new PolicyDeniedException("invalid sandbox path");
        }
        Path jailNormalized = jail.toAbsolutePath().normalize();
        Path candidate;
        try {
            candidate = Path.of(raw);
        } catch (InvalidPathException ex) {
            throw new PolicyDeniedException("invalid sandbox path: " + raw);
        }
        Path resolved = candidate.isAbsolute() ? candidate.normalize()
                : jailNormalized.resolve(candidate).normalize();
        if (!resolved.startsWith(jailNormalized)) {
            throw new PolicyDeniedException("path escapes the sandbox workspace: " + raw);
        }
        // Symlink escape guard: a path can be lexically inside the jail while an existing ancestor
        // (or the target itself) resolves outside it. Reject symlinks and verify the real path of
        // the nearest existing ancestor remains inside the real jail.
        Path realJail = realPathOrSelf(jailNormalized);
        Path existing = resolved;
        while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            existing = existing.getParent();
        }
        if (existing != null) {
            Path realExisting = realPathOrSelf(existing);
            if (!realExisting.startsWith(realJail)) {
                throw new PolicyDeniedException("path escapes the sandbox workspace via symlink: "
                        + raw);
            }
        }
        if (Files.isSymbolicLink(resolved)) {
            throw new PolicyDeniedException("symlinks are not allowed inside the sandbox: " + raw);
        }
        return resolved;
    }

    private static Path realPathOrSelf(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException error) {
            return path.toAbsolutePath().normalize();
        }
    }

    /** Candidate list used by tests to keep allowed roots stable. */
    public static List<Path> normalizeRoots(List<Path> roots) {
        List<Path> normalized = new ArrayList<>();
        if (roots != null) {
            for (Path root : roots) {
                if (root != null) {
                    normalized.add(root.toAbsolutePath().normalize());
                }
            }
        }
        return List.copyOf(normalized);
    }
}
