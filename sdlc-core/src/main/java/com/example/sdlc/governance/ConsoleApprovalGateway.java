package com.example.sdlc.governance;

import com.example.sdlc.util.Json;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Asks a real human on the terminal (CLI flag --interactive). Serialized: one prompt at a time. */
public final class ConsoleApprovalGateway implements Approvals.Gateway {

    private final BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
    private final String approver;

    public ConsoleApprovalGateway(String approver) {
        this.approver = approver;
    }

    @Override
    public synchronized Approvals.Decision request(Approvals.Request r) {
        try {
            System.out.println();
            System.out.println("================ HUMAN CHECKPOINT ================");
            System.out.printf("%s  stage=%s  risk=%s%n%s%n", r.kind(), r.stage(), r.risk(), r.summary());
            if (r.kind() == Approvals.Kind.CLARIFICATION) {
                Map<String, String> answers = new LinkedHashMap<>();
                for (Object qo : Json.list(r.details().get("questions"))) {
                    Map<String, Object> q = Json.map(qo);
                    System.out.printf("%n[%s] %s%n", q.get("id"), q.get("question"));
                    for (Object o : Json.list(q.get("options"))) System.out.println("   " + o);
                    System.out.printf("   default: %s%n> ", q.get("default"));
                    String line = in.readLine();
                    answers.put(Json.str(q.get("id")), line == null || line.isBlank() ? Json.str(q.get("default")) : line.trim());
                }
                return new Approvals.Decision(true, approver, "answered interactively", answers, "INTERACTIVE");
            }
            Object preview = r.details().get("preview");
            if (preview != null) System.out.println(preview);
            System.out.print("Approve? [y/N] ");
            String yn = in.readLine();
            boolean ok = yn != null && yn.trim().toLowerCase().startsWith("y");
            System.out.print("Comment (optional): ");
            String comment = in.readLine();
            return new Approvals.Decision(ok, approver, comment == null ? "" : comment, Map.of(), "INTERACTIVE");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
