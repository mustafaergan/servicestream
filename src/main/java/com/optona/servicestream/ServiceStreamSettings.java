package com.optona.servicestream;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import org.jetbrains.annotations.NotNull;

/** Application-level settings (servicestream.xml). */
@Service(Service.Level.APP)
@State(name = "ServiceStreamSettings", storages = @Storage("servicestream.xml"))
public final class ServiceStreamSettings implements PersistentStateComponent<ServiceStreamSettings.State> {

    public static final class State {
        /** Attach the agent to applications started with Run or Debug. Takes effect on the next start. */
        public boolean capture = true;
        /** Rows are added while this is on (the Start/Stop button). Off: the agent stays attached, its exchanges are dropped. */
        public boolean listening = true;
        /** Ask before sending an outgoing call again when it is not a plain read (GET, HEAD, OPTIONS). */
        public boolean confirmOutgoing = true;
        /** Bytes of each request and response body the agent keeps. */
        public int maxBodyKb = 512;
    }

    private State state = new State();

    public static State settings() {
        return ApplicationManager.getApplication().getService(ServiceStreamSettings.class).getState();
    }

    @Override
    public @NotNull State getState() {
        return state;
    }

    @Override
    public void loadState(@NotNull State loaded) {
        state = loaded;
    }
}
