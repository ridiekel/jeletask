package io.github.ridiekel.jeletask.mqtt.listener;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import io.github.ridiekel.jeletask.HealthCheck;
import io.github.ridiekel.jeletask.Teletask2MqttConfigurationProperties;
import io.github.ridiekel.jeletask.client.TeletaskClient;
import io.github.ridiekel.jeletask.client.listener.StateChangeListener;
import io.github.ridiekel.jeletask.client.spec.CentralUnit;
import io.github.ridiekel.jeletask.client.spec.ComponentSpec;
import io.github.ridiekel.jeletask.client.spec.Function;
import io.github.ridiekel.jeletask.client.spec.component.InputSpec;
import io.github.ridiekel.jeletask.client.spec.state.State;
import io.github.ridiekel.jeletask.mqtt.listener.command.MQTTMessageToTeletaskCommand;
import io.github.ridiekel.jeletask.mqtt.listener.homeassistant.HomeAssistentAutoConfig;
import io.github.ridiekel.jeletask.mqtt.listener.homeassistant.config.HAConfig;
import io.github.ridiekel.jeletask.mqtt.listener.homeassistant.config.HAConfigParameters;
import io.github.ridiekel.jeletask.mqtt.listener.logic.input.LongPressInputCaptor;
import io.github.ridiekel.jeletask.mqtt.listener.logic.motor.MotorProgressor;
import io.github.ridiekel.jeletask.utilities.StringUtilities;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import io.github.ridiekel.jeletask.utilities.Wait;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ansi.AnsiColor;
import org.springframework.boot.ansi.AnsiOutput;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.github.ridiekel.jeletask.mqtt.listener.MqttLogger.*;
import static io.github.ridiekel.jeletask.mqtt.listener.homeassistant.config.HAConfigParameters.componentTopic;

@Service
public class MqttProcessor implements StateChangeListener, MqttPublisher {
    private static final Logger LOG = LogManager.getLogger();

    private static final String ONLINE = "online";
    private static final String OFFLINE = "offline";
    private static final String STATUS = "STATUS";

    private static final Pattern INVALID_CHARS = Pattern.compile("[^a-zA-Z0-9_-]");

    private final CentralUnit centralUnit;
    private final TeletaskClient teletaskClient;
    private final ConnectedStatus connectedStatus = new ConnectedStatus();
    private final HomeAssistentAutoConfig homeAssistentAutoConfig;
    private static final ScheduledExecutorService EXECUTOR = Executors.newSingleThreadScheduledExecutor();
    // Apart from EXECUTOR: a resubscribe that waits for the broker must not hold back the commands queued there
    private static final ScheduledExecutorService RECONNECT_EXECUTOR = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("mqtt-reconnect").daemon().factory());
    private static final int RESUBSCRIBE_ATTEMPTS = 5;
    // A reply of the broker that never comes must not hang the calling thread for good
    static final Duration MQTT_TIME_TO_WAIT = Duration.ofSeconds(10);
    private static final long COMMAND_POLL_MILLIS = 50;

    private PingMesage pingMesage;
    private volatile boolean lastPingSucceeded = true;
    // Replaced by the thread that keeps trying to start, read by all the others.
    // Only the reference changes hands, and that is what volatile is for: a connection takes calls from any thread.
    @SuppressWarnings("java:S3077")
    private volatile MqttConnection mqttClient;
    @Getter
    private final String prefix;
    @Getter
    private final String teletaskIdentifier;

    private final MotorProgressor motorProgressor;
    private final LongPressInputCaptor longPressInputCaptor;
    // The state published last on each state topic
    private final Map<String, String> publishedStates = new ConcurrentHashMap<>();
    @Getter
    private final Teletask2MqttConfigurationProperties configuration;
    private final IntConsumer exitHandler;
    private final MqttConnection.Factory mqttClientFactory;
    // As long as TeletaskClientImpl waits for its startup
    @Setter(AccessLevel.PACKAGE)
    private Duration commandMaxWait = Duration.ofSeconds(30);
    @Setter(AccessLevel.PACKAGE)
    private Duration resubscribeDelay = Duration.ofSeconds(5);
    @Setter(AccessLevel.PACKAGE)
    private Duration startupRetryDelay = Duration.ofSeconds(10);
    // Home Assistant subscribes to the state topic of an entity only a moment after its discovery config: it collects
    // subscriptions until none was added for 0.1 seconds. States are not retained by default, so a state published
    // before that is lost, and one that never changes would stay unknown.
    @Setter(AccessLevel.PACKAGE)
    private Duration stateDelayAfterConfig = Duration.ofSeconds(1);
    // Between two config messages, so a broker or Home Assistant does not get them all in one burst
    @Setter(AccessLevel.PACKAGE)
    private Duration configPublishInterval = Duration.ofMillis(100);
    // The broker sends the retained messages right after subscribing, this gives it a moment to send them all
    @Setter(AccessLevel.PACKAGE)
    private Duration staleConfigCollectTime = Duration.ofSeconds(1);

    // Required: with more than one constructor, Spring otherwise looks for a no-arg one.
    @Autowired
    public MqttProcessor(CentralUnit centralUnit,
                         TeletaskClient teletaskClient,
                         Teletask2MqttConfigurationProperties configuration
    ) {
        this(centralUnit, teletaskClient, configuration, System::exit, HiveMqConnection::new);
    }

    MqttProcessor(CentralUnit centralUnit,
                  TeletaskClient teletaskClient,
                  Teletask2MqttConfigurationProperties configuration,
                  IntConsumer exitHandler,
                  MqttConnection.Factory mqttClientFactory
    ) {
        this.exitHandler = exitHandler;
        this.mqttClientFactory = mqttClientFactory;
        this.centralUnit = centralUnit;
        this.teletaskClient = teletaskClient;
        this.teletaskClient.registerStateChangeListener(this);
        this.configuration = configuration;
        this.motorProgressor = new MotorProgressor(configuration.getPublish().getMotorPositionInterval(), this::publishState);
        this.longPressInputCaptor = new LongPressInputCaptor(this);

        this.prefix = removeInvalid(configuration.getMqtt().getPrefix(), this.configuration.getMqtt().getClientId());

        this.teletaskIdentifier = resolveTeletaskIdentifier(centralUnit, configuration);

        LOG.info(() -> String.format("teletask id: '%s'", this.teletaskIdentifier));
        LOG.info(() -> String.format("host: '%s'", this.configuration.getMqtt().getHost()));
        LOG.info(() -> String.format("port: '%s'", this.configuration.getMqtt().getPort()));
        LOG.info(() -> String.format("clientId: '%s'", this.configuration.getMqtt().getClientId()));
        LOG.info(() -> String.format("retained: '%s'", configuration.getMqtt().isRetained()));
        LOG.info(() -> String.format("prefix: '%s'", this.prefix));
        LOG.info(() -> String.format("Remote stop topic: '%s'", this.getRemoteStopTopic()));
        LOG.info(() -> String.format("Remote refresh states topic: '%s'", this.getRemoteRefreshTopic()));

        this.homeAssistentAutoConfig = new HomeAssistentAutoConfig(this.configuration, this.centralUnit, this.getBaseTopic(), this.teletaskIdentifier);

        new Timer("motor-service").schedule(motorProgressor, 0, configuration.getPublish().getMotorPositionInterval());

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            this.teletaskClient.disconnect();
            this.checkAndPublishConnectedStatus();
        }));
    }

    private void scheduleGroupGet(Teletask2MqttConfigurationProperties configuration) {
        if (configuration.getPublish().getStatesInterval() > 0) {
            LOG.info(() -> String.format("Scheduling force refresh every %s second(s)", configuration.getPublish().getStatesInterval()));
            long intervalMillis = TimeUnit.SECONDS.toMillis(configuration.getPublish().getStatesInterval());
            new Timer("groupget-service").schedule(new TimerTask() {
                @Override
                public void run() {
                    LOG.info(() -> "Forcing refresh of states...");
                    try {
                        teletaskClient.groupGet();
                    } catch (RuntimeException e) {
                        // An exception would end this timer for good, also when the central unit is merely away for now
                        LOG.warn("Could not refresh states: {}", e.getMessage());
                    }
                }
            }, intervalMillis, intervalMillis);
        }
    }

    /**
     * A broker that is not there yet does not stop the bridge: it keeps trying until the broker answers. Only with
     * exit on disconnect the startup fails, like a lost connection ends the process there.
     * <p>
     * The first attempt runs here, so a startup that works is complete when this returns. The later ones run on a
     * thread of their own: Spring holds its startup lock while this method runs, and a shutdown would wait for it.
     */
    @EventListener(classes = {ContextRefreshedEvent.class})
    @Order(200)
    public void startup() {
        try {
            this.connectAndPrepare();
        } catch (MqttConnectionException e) {
            if (this.configuration.getMqtt().isExitOnDisconnect()) {
                throw new IllegalStateException(e);
            }
            this.logStartupFailure(1, e);
            Thread.ofPlatform().name("mqtt-startup").daemon().start(this::keepTryingToStart);
            return;
        }
        this.teletaskClient.groupGet();
        scheduleGroupGet(configuration);
    }

    private void connectAndPrepare() throws MqttConnectionException {
        try {
            this.configureAndConnectMqtt();
            this.removeStaleConfig();
            this.publishConfig();
            this.subscribe();
        } catch (MqttConnectionException e) {
            // A step after the connect may have failed: the next attempt starts over with a connection of its own
            this.mqttClient.close();
            throw e;
        }
    }

    private void keepTryingToStart() {
        try {
            int attempt = 2;
            while (!this.connectedAndPreparedAfterDelay(attempt)) {
                attempt++;
            }
            this.teletaskClient.groupGet();
            scheduleGroupGet(configuration);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            // Nobody is left to start the bridge, so leave that to the restart policy of the container
            LOG.error("Startup failed: {}", e.getMessage(), e);
            this.exitHandler.accept(1);
        }
    }

    private boolean connectedAndPreparedAfterDelay(int attempt) throws InterruptedException {
        Thread.sleep(this.startupRetryDelay.toMillis());
        try {
            this.connectAndPrepare();
            return true;
        } catch (MqttConnectionException e) {
            this.logStartupFailure(attempt, e);
            return false;
        }
    }

    private void logStartupFailure(int attempt, MqttConnectionException e) {
        log(LOG::warn, What.CONNECTION, STATUS, String.format("Could not start on MQTT (attempt %d): %s. Trying again in %d second(s)", attempt, e.getMessage(), this.startupRetryDelay.toSeconds()));
    }

    private static String resolveTeletaskIdentifier(CentralUnit centralUnit, Teletask2MqttConfigurationProperties configuration) {
        return removeInvalid(configuration.getCentral().getId(), removeInvalid(centralUnit.getHost() + "_" + centralUnit.getPort(), "impossible"));
    }

    private static String removeInvalid(String value, String defaultValue) {
        return Optional.ofNullable(value).map(String::trim).filter(u -> !u.isEmpty()).map(u -> INVALID_CHARS.matcher(u).replaceAll("_")).orElseGet(() -> removeInvalid(defaultValue, "<not_found>"));
    }

    private void configureAndConnectMqtt() throws MqttConnectionException {
        String brokerUrl = MqttTls.brokerUrl(this.configuration.getMqtt());
        String clientId = this.configuration.getMqtt().getClientId();

        String username = Optional.ofNullable(configuration.getMqtt().getUsername()).map(String::trim).filter(u -> !u.isEmpty()).orElse(null);
        // Empty is the default of application.yml: no password, like an empty username is no username
        String password = Optional.ofNullable(configuration.getMqtt().getPassword()).filter(p -> !p.isEmpty()).orElse(null);

        log(LOG::info, What.CONNECTION, STATUS, String.format("Connecting to MQTT (brokerUrl=%s, clientId=%s, username=%s, password_provided=%s, ca_file=%s)...)", brokerUrl, clientId, username, password != null, !this.configuration.getMqtt().isSsl() ? "-" : MqttTls.caFile(this.configuration.getMqtt()).map(Path::toString).orElse("<jvm trust store>")));

        this.mqttClient = this.mqttClientFactory.create();
        this.mqttClient.connect(this.connectionSettings(username, password), new MqttConnection.Listener() {
            @Override
            public void connectionLost(Throwable cause) {
                log(LOG::warn, What.CONNECTION, STATUS, "Connection lost!");
                if (configuration.getMqtt().isExitOnDisconnect()) {
                    exitHandler.accept(5);
                }
            }

            @Override
            public void connected(boolean reconnect) {
                log(LOG::info, What.CONNECTION, STATUS, String.format("Connected to MQTT (reconnect=%s, brokerUrl=%s, clientId=%s, username=%s, password_provided=%s)...)", reconnect, brokerUrl, clientId, username, password != null));
                if (reconnect) {
                    // A restarted broker may have lost what it retained, so the next refresh publishes every state again
                    forgetPublishedStates();
                    // A restarted broker may have lost our session. Subscribing again is harmless when it did not.
                    // Not in this callback thread: it also hands out the incoming messages.
                    RECONNECT_EXECUTOR.execute(() -> {
                        resubscribe(1);
                        // The broker published our last will when the connection dropped, so overwrite it right away.
                        publishConnectionStatus();
                    });
                }
            }
        });
    }

    /**
     * The last will marks every entity unavailable in Home Assistant when the bridge disappears without disconnecting
     * (crash, kill, network or power loss). The broker sends it once the keep alive expires.
     */
    public MqttConnectionSettings connectionSettings(String username, String password) {
        if (username == null && password != null) {
            log(LOG::warn, What.CONNECTION, STATUS, "A password without a username is not sent: MQTT 3.1.1 only allows a password together with a username");
        }
        return new MqttConnectionSettings(
                this.configuration.getMqtt(),
                this.configuration.getMqtt().getClientId(),
                username,
                username == null ? null : password,
                Duration.ofSeconds(10),
                Duration.ofSeconds(5),
                Duration.ofSeconds(1),
                Duration.ofSeconds(10),
                MQTT_TIME_TO_WAIT,
                this.getAvailabilityTopic(),
                OFFLINE
        );
    }

    /**
     * A subscribe that times out leaves the connection up, so no new reconnect would ever try again.
     */
    private void resubscribe(int attempt) {
        try {
            subscribe();
        } catch (MqttConnectionException e) {
            boolean again = attempt < RESUBSCRIBE_ATTEMPTS && this.mqttClient.isConnected();
            log(LOG::error, What.CONNECTION, STATUS, String.format("Could not subscribe again after reconnect (attempt %d of %d%s): %s", attempt, RESUBSCRIBE_ATTEMPTS, again ? ", trying again" : "", e.getMessage()));
            if (again) {
                RECONNECT_EXECUTOR.schedule(() -> resubscribe(attempt + 1), this.resubscribeDelay.toMillis(), TimeUnit.MILLISECONDS);
            }
        }
    }

    /**
     * Completes once the reconnect work submitted so far is done.
     */
    static CompletableFuture<Void> afterReconnectWork() {
        return CompletableFuture.runAsync(() -> {
        }, RECONNECT_EXECUTOR);
    }

    private void subscribe() throws MqttConnectionException {
        this.subscribe(this.getBaseTopic() + "/+/+/set", (topic, message) -> {
            long arrived = System.nanoTime();
            EXECUTOR.execute(() -> this.executeCommand(topic, message, arrived));
        });
        this.subscribe(getPingTopic(), (_, _) -> {
            if (this.pingMesage != null) {
                this.pingMesage.setReceived(Instant.now());
            }
        });
        this.subscribe(getRemoteStopTopic(), (_, message) -> {
            LOG.debug(() -> String.format("Stopping the service: %s", Optional.ofNullable(message).map(MqttConnection.Message::toString).orElse("<no reason provided>")));
            this.exitHandler.accept(0);
        });
        this.subscribe(getRemoteRefreshTopic(), (_, message) -> {
            LOG.debug(() -> String.format("Refreshing states: %s", Optional.ofNullable(message).map(MqttConnection.Message::toString).orElse("<no reason provided>")));
            EXECUTOR.execute(this::refreshStates);
        });
        this.subscribe("homeassistant/status", (_, message) -> {
            LOG.debug(() -> String.format("Home assistent 'birth'/'last will' message: %s", message));
            if (message != null && Objects.equals(message.toString(), ONLINE)) {
                long seconds = ThreadLocalRandom.current().nextInt(2, 6);
                LOG.info(AnsiOutput.toString(AnsiColor.BRIGHT_WHITE, "Received online message from Home Assistant, sending config and refreshing states in " + seconds + " seconds", AnsiColor.DEFAULT));
                EXECUTOR.schedule(() -> {
                    this.publishConfig();
                    this.publishConnectionStatus();
                    this.refreshStates();
                }, seconds, TimeUnit.SECONDS);
            }
        });
    }

    /**
     * A command waits for the central unit at most {@link #commandMaxWait}, counted from its arrival and not from its turn
     * in the queue: commands that piled up during an outage are not executed long after someone asked for them.
     */
    private void executeCommand(String topic, MqttConnection.Message message, long arrivedNanos) {
        if (!this.teletaskClient.isConnected()) {
            LOG.info(() -> String.format("MQTT topic '%s' waits for the central unit -- %s", topic, message));
        }
        if (!this.awaitCentralUnit(arrivedNanos)) {
            LOG.warn(() -> String.format("MQTT topic '%s' not executed: waited %d seconds for the central unit -- %s", topic, this.commandMaxWait.toSeconds(), message));
            return;
        }
        new MQTTMessageToTeletaskCommand(this.teletaskClient, this.prefix, this.teletaskIdentifier).arrived(topic, message);
    }

    private boolean awaitCentralUnit(long arrivedNanos) {
        while (!this.teletaskClient.isConnected()) {
            if (System.nanoTime() - arrivedNanos >= this.commandMaxWait.toNanos()) {
                return false;
            }
            try {
                Thread.sleep(COMMAND_POLL_MILLIS);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    private void subscribe(String topic, MqttConnection.MessageHandler target) throws MqttConnectionException {
        log(LOG::info, What.CONFIG, "SUBSCRIBE", topic);
        this.mqttClient.subscribe(topic, target);
    }

    private String getPingTopic() {
        return this.getBaseTopic() + "/ping";
    }

    private String getRemoteStopTopic() {
        return getBaseTopic() + "/stop";
    }

    private String getRemoteRefreshTopic() {
        return getBaseTopic() + "/refresh";
    }

    /**
     * The components Home Assistant gets an entity for. Not a display message: it only shows text on the displays when
     * something publishes to its set topic, there is nothing for Home Assistant to discover.
     */
    private Stream<? extends ComponentSpec> discoverableComponents() {
        return this.centralUnit.getAllComponents().stream().filter(component -> this.homeAssistentAutoConfig.toConfig(component) != null);
    }

    public void publishConfig() {
        // Whoever reads the config may be new, or lost its entities and with them their states
        this.forgetPublishedStates();
        this.discoverableComponents().sorted(Comparator.comparing(ComponentSpec::getNumber).thenComparing(ComponentSpec::getFunction)).forEach(component -> {
            HAConfig.MQTTConfigTopic config = this.homeAssistentAutoConfig.toConfig(component).getMqttConfigTopic();
            this.publish(
                    What.CONFIG,
                    getLoggingStringForComponent(component),
                    config.topic(),
                    config.message(),
                    // Always retained, so Home Assistant finds the entities even when it misses our reaction to its birth message.
                    true,
                    this.getConfiguration().getLog().isHaconfigEnabled() ? LOG::info : LOG::debug
            );
            this.sleepUnlessInterrupted(this.configPublishInterval);
        });
        // Whoever calls this publishes states next, like the ones below: not before Home Assistant listens for them
        this.sleepUnlessInterrupted(this.stateDelayAfterConfig);
        checkAndPublishConnectedStatus();
        this.centralUnit.getAllComponents().stream().filter(c -> c.getNumber() < 0).sorted(Comparator.comparing(ComponentSpec::getNumber).thenComparing(ComponentSpec::getFunction)).forEach(component -> this.publishState(component, component.getState()));
    }

    private void sleepUnlessInterrupted(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Every state again, changed or not.
     */
    public void refreshStates() {
        this.forgetPublishedStates();
        this.teletaskClient.groupGet();
    }

    /**
     * Clears the retained config of components that are no longer configured, or whose Home Assistant type changed.
     * Otherwise the broker keeps handing them to Home Assistant, which brings the entities back after every restart.
     * <p>
     * Finds the old config in two ways: the retained config topics with the node id of this bridge, and the list of
     * config topics this bridge published last time. That list survives a change of the central id or the prefixes,
     * because it is kept under the MQTT client id.
     */
    public void removeStaleConfig() throws MqttConnectionException {
        Set<String> current = this.discoverableComponents()
                .map(component -> this.homeAssistentAutoConfig.toConfig(component).getMqttConfigTopic().topic())
                .collect(Collectors.toSet());

        Set<String> previous = ConcurrentHashMap.newKeySet();
        String filter = this.homeAssistentAutoConfig.configTopicFilter();
        String discoveryTopicsTopic = this.getDiscoveryTopicsTopic();
        this.mqttClient.subscribe(filter, (topic, message) -> {
            // An empty payload means the config was cleared already
            if (message.retained() && message.payload().length > 0) {
                previous.add(topic);
            }
        });
        this.mqttClient.subscribe(discoveryTopicsTopic, (_, message) -> {
            if (message.retained() && message.payload().length > 0) {
                previous.addAll(readDiscoveryTopics(message));
            }
        });
        try {
            Thread.sleep(this.staleConfigCollectTime);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        } finally {
            this.mqttClient.unsubscribe(filter, discoveryTopicsTopic);
        }

        previous.stream()
                .filter(topic -> !current.contains(topic))
                // Only ever clear config topics, whatever ended up in the list
                .filter(topic -> topic.endsWith("/config"))
                .sorted()
                .forEach(topic -> this.publish(What.CONFIG, () -> padded("STALE"), topic, "", true, LOG::info));

        this.publishDiscoveryTopics(current);
    }

    private static List<String> readDiscoveryTopics(MqttConnection.Message message) {
        try {
            return StringUtilities.OBJECT_MAPPER.readValue(message.payload(), new TypeReference<>() {
            });
        } catch (IOException e) {
            LOG.warn(() -> "Ignoring the list of previously published discovery topics, it is not readable: " + e.getMessage());
            return List.of();
        }
    }

    private void publishDiscoveryTopics(Set<String> topics) {
        try {
            this.publish(What.CONFIG, () -> padded("TOPICS"), this.getDiscoveryTopicsTopic(), StringUtilities.OBJECT_MAPPER.writeValueAsString(topics.stream().sorted().toList()), true, LOG::debug);
        } catch (JsonProcessingException e) {
            LOG.error(e);
        }
    }

    /**
     * Not based on the central id or the prefixes, so it can still be found after those changed.
     */
    public String getDiscoveryTopicsTopic() {
        return "teletask2mqtt/bridges/" + removeInvalid(this.getConfiguration().getMqtt().getClientId(), "teletask2mqtt") + "/discovery";
    }

    public void removeConfig() {
        this.discoverableComponents().sorted(Comparator.comparing(ComponentSpec::getNumber).thenComparing(ComponentSpec::getFunction).reversed()).forEach(component -> {
            HAConfig.MQTTConfigTopic config = this.homeAssistentAutoConfig.toConfig(component).getMqttConfigTopic();
            this.publish(
                    What.CONFIG,
                    getLoggingStringForComponent(component),
                    config.topic(),
                    "",
                    // Retained, an empty retained message is what clears the retained config.
                    true,
                    this.getConfiguration().getLog().isHaconfigEnabled() ? LOG::info : LOG::debug
            );
            this.sleepUnlessInterrupted(this.configPublishInterval);
        });
    }

    @Scheduled(fixedDelay = 5, timeUnit = TimeUnit.SECONDS)
    public void checkAndPublishConnectedStatus() {
        boolean currentConnectionStatus = this.teletaskClient.isConnected();
        if (currentConnectionStatus != connectedStatus.connected) {
            connectedStatus.connected = currentConnectionStatus;
            connectedStatus.since = Instant.now();
            connectedStatus.nextPublish = Instant.now().plus(1, ChronoUnit.MINUTES);
            publishConnectionStatus();
        } else if (connectedStatus.nextPublish.isBefore(Instant.now())) {
            connectedStatus.nextPublish = Instant.now().plus(1, ChronoUnit.MINUTES);
            publishConnectionStatus();
        }
        writeHealth();
    }

    private void writeHealth() {
        boolean mqttConnected = this.mqttClient != null && this.mqttClient.isConnected() && this.lastPingSucceeded;
        try {
            HealthCheck.getDefault().write(connectedStatus.connected, mqttConnected);
        } catch (IOException e) {
            LOG.warn(() -> "Could not write health status: " + e.getMessage());
        }
    }

    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.MINUTES, initialDelayString = "15S")
    public void pingMqtt() {
        try {
            this.pingMesage = new PingMesage(Instant.now());
            // Never retained, otherwise the old ping comes back on resubscribe and passes for an answer.
            this.publish(What.PING, () -> padded("SEND"), getPingTopic(), StringUtilities.OBJECT_MAPPER.writeValueAsString(pingMesage), false, LOG::debug);
            Wait.until("Waiting for ping response", Duration.ofSeconds(5), Duration.ofMillis(10), () -> Objects.nonNull(this.pingMesage.getReceived()));
            log(LOG::debug, What.PING, "CHECK", AnsiOutput.toString(AnsiColor.BLUE, this.pingMesage.received.toEpochMilli() - this.pingMesage.sent.toEpochMilli() + "ms  - ", AnsiColor.DEFAULT, StringUtilities.OBJECT_MAPPER.writeValueAsString(pingMesage)));
            this.lastPingSucceeded = true;
        } catch (Exception e) {
            this.lastPingSucceeded = false;
            LOG.error(() -> "MQTT ping failed: " + e.getMessage());
        }
    }

    private void log(Consumer<String> level, What what, String subWhat, String message) {
        level.accept(String.format(WHAT_LOG_PATTERNS.get(what), getWhat(what), padded(subWhat), message));
    }

    private static String padded(String msg) {
        return "[" + StringUtils.rightPad(msg, 10) + "]";
    }

    @Getter
    @Setter
    public static final class PingMesage {
        private Instant sent;
        private Instant received;

        public PingMesage(Instant sent) {
            this.sent = sent;
        }
    }

    public void publishConnectionStatus() {
        try {
            if (LOG.isDebugEnabled()) {
                LOG.debug("Publishing connection status: {}", State.OBJECT_MAPPER.writeValueAsString(connectedStatus));
            }
            // Always retained, otherwise a retained last will keeps saying offline.
            this.publish(What.ONLINE, () -> padded("BRIDGE"), this.getAvailabilityTopic(), connectedStatus.getState(), true, LOG::debug);
        } catch (JsonProcessingException e) {
            LOG.error(e);
        }
    }

    @Override
    public void receive(List<ComponentSpec> components) {
        components.forEach(c -> {
            if (c.getFunction() == Function.MOTOR) {
                this.motorProgressor.update(c);
            } else if (c instanceof InputSpec input && input.getLongPressDurationMillis() != null) {
                this.longPressInputCaptor.update(c);
            } else {
                publishState(c, c.getState());
            }
        });
    }

    @Override
    /**
     * The periodic refresh reports every state again, changed or not. A state that is the same as the one published last
     * on its topic is left out, unless the configuration asks for all of them. Whoever needs every state again, like
     * Home Assistant when it comes online, gets that through {@link #forgetPublishedStates()}.
     */
    public void publishState(ComponentSpec componentSpec, State<?> state) {
        String ttTopic = componentTopic(this.getBaseTopic(), componentSpec) + "/state";
        String message = state.toString();
        if (this.getConfiguration().getPublish().isStatesOnlyWhenChanged() && !everyReportCounts(componentSpec) && message.equals(this.publishedStates.get(ttTopic))) {
            LOG.debug(() -> String.format("Not published, unchanged: %s %s", ttTopic, message));
            return;
        }
        if (this.publish(MqttLogger.What.PUBLISH, getLoggingStringForComponent(componentSpec), ttTopic, message, this.getConfiguration().getMqtt().isRetained(), LOG::info)) {
            this.publishedStates.put(ttTopic, message);
        }
    }

    /**
     * An input without a long press duration reports its presses as they come from the central unit: two short presses
     * in a row are the same state twice, and both are a press.
     */
    private static boolean everyReportCounts(ComponentSpec componentSpec) {
        return componentSpec.getFunction() == Function.INPUT && !(componentSpec instanceof InputSpec input && input.getLongPressDurationMillis() != null);
    }

    /**
     * Makes the next report of every state go out, also when it did not change: for when someone may have missed the
     * states so far, or lost them.
     */
    public void forgetPublishedStates() {
        this.publishedStates.clear();
    }

    private boolean publish(MqttLogger.What what, Supplier<String> logString, String topic, String message, boolean retained, Consumer<String> level) {
        String logStringValue = logString.get();
        try {
            if (this.mqttClient.isConnected()) {
                level.accept(String.format(WHAT_LOG_PATTERNS.get(what), getWhat(what), logStringValue, topicToLogWithColors(topic) + payloadToLogWithColors(message)));
                this.mqttClient.publish(topic, message.getBytes(StandardCharsets.UTF_8), retained);
                return true;
            } else {
                LOG.warn(() -> String.format(WHAT_LOG_PATTERNS.get(what), getWhat(what), logStringValue, topicToLogWithColors(topic) + payloadToLogWithColors(message) + AnsiOutput.toString(AnsiColor.RED, " : MQTT Client disconnected", AnsiColor.DEFAULT)));
            }
        } catch (Exception e) {
            LOG.warn("Could not publish to MQTT: {}", e.getMessage());
        }
        return false;
    }

    private String getBaseTopic() {
        return this.prefix + "/" + this.teletaskIdentifier;
    }

    public String getAvailabilityTopic() {
        return HAConfigParameters.availabilityTopic(this.getBaseTopic());
    }

    @Override
    public void stop() {
        // Keep the MQTT connection when the Teletask client stops: the shutdown hook still publishes the offline status,
        // and the broker's last will covers the case where we never get to that.
    }

    public static class ConnectedStatus {
        @Getter
        private boolean connected;
        @Getter
        private Instant since = Instant.now();
        private Instant nextPublish = Instant.now();

        @SuppressWarnings("unused")
        public String getState() {
            return isConnected() ? ONLINE : OFFLINE;
        }
    }

    private String topicToLogWithColors(String topic) {
        return this.getConfiguration().getLog().isTopicEnabled() ? AnsiOutput.toString(AnsiColor.MAGENTA, "[" + StringUtils.rightPad(topic, 60) + "] - ", AnsiColor.DEFAULT) : "";
    }

}
