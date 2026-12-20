package io.github.akbyk.morningprint.print;

import io.github.akbyk.morningprint.config.BriefProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Sends raw ESC/POS bytes to a network printer on port 9100 ("raw" / JetDirect printing).
 * Only used in DIRECT mode, where the app runs on the same network as the printer.
 */
@Component
public class PrinterSender {

    private static final Logger log = LoggerFactory.getLogger(PrinterSender.class);

    private final BriefProperties props;

    public PrinterSender(BriefProperties props) {
        this.props = props;
    }

    /** Tries a few times, because a printer that just woke up can refuse the first connection. */
    public void send(byte[] data) throws IOException {
        BriefProperties.Printer p = props.printer();
        if (p.host() == null || p.host().isBlank()) {
            throw new IllegalStateException("brief.printer.host is not set");
        }
        IOException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(p.host(), p.port()), 5_000);
                socket.setSoTimeout(30_000);
                OutputStream out = socket.getOutputStream();
                out.write(data);
                out.flush();
                log.info("Sent {} bytes to printer {}:{}", data.length, p.host(), p.port());
                return;
            } catch (IOException e) {
                last = e;
                log.warn("Print attempt {} to {}:{} failed: {}", attempt, p.host(), p.port(), e.toString());
                if (attempt < 3) sleep(attempt * 10_000L);
            }
        }
        throw last;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
