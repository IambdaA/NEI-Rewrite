package codechicken.nei.smoketest;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;

/**
 * More of what a mod does with {@code codechicken.nei.api.API}: the calls about panels, tabs, bookmark groups, chains, the
 * crafting tree, chat links and dumps. {@link ApiProbe} sends every {@code api} command and probe here that it does not know.
 */
final class ModCallProbe {

    private ModCallProbe() {}

    /** What a script switched on, by name, so that switching it on again replaces it. */
    private static final TreeMap<String, Runnable> ON = new TreeMap<>();
    private static final TreeMap<String, Integer> ACTIONS = new TreeMap<>();
    private static String pulled = "none";
    private static String staged = "none";
    private static String plan = "none";
    private static String answer = "none";
    private static String treeEvents = "";
    private static final List<String> ITEM_ACTIONS = new java.util.ArrayList<>();
    private static final java.util.Set<String> EFFECTS = new java.util.TreeSet<>();

    private static void set(String name, Object remover) {
        final Runnable old = ON.remove(name);
        if (old != null) old.run();
        if (remover != null) ON.put(name, (Runnable) remover);
    }

    private static Object call(String method, Class<?>[] types, Object... args) throws Exception {
        try {
            return ApiProbe.call(method, types, args);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof Exception x ? x : e;
        }
    }

    private static Object get(String method) throws Exception {
        return call(method, new Class<?>[0]);
    }

    private static Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName("codechicken.nei.api." + name);
    }

    private static List<String> ids(String text) {
        return text.equals("-") ? List.of() : Arrays.asList(text.split(","));
    }

    /** {@code <id> <n> <id> <n> ...} from the words after the first. */
    private static List<ItemStack> stacks(String[] a) throws Exception {
        final List<ItemStack> out = new ArrayList<>();
        for (int i = 1; i + 1 < a.length; i += 2) {
            final ItemStack stack = ApiProbe.listed(a[i]).copy();
            stack.setCount(Integer.parseInt(a[i + 1]));
            out.add(stack);
        }
        return out;
    }

    /** The first bookmark group of the open page that is a crafting chain. */
    private static Object chainGroup() throws Exception {
        for (Object group : (List<?>) get("getBookmarkGroups")) {
            if (!(Boolean) ApiProbe.of(group, "craftingChain")) continue;
            return type("BookmarkGroupId").getConstructors()[0].newInstance(ApiProbe.of(group, "page"), ApiProbe.of(group, "id"));
        }
        throw new IllegalStateException("no crafting chain group");
    }

    private static String amounts(Object list) throws Exception {
        final StringJoiner out = new StringJoiner(" ");
        for (Object amount : (List<?>) list) out.add(ApiProbe.idOf((ItemStack) ApiProbe.of(amount, "stack")) + "=" + ApiProbe.of(amount, "amount"));
        return "[" + out + "]";
    }

    private static Screen open() {
        return net.minecraft.client.Minecraft.getInstance().gui.screen();
    }

    private static void show(Screen screen) {
        net.minecraft.client.Minecraft.getInstance().gui.setScreen(screen);
    }

    private static String group(Object optional) throws Exception {
        final Optional<?> id = (Optional<?>) optional;
        return id.isEmpty() ? "none" : ApiProbe.of(id.get(), "page") + "/" + ApiProbe.of(id.get(), "id");
    }

    static Object command(String line) throws Exception {
        final String[] a = line.trim().split(" ");
        final boolean off = a.length > 1 && a[1].equals("off");
        switch (a[0]) {
            case "nozoom" -> { // nozoom on|off: API.suppressItemZoom on every screen
                final Predicate<Screen> always = s -> true;
                set("nozoom", off ? null : call("suppressItemZoom", new Class<?>[] {Predicate.class}, always));
                return line;
            }
            case "available" -> { // available <id> <n> ... | off: items a mod holds for the player (API.addAvailableItems)
                final List<ItemStack> held = off ? List.of() : stacks(a);
                final Supplier<List<ItemStack>> items = () -> held;
                set("available", off ? null : call("addAvailableItems", new Class<?>[] {Supplier.class}, items));
                return line;
            }
            case "jeigone" -> { // jeigone: what JEI does when the world closes, with the screen still open (the next world starts it again)
                final Class<?> plugin = Class.forName("codechicken.nei.jei.NEIJeiPlugin");
                plugin.getMethod("onRuntimeUnavailable").invoke(plugin.getConstructor().newInstance());
                Class.forName("mezz.jei.common.Internal").getMethod("onRuntimeStopped").invoke(null);
                return line;
            }
            case "mostperpage" -> { // mostperpage <tab id> <n>: API.setMaxRecipesPerPage
                call("setMaxRecipesPerPage", new Class<?>[] {String.class, int.class}, a[1], Integer.parseInt(a[2]));
                return line;
            }
            case "tabs" -> { // tabs <first ids, comma separated, or -> <hidden ids or ->: API.setRecipeTabs
                call("setRecipeTabs", new Class<?>[] {List.class, java.util.Collection.class}, ids(a[1]), ids(a[2]));
                return line;
            }
            case "matches" -> { // matches <id>: whether API.searchFilter accepts it, for api:answer
                answer = String.valueOf(((Predicate<?>) get("searchFilter")).test(cast(ApiProbe.listed(a[1]))));
                return line;
            }
            case "fluidid" -> { // fluidid <id>: API.fluidId of a listed entry, for api:answer
                answer = String.valueOf(((Optional<?>) call("fluidId", new Class<?>[] {ItemStack.class}, ApiProbe.listed(a[1]))).map(Object::toString).orElse("none"));
                return line;
            }
            case "pullkey" -> { // pullkey take|pass|off: a mod's handler for the pull key over a group (API.addPullKey)
                pulled = "none";
                final Class<?> type = type("PullKey");
                final boolean take = a[1].equals("take");
                final Object handler = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (p, m, args) -> {
                    if (!m.getName().equals("onPull")) return ApiProbe.defaultOf(p, m, args);
                    pulled = ApiProbe.of(args[1], "page") + "/" + ApiProbe.of(args[1], "id") + " " + args[2];
                    return take;
                });
                set("pullkey", off ? null : call("addPullKey", new Class<?>[] {type}, handler));
                return line;
            }
            case "groupkeys" -> { // groupkeys on|off: a mod's line in the Alt help of a bookmark group (API.addGroupHotkeys)
                final Object hotkey = type("Hotkey").getConstructors()[0].newInstance("P", "Group probe");
                final Function<Object, List<?>> lines = g -> List.of(hotkey);
                set("groupkeys", off ? null : call("addGroupHotkeys", new Class<?>[] {Function.class}, lines));
                return line;
            }
            case "solve" -> { // solve [<id> <n> ...]: API.solveChain of the page's chain with that stock, for api:plan
                final Optional<?> solved = (Optional<?>) call("solveChain", new Class<?>[] {type("BookmarkGroupId"), List.class}, chainGroup(), stacks(a));
                if (solved.isEmpty()) {
                    plan = "none";
                } else {
                    final Object p = solved.get();
                    long runs = 0;
                    for (Object step : (List<?>) ApiProbe.of(p, "steps")) runs += (Long) ApiProbe.of(step, "runs");
                    plan = "runs=" + runs + " missing=" + amounts(ApiProbe.of(p, "missing")) + " used=" + amounts(ApiProbe.of(p, "usedStock"))
                            + " outputs=" + amounts(ApiProbe.of(p, "outputs"));
                }
                return line + ": " + plan;
            }
            case "refreshtree" -> {
                answer = String.valueOf(get("refreshTree"));
                return line;
            }
            case "actions" -> { // actions on|off: counts what API.onPanelAction reports, for api:actions
                ACTIONS.clear();
                final Consumer<Object> count = x -> ACTIONS.merge(x.toString(), 1, Integer::sum);
                set("actions", off ? null : call("onPanelAction", new Class<?>[] {Consumer.class}, count));
                return line;
            }
            case "itemactions" -> { // itemactions on|off: what API.onItemAction reports, for api:itemactions
                ITEM_ACTIONS.clear();
                final Consumer<Object> note = action -> {
                    try {
                        final ItemStack stack = (ItemStack) ApiProbe.of(action, "stack");
                        ITEM_ACTIONS.add(ApiProbe.of(action, "type") + " "
                                + net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()) + " x" + stack.getCount());
                    } catch (Exception e) {
                        ITEM_ACTIONS.add(e.toString());
                    }
                };
                set("itemactions", off ? null : call("onItemAction", new Class<?>[] {Consumer.class}, note));
                return line;
            }
            case "effects" -> { // effects on|off: the bookmarks API.addBookmarkEffect is asked to draw over, for api:effects
                EFFECTS.clear();
                Object effect = null;
                final Class<?> kind = type("BookmarkEffect");
                if (!off) {
                    effect = java.lang.reflect.Proxy.newProxyInstance(kind.getClassLoader(), new Class<?>[] {kind}, (p, m, args) -> {
                        if (!m.getName().equals("draw")) return m.getName().equals("equals") ? p == args[0] : m.getName().equals("hashCode") ? 1 : "effect";
                        EFFECTS.add(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(((ItemStack) args[1]).getItem()).toString());
                        return null;
                    });
                }
                set("effects", off ? null : call("addBookmarkEffect", new Class<?>[] {kind}, effect));
                return line;
            }
            case "grid" -> { // grid on|off: a chest's first nine slots declared as a crafting grid (API.addCraftingGrid)
                final java.util.function.Function<Object, Object> grid = menu -> {
                    if (!(menu instanceof net.minecraft.world.inventory.ChestMenu)) return null;
                    try {
                        return type("CraftingGrid").getConstructor(int.class, int.class, int.class, int.class).newInstance(9, 0, 3, 3);
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException(e);
                    }
                };
                set("grid", off ? null : call("addCraftingGrid", new Class<?>[] {java.util.function.Function.class}, grid));
                return line;
            }
            case "treeevents" -> { // treeevents on|off: what API.onTreeChanged reports, for api:treeevents
                treeEvents = "";
                final Consumer<Optional<?>> note = id -> {
                    try {
                        treeEvents += (treeEvents.isEmpty() ? "" : " ") + (id.isEmpty() ? "closed" : "group");
                    } catch (RuntimeException e) {
                        treeEvents = e.toString();
                    }
                };
                set("treeevents", off ? null : call("onTreeChanged", new Class<?>[] {Consumer.class}, note));
                return line;
            }
            case "dump" -> { // dump on|off: a mod's dump on the Data Dumps page (API.addDataDump)
                final Supplier<List<String[]>> rows = () -> List.of(new String[] {"name", "value"}, new String[] {"a, b", "say \"x\""});
                set("dump", off ? null : call("addDataDump", new Class<?>[] {String.class, String.class, Supplier.class}, "Probe Dump", "A test dump", rows));
                return line;
            }
            case "rundump" -> { // rundump <label>: presses that row's button, then reads the file into api:answer, | between lines
                final String label = line.substring(line.indexOf(' ') + 1);
                answer = "no row";
                for (var e : ((java.util.Map<?, ?>) ApiProbe.field(null, Class.forName("codechicken.nei.NEIConfig"), "ACTIONS")).entrySet()) {
                    if (!label.equals(ApiProbe.of(e.getKey(), "labelKey"))) continue;
                    ((Runnable) e.getValue()).run();
                    final var file = java.nio.file.Path.of("dumps", label.toLowerCase(java.util.Locale.ROOT).replace(' ', '_') + ".csv");
                    answer = String.join("|", java.nio.file.Files.readAllLines(file));
                    java.nio.file.Files.delete(file);
                    break;
                }
                return line + ": " + answer;
            }
            case "staging" -> { // staging on|off: a chest handler of a mod that needs no free slot (needsInventoryRoom false)
                staged = "none";
                final Class<?> type = type("IBookmarkContainerHandler"), chest = net.minecraft.client.gui.screens.inventory.ContainerScreen.class;
                final var handlers = (java.util.Map<?, ?>) ApiProbe.field(null, Class.forName("codechicken.nei.client.ContainerPull"), "HANDLERS");
                final Class<?>[] types = {Class.class, type};
                final Object before = handlers.get(chest);
                final Object handler = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (p, m, args) -> {
                    if (m.getName().equals("needsInventoryRoom")) return false;
                    if (!m.getName().equals("pullBookmarkItemsFromContainer")) return ApiProbe.defaultOf(p, m, args);
                    final StringJoiner out = new StringJoiner(" ");
                    for (Object stack : (List<?>) args[1]) out.add(ApiProbe.idOf((ItemStack) stack) + "=" + ((ItemStack) stack).getCount());
                    staged = out.toString();
                    return null;
                });
                set("staging", null);
                if (off) return line;
                call("registerBookmarkContainerHandler", types, chest, handler);
                ON.put("staging", () -> {
                    try {
                        call("registerBookmarkContainerHandler", types, chest, before);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                });
                return line;
            }
            case "live" -> { // live on|off: the screen open now counts as live from here on (API.addLiveScreens)
                final Screen kept = open();
                final Supplier<List<Screen>> screens = () -> List.of(kept);
                set("live", off ? null : call("addLiveScreens", new Class<?>[] {Supplier.class}, screens));
                return line;
            }
            case "cover" -> { // cover: another screen over the open one, whose menu stays open on the server
                show(new Screen(net.minecraft.network.chat.Component.literal("cover")) {
                    @Override
                    public boolean isPauseScreen() {
                        return false;
                    }
                });
                return line;
            }
            case "autocraft" -> { // autocraft: what the autocraft key does with every bookmark of the page, whatever screen is open
                final Object grid = Class.forName("codechicken.nei.Bookmarks").getMethod("grid").invoke(null);
                final Method start = Class.forName("codechicken.nei.client.AutoCraft").getDeclaredMethod("start", List.class, boolean.class, String.class);
                start.setAccessible(true);
                return line + ": " + start.invoke(null, new ArrayList<>((List<?>) grid.getClass().getField("items").get(grid)), false, null);
            }
            case "opentree" -> { // opentree <result id> <ingredient id> <amount>: the crafting tree of a made-up recipe, in place of all bookmarks
                final Object grid = Class.forName("codechicken.nei.Bookmarks").getMethod("grid").invoke(null);
                ((List<?>) grid.getClass().getField("items").get(grid)).clear();
                final java.lang.reflect.Constructor<?> item = Class.forName("codechicken.nei.bookmark.BookmarkGrid$RecipeItem").getConstructor(String.class, int.class);
                final Object recipe = Class.forName("codechicken.nei.bookmark.BookmarkGrid$RecipeSpec").getConstructor(String.class, List.class, List.class)
                        .newInstance("nei_smoketest:tree", List.of(item.newInstance(a[1], 1)), List.of(item.newInstance(a[2], Integer.parseInt(a[3]))));
                final Object group = grid.getClass().getMethod("addGroup", List.class, boolean.class, boolean.class).invoke(grid, List.of(recipe), false, true);
                for (Method m : Class.forName("codechicken.nei.client.NEIClientEvents").getDeclaredMethods()) {
                    if (!m.getName().equals("openTree")) continue;
                    m.setAccessible(true);
                    m.invoke(null, open(), group);
                }
                return line;
            }
            case "sendlink" -> { // sendlink <payload>: API.sendChatLink, its answer for api:answer
                answer = String.valueOf(call("sendChatLink", new Class<?>[] {String.class}, a[1]));
                return line + ": " + answer;
            }
            default -> throw new IllegalArgumentException("unknown api call: " + line);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Object o) {
        return (T) o;
    }

    static Object probe(String what) throws Exception {
        switch (what) {
            case "covers" -> { // API.coversPoint where the script's mouse is
                return call("coversPoint", new Class<?>[] {double.class, double.class}, SmokeCore.scriptX, SmokeCore.scriptY);
            }
            case "keys" -> { // API.getHotkeys, as key: text|...
                final StringJoiner out = new StringJoiner("|");
                for (Object key : (List<?>) get("getHotkeys")) out.add(ApiProbe.of(key, "keys") + ": " + ApiProbe.of(key, "text"));
                return out.length() == 0 ? "none" : out.toString();
            }
            case "tabs" -> { // API.getRecipeTabs: every id
                final StringJoiner out = new StringJoiner(" ");
                for (Object tab : (List<?>) get("getRecipeTabs")) out.add(String.valueOf(ApiProbe.of(tab, "id")));
                return out.toString();
            }
            case "crafting" -> { // RecipeInfo.crafting of the first recipe in the window
                return ApiProbe.of(((List<?>) get("getVisibleRecipes")).get(0), "crafting");
            }
            case "visibletype" -> { // the tab of the first recipe in the window, or none
                final List<?> shown = (List<?>) get("getVisibleRecipes");
                return shown.isEmpty() ? "none" : ApiProbe.of(shown.get(0), "type");
            }
            case "inventorysearch" -> {
                return get("isInventorySearch");
            }
            case "group" -> { // API.getHoveredGroup as page/id
                return group(get("getHoveredGroup"));
            }
            case "treegroup" -> {
                return group(get("getTreeGroup"));
            }
            case "treeneeds" -> { // the open tree's boxes, as id=missing/needed
                final java.lang.reflect.Field tree = Class.forName("codechicken.nei.client.NEIClientEvents").getDeclaredField("tree");
                tree.setAccessible(true);
                final Object window = tree.get(null);
                if (window == null) return "no tree";
                final java.lang.reflect.Field view = window.getClass().getDeclaredField("view");
                view.setAccessible(true);
                final Object math = view.get(window).getClass().getField("math").get(view.get(window));
                final StringJoiner out = new StringJoiner(" ");
                for (Object box : (List<?>) math.getClass().getField("items").get(math)) {
                    final Class<?> c = box.getClass();
                    out.add(c.getField("itemId").get(box) + "=" + c.getField("producedAmount").get(box) + "/" + c.getField("requestedAmount").get(box));
                }
                return out.toString();
            }
            case "alternatives" -> { // the most alternatives a bookmark of a chain lists
                int most = 0;
                for (Object g : (List<?>) get("getBookmarkGroups")) {
                    for (Object item : (List<?>) ApiProbe.of(g, "items")) most = Math.max(most, ((List<?>) ApiProbe.of(item, "alternatives")).size());
                }
                return most;
            }
            case "lastlink" -> { // API.chatLinkPayload of the newest link this client got
                final var cache = (java.util.Map<?, ?>) ApiProbe.field(null, Class.forName("codechicken.nei.client.ChatLinks"), "CACHE");
                String last = "";
                synchronized (cache) {
                    for (Object id : cache.keySet()) last = (String) id;
                }
                return ((Optional<?>) call("chatLinkPayload", new Class<?>[] {String.class}, last)).map(Object::toString).orElse("none");
            }
            case "canlink" -> {
                return get("canSendChatLink");
            }
            case "pulled" -> {
                return pulled;
            }
            case "staged" -> { // what the staging handler was asked for: id=count ...
                return staged;
            }
            case "plan" -> {
                return plan;
            }
            case "answer" -> {
                return answer;
            }
            case "actions" -> {
                return ACTIONS.toString();
            }
            case "treeevents" -> {
                return treeEvents.isEmpty() ? "none" : treeEvents;
            }
            case "itemactions" -> {
                return ITEM_ACTIONS.toString();
            }
            case "effects" -> {
                return EFFECTS.toString();
            }
            default -> throw new IllegalArgumentException("unknown api probe: " + what);
        }
    }
}
