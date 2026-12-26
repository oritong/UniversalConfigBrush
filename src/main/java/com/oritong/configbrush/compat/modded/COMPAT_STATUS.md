# Modded Compatibility Status (1.21.1 NeoForge)

All optional adapters load strictly via `ModList.isLoaded(...)` and cached defensive reflection (`ReflectiveBridge`). No compile-time dependency on optional mods is required, and no adapter simulates right-clicking another mod's config card item.

## Adapter Matrix

| Mod ID | Adapter Class | Priority | Integration Method | Virtual Configs | Physical Consumables (Undo-Safe) |
| --- | --- | --- | --- | --- | --- |
| `ae2` (+ `extendedae`, `advancedae`, addons) | `Ae2ConfigAdapter` | 1000 | Native Memory Card API Bridge (`exportSettings`/`importSettings`, `player = null`) | `IConfigManager` settings, priority, `ConfigInventory` ghost filters, P2P frequency, non-item `EXPORTED_*` settings (upgrades/patterns stripped) | Upgrade cards via `IUpgradeableObject` + `UpgradeSyncHelper` (extracted on undo) |
| `mekanism` (+ addons) | `MekanismConfigAdapter` | 1000 | Native `IConfigCardAccess` Capability Bridge (`Capabilities.CONFIG_CARD`) | Sanitized config card NBT (`configurationDataSet()`), 6-side IO with relative facing, auto-eject, redstone control, dump mode | Speed, Energy, Filter, Chemical, Muffling, Anchor, Stone Generator upgrades via `TileComponentUpgrade` (extracted on undo) |
| `modern_industrialization` (+ `extended_industrialization`) | `ModernIndustrializationAdapter` | 1000 | Dedicated Adapter (aligned to MI/EI `ConfigCard` structure) | Output facing (relative), auto-extract items/fluids, item/fluid slot locks & capacity caps, redstone polarity, multiblock `ActiveShapeComponent`, pipe priority/filters | Upgrades, redstone/overdrive modules, hull casings, item pipe upgrade stacks (extracted on undo) |
| `industrialforegoing` | `IndustrialForegoingAdapter` | 1000 | Native `IMachineSettings` API Bridge (`saveSettings`/`loadSettings`, `player = null`, `MACHINE_ADDONS` stripped) | `SIDENESS_INVENTORY`, `SIDENESS_TANK` (`FacingUtil.Sideness` + `IFacingComponent.FaceMode`), `REDSTONE_MODE` (`redstoneManager.Name`), `FILTER`, `WA_showingArea`/`WA_spawnParticles`, and all IF subclass settings (`MC_*`, `PS_*`, `DC_*`, `BR_*`, `EE_*`, `SelectedLevel`, `DM_dye`, `FS_*`, `FL_miningDepth`, `OL_miningDepth`, `MSWF_*`, `PB_OutputFilter`) | Speed, Efficiency, Processing, Range addons (distinct item IDs per tier) via `MachineTile.getAugmentInventory()` & `canAcceptAugment(ItemStack)` (extracted on undo) |
| `sfm` | `SfmConfigAdapter` | 1000 | Native SFM 1.21.1 API Bridge (`ManagerBlockEntity`, `DiskItem`, `LabelPositionHolder`, `IFacadableBlock`, `IFacadeBlockEntity`) | SFML program string, optional program name, relative `(dx, dy, dz)` label offsets with optional horizontal rotation, immediate recompile (`rebuildProgramAndUpdateDisk`); cable facade `FacadeData` (`block_state`, `direction`, `texture_mode`), `FacadeTransparency`, `LightBlock.LEVEL` | `sfm:disk` x1 only when applying to an empty `ManagerBlockEntity` (`allowPartial = false` in survival; extracted physically on undo) |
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
| `titanium` | `TitaniumBaseAdapter` | 500 | Common Library Base (`ActiveTile`, `BasicTile`, `IFacingComponentHarness`) | `MultiInventoryComponent`, `MultiTankComponent` (`FacingUtil.Sideness` + `IFacingComponent.FaceMode`), `MultiFilterComponent` (`IFilter`), `redstoneManager` | None |
| `mcjtylib` | `McJtyLibBaseAdapter` | 500 | Common Library Base | `GenericTileEntity` redstone mode & safe panel flags | None |
| `cyclopscore` | `CyclopsCoreBaseAdapter` | 500 | Common Library Base | `CyclopsBlockEntity` safe panel & redstone flags | None |
| `gtceu` | `GtceuModernAdapterReservation` | 1000 | Placeholder | Reserved for future GTCEu Modern 1.21+ ports | None |

## Verified 1.21 / 1.21.1 Bridged APIs

### Industrial Foregoing (`1.21` branch)
- `com.buuz135.industrial.api.IMachineSettings`
  - `saveSettings(Player, CompoundTag)` (never dereferences `player` in IF 1.21 implementations)
  - `loadSettings(Player, CompoundTag)` (passing `player = null` with `MACHINE_ADDONS` removed skips IF's raw player-inventory loop cleanly; seeded with target's current `saveSettings` so unconditional subclass reads never clobber existing state)
- `com.buuz135.industrial.block.tile.IndustrialMachineTile`
  - Real settings keys: `MACHINE_ADDONS`, `REDSTONE_MODE` (`redstoneManager` via `NBTManager`), `SIDENESS_INVENTORY`, `SIDENESS_TANK`, `FILTER`
- `com.buuz135.industrial.block.tile.IndustrialAreaWorkingTile`
  - Real settings keys: `WA_spawnParticles`, `WA_showingArea`
- Addon items (`SpeedAddonItem`, `EfficiencyAddonItem`, `ProcessingAddonItem`, `RangeAddonItem`)
  - Each tier is a distinct item ID (`speed_addon_tier_N`, `efficiency_addon_tier_N`, `processing_addon_tier_N`, `range_addon_tier_N`); `verifyComponentsAfterLoad` sets `AugmentWrapper.ATTACHMENT`.
  - Installed/removed through `MachineTile#getAugmentInventory()` and validated via `MachineTile#canAcceptAugment(ItemStack)`.
- Tank capability rebuild workaround: after `loadSettings`, both `MultiInventoryComponent.rebuildCapability(Sideness[])` and `MultiTankComponent.rebuildCapability(Sideness[])` are called (IF 1.21 calls `getMultiInventoryComponent().rebuildCapability(...)` for tanks by mistake), followed by `invalidateCapabilities()` and `markForUpdate()`.

### Titanium (`1.21` branch)
- `com.hrznstudio.titanium.block.tile.BasicTile` (`markForUpdate()`, `syncObject(Object)`)
- `com.hrznstudio.titanium.block.tile.ActiveTile` (`getFacingDirection()`, `getMultiInventoryComponent()`, `getMultiTankComponent()`, `getMultiFilterComponent()`)
- `com.hrznstudio.titanium.block.tile.MachineTile` (`getAugmentInventory()`, `canAcceptAugment(ItemStack)`)
- `com.hrznstudio.titanium.component.sideness.IFacingComponentHarness` (`getHandlerFromName(String)`)
- `com.hrznstudio.titanium.component.sideness.IFacingComponent` (`getName()`, `getFacingModes()`) and `IFacingComponent$FaceMode` (`NONE`, `ENABLED`, `PUSH`, `PULL`)
- `com.hrznstudio.titanium.util.FacingUtil$Sideness` (`FRONT`, `BACK`, `LEFT`, `RIGHT`, `TOP`, `BOTTOM`, already machine-relative)
- `com.hrznstudio.titanium.component.inventory.MultiInventoryComponent` (`getInventoryHandlers()`, `rebuildCapability(Sideness[])`)
- `com.hrznstudio.titanium.component.fluid.MultiTankComponent` (`getTanks()`, `rebuildCapability(Sideness[])`)
- `com.hrznstudio.titanium.component.filter.MultiFilterComponent` (`getFilters()`) & `com.hrznstudio.titanium.api.filter.IFilter` (`getName()`, `serializeNBT`, `deserializeNBT`)
- `com.hrznstudio.titanium.block.redstone.RedstoneManager` (`serializeNBT`, `deserializeNBT`; action stored under `"Name"`)

### Super Factory Manager (`1.21.1` branch)
- `ca.teamdman.sfm.common.blockentity.ManagerBlockEntity`
  - `getDisk()`, `getItem(int)`, `setItem(int, ItemStack)`, `removeItem(int, int)`, `rebuildProgramAndUpdateDisk()`
- `ca.teamdman.sfm.common.item.DiskItem` (registry ID: `sfm:disk`)
  - `getProgramStringReadOnly(ItemStack)` / `getProgramString(ItemStack)` (4.34.x fallback), `setProgram(ItemStack, String)`, `getProgramNameReadOnly(ItemStack)` / `getProgramName(ItemStack)` (4.34.x fallback), `setProgramName(ItemStack, String)`
- `ca.teamdman.sfm.common.label.LabelPositionHolder`
  - `fromReadOnly(ItemStack)` / `from(ItemStack)` (4.34.x fallback), `empty()`, `forEach(BiConsumer<String, BlockPos>)` (required because `BlockPosSet` extends fastutil `LongOpenHashSet`), `add(String, BlockPos)`, `save(ItemStack)`, `clear(ItemStack)`
- `ca.teamdman.sfm.common.block.IFacadableBlock`
  - `getNonFacadeBlock()`, `getFacadeBlock()`, `getStateForPlacementByFacadePlan(LevelAccessor, BlockPos)`
- `ca.teamdman.sfm.common.blockentity.IFacadeBlockEntity`
  - `getFacadeData()`, `updateFacadeData(FacadeData)`
- `ca.teamdman.sfm.common.facade.FacadeData`
  - `save(CompoundTag)` / `load(@Nullable Level, CompoundTag)` (key `"sfm:facade"` containing `block_state`, `direction`, `texture_mode`)
- `ca.teamdman.sfm.common.facade.FacadeTransparency` (`FACADE_TRANSPARENCY_PROPERTY`: `OPAQUE`, `TRANSLUCENT`) and `net.minecraft.world.level.block.LightBlock.LEVEL`
