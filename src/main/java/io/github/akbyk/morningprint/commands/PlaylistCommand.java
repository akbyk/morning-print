package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.QrImages;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.SpotifyClient;
import org.springframework.stereotype.Component;

import java.awt.FontMetrics;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/** /playlist <spotify link>: cover, name, track list (when Spotify allows) and a QR code to it. */
@Component
public class PlaylistCommand implements PrintCommand {

    private static final int MAX_TRACKS = 40;
    private final SpotifyClient spotify;

    public PlaylistCommand(SpotifyClient spotify) {
        this.spotify = spotify;
    }

    @Override public String name() { return "playlist"; }
    @Override public String usage() { return "<Spotify playlist link>"; }
    @Override public String description() { return "a playlist's cover, songs and a QR code"; }
    @Override public int order() { return 60; }

    @Override
    public BufferedImage render(CommandRequest request) {
        if (request.args().isBlank()) {
            throw new CommandException("Send it like this: /playlist https://open.spotify.com/playlist/...");
        }
        SpotifyClient.Playlist p;
        try {
            p = spotify.find(request.args());
        } catch (IllegalArgumentException e) {
            throw new CommandException(e.getMessage());
        } catch (RuntimeException e) {
            throw new CommandException("I couldn't reach Spotify just now. Try again in a minute.");
        }
        return draw(p, request, Fonts.shared());
    }

    static BufferedImage draw(SpotifyClient.Playlist p, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 4000);
        slip.header("PLAYLIST", request.now());
        if (request.from() != null) slip.text(fonts.italic(18f), "shared by " + request.from()).space(6);

        int top = slip.y();
        int coverW = 220, coverH = 0;
        if (p.cover() != null) coverH = slip.photo(p.cover(), Slip.MARGIN, top, coverW, coverW);
        int textX = p.cover() != null ? Slip.MARGIN + coverW + 16 : Slip.MARGIN;
        int textW = Slip.MARGIN + Slip.CONTENT - textX;
        int y = slip.drawText(fonts.bold(30f), p.name(), textX, top - 4, textW, 4, false);
        if (p.owner() != null) y = slip.drawText(fonts.italic(20f), "by " + p.owner(), textX, y + 4, textW, 1, false);
        List<String> facts = new ArrayList<>();
        int count = p.totalTracks() != null ? p.totalTracks() : p.tracks().size();
        if (count > 0) facts.add(count + (count == 1 ? " song" : " songs"));
        int totalMs = p.tracks().stream().mapToInt(SpotifyClient.Track::durationMs).sum();
        if (totalMs > 0 && (p.totalTracks() == null || p.totalTracks() == p.tracks().size())) facts.add(length(totalMs));
        if (!facts.isEmpty()) y = slip.drawText(fonts.regular(18f), String.join("  ·  ", facts), textX, y + 8, textW, 1, false);
        if (p.description() != null) y = slip.drawText(fonts.regular(16f), p.description(), textX, y + 8, textW, 4, false);
        slip.y(Math.max(top + coverH, y) + 16);

        if (!p.tracks().isEmpty()) {
            slip.dotted();
            var g = slip.g();
            int numW = 36, timeW = 56;
            List<SpotifyClient.Track> shown = p.tracks().subList(0, Math.min(MAX_TRACKS, p.tracks().size()));
            for (int i = 0; i < shown.size(); i++) {
                SpotifyClient.Track t = shown.get(i);
                int rowTop = slip.y();
                slip.drawText(fonts.bold(16f), String.format("%02d", i + 1), Slip.MARGIN, rowTop + 2, numW, 1, false);
                int after = slip.drawText(fonts.bold(18f), t.name(), Slip.MARGIN + numW, rowTop,
                        Slip.CONTENT - numW - timeW, 1, false);
                if (!t.artists().isBlank()) {
                    after = slip.drawText(fonts.regular(15f), t.artists(), Slip.MARGIN + numW, after,
                            Slip.CONTENT - numW - timeW, 1, false);
                }
                if (t.durationMs() > 0) {
                    g.setFont(fonts.regular(16f));
                    FontMetrics fm = g.getFontMetrics();
                    String d = minutes(t.durationMs());
                    g.drawString(d, Slip.MARGIN + Slip.CONTENT - fm.stringWidth(d), rowTop + fm.getAscent() + 2);
                }
                slip.y(after + 6);
            }
            int more = count - shown.size();
            if (more > 0) slip.text(fonts.italic(16f), "+ " + more + " more").space(4);
        } else if (p.note() != null) {
            slip.text(fonts.italic(16f), p.note()).space(4);
        }

        slip.space(8);
        BufferedImage qr = QrImages.qr(p.url(), 5, 260);
        slip.stamp(qr, (Slip.WIDTH - qr.getWidth()) / 2, slip.y());
        slip.space(qr.getHeight() + 6).centered(fonts.italic(15f), "Scan to listen").space(4);
        return slip.finish();
    }

    private static String minutes(int ms) {
        int s = ms / 1000;
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }

    private static String length(int ms) {
        int min = Math.round(ms / 60000f);
        return min >= 60 ? (min / 60) + " h " + (min % 60) + " min" : min + " min";
    }
}
