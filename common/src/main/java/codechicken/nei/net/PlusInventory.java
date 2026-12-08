package codechicken.nei.net;

import codechicken.nei.item.Stacks;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import codechicken.nei.NotEnoughItems;
import codechicken.nei.SafeFile;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

/**
 * NEI's extended creative inventory ("creative+"): 54 extra slots that belong to the player, not to the world's
 * inventory, kept on the server and opened as a 6 row chest named "Extended Creative". Because it is a vanilla chest
 * menu, a client without the mod can even open it; the client half only adds the buttons and the item list.
 *
 * Saved as {@code <world>/nei/creative_plus_<uuid>.json} after every change (NEI saves with the player data). The
 * background writer of {@link SafeFile} merges the changes of half a second (a row cycle changes 90 slots) and
 * replaces the file in one step, so a crash can't empty it. {@link #onServerStopped} writes what is still queued.
 * shortcut: a small file written after each change instead of hooking the player save.
 */
public final class PlusInventory {

    public static final String TITLE = "Extended Creative"; // NEI's inventory name; the client finds its screen by it
    private static final int SIZE = 54;
    private static final Map<UUID, SimpleContainer> STORES = new HashMap<>();

    private PlusInventory() {}

    /** The chest menu, a class of its own so the packets can tell it from any other open menu. */
    private static final class Menu extends ChestMenu {

        Menu(int id, Inventory inventory, Container store) {
            super(MenuType.GENERIC_9x6, id, inventory, store, 6);
        }
    }

    /** A container that tells when it changed (SimpleContainer's own listener list is not there in 26.2). */
    private static final class Store extends SimpleContainer {

        Runnable onChange = () -> {};

        Store() {
            super(SIZE);
        }

        @Override
        public void setChanged() {
            super.setChanged();
            onChange.run();
        }
    }

    public static void onServerStopped() {
        SafeFile.flush();
        STORES.clear(); // the next world may be a different one for the same player
    }

    static void open(ServerPlayer player) {
        if (!player.isCreative()) return;
        final Container store = store(player);
        player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new Menu(id, inventory, store), Component.literal(TITLE)));
    }

    static void setSlot(ServerPlayer player, int slot, ItemStack stack) {
        if (!player.isCreative() || !(player.containerMenu instanceof Menu) || slot < 0 || slot >= SIZE) return;
        store(player).setItem(slot, stack.isEmpty() ? ItemStack.EMPTY : Stacks.withCount(stack, Math.min(stack.getCount(), stack.getMaxStackSize())));
    }

    static void cycle(ServerPlayer player, int steps) {
        if (!player.isCreative()) return;
        final SimpleContainer store = store(player);
        final Inventory inventory = player.getInventory();
        final List<ItemStack> extra = new ArrayList<>();
        final List<ItemStack> own = new ArrayList<>();
        for (int i = 0; i < SIZE; i++) extra.add(store.getItem(i));
        for (int i = 0; i < 36; i++) own.add(inventory.getItem(i));
        PlusRows.cycle(extra, own, steps);
        for (int i = 0; i < 36; i++) inventory.setItem(i, own.get(i));
        for (int i = 0; i < SIZE; i++) store.setItem(i, extra.get(i));
    }

    private static SimpleContainer store(ServerPlayer player) {
        return STORES.computeIfAbsent(player.getUUID(), id -> load(player.level().getServer(), id));
    }

    private static Path file(MinecraftServer server, UUID id) {
        return server.getWorldPath(LevelResource.ROOT).resolve("nei").resolve("creative_plus_" + id + ".json");
    }

    private static SimpleContainer load(MinecraftServer server, UUID id) {
        final Store store = new Store();
        final Path file = file(server, id);
        if (SafeFile.exists(file)) {
            try {
                // a slot whose item is gone (a removed mod) stays empty; keep a copy, since the next save drops it
                if (read(server, String.join("\n", SafeFile.readLines(file)), store) > 0) SafeFile.backupUnreadable(file);
            } catch (Exception e) {
                NotEnoughItems.LOGGER.warn("Could not read the extended creative inventory {}: {}", file, e.toString());
                // keep the unreadable file (the next save replaces it) and fall back to the last good one
                SafeFile.backupUnreadable(file);
                final List<String> old = SafeFile.readBackup(file);
                if (old != null) {
                    try {
                        read(server, String.join("\n", old), store);
                        NotEnoughItems.LOGGER.warn("Read the extended creative inventory from {}", SafeFile.backupOf(file));
                    } catch (Exception e2) {
                        NotEnoughItems.LOGGER.warn("Could not read {} either: {}", SafeFile.backupOf(file), e2.toString());
                    }
                }
            }
        }
        store.onChange = () -> save(server, id, store);
        return store;
    }

    /** Fills the store from the file's JSON and returns how many slots couldn't be read; throws when the text doesn't parse. */
    private static int read(MinecraftServer server, String text, SimpleContainer store) throws Exception {
        int bad = 0;
        for (int i = 0; i < SIZE; i++) store.setItem(i, ItemStack.EMPTY);
        final JsonArray array = JsonParser.parseString(text).getAsJsonArray();
        for (int i = 0; i < Math.min(SIZE, array.size()); i++) {
            final String snbt = array.get(i).getAsString();
            try {
                final ItemStack stack = snbt.isEmpty() ? ItemStack.EMPTY : ItemStack.of(TagParser.parseTag(snbt));
                if (stack.isEmpty() && !snbt.isEmpty()) bad++; // an item that isn't registered any more
                store.setItem(i, stack);
            } catch (CommandSyntaxException | RuntimeException e) {
                bad++;
            }
        }
        return bad;
    }

    /** Each slot is saved as the stack's NBT text (1.20.1 has no item codec); an empty slot is an empty string. */
    private static void save(MinecraftServer server, UUID id, Container store) {
        final Path file = file(server, id);
        try {
            final JsonArray array = new JsonArray();
            for (int i = 0; i < SIZE; i++) {
                final ItemStack stack = store.getItem(i);
                array.add(stack.isEmpty() ? "" : stack.save(new CompoundTag()).toString());
            }
            SafeFile.writeLater(file, List.of(new Gson().toJson(array)));
        } catch (RuntimeException e) {
            NotEnoughItems.LOGGER.warn("Could not save the extended creative inventory {}: {}", file, e.toString());
        }
    }
}
