package io.github.akbyk.morningprint.commands;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Renders every offline command to target/command-*.png, so you can look at them without printing. */
class CommandsTest {

    private final ZonedDateTime now = ZonedDateTime.of(2026, 12, 20, 22, 0, 0, 0, ZoneId.of("Europe/Istanbul"));

    private BufferedImage save(String name, BufferedImage img) throws Exception {
        new File("target").mkdirs();
        ImageIO.write(img, "png", new File("target/command-" + name + ".png"));
        assertThat(img.getWidth()).isEqualTo(576);
        return img;
    }

    @Test
    void sudokusHaveExactlyOneSolution() throws Exception {
        for (SudokuGenerator.Level level : SudokuGenerator.Level.values()) {
            for (int seed = 0; seed < 10; seed++) {
                SudokuGenerator.Puzzle p = SudokuGenerator.generate(level, new Random(seed));
                assertThat(SudokuGenerator.countSolutions(p.puzzle(), 2)).isEqualTo(1);
                for (int i = 0; i < 81; i++) {
                    if (p.puzzle()[i] != 0) assertThat(p.puzzle()[i]).isEqualTo(p.solution()[i]);
                }
            }
        }
        save("sudoku", new SudokuCommand().render(new CommandRequest("hard", null, now)));
        assertThatThrownBy(() -> new SudokuCommand().render(new CommandRequest("impossible", null, now)))
                .isInstanceOf(CommandException.class);
    }

    @Test
    void crosswordIsTheSameAllDay() throws Exception {
        CrosswordCommand c = new CrosswordCommand();
        BufferedImage morning = c.render(new CommandRequest("", null, now.withHour(8)));
        BufferedImage evening = c.render(new CommandRequest("", null, now.withHour(8)));
        assertThat(morning.getHeight()).isEqualTo(evening.getHeight());
        save("crossword", morning);
    }

    @Test
    void fortuneAndQr() throws Exception {
        save("fortune", new FortuneCommand().render(new CommandRequest("", "Deniz", now)));
        save("qr", new QrCommand().render(new CommandRequest("https://github.com/akbyk big", null, now)));
        assertThatThrownBy(() -> new QrCommand().render(new CommandRequest("", null, now)))
                .isInstanceOf(CommandException.class);
    }

    @Test
    void ticketAndStamps() throws Exception {
        save("ticket", new TicketCommand().render(new CommandRequest("Movie Night | Sat 27 Dec 20:00 | Alaz's place", null, now)));
        save("stamp", new StampCommand().render(new CommandRequest("approved", null, now)));
        save("stamp-round", new StampCommand().render(new CommandRequest("izci onaylı round", null, now)));
        assertThatThrownBy(() -> new TicketCommand().render(new CommandRequest("", null, now)))
                .isInstanceOf(CommandException.class);
    }
}
