package codechicken.nei.api;

/**
 * One line of the list NEI shows while Alt is held.
 *
 * @param keys the keys as NEI writes them, e.g. "Ctrl + C"
 * @param text what they do, in the player's language
 */
public record Hotkey(String keys, String text) {}
