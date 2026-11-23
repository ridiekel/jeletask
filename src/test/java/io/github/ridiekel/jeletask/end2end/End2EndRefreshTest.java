package io.github.ridiekel.jeletask.end2end;

import io.github.ridiekel.jeletask.MockingTeletaskTestSupport;
import io.github.ridiekel.jeletask.mqtt.container.ha.Entity;
import io.github.ridiekel.jeletask.mqtt.listener.MqttProcessor;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SuppressWarnings("resource")
class End2EndRefreshTest extends MockingTeletaskTestSupport {
    private static final Set<String> WITHOUT_STATE = Set.of("unknown", "unavailable");

    /**
     * Home Assistant forgets the states when it loses the entities, and states are not retained by default: the refresh
     * is all that brings them back. That includes what nobody touches meanwhile, like a motor at rest or an input that
     * is not pressed.
     */
    @Test
    void aRefreshGivesEveryEntityItsState() {
        MqttProcessor processor = this.mqtt().processor();
        processor.removeConfig();
        Awaitility.await("entities removed").atMost(Duration.ofSeconds(20)).until(() -> this.ha().teletaskStates().isEmpty());

        // Like the bridge does when Home Assistant comes online
        processor.publishConfig();
        processor.publishConnectionStatus();
        processor.refreshStates();

        Awaitility.await("every entity has a state").atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            List<Entity> entities = this.ha().teletaskStates();
            assertThat(entities)
                    // A scene and a notify entity only get a state when they are used
                    .filteredOn(entity -> !entity.getEntity_id().startsWith("scene.") && !entity.getEntity_id().startsWith("notify."))
                    .filteredOn(entity -> WITHOUT_STATE.contains(entity.getState()))
                    .extracting(Entity::getEntity_id)
                    .isEmpty();
            assertThat(entities).extracting(Entity::getEntity_id).anyMatch(id -> id.startsWith("cover.")).anyMatch(id -> id.contains("input_10"));
        });
    }
}
