package com.optona.servicestream;

import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentFactory;
import org.jetbrains.annotations.NotNull;

/** The "Service Stream" tool window: one tab for incoming requests, one for outgoing calls. */
public final class ServiceStreamToolWindowFactory implements ToolWindowFactory, DumbAware {
    @Override
    public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        add(project, toolWindow, Exchange.IN, "Incoming");
        add(project, toolWindow, Exchange.OUT, "Outgoing");
    }

    private static void add(Project project, ToolWindow toolWindow, String direction, String title) {
        ExchangePanel panel = new ExchangePanel(project, direction);
        Content content = ContentFactory.getInstance().createContent(panel, title, false);
        content.setCloseable(false);
        Disposer.register(content, panel);
        toolWindow.getContentManager().addContent(content);
    }
}
