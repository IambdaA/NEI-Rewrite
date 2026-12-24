package codechicken.nei.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import codechicken.nei.api.RecipeDrawing;
import codechicken.nei.api.RecipeId;
import codechicken.nei.api.RecipeInfo;
import codechicken.nei.api.RecipeSelection;
import codechicken.nei.recipe.RecipeIndex;
import codechicken.nei.recipe.RecipeView;
import codechicken.nei.recipe.RecipeView.SlotView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;

/**
 * {@code API.createRecipeDrawing}: one recipe drawn as the recipe window draws it (RecipeGrid for
 * NEI's own, the JEI layout for the rest), with chosen alternatives, no cycling, no hover and no buttons. Finds its recipe
 * again whenever the recipe index changes.
 */
final class RecipeDrawingImpl implements RecipeDrawing {

    private final RecipeId id;
    private final RecipeSelection selection;

    private int revision = Integer.MIN_VALUE;
    private Status status = Status.LOADING;
    private RecipeView view;
    /** The view's input slots, in RecipeInfo.inputs order, and what each shows. */
    private List<SlotView> inputs = List.of();
    private List<ItemStack> chosen = List.of();
    /** The JEI layout with the chosen alternatives, or the shared one when it cannot be copied; null for NEI's grid. */
    private RecipeView.Drawn drawn;

    RecipeDrawingImpl(RecipeId id, RecipeSelection selection) {
        this.id = id;
        this.selection = selection == null ? RecipeSelection.FIRST : selection;
    }

    private void refresh() {
        if (!RecipeIndex.ready()) {
            if (view != null || status != Status.LOADING) {
                view = null;
                drawn = null;
                status = Status.LOADING;
            }
            revision = Integer.MIN_VALUE;
            return;
        }
        if (revision == RecipeIndex.revision()) return;
        revision = RecipeIndex.revision();
        view = ApiBridge.find(id);
        drawn = null;
        if (view == null) {
            status = Status.MISSING;
            inputs = List.of();
            chosen = List.of();
            return;
        }
        inputs = ApiBridge.inputSlots(view);
        final List<ItemStack> picks = new ArrayList<>(inputs.size());
        boolean adjusted = selection.size() != 0 && selection.size() != inputs.size();
        for (int i = 0; i < inputs.size(); i++) {
            final List<ItemStack> options = inputs.get(i).options();
            final int pick = selection.pick(i);
            if (pick >= options.size()) adjusted = true;
            picks.add(options.get(pick < options.size() ? pick : 0));
        }
        chosen = picks;
        if (view.drawn() != null) {
            final List<List<ItemStack>> lists = new ArrayList<>(inputs.size());
            for (SlotView s : inputs) lists.add(s.options());
            final RecipeView.Drawn copy = view.drawn().pinned(lists, chosen);
            drawn = copy != null ? copy : view.drawn();
        }
        status = ApiBridge.ambiguous(id) ? Status.AMBIGUOUS : adjusted ? Status.CHOICES_ADJUSTED : Status.READY;
    }

    @Override
    public Status status() {
        refresh();
        return status;
    }

    @Override
    public String title() {
        refresh();
        return view == null ? "" : RecipeView.displayTitle(view.title());
    }

    @Override
    public Optional<RecipeInfo> info() {
        refresh();
        return view == null ? Optional.empty() : Optional.of(ApiBridge.info(view));
    }

    @Override
    public int width() {
        refresh();
        return drawn != null ? Math.max(RecipeGrid.WIDTH, drawn.width()) : RecipeGrid.WIDTH;
    }

    @Override
    public int height() {
        refresh();
        return drawn != null ? drawn.height() : RecipeGrid.HEIGHT;
    }

    private int drawnX() {
        return (width() - drawn.width()) / 2;
    }

    /** The stack a slot shows: the chosen alternative for an input, the first stack otherwise. */
    private ItemStack stackOf(SlotView slot) {
        for (int i = 0; i < inputs.size(); i++) if (inputs.get(i) == slot) return chosen.get(i);
        return slot.options().get(0);
    }

    @Override
    public void draw(GuiGraphicsExtractor g, int x, int y, float animationTime) {
        refresh();
        if (view == null) return;
        if (drawn != null) {
            RecipeOverlay.unfocus(drawn); // not a copy when JEI is too old to pin slots
            drawn.draw(g, x + drawnX(), y, -10000, -10000); // the mouse far away: nothing is hovered
            return;
        }
        // GTNH's drawBackground: the vanilla screen's own grey behind the recipe, which in the window is the window's
        g.fill(x, y, x + RecipeGrid.WIDTH, y + RecipeGrid.HEIGHT, 0xFFC6C6C6);
        // the window fills a furnace's arrow and burns its flame over 48 ticks
        final float cook = animationTime > 0 ? (animationTime % 48f) / 48f : 0f;
        RecipeGrid.draw(g, Minecraft.getInstance().font, view, x, y, cook, this::stackOf);
    }

    @Override
    public Optional<ItemStack> hoveredStack(int mx, int my) {
        refresh();
        if (view == null) return Optional.empty();
        if (drawn != null) {
            drawn.place(drawnX(), 0);
            final ItemStack over = drawn.itemAt(mx, my);
            return over.isEmpty() ? Optional.empty() : Optional.of(over.copy());
        }
        for (SlotView slot : view.slots()) {
            if (Draw.in(mx, my, RecipeGrid.slotX(view, slot), RecipeGrid.slotY(view, slot), 18, 18)) return Optional.of(stackOf(slot).copy());
        }
        return Optional.empty();
    }
}
