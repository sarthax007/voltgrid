package com.ev.charging.shared.cache;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SingleFlightAndJitterTest {

    @Test
    void collapses500ConcurrentReadsIntoSingleExecution() throws Exception {
        SingleFlightExecutor executor = new SingleFlightExecutor();
        AtomicInteger dbCalls = new AtomicInteger(0);
        int callers = 500;
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch insideLoader = new CountDownLatch(1);

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> futures = new ArrayList<>(callers);
            for (int i = 0; i < callers; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return executor.execute("station:42", () -> {
                        int count = dbCalls.incrementAndGet();
                        insideLoader.countDown();
                        try {
                            Thread.sleep(60L);
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                        }
                        return "payload-" + count;
                    });
                }));
            }
            ready.await();
            start.countDown();

            for (Future<String> future : futures) {
                assertThat(future.get()).isEqualTo("payload-1");
            }
        }

        assertThat(dbCalls.get()).isEqualTo(1);
        assertThat(executor.inFlightCount()).isZero();
    }

    @Test
    void jitterProducesVariedDurationsWithinConfiguredBounds() {
        Duration min = Duration.ofSeconds(30);
        Duration max = Duration.ofSeconds(60);
        Set<Long> distinctMillis = new HashSet<>();

        for (int i = 0; i < 200; i++) {
            Duration d = TtlJitter.between(min, max);
            assertThat(d).isBetween(min, max);
            distinctMillis.add(d.toMillis());
        }

        assertThat(distinctMillis.size()).isGreaterThan(20);
    }
}
