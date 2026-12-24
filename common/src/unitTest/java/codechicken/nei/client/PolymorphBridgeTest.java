package codechicken.nei.client;

import codechicken.nei.unittest.Check;

/** Finding Polymorph's {@code selectRecipe(id)} on a widget class NEI does not know. */
public final class PolymorphBridgeTest {

    private PolymorphBridgeTest() {}

    public interface Widget {
        void selectRecipe(CharSequence id);
    }

    /** Not public, as a mod's widget may be, with another method of the same name. */
    private static final class Hidden implements Widget {
        private String chosen = "none";

        public void selectRecipe(Integer index) {
            chosen = "index";
        }

        @Override
        public void selectRecipe(CharSequence id) {
            chosen = id.toString();
        }
    }

    public static void run(Check c) {
        final Hidden widget = new Hidden();
        try {
            PolymorphBridge.selectOn(widget, "minecraft:chest");
        } catch (ReflectiveOperationException e) {
            widget.chosen = e.toString();
        }
        c.eq("the recipe id reaches the widget", "minecraft:chest", widget.chosen);
        boolean refused = false;
        try {
            PolymorphBridge.selectOn("no widget", "minecraft:chest");
        } catch (ReflectiveOperationException e) {
            refused = true;
        }
        c.isTrue("a widget without selectRecipe is an error", refused);
        PolymorphBridge.filled(null, null); // without Polymorph: nothing, and no exception
    }
}
