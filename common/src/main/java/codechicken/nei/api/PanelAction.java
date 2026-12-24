package codechicken.nei.api;

/** Something the player did in NEI that a mod may want to answer with a sound ({@link API#onPanelAction}). */
public enum PanelAction {
    /** The mouse wheel turned a page, scrolled or changed an amount in one of NEI's panels or windows. */
    SCROLL,
    /** NEI deleted items: its delete button, the delete mode, or a held stack clicked away on a panel. */
    DELETE
}
