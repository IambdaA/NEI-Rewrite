package codechicken.nei.kubejs;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import codechicken.nei.CgGroups;
import dev.latvian.mods.kubejs.event.EventJS;

/** The event a script's {@code CGEvents.groups} handler gets: {@code event.source(id, builder => ...)}. */
public final class CgGroupsEvent extends EventJS {

    private final Map<String, List<CgGroups.Def>> sources = new LinkedHashMap<>();

    public void source(String sourceId, Consumer<CgGroupSourceBuilder> body) {
        final CgGroupSourceBuilder builder = new CgGroupSourceBuilder();
        body.accept(builder);
        sources.put(sourceId, builder.groups());
    }

    Map<String, List<CgGroups.Def>> sources() {
        return sources;
    }
}
