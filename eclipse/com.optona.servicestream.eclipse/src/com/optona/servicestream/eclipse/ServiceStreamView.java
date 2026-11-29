package com.optona.servicestream.eclipse;

import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.ui.part.ViewPart;

/** The Service Stream view: an Incoming and an Outgoing tab. */
public final class ServiceStreamView extends ViewPart {
    public static final String ID = "com.optona.servicestream.eclipse.view";

    private CTabFolder tabs;
    private DirectionPanel incoming;
    private DirectionPanel outgoing;

    @Override
    public void createPartControl(Composite parent) {
        tabs = new CTabFolder(parent, SWT.TOP | SWT.FLAT);
        incoming = add("Incoming", Exchange.IN);
        outgoing = add("Outgoing", Exchange.OUT);
        tabs.setSelection(0);
    }

    private DirectionPanel add(String title, String direction) {
        DirectionPanel panel = new DirectionPanel(this, tabs, direction);
        CTabItem item = new CTabItem(tabs, SWT.NONE);
        item.setText(title);
        item.setControl(panel.control());
        return panel;
    }

    /** The Stop/Start button of either tab: one switch for both lists, remembered across restarts. */
    void toggleListening() {
        ExchangeStore store = Activator.store();
        store.listening = !store.listening;
        Activator.preferences().setValue(Activator.PREF_LISTENING, store.listening);
        incoming.updateButtons();
        outgoing.updateButtons();
    }

    DirectionPanel panel(String direction) {
        return Exchange.OUT.equals(direction) ? outgoing : incoming;
    }

    void showDirection(String direction) {
        tabs.setSelection(Exchange.OUT.equals(direction) ? 1 : 0);
    }

    Composite control() {
        return tabs;
    }

    @Override
    public void setFocus() {
        if (tabs != null) tabs.setFocus();
    }
}
