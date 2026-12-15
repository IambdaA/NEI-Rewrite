# Changelog

## 1.4.2

- Added a Recipe Cache option (Tools, off by default). NEI keeps the recipes it read from JEI in a file in the game folder, and when you join the same world again, recipe lookups and searches work within seconds while JEI is still loading. In All the Mods 9 Expert that is about 12 seconds after joining instead of 40. JEI's own recipes replace the file's when they are ready, and a changed mod list, script or config file makes NEI ignore it.
- The bookmark panel's page buttons and label are hidden while nothing is bookmarked, and the item list's page row is hidden while the search matches nothing, as in NEI.
- The recipe search follows GTNH's syntax more closely. `!word` now drops recipes that have a matching item (`-word` still only leaves such items out of the match). `a | b` works across markers, so `<iron | >gear` finds either. In Regex mode `^` is the regex anchor again, and `<&id` searches by id outside Extended+ (`&` after a marker means "all must match" only in Extended+). New `=text` prefix: it matches the chemical formula a mod prints in an item's tooltip (GregTech Modern does) and the name of a JEI chemical. The search help tooltip is GTNH's Filter Syntax list: hold Shift for every operator your search options allow.
- The jar is about 0.7 MB smaller: the guide screenshots now use a 256-colour palette.
- The block tips next to the crosshair now hide with F1.
- A crafting group that holds the same recipe twice counts it once, so merging two groups no longer doubles the raw ingredients.
- Server autocrafting also works at Tom's Storage's crafting terminal.

## 1.4.1

- The settings screen has a search field at the top left. Type a word and the list shows every setting from all pages whose name or tooltip has it
- New Settings Code and Apply Code rows on the first settings page. Settings Code copies all your settings as one line of text starting with NEIR1-, and Apply Code reads one from the clipboard. Settings this version doesn't have are skipped, and numbers out of range are moved into range
- FTB Library's sidebar buttons (quests, teams, chunk map) now sit in the strip left of the inventory instead of the top left corner, as in GTNH's ServerUtilities. On 1.20.1 they are laid out two to a row, 2 wide as in GTNH. They stay in the corner when another mod draws there. A new option, *Sidebar buttons beside the inventory*, switches this off
- The bookmark panel keeps its full width next to other mods' buttons. The slots under them stay empty and the bookmarks flow around them, as NEI does for blocked slots
- NEI now works with the Collapsible Groups mod. It reads the mod's groups into its collapsible items: the group files in `config/collapsiblegroups/groups`, the default groups in the mod's jar, the groups KubeJS client scripts add with `CGEvents.groups`, and it leaves out groups you switched off in the mod's editor. Fluid, chemical and item NBT filters work. The mod can stay installed next to NEI, and NEI's options have a Groups Editor button that opens its editor and reads the groups again when you close it. The editor's group previews stay empty, because the mod fills them from JEI's own item list
- The item panel now lays its slots out around the recipe window's sort buttons instead of drawing them over items, as NEI does for areas other GUIs block (hideItemPanelSlot)
- NEI's built-in JEI on 1.20.1 is now JEI 15.75.0.244 (it was 15.59), the version All the Mods 9 Expert 0.8 ships. Mods that need a newer JEI, like Collapsible Groups, accept it
- On 1.20.1, NEI says "Old JEI version detected" in chat when you join a world with a JEI older than 15.74 installed. That JEI still works, but some features may not, and it loads its recipes on the game thread without NEI's background start, so joining a world is slower. Update JEI to get that back. The JEI notice option turns the message off
- The recipe window no longer floats a lone recipe in the middle of a tall window: spread gaps are capped at a full page's gap, as in GTNH. A bookmark page label gets green brackets while its group is a crafting chain, as in GTNH
- The recipe window's frame, tabs, title and page rows and buttons are now GTNH's own 2.9 images in GTNH's positions: tabs centered above the window and joined to it, 12 px arrow buttons with the detailed arrow, GTNH's button bevel, search icon and window frame. A pixel check against GTNH's screenshots passes for all of them
- The recipes on a recipe page now share the spare height evenly, with equal gaps above, between and below them, as in GTNH's NEI (Spread Recipes Evenly)
- The quantity field under the item list is left-aligned and sits at the very bottom of the item panel, as in GTNH's NEI. The history and craftables rows now go above it
- The bookmark panel's page label (the "1/1" at its top) works like GTNH's: hover it for the *Bookmarks Group* tooltip (Alt lists the keys), click to switch the view, Alt + click to fold, right click for the crafting chain, Ctrl + wheel to change amounts, and the pull key pulls its items
- The bookmark panel's page buttons sit in the bottom row next to the book button, as in GTNH's NEI
- Item zoom is drawn under the slot tooltips instead of over them
- Buttons are now gray by default, like GTNH's NEI. *UI Style* still offers the old slate look (NTNH-Approximate) and GTNH-Modernity. If you changed UI Style before, your choice stays
- The recipe window has two buttons on its right edge, as in GTNH's NEI: the heart puts favorite recipes first, the plus puts the ones you can craft from your inventory first. Hover a button to see whether it is on. The "P" presets button on the bottom bar is gone; presets open from *World > Presets List* in the options menu, as in GTNH
- Autocrafting on a server now starts slow and speeds up, as in GTNH: it begins at 8 crafts a second and reaches 256 within about ten seconds, and a change of recipe halves the speed. Single player and operators are not slowed
- Added Minecraft 26.3 and 26.4, each on NeoForge and Fabric. They look and work the same as 26.2
- Added an in-game guide for GuideME (optional). Install GuideME, then run `/guideme give @s notenoughitems:guide` for a guide item, or bind GuideME's *Open Guide Home* key. It covers the item list, search, recipes, bookmarks, crafting chains, favorites, cheat tools and every key. NEI Rewrite works the same without GuideME
- The in-game guide has screenshots now, and the options screen has a *Guide* row (first page) that opens it while GuideME is installed
- Translations can now be contributed on GitHub: add a lang file and open a pull request. The new TRANSLATING.md explains how, and a check on the pull request reports broken placeholders
- Faster with big modpacks. In All the Mods 9, searching the item list takes a third to a half less time and the recipe index builds in half the time (0.8 s instead of 1.7 s). Collapsed groups are worked out when the list is filtered, so the first frame after a search or a world join no longer does it
- The mob spawn overlay (F7) works like GTNH's NEI. It reaches 32 blocks to each side and 16 up and down by default, and both distances are options (8 to 64 sideways, 4 to 64 up and down). A new Style option picks X, Connected (the default, a light tint with an outline around each area) or Square. A wide scan is spread over several ticks so it doesn't stall the game, and the overlay hides while you are blind
- Fixed: on Minecraft 1.21.1 the mob spawn overlay (F7) showed nothing, because the game doesn't send a biome's mob list to the client. NEI now ignores an empty list
- Pulling bookmarked items from a chest now takes only a stack with the same data as the bookmark (a potion, an enchanted book, a filled container), not any stack of that item. A bookmark without data still takes any stack
- New option *Item Overlay Icon Position*, as in GTNH's NEI, puts the tick or cross of the Item Overlay on ?-Hover in any corner of the ingredient slot or in its centre

## 1.4.0

- The chat message after joining a world now asks you to report on GitHub where NEI Rewrite differs from the original NEI. With JEI installed, a second message says that NEI can load JEI plugins without JEI; *JEI Notice* in the Inventory options turns it off
- Fixed: with NEI's built-in JEI, joining a world in All the Mods 9 froze the game for about 40 seconds. A few mods' JEI plugins hide items with a call that JEI only allows on the game thread, so NEI stopped loading JEI in the background and loaded all of it again on the game thread. NEI now makes just those calls on the game thread, and plugins that fail on any thread no longer cause a reload
- Fixed: in packs with GregTech, such as All the Mods 9, the game could write thousands of errors to its log soon after joining a world and then hang. While reading JEI's recipes on several threads, NEI read some item tooltips at the same time, and GregTech's material lookup, which every tooltip uses, can't take that. NEI now fills that lookup on the game thread before the read and reads tooltips from its own threads one at a time
- The item list now shows JEI's ingredients that aren't items or fluids, such as Productive Bees' bees and Mekanism's chemicals, after the items of their mod. You can search for them, bookmark them and look up their recipes and uses like items. "Show Non-Item Ingredients" in the Inventory options turns them off
- Recipe tabs without a machine, such as Information and Bee Flowering, now show JEI's icon for the category instead of an empty tab
- NEI keeps the recipes it reads from JEI in less memory: recipes that show the same item share one copy of it. In All the Mods 9 the game uses about 800 MB less
- NEI's own screens, tooltips and messages can now be translated with a resource pack: their English text comes from `assets/notenoughitems/lang/en_us.json`
- Fixed: clicking a potion, a tipped arrow or another item whose kinds JEI tells apart inside the recipe window listed the recipes of every kind. A lookup of such an item now shows the recipes of that kind and those that take any kind, the same ones JEI finds, and a kind that no recipe makes (a potion of luck) opens nothing
- Fixed: recipes that a mod's JEI plugin makes only when you look up one particular item were missing from NEI. AE2's facade recipes are one example: looking up a facade now opens its recipe, and a block's uses list the facade made from it
- JEI's tag pages (Item Tags, Block Tags, Fluid Tags) now show in NEI's recipe window. An item's uses list the tags it belongs to, in tabs after all the others, and the mouse wheel scrolls a big tag's items
- Fixed: some crafting and furnace recipes that JEI shows were missing from NEI. JEI's sample recipes (a banner on a shield, tipped arrows, dyed shulker boxes, suspicious stew, fireworks, a wet sponge in a furnace) and recipes of some mods that NEI's own reader skipped (most of HBM's Nuclear Tech component crafting, GregTech's facade cover, AE2's cable anchor) now show in NEI's crafting and furnace tabs, after NEI's own recipes
- Fixed: a resource reload (F3+T, a resource pack change) or leaving the world while NEI was still reading recipes could make the read fail, and the next recipe lookup then read every recipe on the game thread, which freezes a big pack for most of a minute. NEI now swaps in its JEI recipe tables only when they are complete, tries a failed read once more in the background, and never reads recipes on the game thread
- A recipe lookup made while recipes are still loading no longer freezes the game for up to 2 seconds. The "still reading" message shows at once
- Fixed: a tooltip search (`#`) ran other mods' tooltip code on several background threads at once, which could drop items from the results without a word, or crash inside another mod. NEI now builds the tooltip search text on the game thread, a few milliseconds per tick, after the item list loads. A `#` search made in the first seconds after joining fills in as that finishes
- As in GTNH NEI, a `#` search looks only at the tooltip lines under the name, so `#iron` no longer finds every item named iron. Formatting codes are ignored
- Item names and tooltip search text are rebuilt after a language change or a resource reload, instead of staying in the old language
- Fixed: a crash or power cut while NEI saved could leave the bookmarks, favorites, hidden items, presets or the creative+ inventory empty. NEI now writes each file to a temporary file first, then swaps it in and keeps the previous one as `<name>.bak`. A file that an older version's cut-off save left empty is read from that copy
- If a bookmarks or favorites file has lines NEI can't read, NEI copies it to `<name>.backup-<time>` before the next save drops them, as GTNH NEI does. The creative+ inventory does the same when a slot's item no longer exists
- Bookmark, favorite and hidden-item changes are saved in the background half a second after the last change, so a run of bookmark clicks no longer makes the game stutter. Saves still waiting are written when you leave a world or quit
- Fixed: with F3+H on, NEI's tooltips left out the advanced lines (durability, the item id) that vanilla slots show, and lines that need the world, such as a music disc's song, could be missing. Search still ignores the advanced lines
- Opening a recipe no longer writes the lookup's details to the log (they moved to the debug level)
- Changed: clicking or pressing R / U on a recipe ingredient that cycles through several items (a tag, such as steel plates from many mods) opens the item that has recipes or uses, instead of doing nothing until the cycle reaches it. If the item shown has some, it opens as before
- Fixed: the first recipe lookup in a big pack (opening a recipe, the crafting tree's stats) read every recipe on the game thread, close to a minute in All the Mods 9 Expert, and a single-player world timed out. NEI now reads them in the background as soon as you join a world; a lookup made before it is done says so instead of freezing
- Faster world join without JEI installed: NEI's built-in copy of JEI no longer goes through every fuel for every furnace and blast furnace recipe (JEI 15.71 has the same fix). In All the Mods 9 Expert, JEI's start went from about 1.5 minutes to 33 seconds
- Without JEI installed, JEI's recipes now load on a separate thread after you join a world, so you can play while they load. In All the Mods 9 Expert the game is held up for about 4 seconds instead of over a minute. The new option Load JEI in the Background (Tools page) turns this off
- NEI reads JEI's recipes faster after you join a world: it uses several threads, and each recipe takes less work. The new option Recipe Reading Threads (Tools page) sets how many threads; 0, the default, uses half of your processor's threads and at most 8. Set it to 1 if a mod's recipes go missing. In All the Mods 9 Expert, NEI now reads JEI's 364,000 recipes in 11 seconds instead of 50
- Fixed: some mods' smithing upgrade recipes (Just Dire Things, Silent Gear) showed every upgradable tool in the base slot instead of the tool the result is made from
- Faster world join with a JEI older than 15.71 installed (All the Mods 9 Expert ships 15.59): NEI stops JEI from going through every fuel for every furnace and blast furnace recipe while it indexes recipes, which newer JEI already skips
- Faster world join in All the Mods 9 Expert, with its JEI 15.59 or without JEI: NEI skips making JEI 15.59's grindstone disenchanting recipes (151,000 in that pack), which its grindstone category fails to show anyway. The grindstone's repair recipes stay
- With JEI 15.59 installed (the version All the Mods 9 Expert ships), JEI's recipes now also load on a separate thread after you join a world. In All the Mods 9 Expert the world is playable after about 28 seconds instead of 58, and the game is held up for about 4 seconds while JEI loads. Other JEI versions load as before. The option Load JEI in the Background (Tools page) turns this off
- JEI 15.59, built in or installed, now works out each recipe's ingredients on several threads while NEI loads it in the background. In All the Mods 9 Expert, JEI's recipe registration finishes about 1.5 to 2 s sooner (GregTech's part drops from 6.1 to 3.7 s). The thread count follows Recipe Reading Threads; set it to 1 to turn this off
- With JEI installed, JEI's own item list, bookmarks and recipe screen are no longer built, since NEI shows its own. This saves about 6 seconds of a frozen game in All the Mods 9 Expert. R and U now open only NEI's recipe window, and Ctrl+O no longer brings JEI's item list back
- New mod icon
- Fixed: opening the crafting tree of a large crafting chain group (an end-game item in All the Mods 9 Expert) froze the game until a single-player world timed out. Crafting chains whose recipes share many ingredients are now worked out in a fraction of a second; when a tree would have more than 20,000 boxes, each recipe's ingredients are shown once, under its first box, and its other boxes say so in their tooltip
- Fixed: in the Shift view of a long crafting chain, the Missing Items list ran off the bottom of the screen. As in NEI, the lists now share the screen's height
- As in NEI: a middle-click dragged stack dropped on a slot that holds a different item replaces it (it used to do nothing; on a server, both need this version)
- As in NEI: while a stack is dragged over the bookmarks, the slot it will take is highlighted
- As in NEI: looking up the recipes or uses of an item that has none opens nothing (an open recipe window stays as it was), instead of a window saying "No recipes found"
- Fixed: with the recipe window open, the slot under the mouse in the container behind it still showed its tooltip
- Fixed: an item's mod name showed twice when another mod also adds it to tooltips; it is shown once, last
- Autocrafting at a crafting table, your inventory grid, an AE2 crafting terminal (also AE2WTLib's wireless one), Tinkers' Crafting Station (a chest beside it counts as storage), a Sophisticated Storage or Backpacks crafting upgrade and Ars Nouveau's crafting lectern now runs on the server when the server has NEI Rewrite: the whole step is crafted in one tick instead of clicking item by item. A menu or mod the server cannot handle falls back to the clicks. A server owner can limit the server time one request may use with `autocraftMillisPerTick` in `config/notenoughitems-server.toml` (0 means no limit; a change applies within a second, no restart)
- A JEI ingredient that is neither an item nor a fluid (Mekanism's chemicals: gases, infusions, pigments, slurries) now shows in recipes, bookmarks and crafting chains, drawn the way JEI draws it and counted in mB like a fluid (the Shift view, a chain's totals). Bookmarks that hold one are kept across restarts. Productive Bees' bees show the same way, as JEI draws them, and are counted one at a time like items: a bee's information page, the advanced beehive and bee fishing recipes now show in NEI
- A recipe result that drops only with a chance below 100% (GregTech's ore byproducts, Create, Farmer's Delight, Thermal) is now marked as chanced in crafting chains: it is never counted as made, never supplies another recipe, and never shows as a leftover, and a bookmarked chanced result stays at 0 and keeps its flag across restarts
- Fixed: a crafting chain that contains the recipe of a tool that stays in the grid (a GregTech hammer) made one tool per use. It now makes one tool per its durability, and recipes that share the tool add up their uses
- Fixed: after G, a fluid the chain needs still showed under Missing Items in the Shift view. A filled bucket of that fluid in the inventory now counts as 1000 mB of it
- Crafting tree: middle click a box that is a tag (an ingredient that accepts several items) to switch the whole tree to the tag's next item; Shift + middle click goes back
- Holding Shift over a tag slot of a recipe shows all its accepted items, as many rows as fit on the screen; without Shift a line says how many there are when some are cut off
- Highlight Chain Items (Settings, bookmarks; off by default): in a chest or another storage NEI can pull from, slots holding items that a bookmarked crafting chain needs are coloured
- A bookmark made from a stack in the inventory keeps that stack's own data (enchantments, a name, damage) across restarts, and shows and gives that stack
- When autocrafting stops because an ingredient ran out, the message names it ("missing Stick for Wooden Pickaxe", "missing Stick and 2 more ...") instead of only the item being crafted
- Fixed: opening a recipe could fill the game log with over a million lines when a JEI recipe category fails on every recipe (JEI 15.59's grindstone category, the JEI All the Mods 9 Expert ships). NEI now stops reading such a category after 10 failures in a row and logs one warning
- Without JEI installed, NEI now runs JEI's plugin library itself (JEI's own code, MIT License, carried inside NEI's jar), so the recipes of every mod with a JEI plugin show up without JEI. Mods' recipe transfer and ghost slots also work without it: + fills AE2's pattern encoding terminal or a brewing stand, and a dragged item goes into an ME interface's config slots. With JEI installed, JEI is used as before
- As in NEI: a machine's recipe area says "Recipes" under the mouse, and a click or R opens that machine's recipes. These are the areas mods register for JEI: a furnace's arrow, NTM's machines (shredder, electric furnace ...), AE2's Inscriber
- Mods that call JEI now reach NEI, with JEI installed or not: a mod's "show recipes" opens NEI's recipe window (on an item, a fluid, or every recipe of a type), reading or setting JEI's search reads or sets NEI's search (AE2's terminal search sync), and asking JEI's item list or bookmarks what is under the mouse answers from NEI's panels. Before, these calls did nothing
- Items a mod takes out of JEI's item list are hidden from NEI's item panel too: AE2's debug tools, AE2's facades (unless its Show facades in REI/JEI/EMI item list setting is on), NTM's hidden items
- Tools > Data Dumps: All Handler Recipes writes every recipe as JSON lines (Combined, or Separate per recipe type), and the Item Panel dump has a PNG mode that writes each listed item's icon at a chosen size (Shift is needed over 16 million pixels in total)
- Middle click an item (the list, history, craftables or a bookmark) to drag it: it follows the mouse until the next click bookmarks it, puts it into another mod's ghost slot (one that mod registers for JEI), searches for it, or, in Cheat Mode, fills a slot of the open container. Escape ends the drag
- Fixed: the durability a crafting chain takes from a GregTech electric tool (an IV wire cutter ...) could change from one look to the next; it now uses GregTech's own damage per craft
- Fixed: a crafting chain counted an unbreakable tool that stays in the grid (GregTech's neutronium hammers, files, saws ...) as used up by every craft, so it asked for 18 hammers instead of one. It now needs one of each, as in NEI
- Fixed: with older JEI versions (such as 15.59, the one All the Mods 9 Expert ships) NEI could not turn JEI's item list off, so both item lists showed at once
- Fixed: Shift + Ctrl on the quantity field's wheel and buttons steps by 10, as in NEI (Shift wins), not by 64

## 1.3.2

- Cheat Mode: G over a crafting chain group's strip gives what the chain still lacks of its ingredients (the Missing Items of its Shift tooltip) and what its machine or furnace steps make, which autocrafting cannot, so the group can be autocrafted. A tool comes as enough tools for the durability the chain takes, a fluid as filled buckets. Rebindable under Controls; the Alt help lists it only in Cheat Mode
- Alt help: the group strip lists Shift + A (Remove Group); an item whose recipe fits the open crafting grid lists Shift + S (Fill Crafting Grid) and Shift + Ctrl + S (with quantity); an item with a favorite recipe lists Shift + F (Save Recipe Tree), which now also works over the craftables panel
- Fixed (1.20.1): NEI rebuilt its whole recipe index again and again while the craftables panel, autocrafting or a recipe window was in use (up to a second per rebuild in big packs such as GregTech), and on every frame while Show Handler Icon drew the bookmarks (the game stood still with the inventory open). It is now rebuilt only when the server sends its recipes (joining a world, /reload)
- Fixed: a crafting chain's bookmark group tooltip listed intermediate items under both "Crafting Chain" and "Ingredients". Its amounts now follow NEI: what the chain still needs
- Bookmark group tooltip: a tool that stays in the grid and wears down (GregTech's hammers, files, saws ...) shows the durability the whole chain takes from it, in blue, instead of a count of tools
- Fixed: fluids were missing from the item list (water too). A fluid is now hidden only when a mod lists an item with exactly the fluid's name in its place (NTM - Continuum's droplets)
- Fixed: NTM's fluid packs, barrels and tanks were counted as millibuckets of fluid (one Packaged Natural Gas as 32000 mB). Only items named like a fluid count in mB now
- As in NEI: a stack held over NEI's panels shows the tooltip "Delete Item" when a click deletes it, and no tooltip when a click drops it. It is deleted in Cheat Mode or in creative mode (NEI's rule), and the panels leave it alone while you sort bookmarks or autocrafting runs
- As in NEI: Page Up / Page Down over the item panel or the bookmarks turn that panel's page (rebindable)
- With JEI: its information pages (item descriptions other mods add) are shown, as NEI's Information handler does; before, they were left out

## 1.3.1

- Fixed: from the second cheat click on, the stack NEI gave you was thrown into the world as soon as you let go of the mouse (the same happened to any stack on the cursor clicked over NEI's panels)
- As in NEI: clicking a panel while holding a stack deletes it in Cheat Mode (or Utility Mode with Delete), a right click deletes one item; otherwise the stack is dropped. Over a panel, the held stack's tooltip says "Click to delete" / "Click to drop"
- Cheat Mode: a click on a fluid gives its bucket, as JEI does (fluids without a bucket still open their recipes)
- The `+` and autocrafting fill several sets when a recipe uses a tool that stays in the grid (GregTech's hammers, files, saws ...), as many as the tool has durability left; before, one craft at a time
- Fixed: with an older JEI 15 than NEI is built with (JEI 15.20 in All the Mods 9), NEI's item list stayed empty

## 1.3.0 (1.20.1, Forge and Fabric)

- After joining a world, a chat message asks you to report issues on GitHub (the word is a link); its "Turn off this message" link switches it off, Inventory > Release Notice in the settings switches it back on
- New Report Issues button on the first settings screen: opens NEI Rewrite's issue tracker on GitHub
- Fixed: the settings screen did not show button rows (Tools > Data Dumps)
- The cheat toolbar keeps clear of what other mods draw beside the inventory (the FTB Quests / FTB Teams sidebar buttons, areas mods register with JEI, other mods' widgets): a button that would cover one moves to the next free spot, and the bookmark panel starts below the toolbar's last row
- As in NEI, Tools > Data Dumps: Item Panel can be written as CSV, NBT or Json and NEI Handlers as CSV or Json (the mode button left of Dump)
- As in NEI: holding Shift over a crafting chain group's strip shows Required Crafts, Missing Items and the Ingredients you already have (compared with your inventory; unlike NEI, intermediate items in your inventory do not lower the crafts)
- The scroll bars of the recipe window (infinite scroll, the machines column in Scroll mode) can be dragged
- Fluids that their mod shows as an item of its own (NTM - Continuum's droplet): NEI shows that item's icon, name and tooltip, R / U find its recipes, and NEI's own duplicate entry of the fluid is left out of the item list
- Fluids without a block (GregTech) are named as their mod names them ("Bio Diesel") instead of by their id
- The greyed out rows of the settings screen now work (all but Tools > Load handlers / catalysts from Config, which read 1.7.10 files). Every new option starts at NEI's default:
  - As in NEI, Search Widget: Widget Position (Center / Right), Hide Until Searching, Autofocus (No / Yes / Extended), Search Format (Old Format swaps % and @ and resets the search modes)
  - As in NEI, Bookmarks Panel: Visibility, REI Style Animation (new bookmarks pop up), Show Recipe Tooltips in Bookmarks (a bookmarked recipe's result shows the recipe), Show Recipe Marker (R / background) and its colour, Show Handler Icon, Bookmark items with recipe, Bookmark recipe with count, Tree Zoom without Ctrl; hovering a crafting chain group's strip lists what the chain makes and needs
  - As in NEI, Recipes GUI: JEI Style Tabs, Creative or JEI tab style, JEI Style Recipe Catalysts (None / Grid / Scroll; None also stops a machine's uses from listing everything it makes, as Ctrl does), Cycled Ingredients Tooltip ("Accepts following" grid), Use Infinite Scroll, Max Height, Require holding shift to move items when overlaying recipe, Scroll Pages, Stop cycling while hovering (Shift always stops it), Handler Info Widget (Shift + D)
  - As in NEI, Favorites: Visibility, Show Recipe Tooltips in Right Panel / in Recipe Gui, Generate Single-Recipe Favorites, Depth
  - As in NEI: Item Panel Scale, Show Fluid Temperature / State, Lock overlays between dimensions, World > Panels Settings (drag the bookmark and item panels' edges)
  - Commands: the toolbar and the give action send the command templates of the Commands page (defaults are today's commands, e.g. `/weather {1}`); a template that does not start with `/` turns its button off, as in NEI
  - As in NEI, Tools > Data Dumps: Items, Blocks, Potions, Enchantments, Biomes, Item Panel and NEI Handlers write CSV files to `dumps/`
- New option "Require holding shift to move items when overlaying recipe" (off by default here, NEI's default is on): on, a plain click on a crafting recipe's `+` only shows the recipe faded in the crafting grid and Shift + click moves the items. Off, a click moves as many sets as fit, Ctrl + click one set
- Fluid tooltips in NEI's panels now show what the fluid's mod says about it (NTM's traits, fuel values, help line), read through JEI's fluid tooltip on Forge 1.20.1 / Fabric's fluid tooltip. NEI's Temperature / State lines are shown only for vanilla fluids (water, lava)
- U on a machine lists the recipes it makes whatever JEI Style Recipe Catalysts is set to (NEI ties this to the column; here None only hides the column). Ctrl while looking up still leaves them out
- Fixed: Shift + the bookmark key over a recipe kept its amounts; as in NEI it does so only with Ctrl or with "Bookmark recipe with count" on
- As in NEI: Inventory settings have the Utilities row (which toolbar buttons Utility Mode shows) and the Gamemodes row (which gamemodes the gamemode button cycles through, now with Adventure), the options Show Hotkeys and Show Hotkeys Help Text, and NEI's dark slate buttons
- As in NEI: the wrench button has three modes, Recipe, Utility and Cheat Mode, shown by a white, gold or red wrench; Ctrl + click on it cycles them and its tooltip says which is on. Utility Mode shows the toolbar's Delete and Magnet buttons, also in survival
- As in NEI: World > Highlight Tooltips is a screen with a Shown / Hidden button and a sample box you drag to place the tooltip; World > Presets List opens the presets window
- As in NEI: the item panels leave out the slots under the potion effect boxes of the inventory (option "Ignore overlap with potion effect HUD" under Inventory > Bookmarks Panel turns it off)
- As in NEI: holding Alt over an inventory slot shows one box (name, hotkeys, the item's other lines) instead of vanilla's tooltip plus a second box; vanilla's slot tooltips and the effect boxes are no longer covered by the panels
- The settings screen follows NEI's option tree and wording: Inventory / World pages, NEI's page order, labels and button texts (Enabled / Disabled, Top / Bottom, Show / Hide ...)
- The settings are now a full screen like NEI's options screen (list with the dirt bands and a scrollbar, Back button, item sorter page), instead of a window over the inventory. Not included: NEI's per-world overrides (W buttons, the Global button is shown greyed) and the panel-drag screen
- As in NEI: the settings have every page of NEI's options screen (Inventory, World, Commands, Tools) in NEI's order. Options that NEI Rewrite has no feature for yet are shown greyed out and do nothing, so the screen can be compared with NEI's
- The item panels, the history / craftables rows and the bookmark panel keep away from what other mods draw beside the inventory (the sidebar buttons of FTB Quests / FTB Library, a recipe book, buttons other mods add): item slots under such an area are left out and clicks there go to the other mod, the bookmark panel shrinks to the biggest free rectangle of its edge. Areas come from the exclusion areas mods register with JEI plus any visible widget that sticks out of the inventory window
- New option "UI Style": NTNH-Approximate (default, slate buttons that approximate the look of the NTNH pack), GTNH-Modernity (the dark buttons of Modernity-GTNH) or Vanilla (classic grey). NEI takes this look from the resource pack's button texture
- As in NEI: the + closes the recipe window as soon as anything was put into the grid (before, a recipe with a missing ingredient kept it open)

## 1.1.2 (1.20.1, Forge and Fabric)

First release for Minecraft 1.20.1, with everything of the 1.21.1 version (1.0.0 to 1.1.2). One code base for both loaders
(`common/`) with a small glue module for each. JEI 15 is required (NEI does not work without it: JEI's own panels would overlap
NEI's).

- Everything of the 1.21.1 version: item panel and search, recipe and usage lookup, recipe transfer, bookmarks, crafting trees,
  subsets, cheat tools, extended creative inventory, the T key for AE2 terminals, favorites per result, fluid amounts
- JEI bridge: recipes of modded machines, recipes of fluid display items and the `+` in modded crafting screens come from JEI 15.
  JEI 15 has no switch to turn its GUI off, so NEI turns JEI's ingredient list and bookmark overlay off through JEI's own toggle
  state and takes the room of JEI's buttons away (the reflection is guarded: if JEI changes, NEI logs it and carries on)
- JEI fluid ingredients (Forge fluid stacks, Fabric fluids) become NEI's fluid display items, with their amount
- Mods that show every fluid as one item with NBT (NTM Continuum's `hbm:fluid_icon`): each fluid keeps its own id; history records the fluid
- Forge: packets are optional channels (a client or server without the mod can still connect); the container screen's frame comes
  from Forge's own getters. Key mappings are GUI-only, so NEI's keys never take a game key
- Fabric: NEI's key and mouse listeners run before JEI's; keys NEI or JEI bound to the same key as a game control (A = walk left) are
  given back to the game; the creative inventory shows NEI
- Items are NBT in 1.20.1 (not data components): fluid and item identity use the stack's tag
