---
navigation:
  title: Auto-Insert & Anti-Dupe
  icon: universal_config_brush
  position: 20
---

# Auto-Insert & Anti-Dupe

The <ItemLink id="config_brush:universal_config_brush" /> strictly separates **virtual settings** from **physical items** so configurations never duplicate upgrades or modules.

## Virtual Settings (Free)

These are always copied and pasted without consuming items:

- Redstone modes, side I/O configurations, auto-eject flags, and priorities.
- Ghost filter slots (stored at count 1 as pure filter markers).
- Slot locks, capacity limits, frequency channels, and machine modes.

## Physical Consumables (Synced Safely)

When **Auto-Insert Items** is enabled in Survival mode, physical upgrades, cards, modules, and dyes are synchronized via an anti-dupe transaction:

- Required items are extracted from your player inventory (and supported backpack/storage containers).
- Excess or replaced upgrades already inside the target machine are returned to your inventory (or dropped safely if full).
- If you lack some required items, virtual settings still apply and the target shows a <Color id="yellow">Partial</Color> status listing the exact missing items.
- In Creative mode, physical consumables are inserted without depleting inventory.

## Safe Undo Refund

Pressing <KeyBind id="key.config_brush.undo" /> extracts only the exact physical items that the brush actually inserted into each target and returns them to you, preventing item loss or duplication if you manually removed items afterward.
