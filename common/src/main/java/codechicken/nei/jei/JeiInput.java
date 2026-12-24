package codechicken.nei.jei;

import com.mojang.blaze3d.platform.InputConstants;

import codechicken.nei.client.GLFW;
import codechicken.nei.client.NEIKeys;
import codechicken.nei.recipe.RecipeView;
import mezz.jei.api.gui.inputs.IJeiUserInput;
import mezz.jei.api.runtime.IJeiKeyMapping;
import mezz.jei.api.runtime.IJeiKeyMappings;
import net.minecraft.client.KeyMapping;

/** A mouse button or key in NEI's recipe window, as JEI hands it to a recipe category's input handlers. */
record JeiInput(RecipeView.Drawn.Input input, boolean simulate) implements IJeiUserInput {

    @Override
    public InputConstants.Key getKey() {
        return input.key();
    }

    @Override
    public int getModifiers() {
        return input.modifiers();
    }

    @Override
    public net.minecraft.client.input.InputWithModifiers getInputWithModifiers() {
        return (net.minecraft.client.input.InputWithModifiers) input.event();
    }

    @Override
    public boolean isSimulate() {
        return simulate;
    }

    @Override
    public boolean is(KeyMapping mapping) {
        return NEIKeys.is(mapping, input.key());
    }

    @Override
    public boolean is(IJeiKeyMapping mapping) {
        // JEI's recipe and uses keys are NEI's here: JEI's own can be bound to other keys, or to none when NEI runs JEI's library
        final IJeiKeyMappings keys = NEIJeiPlugin.keyMappings();
        if (keys != null && mapping == keys.getShowRecipe()) return isLookup(NEIKeys.RECIPE, GLFW.GLFW_MOUSE_BUTTON_LEFT);
        if (keys != null && mapping == keys.getShowUses()) return isLookup(NEIKeys.USAGE, GLFW.GLFW_MOUSE_BUTTON_RIGHT);
        return mapping.isActiveAndMatches(input.key());
    }

    /** NEI's key, or the click JEI binds next to it: with no Shift, Ctrl or Alt, as in JEI. */
    private boolean isLookup(KeyMapping key, int button) {
        if (input.key().getType() != InputConstants.Type.MOUSE) return NEIKeys.is(key, input.key());
        final int held = GLFW.GLFW_MOD_SHIFT | GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_ALT;
        return NEIKeys.is(key, input.key()) || input.key().getValue() == button && (input.modifiers() & held) == 0;
    }
}
