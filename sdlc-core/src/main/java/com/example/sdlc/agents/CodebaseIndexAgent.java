package com.example.sdlc.agents;

import com.example.sdlc.engine.AgentContext;
import com.example.sdlc.workspace.Workspace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Codebase reasoning (brownfield): builds a structural index of the target repository: classes and
 * their architectural role, internal dependency graph, HTTP endpoints, repositories -> entities -> tables,
 * database schema and configuration keys. Independent of the requirement, so it runs in parallel with it.
 */
public final class CodebaseIndexAgent implements Agent {

    private static final Pattern PACKAGE = Pattern.compile("^package\\s+([\\w.]+);", Pattern.MULTILINE);
    private static final Pattern TYPE = Pattern.compile(
            "^(?:public\\s+)?(?:final\\s+|abstract\\s+)?(class|interface|record|enum)\\s+(\\w+)", Pattern.MULTILINE);
    private static final Pattern CLASS_MAPPING = Pattern.compile("@RequestMapping\\(\"([^\"]*)\"\\)\\s*\\n\\s*public");
    private static final Pattern METHOD_MAPPING = Pattern.compile(
            "@(Get|Post|Put|Patch|Delete)Mapping(?:\\(\"([^\"]*)\"\\))?[\\s\\S]*?public\\s+[\\w<>, ?\\[\\]]+\\s+(\\w+)\\(");
    private static final Pattern REPO_ENTITY = Pattern.compile("extends\\s+\\w*CrudRepository<(\\w+),");
    private static final Pattern TABLE = Pattern.compile("@Table\\(\"(\\w+)\"\\)");
    private static final Pattern CREATE_TABLE = Pattern.compile(
            "CREATE TABLE IF NOT EXISTS (\\w+) \\(([\\s\\S]*?)\\n\\);", Pattern.CASE_INSENSITIVE);

    @Override
    public String name() {
        return "codebase-index-agent";
    }

    @Override
    public Output run(AgentContext ctx) {
        Workspace ws = ctx.workspace();
        List<String> javaFiles = ws.listFiles(".java");
        Map<String, Map<String, Object>> classes = new LinkedHashMap<>();
        Map<String, String> sources = new LinkedHashMap<>();
        int loc = 0;

        for (String f : javaFiles) {
            if (!f.startsWith("src/main/java/")) continue;
            String src = ws.read(f);
            loc += src.split("\n").length;
            Matcher t = TYPE.matcher(src);
            if (!t.find()) continue;
            String name = t.group(2);
            Matcher p = PACKAGE.matcher(src);
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("name", name);
            c.put("file", f);
            c.put("package", p.find() ? p.group(1) : "");
            c.put("kind", t.group(1));
            c.put("role", role(src, name));
            Matcher re = REPO_ENTITY.matcher(src);
            if (re.find()) c.put("entity", re.group(1));
            Matcher tb = TABLE.matcher(src);
            if (tb.find()) c.put("table", tb.group(1));
            c.put("endpoints", endpoints(src));
            classes.put(name, c);
            sources.put(name, src);
        }

        // Internal dependency graph: a class depends on every other indexed type it references.
        List<Object> edges = new ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> e : classes.entrySet()) {
            String self = e.getKey();
            String body = stripImportsAndComments(sources.get(self));
            Set<String> deps = new LinkedHashSet<>();
            for (String other : classes.keySet()) {
                if (!other.equals(self) && Pattern.compile("\\b" + other + "\\b").matcher(body).find()) deps.add(other);
            }
            e.getValue().put("dependsOn", new ArrayList<>(deps));
            for (String d : deps) edges.add(List.of(self, d));
        }

        List<Object> endpoints = new ArrayList<>();
        for (Map<String, Object> c : classes.values()) {
            for (Object ep : (List<?>) c.get("endpoints")) endpoints.add(ep);
        }

        List<Object> tables = new ArrayList<>();
        if (ws.exists("src/main/resources/schema.sql")) {
            Matcher m = CREATE_TABLE.matcher(ws.read("src/main/resources/schema.sql"));
            while (m.find()) {
                List<String> cols = new ArrayList<>();
                for (String line : m.group(2).split("\n")) {
                    String l = line.trim();
                    if (!l.isEmpty() && !l.toUpperCase().startsWith("CONSTRAINT")) cols.add(l.split("\\s+")[0]);
                }
                tables.add(Map.of("name", m.group(1), "columns", cols));
            }
        }

        List<String> config = new ArrayList<>();
        if (ws.exists("src/main/resources/application.yml")) config = flattenYaml(ws.read("src/main/resources/application.yml"));
        List<String> tests = javaFiles.stream().filter(f -> f.startsWith("src/test/")).toList();

        Map<String, Object> idx = new LinkedHashMap<>();
        idx.put("javaFiles", javaFiles.size());
        idx.put("mainLoc", loc);
        idx.put("classes", new ArrayList<>(classes.values()));
        idx.put("dependencyEdges", edges);
        idx.put("endpoints", endpoints);
        idx.put("tables", tables);
        idx.put("configKeys", config);
        idx.put("testFiles", tests);
        idx.put("markdown", markdown(idx, classes));
        ctx.note("Indexed " + classes.size() + " types, " + endpoints.size() + " endpoints, " + tables.size()
                + " tables, " + edges.size() + " dependency edges");
        return new Output().artifact("codebase-index", idx);
    }

    private static String role(String src, String name) {
        if (src.contains("@RestController")) return "controller";
        if (src.contains("implements WebFilter")) return "filter";
        if (src.contains("@Service")) return "service";
        if (src.contains("CrudRepository<")) return "repository";
        if (src.contains("@Table(")) return "entity";
        if (src.contains("@ConfigurationProperties")) return "config";
        if (src.contains("@RestControllerAdvice")) return "error-handling";
        if (src.contains("HealthIndicator")) return "health";
        if (src.contains("@Component")) return "component";
        if (name.endsWith("Application")) return "bootstrap";
        if (src.contains("record ") && name.equals("Dtos")) return "dto";
        return "util";
    }

    private static List<Object> endpoints(String src) {
        List<Object> out = new ArrayList<>();
        Matcher cm = CLASS_MAPPING.matcher(src);
        String base = cm.find() ? cm.group(1) : "";
        Matcher m = METHOD_MAPPING.matcher(src);
        String cls = "";
        Matcher t = TYPE.matcher(src);
        if (t.find()) cls = t.group(2);
        while (m.find()) {
            String path = base + (m.group(2) == null ? "" : m.group(2));
            out.add(Map.of("method", m.group(1).toUpperCase(), "path", path.isEmpty() ? "/" : path,
                    "handler", cls + "." + m.group(3)));
        }
        return out;
    }

    private static String stripImportsAndComments(String src) {
        return src.replaceAll("(?m)^import .*$", "").replaceAll("/\\*[\\s\\S]*?\\*/", "").replaceAll("(?m)//.*$", "");
    }

    static List<String> flattenYaml(String yaml) {
        List<String> keys = new ArrayList<>();
        List<String> stack = new ArrayList<>();
        List<Integer> indents = new ArrayList<>();
        for (String line : yaml.split("\n")) {
            if (line.isBlank() || line.trim().startsWith("#")) continue;
            Matcher m = Pattern.compile("^(\\s*)([\\w.-]+):(.*)$").matcher(line);
            if (!m.find()) continue;
            int indent = m.group(1).length();
            while (!indents.isEmpty() && indents.get(indents.size() - 1) >= indent) {
                indents.remove(indents.size() - 1);
                stack.remove(stack.size() - 1);
            }
            stack.add(m.group(2));
            indents.add(indent);
            String value = m.group(3).replaceAll("#.*", "").trim();
            if (!value.isEmpty()) keys.add(String.join(".", stack));
        }
        return keys;
    }

    @SuppressWarnings("unchecked")
    private static String markdown(Map<String, Object> idx, Map<String, Map<String, Object>> classes) {
        StringBuilder sb = new StringBuilder("# Codebase index\n\n");
        sb.append(idx.get("javaFiles")).append(" Java files, ").append(idx.get("mainLoc")).append(" main LOC, ")
                .append(classes.size()).append(" types.\n\n## Types\n\n| Type | Role | Depends on |\n|---|---|---|\n");
        for (Map<String, Object> c : classes.values()) {
            sb.append("| `").append(c.get("name")).append("` | ").append(c.get("role")).append(" | ")
                    .append(String.join(", ", (List<String>) c.get("dependsOn"))).append(" |\n");
        }
        sb.append("\n## Endpoints\n\n");
        for (Object o : (List<Object>) idx.get("endpoints")) {
            Map<String, Object> e = (Map<String, Object>) o;
            sb.append("- `").append(e.get("method")).append(' ').append(e.get("path")).append("` → ").append(e.get("handler")).append('\n');
        }
        sb.append("\n## Tables\n\n");
        for (Object o : (List<Object>) idx.get("tables")) {
            Map<String, Object> t = (Map<String, Object>) o;
            sb.append("- `").append(t.get("name")).append("` ").append(t.get("columns")).append('\n');
        }
        return sb.toString();
    }
}
