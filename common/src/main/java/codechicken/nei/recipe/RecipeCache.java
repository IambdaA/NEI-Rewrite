package codechicken.nei.recipe;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import codechicken.nei.NEIConfig;
import codechicken.nei.NotEnoughItems;
import net.minecraft.client.Minecraft;

import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;

/**
 * PROTOTYPE (branch recipe-cache, option {@code recipeCache}, off by default): a disk copy of the recipes NEI read from
 * JEI, so a later join can search and look up recipes while JEI is still loading.
 *
 * The file holds the finished {@link RecipeView}s of the JEI source (title, station, slots with their stacks, info,
 * crafting kind, stations) without their drawing, which is a live JEI object. On a join with a file whose key matches,
 * the views are handed to {@link RecipeSources#setPreliminary} as a stand-in source: lookups and searches answer from them
 * (the recipe window draws them with NEI's own grid). When JEI's live read arrives it replaces the stand-in and the index
 * is rebuilt from the live recipes, so what stays in the game is what is built without the cache. After every live read
 * the file is written again. Stacks are stored through the game's own item codec (NBT on 1.20.1, data components since 1.21).
 */
public final class RecipeCache {

    private RecipeCache() {}

    private static final int MAGIC = 0x4E454952;
    private static final int FORMAT = 4;

    /** What the key and the file name need from the game, read on the client thread. */
    private record Ctx(Path gameDir, String identity, Path worldPacks, Path serverConfig, String lang, List<?> recipes, RegistryAccess access) {}

    private static volatile Object startedFor;
    private static volatile CompletableFuture<Held> held = new CompletableFuture<>();
    private static final java.util.concurrent.ExecutorService IO = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "NEI recipe cache");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });

    /** The key of this world's file: where it lives and what it must match. */
    private record Held(Path file, String key, RegistryAccess access, Ctx ctx, java.util.Map<String, String> settings,
            java.util.Set<String> volatileFiles, java.util.Set<String> suspects) {}

    public static boolean enabled() {
        return NEIConfig.RECIPE_CACHE.getAsBoolean();
    }

    /** Client thread, every tick in a world (from {@link RecipeIndex#prewarm}): starts the read of this join's file once. */
    static void tick() {
        final var mc = Minecraft.getInstance();
        final var level = mc.level;
        if (level == null || startedFor == level || !enabled()) return;
        startedFor = level;
        final CompletableFuture<Held> future = new CompletableFuture<>();
        held = future;
        final String identity = mc.getSingleplayerServer() != null
                ? "sp:" + mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize()
                : mc.getCurrentServer() != null ? "mp:" + mc.getCurrentServer().ip : "other";
        final Path packs = mc.getSingleplayerServer() != null
                ? mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.DATAPACK_DIR) : null;
        // only references are taken here; the recipe ids are read on the cache thread
        final Path serverConfig = mc.getSingleplayerServer() != null
                ? mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("serverconfig") : null;
        final Ctx ctx = new Ctx(mc.gameDirectory.toPath(), identity, packs, serverConfig, mc.options.languageCode, ClientRecipes.all(), level.registryAccess());
        IO.execute(() -> load(ctx, future));
    }

    private static void load(Ctx ctx, CompletableFuture<Held> future) {
        final long start = System.currentTimeMillis();
        try {
            final String key = key(ctx);
            final java.util.Map<String, String> settings = settings(ctx);
            final Path file = ctx.gameDir().resolve("cache").resolve("nei").resolve("recipes-" + hex(sha(ctx.identity())).substring(0, 16) + ".bin");
            final Held held = new Held(file, key, ctx.access(), ctx, settings, new java.util.TreeSet<>(), new java.util.TreeSet<>());
            future.complete(held);
            if (!Files.isRegularFile(file)) {
                NotEnoughItems.LOGGER.info("NEI recipe cache: no file yet for this world ({} ms for the key and {} settings files)", System.currentTimeMillis() - start, settings.size());
                return;
            }
            final List<RecipeView> views = read(file, held);
            if (views == null) return;
            NotEnoughItems.LOGGER.info("NEI recipe cache: read {} recipes from {} ({} KB) in {} ms", views.size(), file.getFileName(),
                    Files.size(file) / 1024, System.currentTimeMillis() - start);
            RecipeSources.setPreliminary(views);
        } catch (Throwable e) {
            future.complete(null);
            NotEnoughItems.LOGGER.warn("NEI recipe cache: could not read it, JEI's recipes load as usual: {}", e.toString());
        }
    }

    /** After JEI's live read: the views it made go to disk (on the cache thread, so the index thread goes on). */
    public static void writeLater(List<RecipeView> views) {
        if (!enabled()) return;
        final CompletableFuture<Held> future = held;
        IO.execute(() -> {
            try {
                final Held h = future.getNow(null);
                if (h == null) return;
                final long start = System.currentTimeMillis();
                Files.createDirectories(h.file().getParent());
                final Path tmp = h.file().resolveSibling(h.file().getFileName() + ".tmp");
                // settings files the game itself rewrote during this session are not a sign of a changed pack
                final java.util.Map<String, String> after = settings(h.ctx());
                for (var e : h.settings().entrySet()) if (!e.getValue().equals(after.get(e.getKey()))) h.volatileFiles().add(e.getKey());
                write(tmp, h, after, views);
                try {
                    Files.move(tmp, h.file(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                    Files.move(tmp, h.file(), StandardCopyOption.REPLACE_EXISTING);
                }
                NotEnoughItems.LOGGER.info("NEI recipe cache: wrote {} recipes to {} ({} KB) in {} ms", views.size(), h.file().getFileName(),
                        Files.size(h.file()) / 1024, System.currentTimeMillis() - start);
            } catch (Throwable e) {
                NotEnoughItems.LOGGER.warn("NEI recipe cache: could not write it: {}", e.toString());
            }
        });
    }

    // ---- the key: anything that can change which recipes there are ----

    private static String key(Ctx ctx) throws Exception {
        final List<String> parts = new ArrayList<>();
        parts.add(part("format" + FORMAT, ctx.identity(), ctx.lang()));
        final Path dir = ctx.gameDir();
        parts.add(fingerprint(dir.resolve("mods"), true));      // every mod jar: name and size (NEI's own jar, and the JEI host in it, included)
        parts.add(scripts(dir.resolve("kubejs")));              // KubeJS scripts and data packs, by content
        parts.add(ctx.worldPacks() == null ? "-" : fingerprint(ctx.worldPacks(), false));
        // the server's recipe set, coarsely: which namespaces have which recipe types, and how many recipes in thousands.
        // (Ids themselves are not used: some mods make ids that differ from launch to launch.)
        final java.util.TreeSet<String> kinds = new java.util.TreeSet<>();
        for (Object entry : ctx.recipes()) {
            final RecipeHolder<?> holder = (RecipeHolder<?>) entry;
            kinds.add(holder.id().identifier().getNamespace() + "|" + net.minecraft.core.registries.BuiltInRegistries.RECIPE_TYPE.getKey(holder.value().getType()));
        }
        final List<String> all = new ArrayList<>(kinds);
        all.add(0, "recipes" + ctx.recipes().size() / 1000);
        parts.add(part(all.toArray(new String[0])));
        return String.join(":", parts);
    }

    private static String part(String... lines) throws Exception {
        final MessageDigest md = MessageDigest.getInstance("SHA-256");
        for (String l : lines) upd(md, l);
        return hex(md.digest()).substring(0, 10);
    }

    /**
     * Every settings file that can change recipes (the mods' config folder, defaultconfigs, and the world's serverconfig)
     * with a short hash of its content; NEI's and JEI's own files left out. Some mods rewrite a file at every launch (ATM9 E:
     * three of 1,100), so {@link #read} treats a file that changed twice in a row as one of those.
     */
    private static java.util.Map<String, String> settings(Ctx ctx) throws Exception {
        final java.util.Map<String, String> out = new java.util.TreeMap<>();
        final Path[] roots = { ctx.gameDir().resolve("config"), ctx.gameDir().resolve("defaultconfigs"), ctx.serverConfig() };
        final String[] names = { "config", "defaultconfigs", "serverconfig" };
        final MessageDigest md = MessageDigest.getInstance("SHA-1");
        for (int i = 0; i < roots.length; i++) {
            final Path root = roots[i];
            if (root == null || !Files.isDirectory(root)) continue;
            final List<Path> files;
            try (Stream<Path> walk = Files.walk(root, 8)) {
                files = walk.filter(Files::isRegularFile).toList();
            }
            for (Path p : files) {
                final String rel = root.relativize(p).toString().replace('\\', '/');
                final String lower = rel.toLowerCase(java.util.Locale.ROOT);
                if (lower.startsWith("notenoughitems") || lower.startsWith("jei")) continue;
                try {
                    final String hash = Files.size(p) > (4 << 20) ? "big" + Files.size(p) : hex(md.digest(Files.readAllBytes(p))).substring(0, 12);
                    out.put(names[i] + "/" + rel, hash);
                } catch (IOException e) {
                    out.put(names[i] + "/" + rel, "?");
                }
            }
        }
        return out;
    }

    private static Path settingsPath(Ctx ctx, String name) {
        final int slash = name.indexOf('/');
        if (slash < 0) return null;
        final String rest = name.substring(slash + 1);
        return switch (name.substring(0, slash)) {
            case "config" -> ctx.gameDir().resolve("config").resolve(rest);
            case "defaultconfigs" -> ctx.gameDir().resolve("defaultconfigs").resolve(rest);
            case "serverconfig" -> ctx.serverConfig() == null ? null : ctx.serverConfig().resolve(rest);
            default -> null;
        };
    }

    private static void writeSet(DataOutputStream out, java.util.Map<String, String> map) throws IOException {
        out.writeInt(map.size());
        for (var e : map.entrySet()) {
            writeString(out, e.getKey());
            writeString(out, e.getValue());
        }
    }

    private static void writeNames(DataOutputStream out, java.util.Set<String> names) throws IOException {
        out.writeInt(names.size());
        for (String n : names) writeString(out, n);
    }

    /** The recipe-defining files of KubeJS (scripts and data), by path and content. */
    private static String scripts(Path root) throws Exception {
        if (!Files.isDirectory(root)) return "-";
        final List<String> lines = new ArrayList<>();
        for (String sub : new String[] { "server_scripts", "startup_scripts", "data" }) {
            final Path base = root.resolve(sub);
            if (!Files.isDirectory(base)) continue;
            try (Stream<Path> walk = Files.walk(base, 12)) {
                for (Path p : (Iterable<Path>) walk.filter(Files::isRegularFile)::iterator) {
                    lines.add(root.relativize(p).toString().replace('\\', '/') + "|" + hex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p))));
                }
            }
        }
        java.util.Collections.sort(lines);
        lines.add(0, "kubejs:" + lines.size());
        return part(lines.toArray(new String[0]));
    }

    private static String fingerprint(Path root, boolean namesOnly) throws Exception {
        if (!Files.isDirectory(root)) return "-";
        final List<String> lines = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root, 8)) {
            walk.filter(Files::isRegularFile).forEach(p -> {
                final String name = root.relativize(p).toString().replace('\\', '/');
                final String lower = name.toLowerCase(java.util.Locale.ROOT);
                if (namesOnly && root.getFileName().toString().equals("mods") && !lower.endsWith(".jar")) return;
                if (lower.startsWith("notenoughitems") || lower.startsWith("jei")) return;
                try {
                    // a jar is told by name and size (a launcher may copy or touch it); scripts and settings also by modified time
                    if (root.getFileName().toString().equals("mods")) lines.add(name + "|" + Files.size(p)); // a jar: name and size
                    else lines.add(name); // other folders: the set of files only
                } catch (IOException e) {
                    lines.add(name + "|?");
                }
            });
        }
        java.util.Collections.sort(lines);
        lines.add(0, root.getFileName() + ":" + lines.size());
        return part(lines.toArray(new String[0]));
    }

    private static void upd(MessageDigest md, String s) {
        md.update(s.getBytes(StandardCharsets.UTF_8));
        md.update((byte) 0);
    }

    private static byte[] sha(String s) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String hex(byte[] b) {
        final StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    // ---- the file ----

    private static final class Table<T> {
        final Map<Object, Integer> ids;
        final List<T> items = new ArrayList<>();

        Table(boolean identity) {
            ids = identity ? new IdentityHashMap<>() : new HashMap<>();
        }

        int id(Object key, T value) {
            final Integer had = ids.get(key);
            if (had != null) return had;
            ids.put(key, items.size());
            items.add(value);
            return items.size() - 1;
        }
    }

    static void write(Path file, Held h, java.util.Map<String, String> settings, List<RecipeView> views) throws IOException {
        final RegistryAccess access = h.access();
        // a page JEI draws that has no item slot is nothing without its drawing, which the file does not hold
        views = views.stream().filter(v -> !(v.drawn() != null && v.slots().isEmpty())).toList();
        final Table<String> strings = new Table<>(false);
        final Table<ItemStack> stacks = new Table<>(true);
        final Table<List<ItemStack>> lists = new Table<>(true);
        final ItemStack EMPTY = ItemStack.EMPTY;
        // views reference tables by index, so the tables are collected first, in the order the views use them
        final java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream(1 << 24);
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeInt(views.size());
            for (RecipeView v : views) {
                out.writeInt(strings.id(v.title(), v.title()));
                final ItemStack station = v.station() == null ? EMPTY : v.station();
                out.writeInt(stacks.id(station, station));
                out.writeInt(strings.id(v.info(), v.info()));
                out.writeByte(v.crafting().ordinal());
                out.writeInt(lists.id(v.stations(), v.stations()));
                out.writeShort(v.slots().size());
                for (RecipeView.SlotView s : v.slots()) {
                    out.writeShort(s.gx());
                    out.writeShort(s.gy());
                    out.writeInt(lists.id(s.options(), s.options()));
                    final boolean rated = s.chance() != 1f;
                    final boolean left = !s.remainder().isEmpty();
                    out.writeByte((s.output() ? 1 : 0) | (s.indexed() ? 2 : 0) | (s.chanced() ? 4 : 0) | (rated ? 8 : 0)
                            | (s.consumed() ? 0 : 16) | (left ? 32 : 0));
                    if (rated) out.writeFloat(s.chance());
                    if (left) out.writeInt(stacks.id(s.remainder(), s.remainder()));
                }
                out.writeShort(v.unseen().size());
                for (RecipeView.SlotView s : v.unseen()) {
                    out.writeInt(lists.id(s.options(), s.options()));
                    out.writeBoolean(s.output());
                }
            }
        }
        for (List<ItemStack> l : new ArrayList<>(lists.items)) for (ItemStack s : l) stacks.id(s, s);
        try (DataOutputStream out = new DataOutputStream(new java.util.zip.DeflaterOutputStream(new BufferedOutputStream(Files.newOutputStream(file), 1 << 16),
                new java.util.zip.Deflater(3), 1 << 16))) {
            out.writeInt(MAGIC);
            out.writeInt(FORMAT);
            out.writeUTF(h.key());
            writeSet(out, settings);
            writeNames(out, h.volatileFiles());
            writeNames(out, h.suspects());
            out.writeInt(strings.items.size());
            for (String s : strings.items) writeString(out, s);
            out.writeInt(stacks.items.size());
            final var ops = access.createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE);
            for (ItemStack s : stacks.items) {
                out.writeInt(s.getCount());
                final net.minecraft.nbt.Tag tag = ItemStack.OPTIONAL_CODEC.encodeStart(ops, s.copyWithCount(1)).result().orElse(new CompoundTag());
                NbtIo.write(tag instanceof CompoundTag compound ? compound : new CompoundTag(), out);
            }
            out.writeInt(lists.items.size());
            for (List<ItemStack> l : lists.items) {
                out.writeInt(l.size());
                for (ItemStack s : l) out.writeInt(stacks.ids.get(s));
            }
            body.writeTo(out);
        }
    }

    private static void writeString(DataOutputStream out, String s) throws IOException {
        final byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.writeInt(b.length);
        out.write(b);
    }

    private static String readString(DataInputStream in) throws IOException {
        final byte[] b = new byte[in.readInt()];
        in.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }

    /**
     * The views of the file, or null if it is not for this key, a settings file changed, or it is damaged. Fills in
     * {@code h}'s volatile and suspect files for the next write.
     */
    static List<RecipeView> read(Path file, Held h) throws IOException {
        final RegistryAccess access = h.access();
        try (DataInputStream in = new DataInputStream(new java.util.zip.InflaterInputStream(new BufferedInputStream(Files.newInputStream(file), 1 << 16), new java.util.zip.Inflater(), 1 << 16))) {
            if (in.readInt() != MAGIC || in.readInt() != FORMAT) return null;
            final String stored = in.readUTF();
            final java.util.Map<String, String> storedSettings = new java.util.TreeMap<>();
            for (int n = in.readInt(); n > 0; n--) storedSettings.put(readString(in), readString(in));
            final java.util.Set<String> storedVolatile = new java.util.TreeSet<>();
            for (int n = in.readInt(); n > 0; n--) storedVolatile.add(readString(in));
            final java.util.Set<String> storedSuspects = new java.util.TreeSet<>();
            for (int n = in.readInt(); n > 0; n--) storedSuspects.add(readString(in));
            h.volatileFiles().addAll(storedVolatile);
            if (!stored.equals(h.key())) {
                NotEnoughItems.LOGGER.info("NEI recipe cache: the file is from other mods, scripts or recipes (parts: format/mods/kubejs/datapacks/recipe kinds; file {}, now {}); JEI's recipes load as usual and it is written again", stored, h.key());
                return null;
            }
            // settings files: a file that differs now and also differed at the previous join is one the game rewrites itself
            final java.util.Set<String> differ = new java.util.TreeSet<>();
            for (var e : h.settings().entrySet()) if (!e.getValue().equals(storedSettings.get(e.getKey()))) differ.add(e.getKey());
            for (String n : storedSettings.keySet()) if (!h.settings().containsKey(n)) differ.add(n);
            final java.util.Set<String> fresh = new java.util.TreeSet<>(differ);
            fresh.removeAll(storedVolatile);
            // a file written since this game started was rewritten by a mod of this session (ATM9 E: three at start-up), not
            // changed by the pack or the player, who change files before the launch
            final long started = java.lang.management.ManagementFactory.getRuntimeMXBean().getStartTime() - 2000;
            fresh.removeIf(n -> {
                final Path p = settingsPath(h.ctx(), n);
                try {
                    return p != null && Files.isRegularFile(p) && Files.getLastModifiedTime(p).toMillis() >= started;
                } catch (IOException e) {
                    return false;
                }
            });
            if (!fresh.isEmpty()) {
                for (String n : fresh) if (storedSuspects.contains(n)) h.volatileFiles().add(n);
                h.suspects().addAll(fresh);
                NotEnoughItems.LOGGER.info("NEI recipe cache: {} settings files changed since the file was written (first: {}); JEI's recipes load as usual and it is written again", fresh.size(), fresh.stream().limit(3).toList());
                return null;
            }
            final String[] strings = new String[in.readInt()];
            for (int i = 0; i < strings.length; i++) strings[i] = readString(in);
            final ItemStack[] stacks = new ItemStack[in.readInt()];
            final var ops = access.createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE);
            for (int i = 0; i < stacks.length; i++) {
                final int count = in.readInt();
                final ItemStack s = ItemStack.OPTIONAL_CODEC.parse(ops, NbtIo.read(in)).result().orElse(ItemStack.EMPTY);
                if (!s.isEmpty()) s.setCount(count);
                stacks[i] = s;
            }
            final List<ItemStack>[] lists = newLists(in.readInt());
            for (int i = 0; i < lists.length; i++) {
                final ItemStack[] l = new ItemStack[in.readInt()];
                for (int j = 0; j < l.length; j++) {
                    final int id = in.readInt();
                    l[j] = id < 0 ? ItemStack.EMPTY : stacks[id];
                }
                lists[i] = List.of(l);
            }
            final int n = in.readInt();
            final List<RecipeView> views = new ArrayList<>(n);
            final RecipeView.Crafting[] crafting = RecipeView.Crafting.values();
            for (int i = 0; i < n; i++) {
                final String title = strings[in.readInt()];
                final ItemStack station = stacks[in.readInt()];
                final String info = strings[in.readInt()];
                final RecipeView.Crafting kind = crafting[in.readByte()];
                final List<ItemStack> stations = lists[in.readInt()];
                final int slotCount = in.readShort();
                final List<RecipeView.SlotView> slots = new ArrayList<>(slotCount);
                for (int j = 0; j < slotCount; j++) {
                    final int gx = in.readShort();
                    final int gy = in.readShort();
                    final List<ItemStack> options = lists[in.readInt()];
                    final int f = in.readByte();
                    final float chance = (f & 8) != 0 ? in.readFloat() : 1f;
                    final ItemStack remainder = (f & 32) != 0 ? stacks[in.readInt()] : ItemStack.EMPTY;
                    slots.add(new RecipeView.SlotView(gx, gy, options, (f & 1) != 0, (f & 2) != 0, chance, (f & 16) == 0, remainder));
                }
                final int unseenCount = in.readShort();
                final List<RecipeView.SlotView> unseen = new ArrayList<>(unseenCount);
                for (int j = 0; j < unseenCount; j++) unseen.add(RecipeView.SlotView.unseen(lists[in.readInt()], in.readBoolean()));
                views.add(new RecipeView(title, station, List.copyOf(slots), info, kind, null, stations, List.copyOf(unseen)));
            }
            return views;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<ItemStack>[] newLists(int n) {
        return new List[n];
    }
}
