package io.github.akbyk.morningprint.print;

import io.github.akbyk.morningprint.brief.BriefService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * DIRECT mode only: prints every morning at brief.printer.cron.
 * In RELAY mode the ESP32 decides when to print, because a sleeping free cloud host
 * can't be trusted to wake up on time by itself.
 */
@Component
@ConditionalOnProperty(name = "brief.printer.mode", havingValue = "direct")
public class PrintScheduler {

    private static final Logger log = LoggerFactory.getLogger(PrintScheduler.class);

    private final BriefService briefs;
    private final PrinterSender printer;

    public PrintScheduler(BriefService briefs, PrinterSender printer) {
        this.briefs = briefs;
        this.printer = printer;
    }

    @Scheduled(cron = "${brief.printer.cron}", zone = "${brief.timezone}")
    public void printMorningBrief() {
        try {
            printer.send(briefs.renderEscPos(briefs.today()));
        } catch (Exception e) {
            log.error("Morning print failed", e);
        }
    }
}
