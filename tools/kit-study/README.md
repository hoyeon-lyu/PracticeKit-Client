# Kit layout study (PracticeKit 1.7.0)

How the 1.7.0 kit inventories were decided: slot by slot, from real players' hotbars and inventories.

## Sources

- `layout.tsv` / `frames_list.tsv`: YouTube videos per kit (search results for each kit name + "hotbar", "inventory
  layout", "kit", and gameplay videos). `L` rows are layout/hotkey guides (4 frames each, at 15/35/55/75 %),
  `G` rows are gameplay (1 frame at 40 %). About 590 frames in total.
- MCPVP.CLUB public kit previews and one verified full SMP inventory frame (the netherite/SMP kit copies it slot by slot).
- MCTiers-compatible Golden Head plugins for the Golden Head numbers (Regeneration III 5 s, Absorption II 2 min,
  10 s cooldown) and the Hypixel UHC recipe (`SkullOwner: PhantomTupac`) for its skin.

## Tools

- `grab.sh`, `grabchunk.sh`: fetch single 720p frames with yt-dlp `--download-sections` (no full downloads),
  split across workers, with a stop time.
- `sheets.py`: crops the hotbar (`crop=680:160:300:560` of 1280x720) and builds contact sheets per kit, which were
  read by eye (about 330 hotbars).
- `detect_inventory.py`: an OpenCV edge/template detector for the open-inventory screen. It was dropped: it could not
  separate the player inventory from chests, ender chests and the creative screen reliably (a chest scored 0.43
  against 0.27 for a real inventory), so full-inventory evidence came from hand-checked frames only.
- `inv_list.tsv`: the frames that were checked as real inventories.

## Rules taken from the data

- Hotbar: weapon in slot 1; the kit's main consumables in fixed slots; totem in the last slot when the kit has totems.
- Refills go in the column right above the hotbar slot they refill (the row just above the hotbar first).
- Potion kits fill the rows from the bottom up; offhand shield for sword/axe kits, totem for crystal/cart kits,
  golden apples for netherite pot.
