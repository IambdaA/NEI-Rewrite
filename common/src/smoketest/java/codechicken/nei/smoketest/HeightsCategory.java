package codechicken.nei.smoketest;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.List;

import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.recipe.RecipeType;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * A JEI category whose recipes are not all the same height, like the mobs pages of mobsinfo: it implements NEI's
 * {@code codechicken.nei.api.RecipeHeight} (through a proxy, since the driver is not compiled against NEI). Each recipe is
 * its height in pixels; its result sits at the bottom. Registered only when {@code nei-smoketest/heights-category} exists in
 * the game folder, so other runs see no extra tab.
 */
final class HeightsCategory implements IRecipeCategory<Integer> {

    static final List<Integer> HEIGHTS = List.of(20, 22, 24, 90, 26, 88, 28);
    private static final int MAX = 90;

    static final RecipeType<Integer> TYPE = RecipeType.create("nei_smoketest", "heights", Integer.class);

    /** Set by the script's {@code api heightson}; the category comes with the next recipe reload. */
    static volatile boolean on;

    static boolean enabled() {
        return on || Files.exists(Minecraft.getInstance().gameDirectory.toPath().resolve("nei-smoketest").resolve("heights-category"));
    }

    static void registerCategory(IRecipeCategoryRegistration registration) {
        if (!enabled()) return;
        final HeightsCategory real = new HeightsCategory();
        IRecipeCategory<?> category = real;
        try {
            final Class<?> heights = Class.forName("codechicken.nei.api.RecipeHeight");
            final InvocationHandler h = (proxy, m, args) -> {
                if (m.getDeclaringClass() == heights) return args[0];
                if (m.getDeclaringClass() == Object.class) {
                    return switch (m.getName()) {
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> "heights category";
                    };
                }
                return m.invoke(real, args);
            };
            category = (IRecipeCategory<?>) Proxy.newProxyInstance(heights.getClassLoader(), new Class<?>[] { IRecipeCategory.class, heights }, h);
        } catch (ClassNotFoundException | IllegalArgumentException e) {
            org.slf4j.LoggerFactory.getLogger("NEI-SMOKE").warn("NEI's RecipeHeight is missing, the heights category has one height: {}", e.toString());
        }
        registration.addRecipeCategories(category);
    }

    static void registerRecipes(IRecipeRegistration registration) {
        if (enabled()) registration.addRecipes(TYPE, HEIGHTS);
    }

    @Override
    public RecipeType<Integer> getRecipeType() {
        return TYPE;
    }

    @Override
    public Component getTitle() {
        return Component.literal("Heights test");
    }

    @Override
    public int getWidth() {
        return 120;
    }

    @Override
    public int getHeight() {
        return MAX;
    }

    @Override
    public IDrawable getIcon() {
        return null;
    }

    // what a category does through JEI's own API, and NEI must pass on with JEI or with NEI running JEI's plugins itself:
    // a widget that ticks and re-rolls a slot's stack every 10 ticks (paused with Shift), and the mouse wheel
    static volatile int ticks;
    static volatile int rerolls;
    static volatile int scrolls;
    /** The height of the recipe that got the wheel last. */
    static volatile int scrolledOn;
    /** Every input its handler got, as {@code <key name>/<simulate>}; and whether the handler takes them (so NEI does nothing). */
    static final List<String> INPUTS = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** For each of them, {@code <key name>=} with {@code recipe} or {@code uses} when it is that key of JEI's mappings. */
    static final List<String> LOOKUPS = new java.util.concurrent.CopyOnWriteArrayList<>();
    static volatile boolean takes;
    /** The focus the last layout was made with: {@code <role>:<item>} for each, or "none". */
    static volatile String focus = "none";

    /** Asks JEI for its runtime, as some mods' categories do while they draw: it throws once the world is closing. */
    private static void readRuntime() {
        try {
            Class.forName("mezz.jei.common.Internal").getMethod("getJeiRuntime").invoke(null);
        } catch (java.lang.reflect.InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException cause) throw cause;
        } catch (ReflectiveOperationException e) {
            // another JEI: nothing to ask
        }
    }

    @Override
    public void createRecipeExtras(mezz.jei.api.gui.widgets.IRecipeExtrasBuilder builder, Integer height, IFocusGroup focuses) {
        final List<mezz.jei.api.gui.ingredient.IRecipeSlotDrawable> slots = builder.getRecipeSlots().getSlots();
        final mezz.jei.api.gui.ingredient.IRecipeSlotDrawable input = slots.isEmpty() ? null : slots.get(0);
        builder.addWidget(new mezz.jei.api.gui.widgets.IRecipeWidget() {
            private int own;

            @Override
            public net.minecraft.client.gui.navigation.ScreenPosition getPosition() {
                return new net.minecraft.client.gui.navigation.ScreenPosition(0, 0);
            }

            @Override
            public void tick() {
                ticks++;
                readRuntime();
                if (++own % 10 != 0 || input == null || net.minecraft.client.gui.screens.Screen.hasShiftDown()) return;
                input.clearDisplayOverrides();
                input.createDisplayOverrides().addItemStack(new ItemStack(Items.STICK, 1 + own / 10 % 5));
                rerolls++;
            }
        });
        builder.addInputHandler(new mezz.jei.api.gui.inputs.IJeiInputHandler() {
            @Override
            public net.minecraft.client.gui.navigation.ScreenRectangle getArea() {
                return new net.minecraft.client.gui.navigation.ScreenRectangle(0, 0, 120, height);
            }

            @Override
            public boolean handleInput(double x, double y, mezz.jei.api.gui.inputs.IJeiUserInput input) {
                INPUTS.add(input.getKey().getName() + (input.isSimulate() ? "/simulate" : "/act"));
                final mezz.jei.api.runtime.IJeiKeyMappings keys = JeiProbe.runtime.getKeyMappings();
                LOOKUPS.add(input.getKey().getName() + "=" + (input.is(keys.getShowRecipe()) ? "recipe" : "")
                        + (input.is(keys.getShowUses()) ? "uses" : ""));
                return takes;
            }

            @Override
            public boolean handleMouseScrolled(double x, double y, double dx, double delta) {
                scrolls++;
                scrolledOn = height;
                return true;
            }
        });
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, Integer height, IFocusGroup focuses) {
        final StringBuilder sb = new StringBuilder();
        for (RecipeIngredientRole role : List.of(RecipeIngredientRole.INPUT, RecipeIngredientRole.OUTPUT)) {
            focuses.getItemStackFocuses(role).forEach(f -> sb.append(role).append(':')
                    .append(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(f.getTypedValue().getIngredient().getItem())));
        }
        focus = sb.isEmpty() ? "none" : sb.toString();
        builder.addSlot(RecipeIngredientRole.INPUT, 0, 0).addItemStack(new ItemStack(Items.STICK, height));
        builder.addSlot(RecipeIngredientRole.OUTPUT, 60, Math.max(0, height - 18)).addItemStack(new ItemStack(Items.APPLE, height))
                .addRichTooltipCallback((view, tooltip) -> tooltip.add(Component.literal("qol-test " + tooltip.getLines().size())));
        // two tanks: one without NEI's amount and with a tooltip of its own, and a plain one
        if (height == 24) {
            builder.addSlot(RecipeIngredientRole.INPUT, 30, 0).addFluidStack(net.minecraft.world.level.material.Fluids.LAVA, 81000)
                    .setSlotName("tank/nei:no_amount").addRichTooltipCallback((view, tooltip) -> {
                        tooltip.clear();
                        tooltip.add(Component.literal("qol-only"));
                    });
        } else if (height == 26) {
            builder.addSlot(RecipeIngredientRole.INPUT, 30, 0).addFluidStack(net.minecraft.world.level.material.Fluids.LAVA, 81000);
        }
    }
}
