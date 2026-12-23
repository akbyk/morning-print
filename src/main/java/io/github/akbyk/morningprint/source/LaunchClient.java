package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Upcoming rocket launches for /launch, from The Space Devs' Launch Library 2 (free, no key).
 * It allows 15 requests an hour, so the list is kept for an hour.
 */
@Component
public class LaunchClient {

    private static final String API = "https://ll.thespacedevs.com/2.3.0/launches/upcoming/?limit=8&mode=normal";
    private static final Set<String> TO_THE_MINUTE = Set.of("SEC", "MIN");

    /** @param exact false when only the day, month or so is known */
    public record Launch(String rocket, String mission, String about, String agency, String pad, String location,
                         Instant at, boolean exact, String precision, String status) {}

    private final Function<String, Json.Node> json;
    private List<Launch> launches;
    private Instant fetched = Instant.EPOCH;

    public LaunchClient() {
        this(Web::json);
    }

    LaunchClient(Function<String, Json.Node> json) {
        this.json = json;
    }

    public synchronized Launch next(Instant now) {
        if (launches == null || Duration.between(fetched, now).toMinutes() >= 60) {
            try {
                launches = parse(json.apply(API));
                fetched = now;
            } catch (RuntimeException e) {
                if (launches == null) throw e;
            }
        }
        // Launches stay in the "upcoming" list for a while after liftoff.
        return launches.stream().filter(l -> l.at().isAfter(now)).findFirst()
                .orElseThrow(() -> new IllegalStateException("no launch ahead in the list"));
    }

    static List<Launch> parse(Json.Node root) {
        List<Launch> out = new ArrayList<>();
        for (Json.Node l : root.get("results").list()) {
            String net = l.get("net").text();
            if (net == null) continue;
            Json.Node pad = l.get("pad");
            String precision = l.get("net_precision").get("abbrev").text("MIN");
            String[] name = l.get("name").text("").split(" \\| ", 2);  // "Falcon 9 | Starlink 12-3"
            out.add(new Launch(l.get("rocket").get("configuration").get("full_name").text(name[0]),
                    l.get("mission").get("name").text(name[name.length - 1]), Web.plain(l.get("mission").get("description").text()),
                    l.get("launch_service_provider").get("name").text(""), pad.get("name").text(""),
                    pad.get("location").get("name").text(""), Instant.parse(net), TO_THE_MINUTE.contains(precision),
                    l.get("net_precision").get("name").text(""), l.get("status").get("name").text("")));
        }
        if (out.isEmpty()) throw new IllegalStateException("Launch Library sent no launches");
        return out;
    }
}
