package com.dwurdy.heaphammer.diagnostics;

import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.LogManager;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Programmatic controller for Java Flight Recorder captures (Section 15.6, Section 27).
 *
 * <p>Flight Recorder is looked up at run time: it is an optional part of the JVM (missing from some
 * Java 8 builds and from trimmed runtimes), and one source then serves every Minecraft version.
 */
public class JfrTrigger {
    private static final Logger LOGGER = LogManager.getLogger(JfrTrigger.class);

    /** A {@code jdk.jfr.Recording}, or null while nothing is recorded. */
    private Object activeRecording;

    public static boolean isAvailable() {
        try {
            return (Boolean) Class.forName("jdk.jfr.FlightRecorder").getMethod("isAvailable").invoke(null);
        } catch (ReflectiveOperationException | LinkageError e) {
            return false;
        }
    }

    public synchronized boolean isRecording() {
        try {
            return activeRecording != null && "RUNNING".equals(String.valueOf(call("getState")));
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    public synchronized boolean start(String name) {
        if (!isAvailable()) {
            LOGGER.warn("Java Flight Recorder is not available on this JVM.");
            return false;
        }

        if (activeRecording != null) {
            LOGGER.warn("A JFR recording is already active.");
            return false;
        }

        try {
            Class<?> configurationType = Class.forName("jdk.jfr.Configuration");
            Object recording = Class.forName("jdk.jfr.Recording").getConstructor(configurationType)
                    .newInstance(configuration(configurationType));
            recording.getClass().getMethod("setName", String.class)
                    .invoke(recording, name != null ? name : "HeapHammer-Recording");
            recording.getClass().getMethod("start").invoke(recording);
            this.activeRecording = recording;
            LOGGER.info("Started JFR recording: {}", name);
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            LOGGER.error("Failed to start JFR recording", cause(e));
            return false;
        }
    }

    public synchronized Path dump(Path destinationDir, String filename) {
        if (activeRecording == null) {
            LOGGER.warn("Cannot dump JFR: no active recording.");
            return null;
        }

        try {
            Files.createDirectories(destinationDir);
            String name = (filename.endsWith(".jfr")) ? filename : filename + ".jfr";
            Path destFile = destinationDir.resolve(name);
            activeRecording.getClass().getMethod("dump", Path.class).invoke(activeRecording, destFile);
            LOGGER.info("Dumped JFR recording to {}", destFile);
            return destFile;
        } catch (ReflectiveOperationException | java.io.IOException e) {
            LOGGER.error("Failed to dump JFR recording to {}", destinationDir, cause(e));
            return null;
        }
    }

    public synchronized void stop() {
        if (activeRecording == null) {
            return;
        }
        try {
            call("stop");
            call("close");
            LOGGER.info("Stopped JFR recording.");
        } catch (ReflectiveOperationException e) {
            LOGGER.error("Error stopping JFR recording", cause(e));
        } finally {
            activeRecording = null;
        }
    }

    /** The detailed "profile" settings, or the JVM's default ones where that preset is missing. */
    private static Object configuration(Class<?> configurationType) throws ReflectiveOperationException {
        java.lang.reflect.Method byName = configurationType.getMethod("getConfiguration", String.class);
        try {
            return byName.invoke(null, "profile");
        } catch (InvocationTargetException e) {
            return byName.invoke(null, "default");
        }
    }

    private Object call(String method) throws ReflectiveOperationException {
        return activeRecording.getClass().getMethod(method).invoke(activeRecording);
    }

    private static Throwable cause(Throwable error) {
        return error instanceof InvocationTargetException && error.getCause() != null ? error.getCause() : error;
    }
}
