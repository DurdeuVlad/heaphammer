package com.dwurdy.heaphammer.platform;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Collection;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Waits for what mods load before a player logs in. LuckPerms, for example, reads the player's
 * permissions at that point and refuses everyone whose permissions it did not read.
 */
public final class LoginPreparation {
    private static final Logger LOGGER = LogManager.getLogger("heaphammer-players");
    /** The server thread waits here, so a mod that needs that thread itself must not hold it for long. */
    private static final long MAX_WAIT_MILLIS = 2_000L;

    private LoginPreparation() {
    }

    /** Returns false when the work did not finish in time or failed; the login is tried anyway. */
    public static boolean await(Collection<? extends Future<?>> work) {
        return await(work, MAX_WAIT_MILLIS);
    }

    static boolean await(Collection<? extends Future<?>> work, long maxWaitMillis) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(maxWaitMillis);
        try {
            for (Future<?> task : work) {
                task.get(Math.max(0L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            }
            return true;
        } catch (TimeoutException e) {
            LOGGER.warn("A mod was still preparing a test login after {} ms; the login goes on without it.", maxWaitMillis);
        } catch (ExecutionException e) {
            LOGGER.warn("A mod failed while it prepared a test login; the login goes on.", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return false;
    }
}
