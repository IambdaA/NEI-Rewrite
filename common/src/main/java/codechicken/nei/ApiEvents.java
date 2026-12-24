package codechicken.nei;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;

import codechicken.nei.api.Hovered;

/**
 * The listeners behind {@code API.onSearchChanged}, {@code onHoverChanged}, {@code onBookmarksChanged} and {@code onTreeChanged}. NEI calls the
 * {@code changed} methods where the thing changes; each compares with the last value it saw, so a listener runs only on a
 * real change, and does nothing at all while nobody listens. Listeners run on the client thread; one that throws is
 * logged and the rest still run.
 */
public final class ApiEvents {

    private ApiEvents() {}

    private static final List<Consumer<String>> SEARCH = new CopyOnWriteArrayList<>();
    private static final List<Consumer<Hovered>> HOVER = new CopyOnWriteArrayList<>();
    private static final List<Runnable> BOOKMARKS = new CopyOnWriteArrayList<>();

    private static String lastSearch = "";
    private static Hovered lastHover; // null: nothing hovered yet (Hovered.NONE)
    private static int lastBookmarks;
    private static boolean bookmarksKnown;

    /** Adds a listener; the returned runnable removes it. */
    public static Runnable onSearch(Consumer<String> listener) {
        SEARCH.add(listener);
        return () -> SEARCH.remove(listener);
    }

    public static Runnable onHover(Consumer<Hovered> listener) {
        HOVER.add(listener);
        return () -> HOVER.remove(listener);
    }

    /** {@code baseline} reads the bookmarks' current fingerprint, so only changes after the registration count. */
    public static Runnable onBookmarks(Runnable listener, Supplier<Integer> baseline) {
        if (BOOKMARKS.isEmpty() || !bookmarksKnown) {
            lastBookmarks = baseline.get();
            bookmarksKnown = true;
        }
        BOOKMARKS.add(listener);
        return () -> {
            BOOKMARKS.remove(listener);
            if (BOOKMARKS.isEmpty()) bookmarksKnown = false;
        };
    }

    public static boolean listensToBookmarks() {
        return !BOOKMARKS.isEmpty();
    }

    /** The item search text may have changed (the search field, a mod's setSearchText). */
    public static void searchChanged(String text) {
        final String now = text == null ? "" : text;
        if (now.equals(lastSearch)) return;
        lastSearch = now;
        for (Consumer<String> l : SEARCH) {
            try {
                l.accept(now);
            } catch (RuntimeException e) {
                warn("A search listener failed: " + e);
            }
        }
    }

    /** The bookmarks were saved; {@code fingerprint} changes when what they hold changes. */
    public static void bookmarksSaved(int fingerprint) {
        if (!bookmarksKnown || fingerprint == lastBookmarks) return;
        lastBookmarks = fingerprint;
        for (Runnable l : BOOKMARKS) {
            try {
                l.run();
            } catch (RuntimeException e) {
                warn("A bookmark listener failed: " + e);
            }
        }
    }

    /** Called once per client tick; reads the hover only while something listens. */
    public static void onTick(Supplier<Hovered> current) {
        if (HOVER.isEmpty()) return;
        final Hovered now = current.get();
        if (lastHover == null ? now.where() == Hovered.Where.NONE : now.sameAs(lastHover)) return;
        lastHover = now;
        for (Consumer<Hovered> l : HOVER) {
            try {
                l.accept(now);
            } catch (RuntimeException e) {
                warn("A hover listener failed: " + e);
            }
        }
    }

    private static final List<Consumer<java.util.Optional<codechicken.nei.api.BookmarkGroupId>>> TREE = new CopyOnWriteArrayList<>();
    private static java.util.Optional<codechicken.nei.api.BookmarkGroupId> lastTree = java.util.Optional.empty();

    /** {@code current} reads the open tree's group, so a tree that is already open is no change. */
    public static Runnable onTree(Consumer<java.util.Optional<codechicken.nei.api.BookmarkGroupId>> listener,
            Supplier<java.util.Optional<codechicken.nei.api.BookmarkGroupId>> current) {
        if (TREE.isEmpty()) lastTree = current.get();
        TREE.add(listener);
        return () -> TREE.remove(listener);
    }

    /** Called once per client tick; reads the open crafting tree only while something listens. */
    public static void treeTick(Supplier<java.util.Optional<codechicken.nei.api.BookmarkGroupId>> current) {
        if (TREE.isEmpty()) return;
        final java.util.Optional<codechicken.nei.api.BookmarkGroupId> now = current.get();
        if (now.equals(lastTree)) return;
        lastTree = now;
        for (Consumer<java.util.Optional<codechicken.nei.api.BookmarkGroupId>> l : TREE) {
            try {
                l.accept(now);
            } catch (RuntimeException | LinkageError e) {
                warn("A crafting tree listener failed: " + e);
            }
        }
    }

    private static void warn(String text) {
        try {
            NotEnoughItems.LOGGER.warn(text);
        } catch (LinkageError noLogger) {
            // the unit tests run without the game's logger
        }
    }

    /** For the unit tests: forget every listener and last value. */
    public static void reset() {
        SEARCH.clear();
        HOVER.clear();
        BOOKMARKS.clear();
        TREE.clear();
        lastTree = java.util.Optional.empty();
        lastSearch = "";
        lastHover = null;
        bookmarksKnown = false;
    }
}
