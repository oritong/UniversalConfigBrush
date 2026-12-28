package com.oritong.configbrush.compat.modded.secondtier;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.ConsumableRequirement;
import com.oritong.configbrush.api.ConsumedDelta;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.api.IConsumableProvider;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import com.oritong.configbrush.compat.modded.util.UpgradeSyncHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Soft-compat adapter for Pipez 1.21.1 ({@code de.maxhenkel.pipez.blocks.tileentity.PipeLogicTileEntity}).
 *
 * <p>Resolves the aimed extracting connection side from the sub-block hit location (like AE2/MI
 * multipart adapters) so players can aim directly at an extractor flange/arm from any angle,
 * renders a tight preview box around that flange, deducts/extracts physical upgrades with anti-dupe
 * guarantees, and syncs virtual redstone/distribution/filter {@link DataComponentPatch} stored inside
 * the upgrade {@link ItemStack}.
 */
public final class PipezConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "pipez");
    private static final String UPGRADE_SLOT = "pipez_upgrade";
    private static final String UPGRADE_SLOT_PREFIX = UPGRADE_SLOT + ":";
    private static final String CLS_PIPE_LOGIC = "de.maxhenkel.pipez.blocks.tileentity.PipeLogicTileEntity";
    private static final String KEY_UPGRADE_COMPONENTS = "upgrade_components";

    // Pipez geometry constants (16px block space): core is [5/16..11/16], extractor flange is outer 3/16 with [3/16..13/16] width.
    private static final double CORE_MIN = 5.0 / 16.0;
    private static final double CORE_MAX = 11.0 / 16.0;
    private static final double FLANGE_MIN = 3.0 / 16.0;
    private static final double FLANGE_MAX = 13.0 / 16.0;
    private static final double HIT_EPS = 0.03;

    private static final Set<String> SAFE_KEYS = Set.of(
        "RedstoneMode", "Distribution", "FilterMode", "Filters", "Whitelist", "Invert"
    );

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public int priority() {
        return PRIORITY_NATIVE_MOD;
    }

    @Override
    public boolean supports(BrushContext ctx) {
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_PIPE_LOGIC);
    }

    @Override
    public List<AABB> getPreviewBoxes(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return List.of();
        }
        Direction side = resolveTargetSide(ctx, be, true);
        if (side == null) {
            return List.of();
        }
        return List.of(sideArmLocalBox(side).move(ctx.pos()));
    }

    @Override
    public @Nullable Object previewTargetKey(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return null;
        }
        Direction side = resolveTargetSide(ctx, be, true);
        return side != null ? "pipez:" + side.getSerializedName() : "pipez:none";
    }

    @Override
    public boolean canCapturePreview(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return false;
        }
        return resolveTargetSide(ctx, be, true) != null;
    }

    @Override
    public String previewTargetLabel(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be != null && supports(ctx)) {
            Direction side = resolveTargetSide(ctx, be, true);
            if (side != null) {
                return ctx.state().getBlock().getName().getString() + " (" + side.getSerializedName() + ")";
            }
        }
        return IConfigAdapter.super.previewTargetLabel(ctx);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) return Optional.empty();

        HolderLookup.Provider registries = ctx.level().registryAccess();
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();
        List<ConsumableRequirement> consumables = new ArrayList<>();

        Direction side = resolveTargetSide(ctx, be, false);
        if (side != null) {
            payload.putString("source_side", side.getSerializedName());
        }

        CompoundTag settings = new CompoundTag();
        ReflectiveBridge.readConfigViewNbt(be, registries).ifPresent(full -> {
            for (String key : SAFE_KEYS) {
                if (full.contains(key)) settings.put(key, full.get(key).copy());
            }
            if (side != null && full.contains("Side" + side.ordinal(), Tag.TAG_COMPOUND)) {
                CompoundTag sideTag = full.getCompound("Side" + side.ordinal());
                CompoundTag cleanSide = new CompoundTag();
                for (String key : SAFE_KEYS) {
                    if (sideTag.contains(key)) cleanSide.put(key, sideTag.get(key).copy());
                }
                if (!cleanSide.isEmpty()) settings.put("clicked_side_cfg", cleanSide);
            }
        });
        if (!settings.isEmpty()) {
            payload.put("settings", settings);
            summary.put("filters", "configured");
        }

        if (side != null) {
            ItemStack upg = getUpgradeItem(be, side);
            if (!upg.isEmpty()) {
                ResourceLocation id = ReflectiveBridge.itemId(upg);
                if (id != null) {
                    payload.putString("upgrade_item", id.toString());
                    consumables.add(new ConsumableRequirement(UPGRADE_SLOT, id, false, 1, null, true));
                    summary.put("upgrade", id.getPath());
                    Tag encodedComp = encodeUpgradeComponents(upg, registries);
                    payload.put(KEY_UPGRADE_COMPONENTS, encodedComp != null ? encodedComp : new CompoundTag());
                    if (encodedComp != null) {
                        summary.put("filters", "configured");
                    }
                }
            }
        }

        if (payload.isEmpty() || (payload.size() == 1 && payload.contains("source_side"))) {
            return Optional.empty();
        }
        return Optional.of(new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            ctx.state().getBlock().getName().getString(),
            payload,
            consumables,
            summary
        ));
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) return ConfigDiff.incompatible("Incompatible Pipez target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ConfigDiff.incompatible("Not a Pipez pipe");
        HolderLookup.Provider registries = ctx.level().registryAccess();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        CompoundTag payload = data.virtualPayload();
        boolean comparedAny = false;

        Direction side = resolveTargetSide(ctx, be, false);
        if (payload.contains("settings")) {
            comparedAny = true;
            changes.add(new ConfigDiff.DiffEntry("pipez_config", "current", "blueprint"));
        }
        if (payload.contains("upgrade_item") && side != null) {
            comparedAny = true;
            ResourceLocation wantId = ResourceLocation.tryParse(payload.getString("upgrade_item"));
            ItemStack cur = getUpgradeItem(be, side);
            ResourceLocation curId = ReflectiveBridge.itemId(cur);
            if (options.applyConsumables() && wantId != null && !wantId.equals(curId)) {
                changes.add(new ConfigDiff.DiffEntry("upgrade." + side.getSerializedName(), curId == null ? "none" : curId.getPath(), wantId.getPath()));
                ConsumableRequirement req = new ConsumableRequirement(slotKeyForSide(side), wantId, false, 1, null, true);
                int avail = IConsumableProvider.readOnlyPreview(ctx.player(), options.creativeMode()).countAvailable(req);
                if (avail < 1) missing.add(new ConfigDiff.MissingConsumable(req, avail, 1));
            }
            if (payload.contains(KEY_UPGRADE_COMPONENTS)) {
                Tag wantComp = payload.get(KEY_UPGRADE_COMPONENTS);
                Tag curComp = !cur.isEmpty() ? encodeUpgradeComponents(cur, registries) : null;
                boolean wantNonEmpty = wantComp != null && !(wantComp instanceof CompoundTag c && c.isEmpty());
                boolean curNonEmpty = curComp != null && !(curComp instanceof CompoundTag c && c.isEmpty());
                if (wantNonEmpty != curNonEmpty || (wantNonEmpty && !curComp.equals(wantComp))) {
                    changes.add(new ConfigDiff.DiffEntry("upgrade_config." + side.getSerializedName(), curNonEmpty ? "current" : "default", wantNonEmpty ? "blueprint" : "default"));
                }
            }
        }
        if (!comparedAny && changes.isEmpty() && missing.isEmpty()) return ConfigDiff.incompatible("Pipez target has no extracting side");
        if (changes.isEmpty() && missing.isEmpty()) return ConfigDiff.noChange("Pipez configuration matches");
        if (!missing.isEmpty()) return ConfigDiff.partial(changes, missing, "Missing Pipez upgrade");
        return ConfigDiff.compatible(changes, "Pipez configuration ready");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        return apply(ctx, data, options, IConsumableProvider.empty());
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options, IConsumableProvider consumables) {
        if (!isCompatibleTarget(ctx, data)) return ApplyResult.incompatible("Incompatible Pipez target");
        BlockEntity be = ctx.blockEntity();
        if (be == null) return ApplyResult.incompatible("Not a Pipez pipe");
        HolderLookup.Provider registries = ctx.level().registryAccess();
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();

        Direction side = resolveTargetSide(ctx, be, false);
        if (payload.contains("settings")) {
            CompoundTag settings = payload.getCompound("settings");
            CompoundTag patch = new CompoundTag();
            for (String key : SAFE_KEYS) {
                if (settings.contains(key)) patch.put(key, settings.get(key).copy());
            }
            if (settings.contains("clicked_side_cfg", Tag.TAG_COMPOUND) && side != null) {
                patch.put("Side" + side.ordinal(), settings.getCompound("clicked_side_cfg").copy());
            }
            if (!patch.isEmpty()) {
                comparedAny = true;
                ReflectiveBridge.writeConfigDeltaNbt(be, patch, registries);
                modified = true;
            }
        }

        if (payload.contains("upgrade_item") && side != null) {
            comparedAny = true;
            ResourceLocation wantId = ResourceLocation.tryParse(payload.getString("upgrade_item"));
            if (options.applyConsumables() && !options.dryRun()) {
                ItemStack cur = getUpgradeItem(be, side);
                if (UpgradeSyncHelper.syncSingleSlot(
                    slotKeyForSide(side), wantId, cur, consumables,
                    stack -> ReflectiveBridge.invokeAny(be, "setUpgradeItem", side, stack),
                    missing
                )) {
                    modified = true;
                }
            }
            // Apply virtual filter/redstone/distribution DataComponents onto the installed upgrade ItemStack
            if (!options.dryRun() && payload.contains(KEY_UPGRADE_COMPONENTS)) {
                ItemStack installed = getUpgradeItem(be, side);
                if (!installed.isEmpty() && wantId != null && wantId.equals(ReflectiveBridge.itemId(installed))) {
                    ItemStack updated = installed.copy();
                    if (applyUpgradeComponents(updated, payload.get(KEY_UPGRADE_COMPONENTS), registries)) {
                        ReflectiveBridge.invokeAny(be, "setUpgradeItem", side, updated);
                        modified = true;
                    }
                }
            }
        }

        if (!comparedAny && !modified && missing.isEmpty()) return ApplyResult.incompatible("Pipez target has no extracting side");
        if (!modified && missing.isEmpty()) return ApplyResult.noChange("Pipez configuration unchanged");
        markDirtyAndSync(ctx);
        if (!missing.isEmpty()) return ApplyResult.partial(previous, consumables.recordedDeltas(), missing, "Applied Pipez config (missing upgrade)");
        return ApplyResult.success(previous, consumables.recordedDeltas(), "Applied Pipez configuration");
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx) || deltas == null) return List.of();
        List<ItemStack> out = new ArrayList<>();
        for (ConsumedDelta delta : deltas) {
            if (!delta.hasInsertedItem()) continue;
            Direction side = parseSideFromSlotKey(delta.slotKey());
            if (side == null && UPGRADE_SLOT.equals(delta.slotKey())) {
                side = resolveTargetSide(ctx, be, false);
            }
            if (side == null) continue;
            ItemStack cur = getUpgradeItem(be, side);
            ResourceLocation wantId = ReflectiveBridge.itemId(delta.removedFromPlayer());
            if (!cur.isEmpty() && wantId != null && wantId.equals(ReflectiveBridge.itemId(cur))) {
                out.add(cur.copy());
                ReflectiveBridge.invokeAny(be, "setUpgradeItem", side, ItemStack.EMPTY);
            }
        }
        if (!out.isEmpty()) markDirtyAndSync(ctx);
        return out;
    }

    /**
     * Resolves which extracting side of a Pipez pipe the player is targeting.
     *
     * <p>When {@code ctx.hitLocation()} is available (normal in-world aiming), matches the sub-block
     * hit point against each extracting side's arm/flange AABB (so aiming at the side or top of an
     * extractor flange selects that connected direction, not the clicked normal face), then falls
     * back to the nearest extracting side.
     *
     * @param strictExtractingOnly if true (preview/highlight), returns null when the pipe has no extracting sides.
     */
    private static @Nullable Direction resolveTargetSide(BrushContext ctx, BlockEntity be, boolean strictExtractingOnly) {
        List<Direction> extracting = findExtractingSides(ctx, be);
        Vec3 hit = ctx.hitLocation();

        if (!extracting.isEmpty()) {
            if (hit != null) {
                BlockPos pos = ctx.pos();
                double lx = hit.x - pos.getX();
                double ly = hit.y - pos.getY();
                double lz = hit.z - pos.getZ();

                // 1. Direct hit inside (or within epsilon of) an extracting side's arm/flange AABB
                Direction bestDirect = null;
                double bestDirectDistSq = Double.POSITIVE_INFINITY;
                for (Direction dir : extracting) {
                    AABB box = sideArmLocalBox(dir);
                    double distSq = distSqToBox(lx, ly, lz, box);
                    if (distSq <= HIT_EPS * HIT_EPS && distSq < bestDirectDistSq) {
                        bestDirectDistSq = distSq;
                        bestDirect = dir;
                    }
                }
                if (bestDirect != null) {
                    return bestDirect;
                }

                // 2. Single extracting side on this pipe -> select it unambiguously even from center hub
                if (extracting.size() == 1) {
                    return extracting.get(0);
                }

                // 3. Multiple extracting sides -> pick the extracting flange closest to the hit point
                Direction nearest = null;
                double nearestDistSq = Double.POSITIVE_INFINITY;
                for (Direction dir : extracting) {
                    Vec3 center = sideArmLocalBox(dir).getCenter();
                    double dx = lx - center.x;
                    double dy = ly - center.y;
                    double dz = lz - center.z;
                    double dSq = dx * dx + dy * dy + dz * dz;
                    if (dSq < nearestDistSq) {
                        nearestDistSq = dSq;
                        nearest = dir;
                    }
                }
                if (nearest != null) {
                    return nearest;
                }
            }

            // No hitLocation (e.g. programmatic call): prefer clickedFace if it is extracting, else first extracting side
            if (ctx.clickedFace() != null && extracting.contains(ctx.clickedFace())) {
                return ctx.clickedFace();
            }
            if (ctx.clickedFace() != null && !strictExtractingOnly) {
                return ctx.clickedFace();
            }
            return extracting.get(0);
        }

        return strictExtractingOnly ? null : ctx.clickedFace();
    }

    private static List<Direction> findExtractingSides(BrushContext ctx, BlockEntity be) {
        List<Direction> sides = new ArrayList<>(6);
        for (Direction dir : Direction.values()) {
            if (isExtractingSide(ctx, be, dir)) {
                sides.add(dir);
            }
        }
        return sides;
    }

    private static boolean isExtractingSide(BrushContext ctx, BlockEntity be, Direction dir) {
        if (!getUpgradeItem(be, dir).isEmpty()) {
            return true;
        }
        Optional<Object> beExt = ReflectiveBridge.invokeAny(be, "isExtracting", dir);
        if (beExt.isPresent()) {
            return ReflectiveBridge.asBoolean(beExt.get(), false);
        }
        Optional<Object> blkExt = ReflectiveBridge.invokeAny(
            ctx.state().getBlock(), "isExtracting", ctx.level(), ctx.pos(), dir
        );
        if (blkExt.isPresent()) {
            return ReflectiveBridge.asBoolean(blkExt.get(), false);
        }
        return false;
    }

    private static AABB sideArmLocalBox(Direction dir) {
        return switch (dir) {
            case DOWN -> new AABB(FLANGE_MIN, 0.0, FLANGE_MIN, FLANGE_MAX, CORE_MIN, FLANGE_MAX);
            case UP -> new AABB(FLANGE_MIN, CORE_MAX, FLANGE_MIN, FLANGE_MAX, 1.0, FLANGE_MAX);
            case NORTH -> new AABB(FLANGE_MIN, FLANGE_MIN, 0.0, FLANGE_MAX, FLANGE_MAX, CORE_MIN);
            case SOUTH -> new AABB(FLANGE_MIN, FLANGE_MIN, CORE_MAX, FLANGE_MAX, FLANGE_MAX, 1.0);
            case WEST -> new AABB(0.0, FLANGE_MIN, FLANGE_MIN, CORE_MIN, FLANGE_MAX, FLANGE_MAX);
            case EAST -> new AABB(CORE_MAX, FLANGE_MIN, FLANGE_MIN, 1.0, FLANGE_MAX, FLANGE_MAX);
        };
    }

    private static double distSqToBox(double x, double y, double z, AABB box) {
        double dx = x < box.minX ? box.minX - x : (x > box.maxX ? x - box.maxX : 0.0);
        double dy = y < box.minY ? box.minY - y : (y > box.maxY ? y - box.maxY : 0.0);
        double dz = z < box.minZ ? box.minZ - z : (z > box.maxZ ? z - box.maxZ : 0.0);
        return dx * dx + dy * dy + dz * dz;
    }

    private static String slotKeyForSide(Direction side) {
        return UPGRADE_SLOT_PREFIX + side.getSerializedName();
    }

    private static @Nullable Direction parseSideFromSlotKey(@Nullable String slotKey) {
        if (slotKey == null || !slotKey.startsWith(UPGRADE_SLOT_PREFIX)) {
            return null;
        }
        return ReflectiveBridge.parseDirection(slotKey.substring(UPGRADE_SLOT_PREFIX.length()));
    }

    private static ItemStack getUpgradeItem(BlockEntity be, Direction side) {
        return ReflectiveBridge.invokeAny(be, "getUpgradeItem", side).orElse(null) instanceof ItemStack s
            ? s
            : ItemStack.EMPTY;
    }

    private static boolean isPipezConfigComponent(DataComponentType<?> type) {
        if (type == DataComponents.CUSTOM_DATA) {
            return true;
        }
        ResourceLocation key = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(type);
        return key != null && "pipez".equals(key.getNamespace());
    }

    @SuppressWarnings("unchecked")
    private static <T> void putComponent(DataComponentPatch.Builder builder, DataComponentType<T> type, Object value) {
        builder.set(type, (T) value);
    }

    private static DataComponentPatch extractPipezPatch(ItemStack upgrade) {
        DataComponentPatch.Builder builder = DataComponentPatch.builder();
        for (Map.Entry<DataComponentType<?>, Optional<?>> entry : upgrade.getComponentsPatch().entrySet()) {
            if (!isPipezConfigComponent(entry.getKey())) continue;
            Optional<?> val = entry.getValue();
            if (val.isPresent()) {
                putComponent(builder, entry.getKey(), val.get());
            }
        }
        return builder.build();
    }

    private static @Nullable Tag encodeUpgradeComponents(ItemStack upgrade, HolderLookup.Provider registries) {
        DataComponentPatch patch = extractPipezPatch(upgrade);
        if (patch.isEmpty()) {
            return null;
        }
        return DataComponentPatch.CODEC
            .encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), patch)
            .result()
            .orElse(null);
    }

    private static boolean applyUpgradeComponents(ItemStack upgrade, @Nullable Tag rawTag, HolderLookup.Provider registries) {
        DataComponentPatch curPatch = extractPipezPatch(upgrade);
        boolean wantEmpty = rawTag == null || (rawTag instanceof CompoundTag c && c.isEmpty());
        if (wantEmpty) {
            if (curPatch.isEmpty()) return false;
            for (Map.Entry<DataComponentType<?>, Optional<?>> entry : curPatch.entrySet()) {
                upgrade.remove(entry.getKey());
            }
            return true;
        }
        DataComponentPatch wantPatch = DataComponentPatch.CODEC
            .parse(registries.createSerializationContext(NbtOps.INSTANCE), rawTag)
            .result()
            .orElse(null);
        if (wantPatch == null || curPatch.equals(wantPatch)) {
            return false;
        }
        for (Map.Entry<DataComponentType<?>, Optional<?>> entry : curPatch.entrySet()) {
            upgrade.remove(entry.getKey());
        }
        upgrade.applyComponents(wantPatch);
        return true;
    }
}
