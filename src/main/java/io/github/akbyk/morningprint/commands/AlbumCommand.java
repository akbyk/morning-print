package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.AlbumClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/** /album <Spotify or Apple Music link, or name>: big cover, track list to tick off while listening. */
@Component
public class AlbumCommand implements PrintCommand {

    private static final int MAX_TRACKS = 40;
    private final AlbumClient albums;

    public AlbumCommand(AlbumClient albums) {
        this.albums = albums;
    }

    @Override public String name() { return "album"; }
    @Override public String usage() { return "<Spotify or Apple Music link, or album and artist>"; }
    @Override public String description() { return "an album's cover and a track list to tick off"; }
    @Override public int order() { return 52; }

    @Override
    public BufferedImage render(CommandRequest request) {
        if (request.args().isBlank()) {
            throw new CommandException("Send it like this: /album https://open.spotify.com/album/... or /album blonde frank ocean");
        }
        AlbumClient.Album a;
        try {
            a = albums.find(request.args());
        } catch (IllegalArgumentException e) {
            throw new CommandException(e.getMessage());
        } catch (RuntimeException e) {
            throw new CommandException("I couldn't reach the music sites just now. Try again in a minute.");
        }
        return draw(a, request, Fonts.shared());
    }

    static BufferedImage draw(AlbumClient.Album a, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 5000);
        slip.header("ALBUM", request.now());
        if (request.from() != null) slip.text(fonts.italic(18f), "shared by " + request.from()).space(6);

        if (a.cover() != null) {
            int h = slip.photo(a.cover(), Slip.MARGIN, slip.y(), Slip.CONTENT, 360);
            slip.space(h + 14);
        }
        slip.centered(fonts.bold(30f), a.name()).space(2);
        if (a.artist() != null && !a.artist().isBlank()) slip.centered(fonts.italic(22f), a.artist()).space(4);

        List<String> facts = new ArrayList<>();
        if (a.year() != null) facts.add(a.year());
        if (!a.tracks().isEmpty()) facts.add(a.tracks().size() + (a.tracks().size() == 1 ? " song" : " songs"));
        int totalMs = a.tracks().stream().mapToInt(AlbumClient.Track::durationMs).sum();
        if (totalMs > 0) facts.add(SlipBits.runtime(Math.round(totalMs / 60000f)));
        if (a.label() != null) facts.add(a.label());
        if (!facts.isEmpty()) slip.centered(fonts.regular(17f), String.join("  ·  ", facts)).space(8);

        if (!a.tracks().isEmpty()) {
            slip.dotted();
            List<AlbumClient.Track> shown = a.tracks().subList(0, Math.min(MAX_TRACKS, a.tracks().size()));
            for (int i = 0; i < shown.size(); i++) {
                AlbumClient.Track t = shown.get(i);
                SlipBits.checkItem(slip, fonts.regular(18f), String.format("%02d  %s", i + 1, t.name()),
                        t.durationMs() > 0 ? SlipBits.mmss(t.durationMs()) : null);
            }
            if (a.tracks().size() > shown.size()) {
                slip.text(fonts.italic(16f), "+ " + (a.tracks().size() - shown.size()) + " more").space(4);
            }
            slip.space(4);
        }

        slip.dotted().space(4);
        SlipBits.ratingRow(slip, fonts, "My rating");
        SlipBits.writeLine(slip, fonts, "Favourite");
        SlipBits.qr(slip, fonts, a.url(), "Scan to listen");
        return slip.finish();
    }
}
