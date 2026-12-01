package com.example.sdlc.governance;

import com.example.sdlc.model.Enums.RiskLevel;
import com.example.sdlc.workspace.FileChange;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Policy guardrails applied to every proposed change set BEFORE it is written to the workspace,
 * and again over the whole diff during validation. Rules are grouped by concern:
 * security, compliance and change control.
 */
public final class PolicyEngine {

    public enum Action { ALLOW, REQUIRE_APPROVAL, BLOCK, SAFE_STOP }

    public record Finding(String rule, String category, Action action, RiskLevel risk, String path, String message) {
        public Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("rule", rule);
            m.put("category", category);
            m.put("action", action.name());
            m.put("risk", risk.name());
            m.put("path", path);
            m.put("message", message);
            return m;
        }
    }

    public record Verdict(Action action, List<Finding> findings) {
        public boolean allowedWithoutHuman() {
            return action == Action.ALLOW;
        }

        public RiskLevel maxRisk() {
            return findings.stream().map(Finding::risk).max(Enum::compareTo).orElse(RiskLevel.LOW);
        }
    }

    private static final List<Pattern> SECRET_PATTERNS = List.of(
            Pattern.compile("(?i)(api[_-]?key|secret|passw(or)?d|token)\\s*[=:]\\s*\"[A-Za-z0-9_\\-]{12,}\""),
            Pattern.compile("sk-[A-Za-z0-9_\\-]{20,}"),
            Pattern.compile("AKIA[0-9A-Z]{16}"),
            Pattern.compile("-----BEGIN (RSA |EC )?PRIVATE KEY-----"));

    private static final Map<Pattern, String> DANGEROUS_APIS = Map.of(
            Pattern.compile("Runtime\\.getRuntime\\(\\)\\.exec"), "Process execution from application code",
            Pattern.compile("InsecureTrustManagerFactory|TrustAllCerts|X509TrustManager\\s*\\(\\s*\\)"), "TLS verification disabled",
            Pattern.compile("new\\s+ObjectInputStream"), "Java native deserialization",
            Pattern.compile("setHostnameVerifier\\s*\\(\\s*\\(.*\\)\\s*->\\s*true"), "Hostname verification disabled");

    private static final Pattern PII_LOG = Pattern.compile(
            "log\\.(trace|debug|info|warn|error)\\(.*(clientIp\\(|getRemoteAddress|X-Forwarded-For|email)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern DESTRUCTIVE_SQL = Pattern.compile(
            "(?i)\\b(DROP\\s+TABLE|TRUNCATE\\s+TABLE|ALTER\\s+TABLE\\s+\\w+\\s+DROP)\\b");

    private static final List<String> PROTECTED = List.of(
            "pom.xml", "src/main/resources/schema.sql", "src/main/resources/application",
            "Dockerfile", "docker-compose.yml", ".github/");

    private static final List<String> ALLOWED_ROOTS = List.of(
            "src/", "docs/", "README.md", "CHANGELOG.md", "pom.xml", "postman/", "Dockerfile", "docker-compose.yml");

    private final int maxFilesPerChangeSet;
    private final int maxLinesPerChangeSet;

    public PolicyEngine(int maxFilesPerChangeSet, int maxLinesPerChangeSet) {
        this.maxFilesPerChangeSet = maxFilesPerChangeSet;
        this.maxLinesPerChangeSet = maxLinesPerChangeSet;
    }

    public PolicyEngine() {
        this(15, 800);
    }

    public Verdict evaluate(List<FileChange> changes) {
        List<Finding> f = new ArrayList<>();
        int lines = 0;
        for (FileChange c : changes) {
            String path = c.path();
            String text = c.text() == null ? "" : c.text();
            lines += text.split("\n", -1).length;

            // ---- security
            if (path.contains("..") || path.startsWith("/") || ALLOWED_ROOTS.stream().noneMatch(path::startsWith)) {
                f.add(new Finding("SEC-001-path-scope", "security", Action.SAFE_STOP, RiskLevel.CRITICAL, path,
                        "Write outside the allowed repository scope"));
            }
            for (Pattern p : SECRET_PATTERNS) {
                if (p.matcher(text).find()) {
                    f.add(new Finding("SEC-002-hardcoded-secret", "security", Action.SAFE_STOP, RiskLevel.CRITICAL, path,
                            "Hard-coded credential or key detected (" + p.pattern().substring(0, Math.min(24, p.pattern().length())) + "...)"));
                }
            }
            DANGEROUS_APIS.forEach((p, why) -> {
                if (p.matcher(text).find()) {
                    f.add(new Finding("SEC-003-dangerous-api", "security", Action.BLOCK, RiskLevel.HIGH, path, why));
                }
            });

            // ---- compliance
            if (PII_LOG.matcher(text).find()) {
                f.add(new Finding("CMP-001-pii-logging", "compliance", Action.BLOCK, RiskLevel.HIGH, path,
                        "Logging of client IP / personal data. Hash it (see ClientInfo.hashIp) or drop it"));
            }
            if (path.startsWith("src/test/") && text.contains("@Disabled")) {
                f.add(new Finding("CMP-002-test-integrity", "compliance", Action.BLOCK, RiskLevel.HIGH, path,
                        "Agents may not disable tests"));
            }

            // ---- change control
            if (PROTECTED.stream().anyMatch(path::startsWith)) {
                f.add(new Finding("CHG-001-protected-path", "change-control", Action.REQUIRE_APPROVAL, RiskLevel.HIGH, path,
                        "Protected file (schema / build / runtime config) requires human approval"));
            }
            if (c.op() == FileChange.Op.DELETE) {
                f.add(new Finding("CHG-002-delete", "change-control", Action.REQUIRE_APPROVAL, RiskLevel.HIGH, path,
                        "File deletion requires human approval"));
            }
            if (DESTRUCTIVE_SQL.matcher(text).find()) {
                f.add(new Finding("CHG-003-destructive-sql", "change-control", Action.REQUIRE_APPROVAL, RiskLevel.CRITICAL, path,
                        "Destructive schema change (DROP/TRUNCATE)"));
            }
        }
        long files = changes.stream().map(FileChange::path).distinct().count();
        if (files > maxFilesPerChangeSet || lines > maxLinesPerChangeSet) {
            f.add(new Finding("CHG-004-change-size", "change-control", Action.REQUIRE_APPROVAL, RiskLevel.MEDIUM, "*",
                    "Large change set (" + files + " files, " + lines + " lines); split it or get approval"));
        }
        Action worst = f.stream().map(Finding::action).max(Enum::compareTo).orElse(Action.ALLOW);
        return new Verdict(worst, f);
    }
}
