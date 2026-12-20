package io.github.akbyk.morningprint.web;

import io.github.akbyk.morningprint.brief.BriefService;
import io.github.akbyk.morningprint.commands.CommandException;
import io.github.akbyk.morningprint.commands.CommandService;
import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.print.PrinterSender;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

@RestController
public class BriefController {

    private final BriefService briefs;
    private final PrinterSender printer;
    private final BriefProperties props;
    private final CommandService commands;

    public BriefController(BriefService briefs, PrinterSender printer, BriefProperties props, CommandService commands) {
        this.briefs = briefs;
        this.printer = printer;
        this.props = props;
        this.commands = commands;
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

    // ---------------------------------------------------------------- Telegram bot jobs (used by the ESP32)

    /** A text note. The body is the note itself, as UTF-8 text; ?from=Name for friends' notes. */
    @PostMapping(value = "/api/note-job", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public byte[] noteJob(@RequestBody(required = false) byte[] body, @RequestParam(required = false) String from) {
        return briefs.noteEscPos(noteText(body), from);
    }

    /** A fresh to-do list: just the tasks still open in Todoist right now. */
    @GetMapping(value = "/api/todo-job", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public byte[] todoJob() {
        return briefs.todoEscPos();
    }

    /** A photo sent to the bot, downloaded from Telegram by its file_id. */
    @GetMapping(value = "/api/photo-job", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public byte[] photoJob(@RequestParam String fileId, @RequestParam(required = false) String caption,
                           @RequestParam(required = false) String from) {
        try {
            return briefs.photoEscPos(fileId, caption, from);
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
        }
    }

    /** Preview of the to-do slip. */
    @GetMapping(value = "/todo.png", produces = MediaType.IMAGE_PNG_VALUE)
    public byte[] todoPreview() throws IOException {
        return png(briefs.renderTodoImage());
    }

    /** Preview of a note: /note.png?text=Hello (add &from=Deniz for a friend's note) */
    @GetMapping(value = "/note.png", produces = MediaType.IMAGE_PNG_VALUE)
    public byte[] notePreview(@RequestParam String text, @RequestParam(required = false) String from) throws IOException {
        return png(briefs.renderNoteImage(text, from));
    }

    private static String noteText(byte[] body) {
        String text = body == null ? "" : new String(body, StandardCharsets.UTF_8).strip();
        if (text.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Empty note");
        return text;
    }

    private static byte[] png(BufferedImage image) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    // ---------------------------------------------------------------- Telegram commands (/sudoku, /qr, ...)

    /**
     * Any bot command. The ESP32 forwards it as is: ?name=sudoku, the arguments in the body (UTF-8),
     * role=friend plus from=Name when a friend sent it, fileId=... when it came as a photo's caption. Answers with printer bytes, or with 422 and a
     * message for the sender when something is wrong (unknown command, bad link...).
     */
    @PostMapping("/api/command-job")
    public ResponseEntity<byte[]> commandJob(@RequestParam String name,
                                             @RequestParam(defaultValue = "owner") String role,
                                             @RequestParam(required = false) String from,
                                             @RequestParam(required = false) String fileId,
                                             @RequestBody(required = false) byte[] body) {
        String args = body == null ? "" : new String(body, StandardCharsets.UTF_8);
        try {
            byte[] job = commands.escPos(name, args, from, "friend".equals(role), fileId);
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).body(job);
        } catch (CommandException e) {
            return ResponseEntity.unprocessableEntity()
                    .contentType(new MediaType("text", "plain", StandardCharsets.UTF_8))
                    .body(e.getMessage().getBytes(StandardCharsets.UTF_8));
        }
    }

    /** The /help text the bot sends back. */
    @GetMapping(value = "/api/commands", produces = "text/plain;charset=UTF-8")
    public String commandHelp(@RequestParam(defaultValue = "owner") String role) {
        return commands.help("friend".equals(role));
    }

    /** Preview any command in the browser: /command.png?name=sudoku&args=hard&token=... */
    @GetMapping(value = "/command.png")
    public ResponseEntity<byte[]> commandPreview(@RequestParam String name,
                                                 @RequestParam(defaultValue = "") String args) throws IOException {
        try {
            return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(png(commands.render(name, args, null, false)));
        } catch (CommandException e) {
            return ResponseEntity.unprocessableEntity()
                    .contentType(new MediaType("text", "plain", StandardCharsets.UTF_8))
                    .body(e.getMessage().getBytes(StandardCharsets.UTF_8));
        }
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
