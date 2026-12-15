package codechicken.nei.kubejs;

import java.util.List;
import java.util.Map;

import codechicken.nei.CgGroups;
import codechicken.nei.CgImport;
import codechicken.nei.NotEnoughItems;
import dev.latvian.mods.kubejs.script.ScriptType;

/** Runs the scripts' {@code CGEvents.groups} handlers and hands the groups they built to NEI. */
public final class CgKubeJsBridge {

    private CgKubeJsBridge() {}

    /** Called by name from {@code CgImport}, only when KubeJS is installed. */
    public static void collect() {
        if (!CgEvents.GROUPS.hasListeners()) return;
        final CgGroupsEvent event = new CgGroupsEvent();
        try {
            CgEvents.GROUPS.post(ScriptType.CLIENT, event);
        } catch (RuntimeException e) {
            NotEnoughItems.LOGGER.warn("A KubeJS CGEvents.groups handler failed: {}", e.toString());
        }
        int n = 0;
        for (Map.Entry<String, List<CgGroups.Def>> source : event.sources().entrySet()) {
            CgImport.setScripted(source.getKey(), source.getValue());
            n += source.getValue().size();
        }
        NotEnoughItems.LOGGER.info("KubeJS CGEvents.groups gave {} groups from {} sources", n, event.sources().size());
    }
}
