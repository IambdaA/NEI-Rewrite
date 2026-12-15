---
navigation:
  title: The item list
  position: 2
---

# The item list

## Moving around

- Turn pages with the arrows above the list, the mouse wheel, or **Page Up / Page Down** over the list.
- The quantity field under the list sets how many items a cheat click gives. Type digits, use the wheel, or click the - and + buttons. Shift makes the steps 10 and Ctrl makes them 64.
- **Shift + Z** turns on item zoom, which draws the item under the mouse large beside the window.
- The item sort page of the settings orders the list: Minecraft first, by mod, by id, or by name.

## Subsets

The bar at the top centre holds menus of item groups: by mod, tools, armour, and whatever other mods add.

- Left click a subset to show it and right click to hide it.
- Double click a subset to show only that one. Double click the bar to show everything again.
- Inside a menu, left click shows one item and right click hides it. Ctrl + click gives it in Cheat Mode, and Shift + click searches for it.

Hidden items are saved in `config/notenoughitems-hidden.txt`.

## Collapsible items

Similar items such as spawn eggs, music discs and potions share one slot so they don't flood the list. **Alt + click** opens or closes a group. The groups are search lines in `config/notenoughitems-collapsible.txt`, and you can edit them.

If you used the Collapsible Groups mod, keep your groups. NEI reads the mod's files itself: everything in `config/collapsiblegroups/groups`, and the default groups inside the mod's jar if the jar is still in `mods` (a `.disabled` jar is fine). Groups you switched off in the mod's editor stay off. On 1.20.1, KubeJS client scripts that use `CGEvents.groups` work as well. With the mod installed, the Groups Editor button on the collapsible items page of NEI's options opens its editor (its group previews stay empty under NEI).

## Presets

*World > Presets List* in the settings holds named lists of items. A preset can hide its items, remove them along with their recipes, or turn into a subset or a collapsible group of your own.

## Panels under the list

- **History** shows the items whose recipes or uses you looked up.
- **Craftables** is off by default (*Inventory > Craftables Panel*). It lists what you can craft right now from your inventory, favorites first.

## Good to know

- Mob spawners show their mob.
- Some things are neither items nor fluids but come from JEI plugins, like bees or chemicals. They appear after the items of their mod. *Show Non-Item Ingredients* on the *Inventory* page turns them off.
- **Middle click** an item to pick it up. It follows the mouse until your next click, which bookmarks it, searches for it, or drops it into another mod's ghost slot. In Cheat Mode it fills a slot of the open container. Escape cancels.
- Click NEI's panels with a stack on your cursor and the stack is deleted in Cheat Mode or creative mode (a right click deletes one item). Otherwise the stack drops. The tooltip says which will happen.
