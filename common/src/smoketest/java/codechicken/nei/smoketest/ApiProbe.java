package codechicken.nei.smoketest;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * What a mod using NEI's public API ({@code codechicken.nei.api.API}) does, made by the driver for a script: the
 * {@code api <call>} commands and the {@code api:<what>} probes. The driver is not compiled against NEI, so every call goes
 * through reflection, and the interfaces a mod would implement (search filter, recipe button) are proxies.
 */
public final class ApiProbe {

    private ApiProbe() {}

    private static final List<String> SEARCHES = new ArrayList<>();
    private static int hovers;
    private static int bookmarkChanges;
    private static String lastHover = "none";
    private static boolean listening;
    private static String storedId = "none";
    private static String opened = "none";
    private static String prefixResult = "none";
    private static int clicks;
    private static Runnable removeButton;

    private static Runnable removeTooltip;
    private static String closed = "";
    private static Runnable removeMarks;
    private static final List<Runnable> BAR = new java.util.ArrayList<>();
    private static Runnable removeClick;
    private static String barClicks = "none";
    private static String itemClicked = "none";
    private static String favorite = "none";
    private record Mark(String text, String id, int x, int y) {}

    /** What {@code api marks} was asked since then, by input. */
    private static final java.util.Map<Integer, Mark> MARKED = new java.util.TreeMap<>();
    private static String markStyle = "none";

    private static Class<?> api() throws ClassNotFoundException {
        return Class.forName("codechicken.nei.api.API");
    }

    private static String cacheRound() throws Exception {
        final Class<?> cache = Class.forName("codechicken.nei.recipe.RecipeCache"), held = Class.forName("codechicken.nei.recipe.RecipeCache$Held");
        final java.lang.reflect.Method all = Class.forName("codechicken.nei.recipe.RecipeSources").getDeclaredMethod("all");
        all.setAccessible(true);
        final List<Object> views = new java.util.ArrayList<>();
        // the file leaves out the pages without an item slot
        for (Object v : (List<?>) all.invoke(null)) {
            if (part(v, "drawn") == null || !((List<?>) part(v, "slots")).isEmpty()) views.add(v);
        }
        final java.nio.file.Path file = java.nio.file.Files.createTempFile("nei-cache", ".bin");
        try {
            final var make = held.getDeclaredConstructors()[0];
            make.setAccessible(true);
            final Object h = make.newInstance(file, "key", net.minecraft.client.Minecraft.getInstance().level.registryAccess(), null,
                    new java.util.TreeMap<String, String>(), new java.util.TreeSet<String>(), new java.util.TreeSet<String>());
            final var write = cache.getDeclaredMethod("write", java.nio.file.Path.class, held, java.util.Map.class, List.class);
            final var read = cache.getDeclaredMethod("read", java.nio.file.Path.class, held);
            write.setAccessible(true);
            read.setAccessible(true);
            write.invoke(null, file, h, new java.util.TreeMap<String, String>(), views);
            final List<?> back = (List<?>) read.invoke(null, file, h);
            if (back == null || back.size() != views.size()) return "read " + (back == null ? "nothing" : back.size() + " of " + views.size());
            int unseen = 0;
            for (int i = 0; i < views.size(); i++) {
                final String was = shape(views.get(i)), is = shape(back.get(i));
                if (!was.equals(is)) return "view " + i + " was " + was + ", is " + is;
                unseen += ((List<?>) part(views.get(i), "unseen")).size();
            }
            return unseen > 0 ? "same" : "no page has an invisible ingredient";
        } finally {
            java.nio.file.Files.deleteIfExists(file);
        }
    }

    /** A view's title and the items of its slots and its invisible ingredients. */
    private static String shape(Object view) throws Exception {
        final StringBuilder sb = new StringBuilder((String) part(view, "title"));
        for (String slots : List.of("slots", "unseen")) {
            sb.append(" |");
            for (Object slot : (List<?>) part(view, slots)) {
                sb.append((Boolean) part(slot, "output") ? " >" : " <");
                for (Object o : (List<?>) part(slot, "options")) {
                    final var stack = (net.minecraft.world.item.ItemStack) o;
                    sb.append(stack.getCount()).append(stack.getItem()).append(',');
                }
            }
        }
        return sb.toString();
    }

    /** A component of one of NEI's records. */
    private static Object part(Object record, String name) throws Exception {
        final var get = record.getClass().getDeclaredMethod(name);
        get.setAccessible(true);
        return get.invoke(record);
    }

    static Object call(String method, Class<?>[] types, Object... args) throws Exception {
        return api().getMethod(method, types).invoke(null, args);
    }

    static String idOf(ItemStack stack) throws Exception {
        if (stack.isEmpty()) return "empty";
        return String.valueOf(Class.forName("codechicken.nei.item.FluidDisplay").getMethod("idOf", ItemStack.class).invoke(null, stack));
    }

    static ItemStack listed(String id) throws Exception {
        final Object entry = Class.forName("codechicken.nei.ItemList").getMethod("find", String.class).invoke(null, id);
        if (entry == null) throw new IllegalStateException("no item " + id);
        return (ItemStack) entry.getClass().getField("stack").get(entry);
    }

    private static String hovered() throws Exception {
        final Object h = call("getHovered", new Class<?>[0]);
        final Object where = h.getClass().getMethod("where").invoke(h);
        return where + ":" + idOf((ItemStack) h.getClass().getMethod("stack").invoke(h));
    }

    private static String idText(Object info) throws Exception {
        return String.valueOf(info.getClass().getMethod("id").invoke(info));
    }

    /** {@code api <call> ...}. */
    public static Object command(String line) throws Exception {
        final String[] a = line.trim().split("\\s+", 3);
        switch (a[0]) {
            case "prefix" -> { // prefix <char> <name>: adds a search that matches an item's registry id against the words
                final Function<Predicate<String>, Object> make = matches -> Proxy.newProxyInstance(filterType().getClassLoader(),
                        new Class<?>[] { filterType() }, (p, m, args) -> {
                            if (m.getName().equals("matches")) {
                                final Object e = args[0];
                                return matches.test(String.valueOf(e.getClass().getField("registryId").get(e)));
                            }
                            return defaultOf(p, m, args);
                        });
                prefixResult = String.valueOf(call("addSearchProvider", new Class<?>[] { char.class, String.class, Function.class },
                        a[1].charAt(0), a.length > 2 ? a[2] : "Test", make));
                return "prefix " + a[1] + " -> " + prefixResult;
            }
            case "listen" -> { // listen: count what the three listeners report
                if (listening) return "already listening";
                listening = true;
                call("onSearchChanged", new Class<?>[] { Consumer.class }, (Consumer<String>) SEARCHES::add);
                call("onHoverChanged", new Class<?>[] { Consumer.class }, (Consumer<Object>) h -> {
                    hovers++;
                    try {
                        lastHover = hovered();
                    } catch (Exception e) {
                        lastHover = "error " + e;
                    }
                });
                call("onBookmarksChanged", new Class<?>[] { Runnable.class }, (Runnable) () -> bookmarkChanges++);
                return "listening";
            }
            case "button" -> { // button [texture|disabled]: a recipe button on every recipe, with an apple or a tinted texture as its icon
                final String kind = a.length > 1 ? a[1] : "item";
                final Class<?> type = Class.forName("codechicken.nei.api.RecipeButton");
                final ItemStack apple = listed("minecraft:apple");
                final Object button = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (p, m, args) -> {
                    switch (m.getName()) {
                        case "shows" -> {
                            return true;
                        }
                        case "icon" -> {
                            return kind.equals("texture") ? ItemStack.EMPTY : apple;
                        }
                        case "texture" -> { // the "missing" mark of NEI's own sheet, in green
                            return kind.equals("texture") ? texture(0xFF40FF40) : null;
                        }
                        case "enabled" -> {
                            return !kind.equals("disabled");
                        }
                        case "tooltip" -> {
                            return List.of(Component.literal("Test button"));
                        }
                        case "onClick" -> {
                            clicks++;
                            return null;
                        }
                        default -> {
                            return defaultOf(p, m, args);
                        }
                    }
                });
                removeButton = (Runnable) call("addRecipeButton", new Class<?>[] { type }, button);
                return "button added: " + kind;
            }
            case "unbutton" -> {
                if (removeButton != null) removeButton.run();
                removeButton = null;
                return "button removed";
            }
            case "open" -> { // open recipes|uses <item id>
                final String[] b = line.trim().split("\\s+");
                final ItemStack stack = listed(b[2]);
                opened = String.valueOf(call(b[1].equals("uses") ? "openUsages" : "openRecipes", new Class<?>[] { ItemStack.class }, stack));
                return "open " + b[1] + " " + b[2] + " -> " + opened;
            }
            case "saveid" -> { // saveid hovered | visible | bookmark: remembers a recipe id (as text, as a mod would save it)
                String id = "none";
                if (a[1].equals("hovered")) {
                    final Optional<?> o = (Optional<?>) call("getHoveredRecipe", new Class<?>[0]);
                    if (o.isPresent()) id = idText(o.get());
                } else if (a[1].equals("visible")) {
                    final List<?> l = (List<?>) call("getVisibleRecipes", new Class<?>[0]);
                    if (!l.isEmpty()) id = idText(l.get(0));
                } else {
                    for (Object g : (List<?>) call("getBookmarkGroups", new Class<?>[0])) {
                        for (Object item : (List<?>) g.getClass().getMethod("items").invoke(g)) {
                            final Object r = item.getClass().getMethod("recipe").invoke(item);
                            if (r != null) {
                                id = String.valueOf(r);
                                break;
                            }
                        }
                        if (!id.equals("none")) break;
                    }
                }
                storedId = id;
                return "saved id " + id;
            }
            case "openid" -> { // openid [<text>]: opens a recipe by the id saved with saveid, or by this text
                final String text = a.length > 1 ? line.trim().substring(line.trim().indexOf(' ') + 1) : storedId;
                final Class<?> idType = Class.forName("codechicken.nei.api.RecipeId");
                final Object id = idType.getMethod("parse", String.class).invoke(null, text);
                if (id == null) {
                    opened = "unparsable";
                } else {
                    opened = String.valueOf(call("openRecipe", new Class<?>[] { idType }, id));
                }
                return "openid " + text + " -> " + opened;
            }
            case "drawing" -> { // drawing [<picks, e.g. 0,3>] | drawing current | drawing id <id text> [<picks>]: API.createRecipeDrawing
                String idText = storedId;
                String rest = a.length > 1 ? line.trim().substring(line.trim().indexOf(' ') + 1).trim() : "";
                if (rest.startsWith("id ")) {
                    final String[] b = rest.split("\\s+");
                    idText = b[1];
                    rest = b.length > 2 ? b[2] : "";
                }
                final Object sel = rest.isEmpty() ? null : rest.equals("current") ? PanelProbe.selection : PanelProbe.selectionOf(rest);
                return PanelProbe.make(idText, sel);
            }
            case "selection" -> { // selection: API.currentSelection of the saved recipe, kept for "drawing current"
                return "selection " + PanelProbe.current(storedId);
            }
            case "heightson" -> { // heightson: the driver's heights test category registers with the next recipe reload
                Class.forName("codechicken.nei.smoketest.HeightsCategory").getDeclaredField("on").setBoolean(null, true);
                return "heights category on";
            }
            case "tooltip" -> { // tooltip on|off: a mod's lines on every tooltip NEI draws (API.addTooltipLines)
                if (removeTooltip != null) removeTooltip.run();
                removeTooltip = null;
                if (!a[1].equals("on")) return "tooltip lines off";
                final Class<?> type = Class.forName("codechicken.nei.api.TooltipLines");
                final Object lines = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (p, m, args) -> {
                    if (!m.getName().equals("addLines")) return defaultOf(p, m, args);
                    @SuppressWarnings("unchecked")
                    final Consumer<Component> out = (Consumer<Component>) args[2];
                    out.accept(Component.literal(args[1] == null ? "api-line item" : "api-line fluid"));
                    return null;
                });
                removeTooltip = (Runnable) call("addTooltipLines", new Class<?>[] { type }, lines);
                return "tooltip lines on";
            }
            case "marks" -> { // marks on|pass|off: marks on every input while the mouse is on "+" (API.addSlotMarks); pass draws none
                if (removeMarks != null) removeMarks.run();
                removeMarks = null;
                MARKED.clear();
                markStyle = "none";
                if (a[1].equals("off")) return "marks off";
                final boolean draws = a[1].equals("on");
                final Class<?> type = Class.forName("codechicken.nei.api.SlotMarks");
                final Object marks = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (p, m, args) -> {
                    if (!m.getName().equals("draw")) return defaultOf(p, m, args);
                    final Object slot = args[1];
                    final int x = (Integer) of(slot, "x"), y = (Integer) of(slot, "y"), input = (Integer) of(slot, "input");
                    final String id = idOf((ItemStack) of(slot, "stack"));
                    boolean listed = false; // the recipe's own list has this stack at this input
                    for (Object s : (List<?>) ((List<?>) of(of(slot, "recipe"), "inputs")).get(input)) listed |= idOf((ItemStack) s).equals(id);
                    markStyle = of(slot, "style") + " icon=" + ((Integer) of(slot, "iconX") - x) + "," + ((Integer) of(slot, "iconY") - y);
                    MARKED.put(input, new Mark(id + (listed ? "" : "/notlisted"), id, x, y));
                    if (!draws) return false;
                    ((net.minecraft.client.gui.GuiGraphicsExtractor) args[0]).fill(x, y, x + 16, y + 16, 0x660000AA);
                    return true;
                });
                removeMarks = (Runnable) call("addSlotMarks", new Class<?>[] { type }, marks);
                return "marks " + a[1];
            }
            case "barbutton" -> { // barbutton <count>|broken|off: buttons on NEI's bar (API.addBarButton); broken ones throw
                for (Runnable remove : BAR) remove.run();
                BAR.clear();
                barClicks = "none";
                if (a[1].equals("off")) return "bar buttons off";
                final boolean broken = a[1].equals("broken");
                final Class<?> type = Class.forName("codechicken.nei.api.BarButton");
                for (int i = 0; i < (broken ? 1 : Integer.parseInt(a[1])); i++) {
                    final int n = i;
                    final Object button = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (p, m, args) -> {
                        if (broken && m.getDeclaringClass() == type && !m.getName().equals("shows")) throw new IllegalStateException("a broken test button");
                        return switch (m.getName()) {
                            case "texture" -> texture(0xFF40FF40);
                            case "tooltip" -> List.of(Component.literal("Bar button " + n));
                            case "iconSize" -> n == 1 ? 16 : 12;
                            case "onClick" -> {
                                final boolean container = args[0] instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>;
                                barClicks = n + " " + args[1] + (container ? "" : " no container screen");
                                yield null;
                            }
                            default -> defaultOf(p, m, args);
                        };
                    });
                    BAR.add((Runnable) call("addBarButton", new Class<?>[] { type }, button));
                }
                return "bar buttons " + a[1];
            }
            case "itemclick" -> { // itemclick lookup|pass|off: a handler for clicks on panel items (API.addItemClick); lookup opens recipes or uses
                if (removeClick != null) removeClick.run();
                removeClick = null;
                itemClicked = "none";
                if (a[1].equals("off")) return "item click off";
                final boolean lookup = a[1].equals("lookup");
                final Class<?> type = Class.forName("codechicken.nei.api.ItemClick");
                final Object handler = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (p, m, args) -> {
                    if (!m.getName().equals("onClick")) return defaultOf(p, m, args);
                    final ItemStack stack = (ItemStack) part(args[1], "stack");
                    itemClicked = part(args[1], "where") + ":" + idOf(stack) + " " + args[2];
                    if (lookup) call((int) args[2] == 1 ? "openUsages" : "openRecipes", new Class<?>[] { ItemStack.class }, stack);
                    return lookup;
                });
                removeClick = (Runnable) call("addItemClick", new Class<?>[] { type }, handler);
                return "item click " + a[1];
            }
            case "isfavorite" -> { // isfavorite <item id>: API.isFavorite, kept for api:isfavorite
                favorite = String.valueOf(call("isFavorite", new Class<?>[] { ItemStack.class }, listed(a[1])));
                return "isfavorite " + a[1] + " -> " + favorite;
            }
            case "closerecipes" -> {
                closed = String.valueOf(call("closeRecipes", new Class<?>[0]));
                return "closerecipes -> " + closed;
            }
            case "buildtabs" -> { // the creative tabs built by NEI again, and the game's creative search emptied, as after joining a world
                final Class<?> c = Class.forName("codechicken.nei.item.CreativeTabs");
                final java.lang.reflect.Field cached = c.getDeclaredField("CACHED");
                cached.setAccessible(true);
                ((java.lang.reflect.Field) cached.get(null)).set(null, null);
                final var mc = net.minecraft.client.Minecraft.getInstance();
                mc.getConnection().searchTrees().updateCreativeTooltips(mc.level.registryAccess(), List.of());
                final Object build = c.getMethod("begin").invoke(null);
                int steps = 1;
                while (!(Boolean) build.getClass().getMethod("step").invoke(build)) steps++;
                return "NEI built the creative tabs in " + steps + " steps";
            }
            case "takes" -> { // takes on|off: whether the heights category's input handler uses what it gets; empties its list
                final Class<?> c = Class.forName("codechicken.nei.smoketest.HeightsCategory");
                c.getDeclaredField("takes").setBoolean(null, a[1].equals("on"));
                ((List<?>) c.getDeclaredField("INPUTS").get(null)).clear();
                ((List<?>) c.getDeclaredField("LOOKUPS").get(null)).clear();
                return "input handler takes " + a[1];
            }
            case "slotlesson" -> { // slotlesson: the driver's category without visible slots registers with the next recipe reload
                Class.forName("codechicken.nei.smoketest.SlotlessCategory").getDeclaredField("on").setBoolean(null, true);
                return "slotless category on";
            }
            case "tallon" -> { // tallon: the driver's category taller than the recipe window registers with the next recipe reload
                Class.forName("codechicken.nei.smoketest.TallCategory").getDeclaredField("on").setBoolean(null, true);
                return "tall category on";
            }
            case "jeidrawing" -> { // jeidrawing: a recipe JEI draws, with the second stack chosen in a slot that has a choice
                return "jei drawing " + PanelProbe.jei();
            }
            case "panel" -> { // panel: opens a screen that draws the drawing as a mod's panel would
                PanelProbe.openScreen();
                return "panel open";
            }
            default -> {
                return ModCallProbe.command(line);
            }
        }
    }

    /** {@code api:<what>} probes. */
    public static Object probe(String what) throws Exception {
        switch (what) {
            case "hovered" -> {
                return hovered();
            }
            case "hoveredrecipe" -> {
                final Optional<?> o = (Optional<?>) call("getHoveredRecipe", new Class<?>[0]);
                return o.isPresent() ? idText(o.get()) : "none";
            }
            case "hoveredtype" -> {
                final Optional<?> o = (Optional<?>) call("getHoveredRecipe", new Class<?>[0]);
                return o.isPresent() ? String.valueOf(o.get().getClass().getMethod("type").invoke(o.get())) : "none";
            }
            case "visible" -> {
                return ((List<?>) call("getVisibleRecipes", new Class<?>[0])).size();
            }
            case "visibleid" -> {
                final List<?> l = (List<?>) call("getVisibleRecipes", new Class<?>[0]);
                return l.isEmpty() ? "none" : idText(l.get(0));
            }
            case "visibleisstored" -> {
                final List<?> l = (List<?>) call("getVisibleRecipes", new Class<?>[0]);
                return !l.isEmpty() && idText(l.get(0)).equals(storedId);
            }
            case "visibleshape" -> { // the first visible recipe: inputs / outputs / catalysts counts
                final List<?> l = (List<?>) call("getVisibleRecipes", new Class<?>[0]);
                if (l.isEmpty()) return "none";
                final Object r = l.get(0);
                final Class<?> c = r.getClass();
                return ((List<?>) c.getMethod("inputs").invoke(r)).size() + "/" + ((List<?>) c.getMethod("outputs").invoke(r)).size() + "/"
                        + ((List<?>) c.getMethod("catalysts").invoke(r)).size();
            }
            case "id" -> {
                return storedId;
            }
            case "opened" -> {
                return opened;
            }
            case "prefix" -> {
                return prefixResult;
            }
            case "clicks" -> {
                return clicks;
            }
            case "search" -> {
                return call("getSearchText", new Class<?>[0]);
            }
            case "searchevents" -> {
                return String.join("|", SEARCHES);
            }
            case "hoverevents" -> {
                return hovers;
            }
            case "lasthover" -> {
                return lastHover;
            }
            case "bookmarkevents" -> {
                return bookmarkChanges;
            }
            case "bookmarks" -> { // pages=<n> groups=<n> items=<n> recipeitems=<n> chains=<n> steps=<n> (a missing stack counts as an error)
                int groups = 0, items = 0, recipeItems = 0, chains = 0, steps = 0, empty = 0;
                int maxPage = -1;
                for (Object g : (List<?>) call("getBookmarkGroups", new Class<?>[0])) {
                    final Class<?> c = g.getClass();
                    groups++;
                    maxPage = Math.max(maxPage, (Integer) c.getMethod("page").invoke(g));
                    if ((Boolean) c.getMethod("craftingChain").invoke(g)) chains++;
                    steps += ((List<?>) c.getMethod("steps").invoke(g)).size();
                    for (Object item : (List<?>) c.getMethod("items").invoke(g)) {
                        items++;
                        if (item.getClass().getMethod("recipe").invoke(item) != null) recipeItems++;
                        if (((ItemStack) item.getClass().getMethod("stack").invoke(item)).isEmpty()) empty++;
                    }
                }
                return "pages=" + (maxPage + 1) + " groups=" + groups + " items=" + items + " recipeitems=" + recipeItems + " chains=" + chains
                        + " steps=" + steps + " empty=" + empty;
            }
            case "bookmarkitems" -> { // id:amount:role of every bookmark, joined by |
                final List<String> out = new ArrayList<>();
                for (Object g : (List<?>) call("getBookmarkGroups", new Class<?>[0])) {
                    for (Object item : (List<?>) g.getClass().getMethod("items").invoke(g)) {
                        final Class<?> c = item.getClass();
                        out.add(idOf((ItemStack) c.getMethod("stack").invoke(item)) + ":" + c.getMethod("amount").invoke(item) + ":"
                                + c.getMethod("role").invoke(item));
                    }
                }
                return String.join("|", out);
            }
            case "found" -> { // API.findRecipe of the saved id: its type, or none
                final Object id = Class.forName("codechicken.nei.api.RecipeId").getMethod("parse", String.class).invoke(null, storedId);
                if (id == null) return "none";
                final Optional<?> o = (Optional<?>) call("findRecipe", new Class<?>[] { id.getClass() }, id);
                return o.isPresent() ? String.valueOf(o.get().getClass().getMethod("type").invoke(o.get())) : "none";
            }
            case "selection" -> {
                return String.valueOf(PanelProbe.selection);
            }
            case "jeipinned" -> {
                return PanelProbe.jeiPinned();
            }
            case "heights" -> { // the open window's tab with recipes of their own height: own=, cells=, first page, whether it fits
                final java.lang.reflect.Field f = Class.forName("codechicken.nei.client.NEIClientEvents").getDeclaredField("overlay");
                f.setAccessible(true);
                final Object o = f.get(null);
                if (o == null) return "closed";
                final Class<?> c = o.getClass();
                final Method views = c.getDeclaredMethod("views");
                views.setAccessible(true);
                final Object shown = views.invoke(o);
                final Method heights = c.getDeclaredMethod("heights", List.class);
                heights.setAccessible(true);
                final int[] h = (int[]) heights.invoke(o, shown);
                if (h == null) return "own=false";
                final Method starts = c.getDeclaredMethod("pageStarts", int[].class);
                starts.setAccessible(true);
                final int[] st = (int[]) starts.invoke(o, (Object) h);
                final java.lang.reflect.Field hf = c.getDeclaredField("height");
                hf.setAccessible(true);
                final Method head = c.getDeclaredMethod("head");
                head.setAccessible(true);
                final int avail = hf.getInt(o) - (Integer) head.invoke(o) - 6;
                final int first = st.length > 1 ? st[1] : h.length;
                int sum = 0, max = 0;
                for (int i = 0; i < first; i++) sum += h[i];
                for (int x : h) max = Math.max(max, x);
                final boolean fits = sum <= avail && (first == h.length || sum + h[first] > avail || first == 0);
                final StringBuilder cells = new StringBuilder();
                for (int x : h) cells.append(cells.length() == 0 ? "" : ",").append(x);
                return "own=true cells=" + cells + " first=" + first + " pages=" + st.length + " fits=" + fits
                        + " beats=" + (first > Math.max(1, avail / max));
            }
            case "marks" -> { // the inputs marked since "api marks", such as {0=minecraft:oak_planks, 1=...}
                final java.util.Map<Integer, String> out = new java.util.TreeMap<>();
                for (var e : MARKED.entrySet()) {
                    final Mark m = e.getValue();
                    out.put(e.getKey(), m.text() + (onItem(m.id(), m.x(), m.y()) ? "" : "/misplaced"));
                }
                return out;
            }
            case "markstyle" -> {
                return markStyle;
            }
            case "closed" -> {
                return closed;
            }
            case "inputs" -> { // what the heights category's input handler got since "api takes"
                return Class.forName("codechicken.nei.smoketest.HeightsCategory").getDeclaredField("INPUTS").get(null);
            }
            case "jeifocus" -> { // the focus the heights test category's last layout was made with
                return Class.forName("codechicken.nei.smoketest.HeightsCategory").getDeclaredField("focus").get(null);
            }
            case "amounts" -> { // whether the first JEI recipe in the window has an amount on a slot
                final Object overlay = field(null, Class.forName("codechicken.nei.client.NEIClientEvents"), "overlay");
                final Object drawn = ((List<?>) field(overlay, "selfDrawn")).get(0);
                int most = 0;
                for (Object n : ((java.util.Map<?, ?>) field(drawn, "slotAmounts")).values()) most = Math.max(most, (Integer) n);
                return most > 0 ? "some" : "none";
            }
            case "cacheround" -> { // JEI's recipes written to a recipe cache file and read back: "same", or the first view that differs
                return cacheRound();
            }
            case "snapdiff" -> { // percent of differing pixels the driver's last snapdiff command found
                return SmokeCore.snapDiff;
            }
            case "talltooltips" -> { // how often the tall test category was asked for its own tooltip
                return Class.forName("codechicken.nei.smoketest.TallCategory").getDeclaredField("tooltips").getInt(null);
            }
            case "barclicks" -> { // the last click a test bar button got: its number and the mouse button
                return barClicks;
            }
            case "itemclicked" -> { // the last click the item click handler got: panel, item and mouse button
                return itemClicked;
            }
            case "isfavorite" -> {
                return favorite;
            }
            case "typing" -> { // API.isTyping
                return call("isTyping", new Class<?>[0]);
            }
            case "takes0", "takes1", "takes2" -> { // API.takesClick with that button where the script's mouse is
                return call("takesClick", new Class<?>[] {double.class, double.class, int.class}, SmokeCore.scriptX, SmokeCore.scriptY,
                        what.charAt(5) - '0');
            }
            case "clicktaken" -> { // the last clicktaken command: what API.takesClick said and whether NEI took the click
                return SmokeCore.clickTaken;
            }
            case "windowopen" -> { // API.isWindowOpen: the presets, enchantment or potion window
                return call("isWindowOpen", new Class<?>[0]);
            }
            case "lookups" -> { // which of those inputs were JEI's recipe or uses key
                return Class.forName("codechicken.nei.smoketest.HeightsCategory").getDeclaredField("LOOKUPS").get(null);
            }
            case "itemlistloaded" -> { // API.isItemListLoaded
                return call("isItemListLoaded", new Class<?>[0]);
            }
            case "heightsextras" -> { // what the heights test category's JEI widget and input handler saw: ticks / rerolls / scrolls
                final Class<?> c = Class.forName("codechicken.nei.smoketest.HeightsCategory");
                return "ticks=" + c.getDeclaredField("ticks").getInt(null) + " rerolls=" + c.getDeclaredField("rerolls").getInt(null)
                        + " scrolls=" + c.getDeclaredField("scrolls").getInt(null) + " on=" + c.getDeclaredField("scrolledOn").getInt(null);
            }
            case "drawstatus" -> {
                return PanelProbe.ask("status");
            }
            case "drawtitle" -> {
                return PanelProbe.ask("title");
            }
            case "drawsize" -> {
                return PanelProbe.ask("width") + "x" + PanelProbe.ask("height");
            }
            case "drawfirst" -> { // what the first input slot of NEI's crafting grid shows (GTNH: 25, 6 from the corner)
                return PanelProbe.hover(26, 7);
            }
            case "drawfurnace" -> { // a furnace recipe at GTNH's places: input 51, 6, fuel 51, 42, result 111, 24; and the pixel before each
                return PanelProbe.hover(52, 7) + " " + (PanelProbe.hover(52, 43).equals("empty") ? "nofuel" : "fuel") + " "
                        + PanelProbe.hover(112, 25) + " " + PanelProbe.hover(49, 7) + " " + PanelProbe.hover(109, 25);
            }
            case "drawresult" -> { // a crafting result at GTNH's 119, 24, and the pixel before it
                return PanelProbe.hover(120, 25) + " " + PanelProbe.hover(117, 25);
            }
            case "drawcenter" -> { // what is at the middle of the drawing
                return PanelProbe.hover((Integer) PanelProbe.ask("width") / 2, (Integer) PanelProbe.ask("height") / 2);
            }
            default -> {
                return ModCallProbe.probe(what);
            }
        }
    }

    /** An 8 x 8 part of NEI's sprite sheet as a {@code RecipeButton.Texture}. */
    private static Object texture(int color) throws Exception {
        final Class<?> type = Class.forName("codechicken.nei.api.RecipeButton$Texture");
        final java.lang.reflect.Field sheet = Class.forName("codechicken.nei.client.Tex").getDeclaredField("SPRITES");
        sheet.setAccessible(true);
        for (var c : type.getConstructors()) if (c.getParameterCount() == 8) return c.newInstance(sheet.get(null), 0, 40, 8, 8, 256, 256, color);
        throw new IllegalStateException("no texture constructor");
    }

    static Object of(Object record, String part) throws Exception {
        return record.getClass().getMethod(part).invoke(record);
    }

    private static Object field(Object o, String name) throws Exception {
        return field(o, o.getClass(), name);
    }

    static Object field(Object o, Class<?> owner, String name) throws Exception {
        final java.lang.reflect.Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    /** Whether the recipe window shows this item in exactly the 16 x 16 square at (x, y), as of its last frame. */
    private static boolean onItem(String id, int x, int y) throws Exception {
        final java.lang.reflect.Field f = Class.forName("codechicken.nei.client.NEIClientEvents").getDeclaredField("overlay");
        f.setAccessible(true);
        final Object overlay = f.get(null);
        final Object view = field(overlay, "hoveredView"); // null on the last pixels of NEI's "+", at the window's edge
        final Object drawn = view == null ? null : of(view, "drawn");
        if (drawn != null) {
            final Method at = Class.forName("codechicken.nei.recipe.RecipeView$Drawn").getMethod("itemAt", int.class, int.class);
            // JEI's slots react one pixel around the item at most. Not for recipes with the same item in two slots side by side
            return idOf((ItemStack) at.invoke(drawn, x, y)).equals(id) && idOf((ItemStack) at.invoke(drawn, x + 15, y + 15)).equals(id)
                    && !idOf((ItemStack) at.invoke(drawn, x - 2, y)).equals(id) && !idOf((ItemStack) at.invoke(drawn, x, y - 2)).equals(id);
        }
        for (Object hit : (List<?>) field(overlay, "slotHits")) { // NEI's slots: 18 wide with the item 1 pixel in
            if ((Integer) field(hit, "x") == x - 1 && (Integer) field(hit, "y") == y - 1 && idOf((ItemStack) field(hit, "stack")).equals(id)) return true;
        }
        return false;
    }

    private static Class<?> filterType() {
        try {
            return Class.forName("codechicken.nei.api.ItemFilter");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What a proxy answers to Object's methods and to default methods the script does not care about. */
    static Object defaultOf(Object proxy, Method m, Object[] args) throws Throwable {
        if (m.isDefault()) return InvocationHandler.invokeDefault(proxy, m, args);
        return switch (m.getName()) {
            case "toString" -> "apiprobe";
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            default -> null;
        };
    }
}
