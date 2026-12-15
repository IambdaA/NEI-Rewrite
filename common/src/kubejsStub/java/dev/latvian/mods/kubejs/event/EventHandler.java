package dev.latvian.mods.kubejs.event;

import dev.latvian.mods.kubejs.script.ScriptTypeHolder;

/** Compile-only stand-in for KubeJS 6's class of this name (same method signatures). */
public final class EventHandler {

    public boolean hasListeners() {
        return false;
    }

    public EventResult post(ScriptTypeHolder holder, EventJS event) {
        throw new UnsupportedOperationException("stub");
    }
}
