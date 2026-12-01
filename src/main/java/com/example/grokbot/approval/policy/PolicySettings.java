package com.example.grokbot.approval.policy;

import com.example.grokbot.infrastructure.config.AutoBotProperties;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Runtime security settings of the policy engine: the workspace roots a sandboxed agent may touch,
 * a global code level deny list and per-user deny lists. Deny lists are regular expressions that are
 * applied to every string argument of an invocation, so an operator can block an organization
 * specific pattern without changing code.
 */
public final class PolicySettings {

    /** One compiled deny rule. */
    public record DenyRule(Pattern pattern, String reason) {
    }

    private final List<Path> allowedRoots;
    private final List<DenyRule> globalDeny = new CopyOnWriteArrayList<>();
    private final Map<String, List<DenyRule>> userDeny = new ConcurrentHashMap<>();

    public PolicySettings(List<Path> allowedRoots) {
        this.allowedRoots = PathScopeAnalyzer.normalizeRoots(allowedRoots);
    }

    /** Build the default settings from platform configuration. */
    public static PolicySettings from(AutoBotProperties properties) {
        Set<Path> roots = new LinkedHashSet<>();
        if (properties != null) {
            addRoot(roots, properties.getSandbox().getRoot());
            addRoot(roots, properties.getArtifact().getLocalRoot());
        }
        if (roots.isEmpty()) {
            // Development fallback: no configured workspace, scope to the JVM temp directory.
            addRoot(roots, System.getProperty("java.io.tmpdir"));
        }
        return new PolicySettings(new ArrayList<>(roots));
    }

    private static void addRoot(Set<Path> roots, String value) {
        if (value != null && !value.isBlank()) {
            try {
                roots.add(Path.of(value).toAbsolutePath().normalize());
            } catch (RuntimeException ignored) {
                // invalid configured root: ignore, it simply grants no scope
            }
        }
    }

    public List<Path> allowedRoots() {
        return allowedRoots;
    }

    /** Register a platform wide forbidden pattern. */
    public PolicySettings addGlobalDeny(String regex, String reason) {
        globalDeny.add(compile(regex, reason));
        return this;
    }

    /** Register a tenant specific forbidden pattern (never shared across users). */
    public PolicySettings addUserDeny(String userId, String regex, String reason) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId is required for a user deny rule");
        }
        userDeny.computeIfAbsent(userId, key -> new CopyOnWriteArrayList<>()).add(compile(regex, reason));
        return this;
    }

    public boolean clearUserDeny(String userId) {
        return userId != null && userDeny.remove(userId) != null;
    }

    public List<DenyRule> globalDenyRules() {
        return List.copyOf(globalDeny);
    }

    public List<DenyRule> userDenyRules(String userId) {
        List<DenyRule> rules = userId == null ? null : userDeny.get(userId);
        return rules == null ? List.of() : List.copyOf(rules);
    }

    /**
     * @return the reason of the first deny rule matching {@code text}, or null
     */
    public String denyReason(String userId, String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        for (DenyRule rule : globalDeny) {
            if (rule.pattern().matcher(text).find() || rule.pattern().matcher(lower).find()) {
                return rule.reason();
            }
        }
        if (userId != null) {
            for (DenyRule rule : userDenyRules(userId)) {
                if (rule.pattern().matcher(text).find() || rule.pattern().matcher(lower).find()) {
                    return rule.reason();
                }
            }
        }
        return null;
    }

    private static DenyRule compile(String regex, String reason) {
        if (regex == null || regex.isBlank()) {
            throw new IllegalArgumentException("deny pattern is required");
        }
        try {
            return new DenyRule(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), 
                    reason == null || reason.isBlank() ? "deny list match" : reason);
        } catch (PatternSyntaxException ex) {
            throw new IllegalArgumentException("invalid deny pattern: " + regex, ex);
        }
    }
}
