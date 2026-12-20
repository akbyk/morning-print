package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.brief.BriefService;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;

@Component
public class PaperCommand implements PrintCommand {

    private final BriefService briefs;

    public PaperCommand(BriefService briefs) {
        this.briefs = briefs;
    }

    @Override public String name() { return "paper"; }
    @Override public String description() { return "today's morning paper"; }
    @Override public boolean ownerOnly() { return true; }
    @Override public int order() { return 1; }

    @Override
    public BufferedImage render(CommandRequest request) {
        return briefs.renderImage(briefs.today());
    }
}
