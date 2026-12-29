package com.dwurdy.heaphammer.platform;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoginPreparationTest {

    @Test
    @DisplayName("Work that mods finish before a login is waited for")
    void finishedWork() {
        assertTrue(LoginPreparation.await(Collections.emptyList(), 50L));
        assertTrue(LoginPreparation.await(Arrays.asList(
                CompletableFuture.completedFuture(null), CompletableFuture.runAsync(() -> { })), 5_000L));
    }

    @Test
    @DisplayName("Work that never finishes or fails does not hold up the server")
    void stuckAndFailedWork() {
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () ->
                assertFalse(LoginPreparation.await(Collections.singletonList(new CompletableFuture<Void>()), 50L)));
        CompletableFuture<Void> failed = new CompletableFuture<>();
        failed.completeExceptionally(new IllegalStateException("storage offline"));
        assertFalse(LoginPreparation.await(Collections.singletonList(failed), 50L));
    }
}
