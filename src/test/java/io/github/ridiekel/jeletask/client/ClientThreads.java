package io.github.ridiekel.jeletask.client;

import org.awaitility.core.ConditionFactory;
import org.awaitility.core.ConditionTimeoutException;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.awaitility.Awaitility.await;

/**
 * The threads of the clients a test started.
 * <p>
 * Awaitility makes itself the default uncaught exception handler of the JVM while it waits. An io thread dying after its
 * test ended would fail whatever the next test waits for, also inside the client, so a test has to outlive its client.
 */
public final class ClientThreads {
    private static final Set<String> NAMES = Set.of("io", "keep-alive", "event-listener");

    private final Set<Thread> before = Thread.getAllStackTraces().keySet();

    /**
     * Waits without taking over the exceptions of other threads: an io thread may die in a test, that is what they are about.
     */
    public static ConditionFactory eventually() {
        return await().dontCatchUncaughtExceptions().atMost(Duration.ofSeconds(20));
    }

    public List<Thread> started() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> !this.before.contains(thread))
                .filter(thread -> NAMES.contains(thread.getName()))
                .toList();
    }

    public void awaitAllGone() {
        try {
            eventually().until(() -> started().isEmpty());
        } catch (ConditionTimeoutException e) {
            // Says which thread stayed and where it hangs: the timeout alone does not
            throw new AssertionError("Client threads still alive: " + stackTraces(), e);
        }
    }

    private String stackTraces() {
        StringBuilder traces = new StringBuilder();
        for (Thread thread : started()) {
            traces.append(System.lineSeparator()).append(thread.getName()).append(" (").append(thread.getState()).append(")");
            for (StackTraceElement element : thread.getStackTrace()) {
                traces.append(System.lineSeparator()).append("    at ").append(element);
            }
        }
        return traces.toString();
    }
}
