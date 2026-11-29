package com.optona.servicestream.eclipse;

import org.eclipse.jface.preference.BooleanFieldEditor;
import org.eclipse.jface.preference.FieldEditorPreferencePage;
import org.eclipse.jface.preference.IntegerFieldEditor;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Label;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;

/** Window > Preferences > Service Stream */
public final class ServiceStreamPreferencePage extends FieldEditorPreferencePage implements IWorkbenchPreferencePage {

    public ServiceStreamPreferencePage() {
        super(GRID);
        setPreferenceStore(Activator.preferences());
        setDescription("Lists the incoming and outgoing web service calls of the Java applications you run. "
                + "Changes take effect on the next Run or Debug.");
    }

    @Override
    public void init(IWorkbench workbench) {
        // nothing to initialise
    }

    @Override
    protected void createFieldEditors() {
        addField(new BooleanFieldEditor(Activator.PREF_CAPTURE,
                "Attach the capture agent to Java applications started with Run or Debug", getFieldEditorParent()));
        addField(new BooleanFieldEditor(Activator.PREF_CONFIRM_OUTGOING,
                "Ask before sending an outgoing call again when it is not a plain read (GET, HEAD, OPTIONS)",
                getFieldEditorParent()));
        IntegerFieldEditor max = new IntegerFieldEditor(Activator.PREF_MAX_BODY_KB,
                "Kilobytes of each request and response body to keep:", getFieldEditorParent());
        max.setValidRange(1, 102400);
        addField(max);
        Label hint = new Label(getFieldEditorParent(), SWT.WRAP);
        hint.setText("The agent is added to the default VM arguments of each installed JRE. "
                + "Turning it off removes it again.");
    }

    @Override
    public boolean performOk() {
        boolean ok = super.performOk();
        Activator.applyPreferences();
        return ok;
    }
}
