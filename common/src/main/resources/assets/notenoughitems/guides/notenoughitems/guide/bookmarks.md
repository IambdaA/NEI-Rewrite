---
navigation:
  title: Bookmarks
  position: 5
---

# Bookmarks

Bookmarks live in the panel on the left. **B** shows or hides it. Anything you will want again, an item or a whole recipe, can sit there until you are done with it.

![The bookmark panel with items and recipe bookmarks, and the page row at the bottom](images/bookmarks.png)

## Adding and removing

- **A** over an item bookmarks it. **A** over a bookmark removes it. **Ctrl + A** bookmarks it with its amount.
- In the recipe window, **Shift + A** bookmarks the item together with its recipe, and **Ctrl + Shift + A** keeps the recipe's amounts too.
- A bookmark that remembers a recipe carries an R, or the recipe type's icon if *Show Handler Icon* is on. **Shift + A** over it drops the recipe and keeps the item.
- A bookmark made from a stack in your inventory keeps that stack's data (enchantments, a name, damage) across restarts.

## Using them

- Click a bookmark to see its recipes or uses. In Cheat Mode it gives the item instead.
- **Ctrl + wheel** changes the amount, and **Ctrl + Alt + wheel** changes it in bigger steps.
- **Shift + drag** moves a bookmark.
- The arrows at the top turn pages. The row at the bottom switches between separate lists, and there is always an empty one after the last.
- The **P** button next to that row pulls every bookmarked item out of the open chest. Shift + click takes only what you are missing. **V** over a bookmark does the same for one item.

## The page label

The "1/1" at the top of the panel is more than a counter. Hover it for the *Bookmarks Group* tooltip, and hold Alt to see its keys. Click it to switch the view, Alt + click to fold the group, and right click to turn the group into a crafting chain. Ctrl + wheel changes amounts and the pull key pulls its items. While the group is a chain, the label gets green brackets.

[Crafting chains](crafting-chains.md) picks up from there.

## Options

World Specific keeps separate bookmarks per world or server. You can also set the pop-up animation, recipe tooltips, the recipe marker and its colour, and *Highlight Chain Items*. That last one is off by default. With a chest or other storage open that NEI can pull from, it colours the slots holding items a bookmarked chain needs.

Bookmarks are saved in `config/notenoughitems-bookmarks.txt`.
