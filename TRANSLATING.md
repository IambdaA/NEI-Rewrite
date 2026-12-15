# Translating NEI Rewrite

NEI Rewrite shows English text unless a translation exists for the player's game language. Anything that isn't
translated falls back to English, so a partial translation is fine.

## What to do

1. Fork this repository and open the branch for the newest Minecraft version (the default branch). The lang files
   are the same on every branch, so you only need to translate once. The maintainer carries the file over to the
   other versions.
2. Open `common/src/main/resources/assets/notenoughitems/lang/`.
3. Copy `en_us.json` to a file named after your language, in lowercase: `de_de.json`, `fr_fr.json`, `pt_br.json`,
   `zh_cn.json`. The code is the one in the game's language menu. If the file already exists, edit it.
4. Translate the values (the text on the right). Leave the keys (on the left) alone. You can delete lines you
   don't translate.
5. Open a pull request. A check runs on it and lists any mistake.

Not comfortable with Git? Open a [translation issue](../../issues/new?template=translation.yml) and paste the
file there.

## Rules

- Keep every placeholder: `%s`, `%d`, `%1$s`, `{0}`, `{1}` and so on. They are replaced with numbers and names in game.
  Move them if your language needs another word order. `%%` shows a single `%`.
- Keep the file in UTF-8, and keep each value on a single line.
- Short is better. Many strings sit on small buttons and tooltips.
- Use the words Minecraft's own menus use in your language (for example for "recipe" and "bookmark").
- Item names, mod names and key names such as `Shift` come from the game and mods, not from this file.

## Check your file

With Python 3 installed, run this from the repository root:

```bash
python3 .github/check_lang.py
```

It reports unknown keys, changed placeholders and broken JSON, and how many keys your file covers.

## Notes for the maintainer

Merge a translation into `SingleTree/src/common/src/main/resources/assets/notenoughitems/lang/`. The build copies it
into every version. A new English string shows as English in other languages until someone translates it.
