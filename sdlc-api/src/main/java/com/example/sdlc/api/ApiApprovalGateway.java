package com.example.sdlc.api;

import com.example.sdlc.governance.Approvals;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Human checkpoints answered over REST. The agent thread parks on a future until a reviewer decides
 * via POST /api/v1/runs/{id}/approvals/{approvalId}. No answer within the timeout = safe default.
 */
public final class ApiApprovalGateway implements Approvals.Gateway {

    private final Map<String, CompletableFuture<Approvals.Decision>> pending = new ConcurrentHashMap<>();
    private final Duration timeout;

    public ApiApprovalGateway(Duration timeout) {
        this.timeout = timeout;
    }

    @Override
    public Approvals.Decision request(Approvals.Request r) throws InterruptedException {
        CompletableFuture<Approvals.Decision> f = new CompletableFuture<>();
        pending.put(r.id(), f);
        try {
            return f.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            if (r.kind() == Approvals.Kind.CLARIFICATION) {
                return new Approvals.Decision(true, "timeout", "No answer within " + timeout + ": defaults assumed",
                        Map.of(), "API_TIMEOUT");
            }
            return Approvals.Decision.reject("timeout", "No decision within " + timeout + " (safe default: reject)", "API_TIMEOUT");
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } finally {
            pending.remove(r.id());
        }
    }

    /** Returns false when the approval id is unknown or already decided. */
    public boolean decide(String approvalId, Approvals.Decision decision) {
        CompletableFuture<Approvals.Decision> f = pending.get(approvalId);
        return f != null && f.complete(decision);
    }
}
