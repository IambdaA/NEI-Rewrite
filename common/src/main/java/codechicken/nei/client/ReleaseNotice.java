package codechicken.nei.client;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import codechicken.nei.Lang;
import codechicken.nei.NEIConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

/**
 * Chat messages after joining a world, once per world joined, each with a link that turns it off (the Inventory page of
 * the settings turns it back on):
 * <ul>
 * <li>please report where NEI Rewrite differs from the original NEI on GitHub (the word is a link to the issues);</li>
 * <li>with JEI installed (not the copy of JEI's library built into NEI): NEI can load JEI plugins without JEI.</li>
 * </ul>
 */
public final class ReleaseNotice {

    private static final String ISSUES = "https://github.com/IambdaA/NEI-Rewrite/issues/";
    /** Ticks after joining before the message is sent, so the join messages do not bury it. */
    private static final int DELAY = 60;

    private static int ticks = -1;

    private ReleaseNotice() {}

    /** Called every client tick. */
    static void onTick() {
        final var player = Minecraft.getInstance().player;
        if (player == null) {
            ticks = -1; // left the world: the next join shows it again
            return;
        }
        if (ticks < 0) ticks = 0;
        if (ticks > DELAY) return;
        if (++ticks <= DELAY) return;
        if (NEIConfig.RELEASE_NOTICE.getAsBoolean()) player.sendSystemMessage(message());
        if (NEIConfig.JEI_NOTICE.getAsBoolean() && jeiInstalled()) player.sendSystemMessage(jeiMessage());
        if (NEIConfig.JEI_NOTICE.getAsBoolean() && oldJei()) {
            player.sendSystemMessage(Component.literal("[NEI Rewrite] ").withStyle(ChatFormatting.GOLD)
                    .append(Lang.of("nei.release.old_jei").withStyle(ChatFormatting.YELLOW)));
        }
    }

    /**
     * JEI itself is installed. NEI's built-in copy of JEI's library has the mod id "jei" too, but its display name says
     * NEI runs it ("JEI library (run by NEI Rewrite)", in the host jar's metadata).
     */
    private static boolean jeiInstalled() {
        final var platform = codechicken.nei.NotEnoughItems.platform();
        return platform.isModLoaded("jei") && !platform.modName("jei").contains("NEI Rewrite");
    }

    /**
     * An installed JEI from before 15.74 (1.20.1): it has no JeiConfigData, so NEI's background start and recipe index
     * threading don't go in, and the chat says so. Logged once per game start.
     */
    private static boolean oldJei() {
        if (!jeiInstalled()) return false;
        try {
            Class.forName("mezz.jei.library.config.JeiConfigData", false, ReleaseNotice.class.getClassLoader());
            return false;
        } catch (ClassNotFoundException | LinkageError e) {
            if (!oldJeiLogged) {
                oldJeiLogged = true;
                codechicken.nei.NotEnoughItems.LOGGER.warn("Old JEI version detected: some NEI features may not work, and JEI loads on the game thread");
            }
            return true;
        }
    }

    private static boolean oldJeiLogged;

    private static MutableComponent jeiMessage() {
        final MutableComponent off = Lang.of("nei.release.turn_off").withStyle(style -> style
                .withColor(ChatFormatting.GRAY).withClickEvent(TURN_OFF_JEI).withHoverEvent(HOVER_OFF));
        return Component.literal("[NEI Rewrite] ").withStyle(ChatFormatting.GOLD)
                .append(Lang.of("nei.release.jei_message").withStyle(ChatFormatting.WHITE))
                .append(off);
    }

    private static MutableComponent message() {
        final MutableComponent github = Component.literal("GitHub").withStyle(style -> style.withColor(ChatFormatting.AQUA)
                .withUnderlined(true).withClickEvent(OPEN_ISSUES).withHoverEvent(HOVER_ISSUES));
        final MutableComponent off = Lang.of("nei.release.turn_off").withStyle(style -> style
                .withColor(ChatFormatting.GRAY).withClickEvent(TURN_OFF).withHoverEvent(HOVER_OFF));
        return Component.literal("[NEI Rewrite] ").withStyle(ChatFormatting.GOLD)
                .append(Lang.of("nei.release.message", github).withStyle(ChatFormatting.WHITE))
                .append(off);
    }

    /** Settings > Inventory > Report Issues: opens the issue tracker in the browser. */
    public static void openIssues() {
        net.minecraft.Util.getPlatform().openUri(ISSUES);
    }

    /** The client commands {@code /nei_notice off} and {@code /nei_notice jei_off} behind the "Turn off this message" links. */
    public static <S> LiteralArgumentBuilder<S> command() {
        return LiteralArgumentBuilder.<S>literal("nei_notice")
                .then(LiteralArgumentBuilder.<S>literal("off").executes(ctx -> turnOff(NEIConfig.RELEASE_NOTICE, "nei.release.off")))
                .then(LiteralArgumentBuilder.<S>literal("jei_off").executes(ctx -> turnOff(NEIConfig.JEI_NOTICE, "nei.release.jei_off")));
    }

    private static int turnOff(codechicken.nei.Cfg.BooleanValue option, String key) {
        option.set(false);
        NEIConfig.changed();
        final var player = Minecraft.getInstance().player;
        if (player != null) {
            player.sendSystemMessage(Component.literal("[NEI Rewrite] ").withStyle(ChatFormatting.GOLD).append(
                    Lang.of(key).withStyle(ChatFormatting.GRAY)));
        }
        return 1;
    }

    private static final ClickEvent OPEN_ISSUES = new ClickEvent(ClickEvent.Action.OPEN_URL, ISSUES);
    private static final HoverEvent HOVER_ISSUES = new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(ISSUES));
    private static final ClickEvent TURN_OFF = new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/nei_notice off");
    private static final ClickEvent TURN_OFF_JEI = new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/nei_notice jei_off");
    private static final HoverEvent HOVER_OFF = new HoverEvent(HoverEvent.Action.SHOW_TEXT, Lang.of("nei.release.hover_off"));
}
