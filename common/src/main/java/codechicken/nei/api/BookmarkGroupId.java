package codechicken.nei.api;

/**
 * Names one group of bookmarks: its page and its number there, as in {@link BookmarkGroup#page()} and
 * {@link BookmarkGroup#id()}. The number stays the same while the group exists; the page changes when the player removes
 * a page before it.
 *
 * @param page the bookmark page, counted from 0
 * @param id   the group's number on its page; 0 for the bookmarks outside any group
 */
public record BookmarkGroupId(int page, int id) {}
