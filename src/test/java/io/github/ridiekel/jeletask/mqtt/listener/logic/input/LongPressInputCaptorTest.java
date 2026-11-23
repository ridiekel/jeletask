package io.github.ridiekel.jeletask.mqtt.listener.logic.input;

import io.github.ridiekel.jeletask.client.builder.composer.config.statecalculator.InputStateCalculator;
import io.github.ridiekel.jeletask.client.spec.ComponentSpec;
import io.github.ridiekel.jeletask.client.spec.Function;
import io.github.ridiekel.jeletask.client.spec.TestComponents;
import io.github.ridiekel.jeletask.client.spec.component.InputSpec;
import io.github.ridiekel.jeletask.client.spec.state.State;
import io.github.ridiekel.jeletask.client.spec.state.impl.InputState;
import io.github.ridiekel.jeletask.mqtt.listener.MqttPublisher;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LongPressInputCaptorTest {
    private TestMqttProcessor testProcessor;
    private LongPressInputCaptor captor;
    private ComponentSpec testComponent;

    @BeforeEach
    void setUp() {
        testProcessor = new TestMqttProcessor();
        captor = new LongPressInputCaptor(testProcessor);
        testComponent = TestComponents.of(Function.INPUT, new InputState(InputStateCalculator.ValidInputState.OPEN), 1);
        testComponent.setDescription("Test Button");
        ((InputSpec) testComponent).setLongPressDurationMillis(500);
    }

    @Test
    @Timeout(2)
    void testShortPress_PublishesShortPressAndReset() throws InterruptedException {
        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.CLOSED));

        captor.update(testComponent);
        holdButtonFor(100);

        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.OPEN));
        captor.update(testComponent);

        testProcessor.waitForPublications(2, 500);

        List<InputState> published = testProcessor.getPublishedStates();
        assertEquals(2, published.size(), "Should publish SHORT_PRESS and NOT_PRESSED");

        assertEquals(InputStateCalculator.ValidInputState.SHORT_PRESS,
                published.get(0).getState(), "First publication should be SHORT_PRESS");
        assertEquals(InputStateCalculator.ValidInputState.NOT_PRESSED,
                published.get(1).getState(), "Second publication should be NOT_PRESSED (reset)");

        Long pressDuration = ((LongPressInputCaptor.Captor) published.get(0)).getPressDurationMillis();
        assertTrue(pressDuration >= 100 && pressDuration < 500,
                "Press duration should be ~100ms, was: " + pressDuration);
    }

    @Test
    @Timeout(2)
    void testLongPress_AutoTriggersWhenThresholdReached() throws InterruptedException {
        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.CLOSED));
        captor.update(testComponent);

        boolean completed = testProcessor.waitForPublications(2, 1000);
        assertTrue(completed, "Should receive 2 publications within timeout");

        List<InputState> published = testProcessor.getPublishedStates();
        assertEquals(2, published.size(), "Should publish LONG_PRESS and NOT_PRESSED");

        assertEquals(InputStateCalculator.ValidInputState.LONG_PRESS,
                published.get(0).getState(),
                "First publication should be LONG_PRESS, got: " + published.get(0).getState());
        assertEquals(InputStateCalculator.ValidInputState.NOT_PRESSED,
                published.get(1).getState(),
                "Second publication should be NOT_PRESSED, got: " + published.get(1).getState());

        Long pressDuration = ((LongPressInputCaptor.Captor) published.get(0)).getPressDurationMillis();
        assertTrue(pressDuration >= 500,
                "Press duration should be >= 500ms, was: " + pressDuration);
    }

    @Test
    @Timeout(2)
    void testLongPressWithManualRelease_StillPublishesCorrectly() throws InterruptedException {
        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.CLOSED));

        captor.update(testComponent);

        testProcessor.waitForPublications(2, 1000);

        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.OPEN));
        captor.update(testComponent);

        staysAt(2, 100);

        List<InputState> published = testProcessor.getPublishedStates();
        assertEquals(2, published.size(),
                "Should only have LONG_PRESS + NOT_PRESSED (manual release ignored)");
        assertEquals(InputStateCalculator.ValidInputState.LONG_PRESS, published.get(0).getState());
        assertEquals(InputStateCalculator.ValidInputState.NOT_PRESSED, published.get(1).getState());
    }

    @Test
    @Timeout(3)
    void testConsecutivePresses_EachResetsCorrectly() throws InterruptedException {
        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.CLOSED));
        captor.update(testComponent);
        holdButtonFor(100);
        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.OPEN));
        captor.update(testComponent);

        testProcessor.waitForPublications(2, 500);
        assertEquals(2, testProcessor.getPublishedStates().size(), "First press should publish 2 states");

        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.CLOSED));
        captor.update(testComponent);

        testProcessor.waitForPublications(4, 1000);

        List<InputState> allPublished = testProcessor.getPublishedStates();
        assertEquals(4, allPublished.size(), "Should have 2 press cycles = 4 publications");

        assertEquals(InputStateCalculator.ValidInputState.SHORT_PRESS, allPublished.get(0).getState());
        assertEquals(InputStateCalculator.ValidInputState.NOT_PRESSED, allPublished.get(1).getState());
        assertEquals(InputStateCalculator.ValidInputState.LONG_PRESS, allPublished.get(2).getState());
        assertEquals(InputStateCalculator.ValidInputState.NOT_PRESSED, allPublished.get(3).getState());
    }

    @Test
    @Timeout(2)
    void testOpenWithoutPress_PublishesNotPressed() {
        // What a refresh of the states reports for an input that nobody presses
        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.OPEN));

        captor.update(testComponent);
        captor.update(testComponent);
        staysAt(2, 200);

        assertThat(testProcessor.getPublishedStates()).extracting(InputState::getState)
                .containsExactly(InputStateCalculator.ValidInputState.NOT_PRESSED, InputStateCalculator.ValidInputState.NOT_PRESSED);
    }

    @Test
    @Timeout(3)
    void testOpenRepeatedAfterAPress_PublishesNotPressedAgain() throws InterruptedException {
        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.CLOSED));
        captor.update(testComponent);
        holdButtonFor(100);
        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.OPEN));
        captor.update(testComponent);
        assertTrue(testProcessor.waitForPublications(2, 500), "Should publish SHORT_PRESS and NOT_PRESSED");

        // The refresh of the states after the press
        captor.update(testComponent);
        staysAt(3, 200);

        assertEquals(InputStateCalculator.ValidInputState.NOT_PRESSED, testProcessor.getPublishedStates().get(2).getState());
    }

    @Test
    @Timeout(2)
    void testVeryShortPress_StillDetectedCorrectly() throws InterruptedException {
        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.CLOSED));

        captor.update(testComponent);
        holdButtonFor(10);
        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.OPEN));
        captor.update(testComponent);

        testProcessor.waitForPublications(2, 500);

        List<InputState> published = testProcessor.getPublishedStates();
        assertEquals(2, published.size());
        assertEquals(InputStateCalculator.ValidInputState.SHORT_PRESS, published.get(0).getState());

        Long pressDuration = ((LongPressInputCaptor.Captor) published.get(0)).getPressDurationMillis();
        assertTrue(pressDuration < 500, "Very short press should be < 500ms");
    }

    @Test
    @Timeout(3)
    void testClosedRepeatedWhileHeld_DoesNotRestartThePress() throws InterruptedException {
        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.CLOSED));
        captor.update(testComponent);
        holdButtonFor(300);

        // The periodic refresh of the states reports the input as closed again while it is still held
        captor.update(testComponent);

        assertTrue(testProcessor.waitForPublications(2, 1000), "Should receive 2 publications within timeout");

        List<InputState> published = testProcessor.getPublishedStates();
        assertEquals(InputStateCalculator.ValidInputState.LONG_PRESS, published.get(0).getState(),
                "The press is measured from the first CLOSED, not from the repeated one");
        assertEquals(InputStateCalculator.ValidInputState.NOT_PRESSED, published.get(1).getState());
        staysAt(2, 700);
    }

    @Test
    @Timeout(4)
    void testClosedRepeatedAfterLongPress_DoesNotPressAgainUntilReleased() throws InterruptedException {
        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.CLOSED));
        captor.update(testComponent);
        assertTrue(testProcessor.waitForPublications(2, 1000), "Should receive 2 publications within timeout");

        // Still held: the periodic refresh of the states reports the input as closed again
        captor.update(testComponent);
        staysAt(2, 700);

        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.OPEN));
        captor.update(testComponent);
        staysAt(2, 100);

        // Once released, the next press counts again
        testComponent.setState(new InputState(InputStateCalculator.ValidInputState.CLOSED));
        captor.update(testComponent);
        assertTrue(testProcessor.waitForPublications(4, 1000), "Should receive 4 publications within timeout");
        assertEquals(InputStateCalculator.ValidInputState.LONG_PRESS, testProcessor.getPublishedStates().get(2).getState());
    }

    // The captor measures the press with System.currentTimeMillis() and has no injectable clock,
    // so letting real time pass while the button is closed is the input of the test, not a wait for a result
    @SuppressWarnings("java:S2925")
    private static void holdButtonFor(long millis) throws InterruptedException {
        Thread.sleep(millis);
    }

    private void staysAt(int count, long millis) {
        Awaitility.await("publications stay at " + count)
                .during(millis, TimeUnit.MILLISECONDS)
                .atMost(millis + 500, TimeUnit.MILLISECONDS)
                .until(() -> testProcessor.getPublishedStates().size() == count);
    }

    /**
     * Thread-safe test stub for MqttProcessor that captures published states
     */
    private static class TestMqttProcessor implements MqttPublisher {
        private final List<InputState> publishedStates = new CopyOnWriteArrayList<>();
        private final Object lock = new Object();

        @Override
        public void publishState(ComponentSpec component, State<?> state) {
            synchronized (lock) {
                publishedStates.add((InputState) state);
                lock.notifyAll(); // Wake up waiting threads
            }
        }

        public List<InputState> getPublishedStates() {
            synchronized (lock) {
                return new ArrayList<>(publishedStates);
            }
        }

        /**
         * Wait until the expected number of publications have been received
         * @param expectedCount Number of publications to wait for
         * @param timeoutMillis Maximum time to wait in milliseconds
         * @return true if expected count was reached, false if timeout
         */
        public boolean waitForPublications(int expectedCount, long timeoutMillis) throws InterruptedException {
            long deadline = System.currentTimeMillis() + timeoutMillis;
            synchronized (lock) {
                while (publishedStates.size() < expectedCount) {
                    long remaining = deadline - System.currentTimeMillis();
                    if (remaining <= 0) {
                        return false; // Timeout
                    }
                    lock.wait(remaining);
                }
                return true;
            }
        }
    }
}
