package codechicken.nei.jei;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import com.mojang.datafixers.util.Either;

import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.runtime.IJeiKeyMapping;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.world.inventory.tooltip.TooltipComponent;

/**
 * JEI's tooltip builder over the lines of NEI's own tooltip, for the callbacks a recipe category adds to its slots. NEI's
 * tooltip is lines of text, so a picture ({@link TooltipComponent}) a callback adds is left out.
 */
final class JeiTooltipLines implements ITooltipBuilder {

    private final List<Component> lines;
    private boolean cleared;

    JeiTooltipLines(List<Component> lines) {
        this.lines = new ArrayList<>(lines);
    }

    List<Component> lines() {
        return lines;
    }

    boolean cleared() {
        return cleared;
    }

    private static Component component(FormattedText text) {
        return text instanceof Component c ? c : Component.literal(text.getString());
    }

    @Override
    public void add(FormattedText text) {
        lines.add(component(text));
    }

    @Override
    public void addAll(Collection<? extends FormattedText> texts) {
        for (FormattedText text : texts) add(text);
    }

    @Override
    public void add(TooltipComponent picture) {}

    @Override
    public void addKeyUsageComponent(String translationKey, IJeiKeyMapping key) {
        lines.add(Component.translatable(translationKey, key.getTranslatedKeyMessage()).withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY));
    }

    @Override
    public void setIngredient(ITypedIngredient<?> ingredient) {}

    @Override
    public void clear() {
        lines.clear();
        cleared = true;
    }

    @Override
    public void clearIngredient() {}

    @Override
    public List<Either<FormattedText, TooltipComponent>> getLines() {
        final List<Either<FormattedText, TooltipComponent>> out = new ArrayList<>(lines.size());
        for (Component line : lines) out.add(Either.left(line));
        return out;
    }

    @Override
    @SuppressWarnings("removal")
    public List<Component> toLegacyToComponents() {
        return new ArrayList<>(lines);
    }

    @Override
    @SuppressWarnings("removal")
    public void removeAll(List<Component> components) {
        lines.removeAll(components);
    }
}
