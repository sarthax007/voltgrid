package com.ev.charging.shared.cache;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;

/**
 * Per-key single-flight coordinator that collapses concurrent cache-miss loads
 * into one underlying execution per in-flight key to prevent cache stampedes.
 */
public class SingleFlightExecutor {

    private final ConcurrentHashMap<String, CompletableFuture<?>> inFlight = new ConcurrentHashMap<>();

    @SuppressWarnings("unchecked")
    public <T> T execute(String key, Supplier<T> loader) {
        Objects.requireNonNull(key, "Single-flight key must not be null");
        Objects.requireNonNull(loader, "Single-flight loader must not be null");

        CompletableFuture<T> created = new CompletableFuture<>();
        CompletableFuture<T> existing = (CompletableFuture<T>) inFlight.putIfAbsent(key, created);
        if (existing != null) {
            return await(existing);
        }

        try {
            T value = loader.get();
            created.complete(value);
            return value;
        } catch (Throwable ex) {
            created.completeExceptionally(ex);
            throw rethrow(ex);
        } finally {
            inFlight.remove(key, created);
        }
    }

    public int inFlightCount() {
        return inFlight.size();
    }

    private static <T> T await(CompletableFuture<T> future) {
        try {
            return future.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while awaiting single-flight cache load", ex);
        } catch (ExecutionException ex) {
            throw rethrow(ex.getCause());
        }
    }

    private static RuntimeException rethrow(Throwable ex) {
        if (ex instanceof RuntimeException runtimeException) {
            return runtimeException;
        }
        if (ex instanceof Error error) {
            throw error;
        }
        return new IllegalStateException("Single-flight loader failed", ex);
    }
}
