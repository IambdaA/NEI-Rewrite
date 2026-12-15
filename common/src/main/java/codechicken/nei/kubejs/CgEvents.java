package codechicken.nei.kubejs;

import dev.latvian.mods.kubejs.event.EventGroup;
import dev.latvian.mods.kubejs.event.EventHandler;

/** The event group the Collapsible Groups mod defines for KubeJS: {@code CGEvents.groups(event => ...)}. */
final class CgEvents {

    static final EventGroup GROUP = EventGroup.of("CGEvents");
    static final EventHandler GROUPS = GROUP.client("groups", () -> CgGroupsEvent.class);

    private CgEvents() {}
}
