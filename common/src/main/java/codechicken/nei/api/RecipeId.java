package codechicken.nei.api;

/**
 * Names one recipe in a way that survives a restart: the same string comes back for the same recipe on the next launch
 * and in another world of the same pack, as long as the recipe itself is unchanged. NEI's bookmarks and favorite recipes
 * save recipes under the same key.
 *
 * <p>The id is two parts. {@code key} identifies the recipe (its type and what it uses and makes). {@code item} is one of
 * its results (the registry id of the item, or of a fluid's display item), the quick way to find the recipe again; it can
 * be empty for a recipe with no result. Two ids are the same recipe when both parts match. Save {@link #asString()} and read
 * it back with {@link #parse}.
 *
 * @param item registry id of a result of the recipe, or "" when it has none
 * @param key  the recipe's key, never empty and without spaces
 */
public record RecipeId(String item, String key) {

    public RecipeId {
        item = item == null ? "" : item;
        if (key == null || key.isEmpty() || key.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("a recipe key is not empty and has no spaces: " + key);
        }
        if (item.chars().anyMatch(Character::isWhitespace)) throw new IllegalArgumentException("an item id has no spaces: " + item);
    }

    /** The id as one line of text, for saving: {@code item|key}. */
    public String asString() {
        return item + "|" + key;
    }

    /** Reads what {@link #asString()} wrote; null when the text is not an id. */
    public static RecipeId parse(String text) {
        if (text == null) return null;
        final int bar = text.lastIndexOf('|');
        if (bar < 0 || bar == text.length() - 1) return null;
        try {
            return new RecipeId(text.substring(0, bar), text.substring(bar + 1));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public String toString() {
        return asString();
    }
}
