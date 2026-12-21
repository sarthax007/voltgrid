package com.ev.charging.bff.sse;

import com.ev.charging.bff.config.BffProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SseSubscriptionHubUnitTest {

    @Test
    void handles1000SimultaneousStreamsAndCleansUpOnLogoutAndClose() {
        BffProperties properties = new BffProperties();
        SseSubscriptionHub hub = new SseSubscriptionHub(properties, new SimpleMeterRegistry());

        for (int i = 0; i < 1000; i++) {
            SseEmitter emitter = hub.subscribeSession(500L + (i % 10), "user-" + (i % 50));
            assertThat(emitter).isNotNull();
        }
        assertThat(hub.getActiveStreamCount()).isEqualTo(1000);

        // Broadcast meter tick and heartbeats across all 1,000 subscribers cleanly
        for (long s = 500L; s < 510L; s++) {
            hub.broadcastSessionEvent(s, "session.meter_updated", Map.of("sessionId", s, "powerKw", 50.0), false);
        }
        hub.sendHeartbeats();

        // Logout closes all streams belonging to user-0 cleanly
        hub.closeForUser("user-0");
        assertThat(hub.getActiveStreamCount()).isEqualTo(980);

        // Completing session 500 closes remaining streams on that session cleanly
        hub.broadcastSessionEvent(500L, "session.completed", Map.of("sessionId", 500L), true);
        assertThat(hub.getActiveStreamCount()).isLessThan(980);

        hub.closeAll();
        assertThat(hub.getActiveStreamCount()).isEqualTo(0);
    }
}
