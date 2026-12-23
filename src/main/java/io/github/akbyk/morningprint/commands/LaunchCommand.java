package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.LaunchClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** /launch: the next rocket launch, in your time zone, with a countdown. */
@Component
public class LaunchCommand extends SiteCommand {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE d MMMM, HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH);
    private final LaunchClient launches;

    public LaunchCommand(LaunchClient launches) {
        this.launches = launches;
    }

    @Override public String name() { return "launch"; }
    @Override public String description() { return "the next rocket launch, with a countdown"; }
    @Override public int order() { return 38; }
    @Override String site() { return "the launch calendar"; }

    @Override
    BufferedImage print(CommandRequest request, Fonts fonts) {
        LaunchClient.Launch l = launches.next(request.now().toInstant());
        ZonedDateTime at = l.at().atZone(request.now().getZone());

        Slip slip = slip("NEXT LAUNCH", 2500, request, fonts);
        slip.text(fonts.bold(38f), l.rocket(), 2).space(2);
        slip.text(fonts.italic(24f), l.mission(), 3).space(10);
        slip.rule(2).space(4);
        slip.centered(fonts.black(l.exact() ? 40f : 30f), l.exact() ? countdown(Duration.between(request.now(), at)) : "around " + at.format(DATE));
        slip.centered(fonts.regular(19f), l.exact() ? at.format(WHEN) + " (" + at.getZone().getId().replaceFirst(".*/", "") + ")"
                : "no exact time yet (known to the " + l.precision().toLowerCase(Locale.ENGLISH) + ")").space(10);
        slip.rule(2).space(6);
        row(slip, fonts, "Pad", l.pad() + (l.location().isEmpty() ? "" : ", " + l.location()));
        row(slip, fonts, "By", l.agency());
        row(slip, fonts, "Status", l.status());
        if (!l.about().isEmpty()) {
            slip.space(4).dotted();
            slip.text(fonts.regular(19f), l.about(), 12).space(8);
        }
        SlipBits.credit(slip, fonts, "Launch Library 2, thespacedevs.com");
        return slip.finish();
    }

    private static void row(Slip slip, Fonts fonts, String label, String text) {
        if (text.isBlank()) return;
        int top = slip.y();
        slip.drawText(fonts.bold(18f), label, Slip.MARGIN, top, 76, 1, false);
        slip.y(slip.drawText(fonts.regular(18f), text, Slip.MARGIN + 80, top, Slip.CONTENT - 80, 3, false) + 5);
    }

    /** "in 2 days 4 h", "in 3 h 20 min" or "in 12 min", counted from when the slip was printed. */
    static String countdown(Duration d) {
        if (d.toDays() > 0) return "in " + d.toDays() + (d.toDays() == 1 ? " day " : " days ") + d.toHoursPart() + " h";
        if (d.toHours() > 0) return "in " + d.toHours() + " h " + d.toMinutesPart() + " min";
        return "in " + Math.max(1, d.toMinutes()) + " min";
    }
}
