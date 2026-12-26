# Modded Compatibility Status (1.21.1 NeoForge)

All optional adapters load strictly via `ModList.isLoaded(...)` and cached defensive reflection (`ReflectiveBridge`). No compile-time dependency on optional mods is required, and no adapter simulates right-clicking another mod's config card item.

## Adapter Matrix

| Mod ID | Adapter Class | Priority | Integration Method | Virtual Configs | Physical Consumables (Undo-Safe) |
| --- | --- | --- | --- | --- | --- |
| `ae2` (+ `extendedae`, `advancedae`, addons) | `Ae2ConfigAdapter` | 1000 | Native Memory Card API Bridge (`exportSettings`/`importSettings`, `player = null`) | `IConfigManager` settings, priority, `ConfigInventory` ghost filters, P2P frequency, non-item `EXPORTED_*` settings (upgrades/patterns stripped) | Upgrade cards via `IUpgradeableObject` + `UpgradeSyncHelper` (extracted on undo) |
| `mekanism` (+ addons) | `MekanismConfigAdapter` | 1000 | Native `IConfigCardAccess` Capability Bridge (`Capabilities.CONFIG_CARD`) | Sanitized config card NBT (`configurationDataSet()`), 6-side IO with relative facing, auto-eject, redstone control, dump mode | Speed, Energy, Filter, Chemical, Muffling, Anchor, Stone Generator upgrades via `TileComponentUpgrade` (extracted on undo) |
| `modern_industrialization` (+ `extended_industrialization`) | `ModernIndustrializationAdapter` | 1000 | Dedicated Adapter (aligned to MI/EI `ConfigCard` structure) | Output facing (relative), auto-extract items/fluids, item/fluid slot locks & capacity caps, redstone polarity, multiblock `ActiveShapeComponent`, pipe priority/filters | Upgrades, redstone/overdrive modules, hull casings, item pipe upgrade stacks (extracted on undo) |
| `industrialforegoing` | `IndustrialForegoingAdapter` | 1000 | Dedicated Adapter (`machine_settings_copier` model) | 6-side IO (relative), redstone mode, range, show-area, filter flags | Speed, Efficiency, Processing, Range addons (extracted on undo) |
| `hostilenetworks` | `HostileNeuralNetworksAdapter` | 1000 | Dedicated Adapter | Loot Fabricator selected drops per data model (`saved_selections` / `currentSel`) | None (never copies matrices, energy, or crafted output) |
| `productivebees` | `ProductiveBeesAdapter` | 1000 | Dedicated Adapter | None | Beehive upgrades (Simulation, Speed, Productivity, Omega, etc.) via `upgradeHandler` (extracted on undo) |
| `functionalstorage` | `FunctionalStorageAdapter` | 1000 | Dedicated Adapter | Drawer lock state, `DrawerOptions` render flags | Storage & utility upgrades (extracted on undo; never copies stored items) |
| `sophisticatedstorage` | `SophisticatedStorageAdapter` | 1000 | Dedicated Adapter | `MemorySettingsCategory`, slot locks, sort/filter flags | Storage upgrades via `UpgradeHandler` (extracted on undo; never copies stored items) |
| `laserio` | `LaserIoAdapter` | 1000 | Dedicated Adapter | Per-side card channel, redstone, priority, ghost filter config | Laser cards (extracted on undo) |
| `enderstorage` | `EnderStorageAdapter` | 1000 | Dedicated Adapter | 3-color frequency (`DyeColor` triplet) | 1 matching dye per changed channel (`allowPartial = false`; non-extractable on undo) |
| `dimstorage` | `DimStorageAdapter` | 1000 | Dedicated Adapter | 3-color frequency (`DyeColor` triplet) | 1 matching dye per changed channel (`allowPartial = false`; non-extractable on undo) |
| `bigreactors` | `ExtremeReactorsAdapter` | 1000 | Dedicated Adapter | Control rod insertion (0..100%), solid/fluid access port & turbine fluid port `IoDirection` | None |
| `actuallyadditions` | `ActuallyAdditionsAdapter` | 1000 | Dedicated Adapter | Pulse/redstone mode, whitelist/filter flags (Auto Placer/Breaker, Dropper, Collector, Laser Relay) | None |
| `immersiveengineering` | `ImmersiveEngineeringAdapter` | 1000 | Dedicated Adapter | `IConfigurableSides` 6-side IO (relative), `IRedstoneControl` inversion | None |
| `create` | `CreateConfigAdapter` | 1000 | Dedicated Adapter | Existing Create virtual settings | Existing Create handling |
| `fluxnetworks` | `FluxNetworksAdapter` | 1000 | Dedicated Adapter | Network/priority/surge/limit settings | None |
| `refinedstorage` | `RefinedStorage2Adapter` | 1000 | Dedicated Adapter | RS2 filter/redstone/priority settings | RS2 upgrades |
| `pipez` | `PipezConfigAdapter` | 1000 | Dedicated Adapter | Pipe mode/filter/redstone settings | Pipe upgrades |
| `enderio` | `EnderIoConfigAdapter` | 1000 | Dedicated Adapter | Machine IO/redstone/conduit settings | Conduit upgrades |
| `oritech` | `OritechConfigAdapter` | 1000 | Dedicated Adapter | Machine side/redstone settings | Addons |
| `powah` | `PowahConfigAdapter` | 1000 | Dedicated Adapter | Redstone/IO settings | None |
| `ironfurnaces` | `IronFurnacesConfigAdapter` | 1000 | Dedicated Adapter | 6-side IO (relative), auto-input/output, redstone & comparator modes | None |
| `modularrouters` | `ModularRoutersConfigAdapter` | 1000 | Dedicated Adapter | Redstone/eco/filter settings | None |
| `pneumaticcraft` | `PneumaticCraftConfigAdapter` | 1000 | Dedicated Adapter | Redstone/side/config settings | Upgrades |
| `justdirethings` | `JustDireThingsConfigAdapter` | 1000 | Dedicated Adapter | Redstone, area, offset, filter, tick speed, relative direction | None |
| `titanium` | `TitaniumBaseAdapter` | 500 | Common Library Base | `BasicTile`/`ActiveTile`/`IFacingComponent`/`SidedHandlerComponent` 6-side IO (relative) & redstone | None |
| `mcjtylib` | `McJtyLibBaseAdapter` | 500 | Common Library Base | `GenericTileEntity` redstone mode & safe panel flags | None |
| `cyclopscore` | `CyclopsCoreBaseAdapter` | 500 | Common Library Base | `CyclopsBlockEntity` safe panel & redstone flags | None |
| `gtceu` | `GtceuModernAdapterReservation` | 1000 | Placeholder | Reserved for future GTCEu Modern 1.21+ ports | None |
