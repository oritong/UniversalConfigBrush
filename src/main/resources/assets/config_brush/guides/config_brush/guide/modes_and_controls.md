---
navigation:
  title: Modes, Presets & Undo
  icon: universal_config_brush
  position: 10
---

# Modes, Presets & Undo

## Painting Modes

Sneak + Left-Click while holding the <ItemLink id="config_brush:universal_config_brush" /> to cycle between three painting modes:

- **Single**: Applies the active configuration to one block or sub-block target per right-click.
- **Drag Paint**: Hold Right-Click and sweep across machines, AE2 parts, or stacked pipe heads. The entire drag stroke merges into one undo step.
- **Box Select**: Right-Click two opposite corners to apply to all compatible blocks inside the 3D selection box. Right-Click air or Sneak + Right-Click to cancel an active anchor.

## Preset Radial Menu

- Hold <KeyBind id="key.config_brush.radial_menu" /> to open the 8-slot preset wheel.
- **Left-Click** a slot to save the active configuration; **Right-Click** a slot to delete it; release the key over a slot to load it.
- Use **Sneak + Mouse Scroll** to cycle saved presets without opening the wheel.

## Live Preview & Crosshair HUD

While holding a loaded brush, aiming at a target shows a tight wireframe box and status indicator:

- <Color id="green">Compatible</Color>: Target accepts the configuration and has pending changes.
- <Color id="gray">No Change</Color>: Target already matches the active configuration.
- <Color id="yellow">Partial</Color>: Virtual settings apply, but some physical upgrades or modules are missing from your inventory.
- <Color id="red">Incompatible</Color>: Target is a different configurable block (hold Sneak to switch into copy preview).
- <Color id="aqua">Sneak Capture Preview</Color>: Holding Sneak with an empty or loaded brush highlights any copyable machine, AE2 panel, or MI pipe head in cyan with its exact target name.

## Options & Undo

- **Auto-Insert Items**: Toggles whether physical upgrades, modules, and dyes are automatically pulled from inventory when pasting.
- **Relative Facing**: Remaps directional I/O faces relative to the source and target machine's front facing.
- **Unified Undo**: Press <KeyBind id="key.config_brush.undo" /> (or `Ctrl + Z`) to restore previous configurations and refund any inserted items from the last Single, Drag Paint, or Box Select action.
