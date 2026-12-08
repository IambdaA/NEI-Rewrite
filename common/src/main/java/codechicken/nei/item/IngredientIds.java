package codechicken.nei.item;

import java.util.Base64;
import java.nio.charset.StandardCharsets;

/**
 * The ids of JEI ingredients that are neither items nor fluids (Mekanism's chemicals ...), as text only: no Minecraft
 * class, so the unit tests run it. An ingredient id is {@code ingredient:<type uid>|<ingredient uid>}. The id the rest of NEI
 * uses ({@link FluidDisplay#idOf}) is the carrier item's registry id, {@link FluidDisplay#MARK} and the base64url of the
 * ingredient id, the same form as a subtyped item: no tab, comma or bar in it, so it survives the bookmark file.
 */
public final class IngredientIds {

    public static final String PREFIX = "ingredient:";
    /** The registry id of the item that carries these ingredients in stacks. */
    public static final String CARRIER_ITEM = "minecraft:glass_bottle";
    /** What every carrier id starts with: the item, the mark and the base64 of {@code ingred}. */
    public static final String CARRIER_PREFIX = CARRIER_ITEM + FluidDisplay.MARK
            + Base64.getUrlEncoder().withoutPadding().encodeToString("ingred".getBytes(StandardCharsets.UTF_8));

    /** What Productive Bees puts before the bee type in a bee's uid. */
    private static final String BEE_UID = "beeingredient:";

    private IngredientIds() {}

    /** The ingredient id of a type uid and an ingredient uid, or null when it would not survive the bookmark file. */
    public static String makeId(String typeUid, String uid) {
        if (!usable(typeUid) || !usable(uid) || typeUid.indexOf('|') >= 0) return null;
        return PREFIX + typeUid + "|" + uid;
    }

    private static boolean usable(String part) {
        if (part == null || part.isEmpty()) return false;
        for (int i = 0; i < part.length(); i++) {
            final char c = part.charAt(i);
            if (c == '\t' || c == '\r' || c == '\n' || c == ',') return false;
        }
        return true;
    }

    public static boolean isId(String id) {
        return id != null && id.startsWith(PREFIX);
    }

    /** {@code [type uid, ingredient uid]} of an ingredient id (split at the first bar), or null. */
    public static String[] split(String id) {
        if (!isId(id)) return null;
        final String rest = id.substring(PREFIX.length());
        final int bar = rest.indexOf('|');
        if (bar <= 0 || bar == rest.length() - 1) return null;
        return new String[] { rest.substring(0, bar), rest.substring(bar + 1) };
    }

    /** The carrier id of an ingredient id: what {@link FluidDisplay#idOf} gives for its stack. */
    public static String carrierId(String ingredientId) {
        return CARRIER_ITEM + FluidDisplay.MARK + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(ingredientId.getBytes(StandardCharsets.UTF_8));
    }

    public static boolean isCarrierId(String id) {
        return id != null && id.startsWith(CARRIER_PREFIX) && ingredientIdOf(id) != null;
    }

    /** The ingredient id inside a carrier id, or null when it is not one. */
    public static String ingredientIdOf(String carrierId) {
        if (carrierId == null || !carrierId.startsWith(CARRIER_PREFIX)) return null;
        try {
            final String id = new String(Base64.getUrlDecoder().decode(carrierId.substring(CARRIER_ITEM.length() + 1)),
                    StandardCharsets.UTF_8);
            return split(id) == null ? null : id;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static volatile java.util.function.Predicate<String> isMod = ns -> false;

    /** Tells which namespaces are loaded mods (the game sets it; unit tests set their own). */
    public static void setModCheck(java.util.function.Predicate<String> check) {
        isMod = check == null ? ns -> false : check;
    }

    /** The namespace of an ingredient id: the one in its uid when that is {@code namespace:path}, else the type's. */
    public static String namespaceOf(String id) {
        final String[] parts = split(id);
        if (parts == null) return "";
        // a bee's uid is "beeingredient:<bee type>": the mod is the bee type's, as JEI shows it
        if (isBeeType(parts[0]) && parts[1].startsWith(BEE_UID)) return namespaceOf(PREFIX + parts[0] + "|" + parts[1].substring(BEE_UID.length()));
        final int colon = parts[1].indexOf(':');
        // Mekanism 10.4's "slurry:mekanism:dirty_iron": the first part is a kind, the second the mod
        final int second = colon > 0 ? parts[1].indexOf(':', colon + 1) : -1;
        if (second > colon + 1) {
            final String first = parts[1].substring(0, colon), next = parts[1].substring(colon + 1, second);
            if (!isMod.test(first) && isMod.test(next)) return next;
        }
        if (colon > 0) return parts[1].substring(0, colon);
        final int typeColon = parts[0].indexOf(':');
        return typeColon > 0 ? parts[0].substring(0, typeColon) : parts[0];
    }

    /** The amount in millibuckets: JEI's own when it says more than 1, else the ingredient's own, else one bucket. */
    public static long amount(long jei, Number own) {
        if (jei > 1) return jei;
        if (own != null && own.longValue() > 1) return own.longValue();
        return 1000;
    }

    /** Is this type uid one of Productive Bees' (its bees). */
    public static boolean isBeeType(String typeUid) {
        return typeUid != null && typeUid.toLowerCase(java.util.Locale.ROOT).contains("productivebees");
    }

    /**
     * Is an ingredient of this type counted one by one, as items are, instead of in millibuckets like a fluid? Only the
     * types known to be amounts of a fluid-like thing are measured: Mekanism's chemicals and Extreme Reactors' reactants,
     * coolants and vapors. Everything else is counted: a recipe takes one bee, one Tinkers' modifier or one block state,
     * not a bucket of them.
     */
    public static boolean isCountedType(String typeUid) {
        if (typeUid == null) return true;
        final String uid = typeUid.toLowerCase(java.util.Locale.ROOT);
        return !(uid.contains("mekanism") || uid.contains("extremereactors"));
    }

    /** The count of a counted ingredient (a bee): JEI's amount, at least 1. */
    public static long count(long jei) {
        return Math.max(1, jei);
    }

    /** Is this carrier id one of an ingredient measured in millibuckets (a chemical), so NEI handles it like a fluid? */
    public static boolean isMeasuredCarrierId(String id) {
        final String[] parts = split(ingredientIdOf(id));
        return parts != null && !isCountedType(parts[0]);
    }
}
