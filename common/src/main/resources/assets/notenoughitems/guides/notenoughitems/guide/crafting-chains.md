---
navigation:
  title: Crafting chains
  position: 6
---

# Crafting chains

A crafting chain is a group of bookmarked recipes that NEI links together, so the amounts add up through every step. Say you want ten pistons: the chain works out the planks, cobblestone, iron and redstone behind them.

## Groups

The thin strip left of the bookmarks shows your groups.

- Drag along the strip with the left button to put rows into a group, and with the right button to take rows out.
- Click the strip to switch the group between a grid and a to-do list with one item per row.
- **Alt + click** collapses it, **Shift + A** removes it, **Shift + drag** moves it, and **Ctrl + wheel** changes how many times it is made.
- **V** over the strip pulls its items from the open chest, and **Shift + V** pulls only what is missing.
- **Ctrl + L** sends the group to chat. Players who also have NEI Rewrite can click the message to add it to their own bookmarks.

## Making a group a chain

Right click the strip. It turns green, and its bookmarked recipes are linked.

Hover the strip to see what the chain makes and what it needs. Holding Shift adds the required crafts, the missing items and what you already have. A tool that wears down, like a GregTech hammer, shows the durability the chain takes from it. After **G**, a filled bucket in your inventory counts as 1000 mB of its fluid.

![A crafting chain's hover tooltip with Shift held, listing the required crafts and the missing items](images/chain-tooltip.png)

## The crafting tree

Press **T** over a chain's strip, or **Shift + T** over a recipe's heart, to see the chain as a tree. Each recipe is a box, and the boxes of its ingredients hang below it.

- The wheel scrolls, Shift + wheel scrolls sideways and Ctrl + wheel zooms. Drag the background to move around.
- Ctrl + wheel over a top box changes how many to make.
- Click a box for its recipes (left) or uses (right). The + in that window makes that recipe the box's recipe.
- Middle click a box that is a tag to switch the whole tree to the tag's next item. Shift + middle click goes back.
- The small recipe icon in a box's corner removes its recipe, and the arrow under a box hides or shows everything below it.
- The toolbar can use your inventory for the maths, fit the tree to the window, collapse or expand it, show a stats panel, save the tree as a PNG in `screenshots/`, and send the group to chat.

![The crafting tree with its stats panel at the bottom](images/crafting-tree.png)

## Autocrafting

With a crafting table or your inventory open, **Shift + C** over a bookmarked recipe, a chain, or a recipe in the recipe window crafts it, one step at a time from the bottom up. **Shift + Ctrl + C** crafts only what is missing.

- When something is missing, NEI stops and names it in chat.
- Machine and furnace steps can't be autocrafted. In Cheat Mode, **G** over the chain gives their results.
- A tool that stays in the grid is used for as many sets as its durability allows.
- On a server that has NEI Rewrite, the crafts run on the server, one step per tick. That covers AE2 crafting terminals, Tinkers' Crafting Station, Sophisticated crafting upgrades and Ars Nouveau's lectern.
- Servers pace it, as GTNH does. Autocrafting starts at 8 crafts a second and speeds up to 256 within about ten seconds. Changing recipe halves the speed again. Single player and operators are never slowed.

## Filling the grid by hand

**Shift + S** over an item fills the open crafting grid with its bookmarked or favorite recipe. Add Ctrl to use the bookmark's amount.
