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
 * Hands print jobs to the MQTT broker (EMQX Cloud Serverless). Connects only to publish: the
 * app sleeps most of the time anyway.
 *
 * Each job is a retained QoS 1 message on its own topic, &lt;topic&gt;/&lt;job id&gt;: a first line
 * "PGJOB &lt;id&gt;\n", then raw ESC/POS bytes. Retained messages stay on the broker until deleted,
 * however long the ESP32 is off (the broker's sessions expire after a couple of hours, so a
 * plain queued message could be lost). The ESP32 deletes each job once it has printed it, and
 * skips ids it has already printed in case one arrives twice.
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
        MqttClient client = new MqttClient(brokerUrl(m.url()), clientId, new MemoryPersistence());
        try {
            MqttConnectOptions o = new MqttConnectOptions();
            o.setCleanSession(true);
            o.setAutomaticReconnect(false);
            o.setConnectionTimeout(20);
            o.setKeepAliveInterval(30);
            if (m.username() != null && !m.username().isBlank()) o.setUserName(m.username());
            if (m.password() != null) o.setPassword(m.password().toCharArray());
            client.connect(o);
            client.publish(topic() + "/" + jobId, frame(jobId, escPos), 1, true);
            client.disconnect(5000);
        } finally {
            client.close();
        }
    }

    /** For the setup check: connects and disconnects, publishing nothing. */
    public void testConnection() throws MqttException {
        GameProperties.Mqtt m = props.mqtt();
        MqttClient client = new MqttClient(brokerUrl(m.url()), "proving-grounds-check", new MemoryPersistence());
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

    /**
     * Paho only understands ssl:// and tcp://, but brokers and ESP32 configs often say mqtts://.
     * Accepts mqtts://host:port, ssl://host:port or a bare host, and returns ssl://host:port
     * (port 8883 when none is given).
     */
    public static String brokerUrl(String url) {
        String u = url == null ? "" : url.strip();
        int scheme = u.indexOf("://");
        String rest = scheme >= 0 ? u.substring(scheme + 3) : u;
        String s = scheme >= 0 ? u.substring(0, scheme).toLowerCase(java.util.Locale.ROOT) : "ssl";
        if (s.equals("mqtts") || s.equals("tls")) s = "ssl";
        if (s.equals("mqtt")) s = "tcp";
        int slash = rest.indexOf('/');
        if (slash >= 0) rest = rest.substring(0, slash);
        if (rest.indexOf(':') < 0) rest = rest + (s.equals("tcp") ? ":1883" : ":8883");
        return s + "://" + rest;
    }

    public String topic() {
        String t = props.mqtt().topic();
        return t == null || t.isBlank() ? "pg/print" : t;
    }
}
