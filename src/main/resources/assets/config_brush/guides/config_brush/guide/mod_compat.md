---
navigation:
  title: Mod Compatibility
  icon: universal_config_brush
  position: 30
---

# Mod Compatibility

Universal Config Brush includes native soft-dependency adapters for major tech and storage mods alongside vanilla blocks and custom datapack whitelist rules.

<OptionalSection modId="ae2">

## Applied Energistics 2

- **Single-Panel Selection**: Aiming at a panel part on a cable bus (such as an ME Interface, Export Bus, Import Bus, Storage Bus, or Pattern Provider) selects and highlights only that specific panel instead of the full 6-sided cable block.
- **Native P2P Memory Card Behavior**: Aiming at any P2P Tunnel (including addon Multi-P2P and Pattern P2P tunnels) delegates Sneak + Right-Click and Right-Click directly to native AE2 Memory Card frequency linking and output binding.
- **Upgrade Cards**: Physical upgrade cards are synced safely via Auto-Insert and refunded on Undo.

</OptionalSection>

<OptionalSection modId="modern_industrialization">

## Modern Industrialization

- **Stacked Pipe Single-Head Selection**: Follows MI's multi-pipe stacking geometry (up to 3 pipes per block). Aiming at an Item Pipe or Fluid Pipe connection head highlights, copies, and pastes only that single head, and allows pasting across different facing directions.
- **Machines**: Copies output facing (with Relative Facing support), auto-extract toggles, item/fluid slot locks and capacity caps, active multiblock shape, and physical upgrades/modules/casings.

</OptionalSection>

## Supported Mod Ecosystem

Built-in adapters automatically activate when their mods are installed:

- **Logistics & Storage**: Applied Energistics 2 (and ExtendedAE / AdvancedAE / MegaCells / MAE2), Refined Storage 2, Functional Storage, Sophisticated Storage, LaserIO, Pipez, EnderStorage, DimStorage, Super Factory Manager.
- **Tech & Automation**: Modern Industrialization (and Extended Industrialization), Mekanism, Create, Industrial Foregoing, Ender IO, Flux Networks, Powah, Oritech, PneumaticCraft, Modular Routers, Hostile Neural Networks, Productive Bees, Extreme Reactors, Actually Additions, Immersive Engineering, Iron Furnaces, Just Dire Things.
- **Shared Libraries & Datapacks**: Titanium, McJtyLib, CyclopsCore, plus custom JSON whitelist rules under `data/<namespace>/config_brush/whitelists/`.
