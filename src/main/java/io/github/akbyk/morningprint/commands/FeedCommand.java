package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.source.FeedClient;

import java.awt.image.BufferedImage;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** A command that prints from an RSS or Atom feed, through the shared {@link FeedClient}. */
abstract class FeedCommand extends SiteCommand {

    final FeedClient feeds;

    FeedCommand(FeedClient feeds) {
        this.feeds = feeds;
    }

    /** The feed's items, fetched at most once an hour. */
    List<FeedClient.Item> hourly(String url, CommandRequest request) {
        return feeds.items(url, request.now().toLocalDateTime().truncatedTo(ChronoUnit.HOURS));
    }

    /** The feed's items, fetched once a day. */
    List<FeedClient.Item> daily(String url, CommandRequest request) {
        return feeds.items(url, request.now().toLocalDate());
    }

    /** The item's first picture that loads, or null. */
    BufferedImage picture(FeedClient.Item item) {
        for (String url : item.images().subList(0, Math.min(2, item.images().size()))) {
            BufferedImage image = feeds.image(url);
            if (image != null) return image;
        }
        return null;
    }

    static BufferedImage needed(BufferedImage image) {
        if (image == null) throw new IllegalStateException("the picture didn't load");
        return image;
    }
}
