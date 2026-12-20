package io.github.akbyk.morningprint.game.print;

import io.github.akbyk.morningprint.game.GameProperties;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Hands print jobs to the MQTT broker (HiveMQ Cloud), which keeps them until the ESP32 takes
 * them. Connects only to publish: the app sleeps most of the time anyway.
 *
 * Message format on the topic (QoS 1): a first line "PGJOB &lt;id&gt;\n", then raw ESC/POS bytes.
 * The ESP32 skips ids it has already printed, since QoS 1 may deliver a message twice.
 */
@Component
@ConditionalOnProperty(prefix = "game", name = "enabled", havingValue = "true")
public class MqttPublisher {

    private final GameProperties props;

    public MqttPublisher(GameProperties props) {
        this.props = props;
    }

    public boolean isConfigured() {
        return props.mqtt() != null && props.mqtt().configured();
    }

    public static byte[] frame(String jobId, byte[] escPos) {
        byte[] head = ("PGJOB " + jobId + "\n").getBytes(StandardCharsets.US_ASCII);
        byte[] out = new byte[head.length + escPos.length];
        System.arraycopy(head, 0, out, 0, head.length);
        System.arraycopy(escPos, 0, out, head.length, escPos.length);
        return out;
    }

    public void publish(String jobId, byte[] escPos) throws MqttException {
        GameProperties.Mqtt m = props.mqtt();
        String clientId = m.clientId() == null || m.clientId().isBlank() ? "proving-grounds-app" : m.clientId();
        MqttClient client = new MqttClient(m.url(), clientId, new MemoryPersistence());
        try {
            MqttConnectOptions o = new MqttConnectOptions();
            o.setCleanSession(true);
            o.setAutomaticReconnect(false);
            o.setConnectionTimeout(20);
            o.setKeepAliveInterval(30);
            if (m.username() != null && !m.username().isBlank()) o.setUserName(m.username());
            if (m.password() != null) o.setPassword(m.password().toCharArray());
            client.connect(o);
            client.publish(topic(), frame(jobId, escPos), 1, false);
            client.disconnect(5000);
        } finally {
            client.close();
        }
    }

    /** For the setup check: connects and disconnects, publishing nothing. */
    public void testConnection() throws MqttException {
        GameProperties.Mqtt m = props.mqtt();
        MqttClient client = new MqttClient(m.url(), "proving-grounds-check", new MemoryPersistence());
        try {
            MqttConnectOptions o = new MqttConnectOptions();
            o.setCleanSession(true);
            o.setConnectionTimeout(15);
            if (m.username() != null && !m.username().isBlank()) o.setUserName(m.username());
            if (m.password() != null) o.setPassword(m.password().toCharArray());
            client.connect(o);
            client.disconnect(2000);
        } finally {
            client.close();
        }
    }

    public String topic() {
        String t = props.mqtt().topic();
        return t == null || t.isBlank() ? "pg/print" : t;
    }
}
