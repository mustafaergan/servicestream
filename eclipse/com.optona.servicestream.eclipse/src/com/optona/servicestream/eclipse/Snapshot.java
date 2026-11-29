package com.optona.servicestream.eclipse;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;

import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PlatformUI;

/**
 * Self-check used by the smoke test, off unless Eclipse is started with {@code -Dservicestream.snapshot=<folder>}:
 * opens the view, waits for captured traffic, selects a row in each tab, sends the incoming request again and
 * writes what the widgets show at each step to view.txt, plus a status.txt. Nothing is read from the screen.
 */
final class Snapshot {
    private Snapshot() {}

    static void startIfRequested() {
        String folder = System.getProperty("servicestream.snapshot");
        if (folder == null || folder.isEmpty()) return;
        File target = new File(folder);
        target.mkdirs();
        Display display = PlatformUI.getWorkbench().getDisplay();
        display.asyncExec(() -> {
            try {
                IWorkbenchPage page = PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage();
                ServiceStreamView view = (ServiceStreamView) page.showView(ServiceStreamView.ID);
                status(target, "view opened");
                poll(display, view, target, 0);
            } catch (Exception e) {
                status(target, "failed: " + e);
                Activator.warn("snapshot failed", e);
            }
        });
    }

    /** Step 0 waits for traffic, 1 shows Incoming, 2 shows Outgoing, 3 sends again, 4 waits for the answer. */
    private static void poll(Display display, ServiceStreamView view, File target, int step) {
        display.timerExec(1500, () -> {
            if (view.control().isDisposed()) return;
            DirectionPanel in = view.panel(Exchange.IN);
            DirectionPanel out = view.panel(Exchange.OUT);
            int next = step;
            try {
                if (step == 0) {
                    if (in.rowCount() >= 3 && out.rowCount() >= 1) next = 1;
                    else status(target, "waiting: " + in.rowCount() + " incoming, " + out.rowCount() + " outgoing");
                } else if (step == 1) {
                    view.showDirection(Exchange.IN);
                    in.selectFirst();
                    record(target, "INCOMING, first row selected", in);
                    next = 2;
                } else if (step == 2) {
                    view.showDirection(Exchange.OUT);
                    out.selectFirst();
                    record(target, "OUTGOING, first row selected", out);
                    next = 3;
                } else if (step == 3) {
                    view.showDirection(Exchange.IN);
                    in.send();
                    next = 4;
                } else if (step == 4 && !in.isSending()) {
                    record(target, "INCOMING, after Send", in);
                    status(target, "done: " + in.rowCount() + " incoming, " + out.rowCount() + " outgoing");
                    return;
                }
            } catch (Exception e) {
                status(target, "failed at step " + step + ": " + e);
                return;
            }
            poll(display, view, target, next);
        });
    }

    private static void record(File target, String title, DirectionPanel panel) throws Exception {
        Files.write(new File(target, "view.txt").toPath(),
                ("===== " + title + " =====\n" + panel.describe() + "\n").getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static void status(File target, String text) {
        try {
            Files.write(new File(target, "status.txt").toPath(), text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // only a diagnostic
        }
    }
}
