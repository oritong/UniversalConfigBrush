---
navigation:
  title: Universal Config Brush
  icon: universal_config_brush
  position: 0
item_ids:
  - config_brush:universal_config_brush
---

# Universal Config Brush

<RecipeFor id="config_brush:universal_config_brush" />

## Basic Controls

| Input | Action |
| --- | --- |
| **Sneak + Right-Click Block** | Copy configuration |
| **Right-Click Block** | Apply active configuration |
| **Sneak + Right-Click Air** | Clear active configuration |
| **Sneak + Left-Click** | Cycle painting mode |
| **Hold <KeyBind id="key.config_brush.radial_menu" />** | Open 8-slot preset radial |
| **Sneak + Scroll** | Cycle saved presets |
| **Alt + R** | Toggle relative facing |
| **Alt + C** | Toggle auto-insert items |
| **<KeyBind id="key.config_brush.undo" />** | Undo last stroke |

> On multipart blocks (such as cable panels or stacked pipes), aim directly at the specific part to copy or apply it individually.

## Painting Modes

**Sneak + Left-Click** while holding the <ItemLink id="config_brush:universal_config_brush" /> to cycle modes:

- **Single**: Applies to one target per right-click.
- **Drag Paint**: Hold Right-Click and sweep across targets; the entire stroke counts as one undo step.
- **Box Select**: Right-Click two opposite corners to apply to all compatible blocks inside. Right-Click air or Sneak + Right-Click to cancel the first corner.

## Preset Radial Menu

Hold <KeyBind id="key.config_brush.radial_menu" /> and aim at a slot:

- **Left-Click**: Save the active configuration into that slot.
- **Right-Click**: Clear that slot.
- **R / C**: Toggle relative facing / auto-insert items without switching presets on release.
- **Release Key**: Load the highlighted preset.

## Preview Outlines

| Color | Status |
| --- | --- |
| <Color id="green">Green</Color> | Ready to apply |
| <Color id="gray">Gray</Color> | Already matches active configuration |
| <Color id="yellow">Yellow</Color> | Applies settings, but required items are missing from inventory |
| <Color id="red">Red</Color> | Incompatible target |
| <Color id="aqua">Aqua</Color> | Sneak copy preview showing the exact target to copy |
