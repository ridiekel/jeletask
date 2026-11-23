package io.github.ridiekel.jeletask.client.spec;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.github.ridiekel.jeletask.client.builder.composer.MessageHandler;
import io.github.ridiekel.jeletask.client.builder.composer.MessageHandlerFactory;
import io.github.ridiekel.jeletask.client.spec.component.StringSensorSpec;
import io.github.ridiekel.jeletask.client.spec.state.State;
import io.github.ridiekel.jeletask.client.spec.state.impl.StringState;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.builder.EqualsBuilder;
import org.apache.commons.lang3.builder.HashCodeBuilder;
import org.apache.commons.lang3.builder.ReflectionToStringBuilder;
import org.apache.commons.lang3.builder.ToStringStyle;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.boot.ansi.AnsiColor;
import org.springframework.boot.ansi.AnsiOutput;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The central unit with the components of the TDS config JSON file, read by {@link io.github.ridiekel.jeletask.client.spec.config.CentralUnitConfigReader}.
 */
@Getter
@Setter
public class CentralUnit {
    /**
     * Logger responsible for logging and debugging statements.
     */
    private static final Logger LOG = LogManager.getLogger();
    private static final int BRIDGE_NUMBER = -1;

    private String host;
    private String version;
    private int port;
    private Map<Function, List<ComponentSpec>> componentsTypes = new LinkedHashMap<>();
    // Only ever built by getAllComponents(), which guards it: no setter that would bypass that
    @Setter(AccessLevel.NONE)
    private List<ComponentSpec> allComponents;
    private CentralUnitType type;
    private ComponentSpec bridge;
    private Map<String, ComponentSpec> deviceMap = new HashMap<>();

    public CentralUnitType getCentralUnitType() {
        return type;
    }

    public ComponentSpec getDevice(String device) {
        return this.deviceMap.computeIfAbsent(device, key -> {
            ComponentSpec deviceSpec = new StringSensorSpec();
            deviceSpec.setState(new StringState(this.getVersion()));
            deviceSpec.setNumber(deviceNumber(key));
            deviceSpec.setDescription(key);
            return deviceSpec;
        });
    }

    /**
     * Devices get a stable negative number derived from their name; it ends up in MQTT topics and HA unique ids.
     * Negating only positive hashes keeps {@code Integer.MIN_VALUE} as it is, exactly like the former
     * {@code Math.abs(hash) * -1} did, without relying on abs overflowing.
     */
    static int deviceNumber(String device) {
        int hash = device.hashCode();
        return hash > 0 ? -hash : hash;
    }

    public ComponentSpec getComponent(Function function, int number) {
        return getComponents(function).filter(c -> c.getNumber() == number).findAny().orElseThrow(() -> {
            LOG.debug(
                    AnsiOutput.toString(AnsiColor.YELLOW, "[EVENT  ] - {}", AnsiColor.DEFAULT, " - {}"),
                    String.format("[%s] - [%s] - [%s]", StringUtils.rightPad(function.toString(), 10), StringUtils.leftPad(String.valueOf(number), 3), StringUtils.leftPad("", 40)),
                    AnsiOutput.toString(AnsiColor.BLUE, "Component not found in config json", AnsiColor.DEFAULT)
            );
            return new ComponentNotFoundInConfigException(function + "(" + number + ") Not Found!");
        });
    }

    @JsonIgnore
    public Stream<ComponentSpec> getComponents(Function function) {
        return this.getAllComponents().stream().filter(c -> c.getFunction() == function);
    }

    /**
     * Built on the first call, and only handed out once it is complete: callers on other threads never see the list
     * while the bridge, the devices and the components are still being added to it.
     */
    @JsonIgnore
    public synchronized List<ComponentSpec> getAllComponents() {
        if (this.allComponents == null) {
            List<ComponentSpec> all = new ArrayList<>();

            all.add(getBridgeComponent());

            Map<String, ComponentSpec> devices = new HashMap<>();
            for (Map.Entry<Function, List<ComponentSpec>> components : componentsTypes.entrySet()) {
                List<ComponentSpec> componentsOfType = components.getValue();
                Set<ComponentSpec> deviceSpecs = componentsOfType.stream()
                        .filter(c -> c.getDevice() != null)
                        .map(c -> {
                            ComponentSpec device = this.getDevice(c.getDevice());
                            devices.put(c.getDevice(), device);
                            return device;
                        })
                        .collect(Collectors.toSet());
                all.addAll(deviceSpecs);

                all.addAll(componentsOfType);
            }

            devices.forEach((key, value) ->
                    ((StringState) value.getState()).setState(String.valueOf(all.stream().filter(c -> Objects.equals(c.getDevice(), key)).count())));

            this.componentsTypes = null; //We no longer need this, so we can free up some memory
            this.allComponents = all;
        }
        return this.allComponents;
    }

    private ComponentSpec getBridgeComponent() {
        if (this.bridge == null) {
            this.bridge = new StringSensorSpec();
            this.bridge.setState(new StringState(this.getVersion()));
            this.bridge.setNumber(BRIDGE_NUMBER);
            this.bridge.setDescription("Teletask2MQTT Bridge");
        }
        return this.bridge;
    }

    @JsonIgnore
    public MessageHandler getMessageHandler() {
        return MessageHandlerFactory.getMessageHandler(this.getCentralUnitType());
    }

    @SuppressWarnings("java:S1452") // the state type depends on the function at runtime; there is no single type argument
    public State<?> stateFromMessage(Function function, int number, String message) {
        return this.getMessageHandler().getFunctionConfig(function).getStateCalculator(this.getComponent(function, number)).stateFromMessage(message);
    }

    public ComponentSpec getBridge() {
        return this.getComponent(Function.SENSOR, BRIDGE_NUMBER);
    }

    public static final class ComponentNotFoundInConfigException extends RuntimeException {
        public ComponentNotFoundInConfigException(String message) {
            super(message);
        }
    }

    @Override
    public String toString() {
        return new ReflectionToStringBuilder(this, ToStringStyle.JSON_STYLE).setExcludeFieldNames("componentsTypes", "allComponents").toString();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;

        if (o == null || getClass() != o.getClass()) return false;

        CentralUnit that = (CentralUnit) o;

        return new EqualsBuilder().append(port, that.port).append(host, that.host).append(type, that.type).isEquals();
    }

    @Override
    public int hashCode() {
        return new HashCodeBuilder(17, 37).append(host).append(port).append(type).toHashCode();
    }
}

