package com.example.urlshortener.analytics;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.ReactiveHealthIndicator;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Exposes the analytics queue state at /actuator/health (component "clickBuffer"). */
@Component("clickBuffer")
public class ClickBufferHealthIndicator implements ReactiveHealthIndicator {

    private final ClickEventBuffer buffer;

    public ClickBufferHealthIndicator(ClickEventBuffer buffer) {
        this.buffer = buffer;
    }

    @Override
    public Mono<Health> health() {
        int size = buffer.queueSize();
        int capacity = buffer.capacity();
        double utilization = capacity == 0 ? 0 : (double) size / capacity;
        Health.Builder builder = Health.up()
                .withDetail("queued", size)
                .withDetail("capacity", capacity)
                .withDetail("utilization", String.format("%.1f%%", utilization * 100))
                .withDetail("droppedTotal", (long) buffer.droppedCount());
        if (utilization > 0.9) {
            builder.withDetail("warning", "Analytics queue above 90%; events may be dropped");
        }
        return Mono.just(builder.build());
    }
}
