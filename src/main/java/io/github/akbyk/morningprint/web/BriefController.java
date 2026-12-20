package io.github.akbyk.morningprint.web;

import io.github.akbyk.morningprint.brief.BriefService;
import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.print.PrinterSender;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;

@RestController
public class BriefController {

    private final BriefService briefs;
    private final PrinterSender printer;
    private final BriefProperties props;

    public BriefController(BriefService briefs, PrinterSender printer, BriefProperties props) {
        this.briefs = briefs;
        this.printer = printer;
        this.props = props;
    }

    /** Unauthenticated, so uptime pingers can keep a free host awake. */
    @GetMapping("/health")
    public String health() {
        return "ok";
    }

    /** Exactly what would be printed, as a PNG. Optional ?date=2026-12-20. */
    @GetMapping(value = "/preview.png", produces = MediaType.IMAGE_PNG_VALUE)
    public byte[] preview(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date)
            throws IOException {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(briefs.renderImage(date == null ? briefs.today() : date), "png", png);
        return png.toByteArray();
    }

    /** Raw ESC/POS bytes for the ESP32 relay to forward to the printer. */
    @GetMapping(value = "/api/print-job", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public byte[] printJob(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return briefs.renderEscPos(date == null ? briefs.today() : date);
    }

    /** DIRECT mode: print right now (handy for testing). */
    @PostMapping("/api/print-now")
    public ResponseEntity<String> printNow() throws IOException {
        if (props.printer().mode() != BriefProperties.Printer.Mode.DIRECT) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body("print-now only works in DIRECT mode. In RELAY mode, press the BOOT button on the ESP32.");
        }
        printer.send(briefs.renderEscPos(briefs.today()));
        return ResponseEntity.ok("printed");
    }
}
