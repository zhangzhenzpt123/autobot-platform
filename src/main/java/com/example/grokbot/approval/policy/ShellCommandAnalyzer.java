package com.example.grokbot.approval.policy;

import com.example.grokbot.common.enums.RiskLevel;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Deterministic, code level detection of dangerous shell constructs. The platform never relies on
 * prompt instructions for security: every shell command that reaches the tool gateway is classified
 * here, and {@code FORBIDDEN} commands are rejected before execution.
 */
public final class ShellCommandAnalyzer {

    private record Rule(Pattern pattern, Finding.Verdict verdict, RiskLevel risk, String label) {
    }

    private static final List<Rule> RULES = buildRules();

    private ShellCommandAnalyzer() {
    }

    /**
     * Analyze a shell command.
     *
     * @param command raw command line, may be null
     * @return worst matching finding, {@link Finding#safe()} when nothing matched
     */
    public static Finding analyze(String command) {
        if (command == null || command.isBlank()) {
            return Finding.safe();
        }
        String normalized = command.toLowerCase(Locale.ROOT).replaceAll("\s+", " ").strip();
        List<String> reasons = new ArrayList<>();
        Finding.Verdict worst = Finding.Verdict.SAFE;
        RiskLevel risk = RiskLevel.LOW;
        for (Rule rule : RULES) {
            if (rule.pattern().matcher(normalized).find()) {
                reasons.add(rule.label());
                if (rule.verdict() == Finding.Verdict.FORBIDDEN) {
                    worst = Finding.Verdict.FORBIDDEN;
                    risk = RiskLevel.CRITICAL;
                    break;
                }
                if (worst == Finding.Verdict.SAFE) {
                    worst = Finding.Verdict.SENSITIVE;
                    risk = rule.risk();
                } else if (rule.risk().ordinal() > risk.ordinal()) {
                    risk = rule.risk();
                }
            }
        }
        if (worst == Finding.Verdict.SAFE) {
            return Finding.safe();
        }
        if (worst == Finding.Verdict.FORBIDDEN) {
            return Finding.forbidden(String.join(", ", reasons));
        }
        return Finding.sensitive(risk == RiskLevel.LOW ? RiskLevel.HIGH : risk, String.join(", ", reasons));
    }

    private static List<Rule> buildRules() {
        List<Rule> rules = new ArrayList<>();

        // ---- forbidden: irreversible / privilege escalating catastrophe ----
        rules.add(rule("\\brm\\s+(?:-[a-z]+\\s+)+/(?:\\*)?(?=\\s|$|;|&|\\|)", Finding.Verdict.FORBIDDEN,
                RiskLevel.CRITICAL, "recursive delete of filesystem root"));
        rules.add(rule("\\brm\\s+(?:-[a-z]+\\s+)+(?:~|\\$home|\\$\\{home\\})(?:\\s|$|/\\*?)", Finding.Verdict.FORBIDDEN,
                RiskLevel.CRITICAL, "recursive delete of home directory"));
        rules.add(rule("\\bmkfs(?:\\.\\w+)?\\b", Finding.Verdict.FORBIDDEN, RiskLevel.CRITICAL, "filesystem format"));
        rules.add(rule("\\bdd\\b[^;|&]*\\bof=/dev/", Finding.Verdict.FORBIDDEN, RiskLevel.CRITICAL, "raw disk write"));
        rules.add(rule(":\\s*\\(\\s*\\)\\s*\\{[^}]*:\\s*\\|\\s*:[^}]*\\}", Finding.Verdict.FORBIDDEN,
                RiskLevel.CRITICAL, "fork bomb"));
        rules.add(rule("\\b(?:curl|wget)\\b[^|;]*\\|\\s*(?:sudo\\s+)?(?:ba|z|k|d)?sh\\b", Finding.Verdict.FORBIDDEN,
                RiskLevel.CRITICAL, "remote script piped into a shell"));
        rules.add(rule("\\bchmod\\s+(?:-r\\s+)?(?:0?777|a\\+rwx)\\s+/(?:\\s|$|\\*)", Finding.Verdict.FORBIDDEN,
                RiskLevel.CRITICAL, "world writable filesystem root"));
        rules.add(rule(">>?\\s*/(?:etc|boot|sys|proc|dev)/(?:passwd|shadow|sudoers|hosts|grub|fstab)", Finding.Verdict.FORBIDDEN,
                RiskLevel.CRITICAL, "write to protected system configuration"));
        rules.add(rule("(?:id_rsa|id_ed25519|\\.aws/credentials|\\.ssh/|\\.netrc|\\.env\\b)[^;|&]*\\|\\s*(?:curl|wget|nc|ncat|base64|ssh)",
                Finding.Verdict.FORBIDDEN, RiskLevel.CRITICAL, "credential exfiltration"));
        rules.add(rule("\\b(?:curl|wget|nc|ncat)\\b[^;|&]*(?:id_rsa|id_ed25519|\\.aws/credentials|\\.ssh/|\\.env\\b)",
                Finding.Verdict.FORBIDDEN, RiskLevel.CRITICAL, "credential exfiltration"));
        rules.add(rule("\\bnc\\b[^;|&]*\\s-e\\s", Finding.Verdict.FORBIDDEN, RiskLevel.CRITICAL, "reverse shell"));
        rules.add(rule("\\b(?:rm|mv)\\s+(?:-[a-z]+\\s+)*/(?:etc|bin|sbin|usr|boot|var)(?:/|\\s|$)", Finding.Verdict.FORBIDDEN,
                RiskLevel.CRITICAL, "delete system directories"));

        // ---- sensitive: needs explicit human approval ----
        rules.add(rule("\\b(?:sudo|su|doas)\\b", Finding.Verdict.SENSITIVE, RiskLevel.HIGH, "privilege escalation"));
        rules.add(rule("\\bchmod\\s+(?:-r\\s+)?(?:0?777|a\\+rwx)\\b", Finding.Verdict.SENSITIVE, RiskLevel.HIGH,
                "world writable permissions"));
        rules.add(rule("\\brm\\s+(?:-[a-z]*[rf][a-z]*\\s+)+", Finding.Verdict.SENSITIVE, RiskLevel.HIGH, "recursive delete"));
        rules.add(rule("\\bgit\\s+push\\b[^;|&]*(?:--force|\\s-f\\b)", Finding.Verdict.SENSITIVE, RiskLevel.HIGH,
                "force push"));
        rules.add(rule("\\b(?:npm|pnpm|yarn)\\s+(?:install|add|i)\\b", Finding.Verdict.SENSITIVE, RiskLevel.MEDIUM,
                "package installation"));
        rules.add(rule("\\b(?:pip|pip3|python\\s+-m\\s+pip)\\s+install\\b", Finding.Verdict.SENSITIVE, RiskLevel.MEDIUM,
                "package installation"));
        rules.add(rule("\\b(?:apt-get|apt|yum|dnf|apk|brew)\\s+(?:install|add)\\b", Finding.Verdict.SENSITIVE,
                RiskLevel.MEDIUM, "system package installation"));
        rules.add(rule("\\b(?:go|cargo|gem|composer)\\s+install\\b", Finding.Verdict.SENSITIVE, RiskLevel.MEDIUM,
                "package installation"));
        rules.add(rule("\\bdocker\\s+(?:run|pull|push|exec)\\b", Finding.Verdict.SENSITIVE, RiskLevel.HIGH,
                "container operation"));
        rules.add(rule("\\b(?:systemctl|service|launchctl)\\s+", Finding.Verdict.SENSITIVE, RiskLevel.HIGH,
                "service control"));
        rules.add(rule("\\b(?:shutdown|reboot|halt|poweroff|init\\s+0)\\b", Finding.Verdict.SENSITIVE, RiskLevel.HIGH,
                "host shutdown"));
        rules.add(rule("\\b(?:kill\\s+-9|pkill|killall)\\b", Finding.Verdict.SENSITIVE, RiskLevel.MEDIUM,
                "process termination"));
        rules.add(rule("\\.ssh/|id_rsa|id_ed25519|\\.aws/|\\.gnupg/|\\.netrc|\\.kube/config|credentials\\.json",
                Finding.Verdict.SENSITIVE, RiskLevel.HIGH, "credential access"));
        rules.add(rule("(?:>>?|tee\\s+)/", Finding.Verdict.SENSITIVE, RiskLevel.MEDIUM, "absolute path write"));
        rules.add(rule("\\bexport\\s+[a-z0-9_]*(?:key|token|secret|password|credential)[a-z0-9_]*=",
                Finding.Verdict.SENSITIVE, RiskLevel.HIGH, "secret export"));
        rules.add(rule("\\b(?:curl|wget|nc|ncat|telnet|scp|rsync|ssh)\\b", Finding.Verdict.SENSITIVE, RiskLevel.MEDIUM,
                "network egress from shell"));
        rules.add(rule("\\bcrontab\\b", Finding.Verdict.SENSITIVE, RiskLevel.HIGH, "scheduled persistence"));
        rules.add(rule("\\b(?:history\\s+-c|\\bshred\\b)", Finding.Verdict.SENSITIVE, RiskLevel.HIGH, "audit trail removal"));
        return List.copyOf(rules);
    }

    private static Rule rule(String regex, Finding.Verdict verdict, RiskLevel risk, String label) {
        return new Rule(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), verdict, risk, label);
    }
}
