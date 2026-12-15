---
navigation:
  title: Search
  position: 3
---

# Search

Press **F** to jump to the search field and start typing. Words separated by a space must all match. **Up / Down** steps through earlier searches, and the text is coloured by what each part means.

## Prefixes

| Type | To search |
| --- | --- |
| `iron` | item names |
| `@mekanism` | mod names |
| `#fire` | tooltips |
| `&minecraft:stone` | registry ids |
| `$ingots` | item tags |
| `%tools` | subsets |
| `=fe2o3` | chemical formulas: the formula line in an item's tooltip (GregTech Modern), and JEI chemical names |

A `#` search reads only the tooltip lines under the name, so `#iron` won't list every item called iron.

## Combining

- `-word` or `!word` leaves matches out.
- `"two words"` keeps the space.
- `a b | c` means (a and b) or c.

In the recipe window's search (the magnifier), `<` searches ingredients, `>` results and `^` the other stacks such as stations. `a | b` matches either side, and `!word` drops every recipe that has an item matching *word*. Hold **Shift** over the magnifier for the full list.

So `@minecraft #fire -sword` finds Minecraft items whose tooltip mentions fire, minus swords.

## Search modes

Out of the box, your text is a regular expression. *Search > Search Mode* has three others:

- **Plain** is ordinary text.
- **Extended** adds `?` for one character, `*` for anything, and `r/regex/` for a regular expression.
- **Extended+** adds `{ }` groups, `/regex/` and `\` escapes.

Each prefix can be set to Always (also searched without the prefix), Prefix or Never. A space can mean AND, a plain space, or AND-X, where every word has to match the same kind of text. *Search Format: Old Format* swaps `%` and `@`.

## Other options

- Widget Position puts the field in the centre or on the right.
- Hide Until Searching keeps the list empty until you type.
- Autofocus.

With an Applied Energistics terminal open, its search field and NEI's follow each other, whichever one you type in.

![A search for @minecraft #fire -sword, coloured by what each part means](images/search.png)
