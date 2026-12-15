package dev.latvian.mods.kubejs.event;

import java.util.function.Supplier;

/** Compile-only stand-in for KubeJS 6's class of this name (same method signatures). */
public final class EventGroup {

    public static EventGroup of(String name) {
        throw new UnsupportedOperationException("stub");
    }

    public void register() {}

    public EventHandler client(String name, Supplier<Class<? extends EventJS>> type) {
        throw new UnsupportedOperationException("stub");
    }
}
