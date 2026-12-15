package codechicken.nei;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * NEI's own UI text, from {@code assets/notenoughitems/lang/en_us.json} (keys {@code nei.<area>.<name>}), so a resource
 * pack can translate it. {@code %s} in the text takes the arguments in order; a literal percent sign is {@code %%}.
 * <p>
 * Translate when the text is drawn or sent, never in a static field: the language isn't loaded when classes load, and
 * it can change while the game runs. Keep the key in the field instead.
 */
public final class Lang {

    private Lang() {}

    /** The text of a key, translated, as a component. */
    public static MutableComponent of(String key, Object... args) {
        return Component.translatable(key, args);
    }

    /** The text of a key, translated, as a string (for code that draws or measures strings). */
    public static String get(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    /**
     * A message the server sends: the client translates the key, and a client without NEI Rewrite's lang file shows the
     * English fallback (the same text as en_us.json, which the unit test checks).
     */
    public static MutableComponent server(String key, String english, Object... args) {
        return Component.translatableWithFallback(key, english, args);
    }
}
