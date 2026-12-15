package codechicken.nei.kubejs;

import dev.latvian.mods.kubejs.KubeJSPlugin;

/**
 * Gives KubeJS client scripts the {@code CGEvents.groups} event of the Collapsible Groups mod, so a pack's group
 * scripts keep working when NEI is the item list. Listed in {@code kubejs.plugins.txt}.
 */
public final class CgKubeJsPlugin extends KubeJSPlugin {

    @Override
    public void registerEvents() {
        CgEvents.GROUP.register();
    }
}
