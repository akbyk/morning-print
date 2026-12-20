package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.brief.BriefService;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;

@Component
public class TodoCommand implements PrintCommand {

    private final BriefService briefs;

    public TodoCommand(BriefService briefs) {
        this.briefs = briefs;
    }

    @Override public String name() { return "todo"; }
    @Override public String description() { return "a fresh to-do list from Todoist"; }
    @Override public boolean ownerOnly() { return true; }
    @Override public int order() { return 2; }

    @Override
    public BufferedImage render(CommandRequest request) {
        return briefs.renderTodoImage();
    }
}
