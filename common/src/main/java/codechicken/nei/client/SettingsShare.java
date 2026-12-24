package codechicken.nei.client;

import codechicken.nei.Cfg;
import codechicken.nei.Lang;
import codechicken.nei.NEIConfig;
import codechicken.nei.SettingsCode;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** Copying the settings as a code and applying one from the clipboard; each tells the player what happened in chat. */
public final class SettingsShare {

    private SettingsShare() {}

    private static void say(String text) {
        final Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendSystemMessage(Component.literal(text));
    }

    public static void copy() {
        final List<Cfg.ConfigValue<?>> all = NEIConfig.SPEC.values();
        Minecraft.getInstance().keyboardHandler.setClipboard(SettingsCode.encode(all));
        say(Lang.get("nei.settings.copied", all.size()));
    }

    public static void paste() {
        final SettingsCode.Decoded d = SettingsCode.decode(Minecraft.getInstance().keyboardHandler.getClipboard());
        if (!d.ok()) {
            say(Lang.get(d.error()));
            return;
        }
        final SettingsCode.Outcome out = SettingsCode.apply(d.values(), NEIConfig.SPEC.values());
        for (Cfg.ConfigValue<?> v : NEIConfig.SPEC.values()) {
            if (!d.values().containsKey(v.key())) continue;
            if (v == NEIConfig.SEARCH_OLD_FORMAT) continue; // its follow-up resets the search modes the code has just set
            final Runnable after = NEIConfig.AFTER_CHANGE.get(v);
            if (after != null) after.run();
        }
        codechicken.nei.ItemList.refilter();
        NEIConfig.changed();
        say(Lang.get("nei.settings.applied", out.applied(), out.skipped()));
    }
}
