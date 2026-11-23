package io.github.ridiekel.jeletask;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.io.Resource;

import java.util.Optional;

@Setter
@ConfigurationProperties(prefix = "teletask")
public class Teletask2MqttConfigurationProperties {
    @Getter
    private CentralConfiguration central;
    @Getter
    private MqttConfiguration mqtt;
    private LoggingConfiguration log;
    private PublishConfiguration publish;
    @Getter
    private TestConfiguration test;
    @Getter
    private Resource configFile;

    public PublishConfiguration getPublish() {
        if (this.publish == null) {
            this.publish = new PublishConfiguration();
        }
        return publish;
    }

    public LoggingConfiguration getLog() {
        if (this.log == null) {
            this.log = new LoggingConfiguration();
        }
        return this.log;
    }

    @Setter
    public static class MqttConfiguration {
        private String host;
        private String port;
        private String clientId;
        @Getter
        private String username;
        @Getter
        private String password;
        @Getter
        private String prefix;
        @Getter
        private boolean retained = false;
        @Getter
        private String discoveryPrefix;
        @Getter
        private boolean exitOnDisconnect = false;
        /**
         * Connect over TLS (ssl://) instead of plain tcp://. The broker certificate is checked against the
         * trust store of the JVM, or against {@link #caFile} when that is set, and its name must match the host.
         */
        @Getter
        private boolean ssl = false;
        /**
         * PEM file with the certificate(s) of the CA that signed the broker certificate. Only used with ssl; when
         * set, only these certificates are trusted instead of the trust store of the JVM.
         */
        @Getter
        private String caFile;


        public String getHost() {
            return Optional.ofNullable(this.host).orElse("localhost");
        }

        public String getPort() {
            return Optional.ofNullable(this.port).orElse("1883");
        }

        public String getClientId() {
            return Optional.ofNullable(this.clientId).orElse("teletask2mqtt");
        }

    }

    @Setter
    @Getter
    public static class LoggingConfiguration {
        private boolean haconfigEnabled = false;
        private boolean topicEnabled = false;
    }

    @Setter
    @Getter
    public static class PublishConfiguration {
        private boolean motorPosition = true;
        private Integer motorPositionInterval = 250;
        private Integer statesInterval = 300;
        private boolean statesOnlyWhenChanged = true;
        private boolean asOneDevice = false;
    }

    @Setter
    @Getter
    public static class CentralConfiguration {
        private String version;
        private String host;
        private String id;
        private int port;
    }

    @Setter
    @Getter
    public static class TestConfiguration {
        private boolean headless = true;
        private Integer timeout = 60000;
        private boolean gitlabci = false;
        private boolean keeprunning = false;
        private boolean startbrowser = false;
    }
}
