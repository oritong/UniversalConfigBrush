package com.oritong.configbrush.compat.modded.fluxnetworks;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Native soft-compat adapter for Flux Networks 1.21.1 ({@code TileFluxDevice}).
 *
 * <p>Supports pure virtual configs with verified read-back on every write:
 * <ul>
 *   <li>Network ID</li>
 *   <li>Transfer limit</li>
 *   <li>Priority</li>
 *   <li>Disable/ignore limit</li>
 *   <li>Surge mode</li>
 *   <li>Chunk loading (gated by permission level &gt;= 2 or {@code canPlayerAccess(player)})</li>
 * </ul>
 */
public final class FluxNetworksAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "fluxnetworks");

    private static final String CLS_FLUX_DEVICE = "sonar.fluxnetworks.common.device.TileFluxDevice";

    private static final String KEY_NETWORK_ID = "network_id";
    private static final String KEY_LIMIT = "limit";
    private static final String KEY_PRIORITY = "priority";
    private static final String KEY_DISABLE_LIMIT = "disable_limit";
    private static final String KEY_SURGE_MODE = "surge_mode";
    private static final String KEY_FORCED_LOADING = "forced_loading";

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
        return ReflectiveBridge.isInstance(ctx.blockEntity(), CLS_FLUX_DEVICE);
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        int netId = readNetworkId(be);
        long limit = readLimit(be);
        int priority = readPriority(be);
        boolean disableLimit = readDisableLimit(be);
        boolean surgeMode = readSurgeMode(be);
        boolean forcedLoading = readForcedLoading(be);

        payload.putInt(KEY_NETWORK_ID, netId);
        payload.putLong(KEY_LIMIT, limit);
        payload.putInt(KEY_PRIORITY, priority);
        payload.putBoolean(KEY_DISABLE_LIMIT, disableLimit);
        payload.putBoolean(KEY_SURGE_MODE, surgeMode);
        payload.putBoolean(KEY_FORCED_LOADING, forcedLoading);

        summary.put("network", String.valueOf(netId));
        summary.put("limit", disableLimit ? "unlimited" : String.valueOf(limit));
        summary.put("priority", String.valueOf(priority));
        if (surgeMode) summary.put("surge", "on");
        if (forcedLoading) summary.put("chunkload", "on");

        return Optional.of(new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            ctx.state().getBlock().getName().getString(),
            payload,
            List.of(),
            summary
        ));
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ConfigDiff.incompatible("Incompatible Flux Networks target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not a Flux Networks device");
        }
        if (!canAccess(be, ctx.player())) {
            return ConfigDiff.rejected("No permission to modify this Flux device");
        }
        CompoundTag payload = data.virtualPayload();
        boolean comparedAny = false;
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();

        if (payload.contains(KEY_NETWORK_ID)) {
            comparedAny = true;
            compareInt(changes, "network", readNetworkId(be), payload.getInt(KEY_NETWORK_ID));
        }
        if (payload.contains(KEY_LIMIT)) {
            comparedAny = true;
            compareLong(changes, "limit", readLimit(be), payload.getLong(KEY_LIMIT));
        }
        if (payload.contains(KEY_PRIORITY)) {
            comparedAny = true;
            compareInt(changes, "priority", readPriority(be), payload.getInt(KEY_PRIORITY));
        }
        if (payload.contains(KEY_DISABLE_LIMIT)) {
            comparedAny = true;
            compareBool(changes, "disable_limit", readDisableLimit(be), payload.getBoolean(KEY_DISABLE_LIMIT));
        }
        if (payload.contains(KEY_SURGE_MODE)) {
            comparedAny = true;
            compareBool(changes, "surge_mode", readSurgeMode(be), payload.getBoolean(KEY_SURGE_MODE));
        }

        if (payload.contains(KEY_FORCED_LOADING) && canToggleChunkLoad(be, ctx.player())) {
            comparedAny = true;
            compareBool(changes, "chunk_load", readForcedLoading(be), payload.getBoolean(KEY_FORCED_LOADING));
        }

        if (!comparedAny) {
            return ConfigDiff.incompatible("Flux device blueprint has no recognized fields");
        }
        if (changes.isEmpty()) {
            return ConfigDiff.noChange("Flux device configuration already matches");
        }
        return ConfigDiff.compatible(changes, "Flux device ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Flux Networks target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not a Flux Networks device");
        }
        if (!canAccess(be, ctx.player())) {
            return ApplyResult.rejected("No permission to modify this Flux device");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = payload.contains(KEY_NETWORK_ID)
            || payload.contains(KEY_LIMIT)
            || payload.contains(KEY_PRIORITY)
            || payload.contains(KEY_DISABLE_LIMIT)
            || payload.contains(KEY_SURGE_MODE)
            || (payload.contains(KEY_FORCED_LOADING) && canToggleChunkLoad(be, ctx.player()));
        if (!comparedAny) {
            return ApplyResult.incompatible("Flux device blueprint has no recognized fields");
        }

        HolderLookup.Provider registries = ctx.level().registryAccess();

        if (payload.contains(KEY_NETWORK_ID)) {
            int wantNet = payload.getInt(KEY_NETWORK_ID);
            if (readNetworkId(be) != wantNet && writeNetworkId(be, wantNet, registries)) {
                modified = true;
            }
        }

        if (payload.contains(KEY_LIMIT)) {
            long wantLimit = payload.getLong(KEY_LIMIT);
            if (readLimit(be) != wantLimit && writeLimit(be, wantLimit, registries)) {
                modified = true;
            }
        }

        if (payload.contains(KEY_PRIORITY)) {
            int wantPriority = payload.getInt(KEY_PRIORITY);
            if (readPriority(be) != wantPriority && writePriority(be, wantPriority, registries)) {
                modified = true;
            }
        }

        if (payload.contains(KEY_DISABLE_LIMIT)) {
            boolean wantDisable = payload.getBoolean(KEY_DISABLE_LIMIT);
            if (readDisableLimit(be) != wantDisable && writeDisableLimit(be, wantDisable, registries)) {
                modified = true;
            }
        }

        if (payload.contains(KEY_SURGE_MODE)) {
            boolean wantSurge = payload.getBoolean(KEY_SURGE_MODE);
            if (readSurgeMode(be) != wantSurge && writeSurgeMode(be, wantSurge, registries)) {
                modified = true;
            }
        }

        // Security check: chunk loading only applied when player has OP or verified network access.
        if (payload.contains(KEY_FORCED_LOADING) && canToggleChunkLoad(be, ctx.player())) {
            boolean wantForce = payload.getBoolean(KEY_FORCED_LOADING);
            if (readForcedLoading(be) != wantForce && writeForcedLoading(be, wantForce, registries)) {
                modified = true;
            }
        }

        if (!modified) {
            return ApplyResult.noChange("Flux device unchanged");
        }
        ReflectiveBridge.invoke(be, "markFullUpdate");
        ReflectiveBridge.invoke(be, "sendPackets");
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Flux Networks configuration");
    }

    private static int readNetworkId(BlockEntity be) {
        return ReflectiveBridge.asInt(ReflectiveBridge.invoke(be, "getNetworkID").orElse(-1), -1);
    }

    private static long readLimit(BlockEntity be) {
        return ReflectiveBridge.asLong(ReflectiveBridge.invoke(be, "getRawLimit").orElse(0L), 0L);
    }

    private static int readPriority(BlockEntity be) {
        return ReflectiveBridge.asInt(ReflectiveBridge.invoke(be, "getRawPriority").orElse(0), 0);
    }

    private static boolean readDisableLimit(BlockEntity be) {
        return ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "getDisableLimit").orElse(false), false);
    }

    private static boolean readSurgeMode(BlockEntity be) {
        return ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "getSurgeMode").orElse(false), false);
    }

    private static boolean readForcedLoading(BlockEntity be) {
        return ReflectiveBridge.asBoolean(ReflectiveBridge.invoke(be, "isForcedLoading").orElse(false), false);
    }

    private static boolean writeNetworkId(BlockEntity be, int want, HolderLookup.Provider registries) {
        ReflectiveBridge.invokeAny(be, "connectToNetwork", want);
        if (readNetworkId(be) == want) return true;
        ReflectiveBridge.invokeAny(be, "setNetworkID", want);
        if (readNetworkId(be) == want) return true;
        ReflectiveBridge.setField(be, "mNetworkID", want);
        if (readNetworkId(be) == want) return true;
        writeFluxNbtKey(be, registries, new String[]{"network_id", "networkID", "networkId", "mNetworkID"}, tag -> tag.putInt("network_id", want), want);
        return readNetworkId(be) == want;
    }

    private static boolean writeLimit(BlockEntity be, long want, HolderLookup.Provider registries) {
        for (String method : new String[]{"setLimit", "setRawLimit", "setTransferLimit"}) {
            ReflectiveBridge.invokeAny(be, method, want);
            if (readLimit(be) == want) return true;
        }
        for (String field : new String[]{"mLimit", "limit", "transferLimit"}) {
            if (ReflectiveBridge.setField(be, field, want) && readLimit(be) == want) {
                return true;
            }
        }
        patchFluxNbtLong(be, registries, new String[]{"limit", "mLimit", "transferLimit"}, want);
        return readLimit(be) == want;
    }

    private static boolean writePriority(BlockEntity be, int want, HolderLookup.Provider registries) {
        for (String method : new String[]{"setPriority", "setRawPriority"}) {
            ReflectiveBridge.invokeAny(be, method, want);
            if (readPriority(be) == want) return true;
        }
        for (String field : new String[]{"mPriority", "priority"}) {
            if (ReflectiveBridge.setField(be, field, want) && readPriority(be) == want) {
                return true;
            }
        }
        patchFluxNbtInt(be, registries, new String[]{"priority", "mPriority"}, want);
        return readPriority(be) == want;
    }

    private static boolean writeDisableLimit(BlockEntity be, boolean want, HolderLookup.Provider registries) {
        ReflectiveBridge.invokeAny(be, "setDisableLimit", want);
        if (readDisableLimit(be) == want) return true;
        for (String field : new String[]{"mDisableLimit", "disableLimit"}) {
            if (ReflectiveBridge.setField(be, field, want) && readDisableLimit(be) == want) {
                return true;
            }
        }
        patchFluxNbtBoolean(be, registries, new String[]{"disable_limit", "disableLimit", "mDisableLimit"}, want);
        return readDisableLimit(be) == want;
    }

    private static boolean writeSurgeMode(BlockEntity be, boolean want, HolderLookup.Provider registries) {
        ReflectiveBridge.invokeAny(be, "setSurgeMode", want);
        if (readSurgeMode(be) == want) return true;
        for (String field : new String[]{"mSurgeMode", "surgeMode"}) {
            if (ReflectiveBridge.setField(be, field, want) && readSurgeMode(be) == want) {
                return true;
            }
        }
        patchFluxNbtBoolean(be, registries, new String[]{"surge_mode", "surgeMode", "mSurgeMode"}, want);
        return readSurgeMode(be) == want;
    }

    private static boolean writeForcedLoading(BlockEntity be, boolean want, HolderLookup.Provider registries) {
        ReflectiveBridge.invokeAny(be, "setForcedLoading", want);
        if (readForcedLoading(be) == want) return true;
        for (String field : new String[]{"mForcedLoading", "forcedLoading"}) {
            if (ReflectiveBridge.setField(be, field, want) && readForcedLoading(be) == want) {
                return true;
            }
        }
        patchFluxNbtBoolean(be, registries, new String[]{"forced_loading", "forcedLoading", "mForcedLoading"}, want);
        return readForcedLoading(be) == want;
    }

    private static void patchFluxNbtLong(BlockEntity be, HolderLookup.Provider registries, String[] candidates, long value) {
        CompoundTag full = ReflectiveBridge.readConfigViewNbt(be, registries).orElse(null);
        if (full == null) return;
        CompoundTag patch = new CompoundTag();
        String key = findExistingKey(full, candidates);
        if (key != null) {
            patch.putLong(key, value);
        } else if (full.contains("FluxData", Tag.TAG_COMPOUND)) {
            CompoundTag sub = full.getCompound("FluxData").copy();
            String subKey = findExistingKey(sub, candidates);
            sub.putLong(subKey != null ? subKey : candidates[0], value);
            patch.put("FluxData", sub);
        } else {
            patch.putLong(candidates[0], value);
        }
        ReflectiveBridge.writeConfigDeltaNbt(be, patch, registries);
    }

    private static void patchFluxNbtInt(BlockEntity be, HolderLookup.Provider registries, String[] candidates, int value) {
        CompoundTag full = ReflectiveBridge.readConfigViewNbt(be, registries).orElse(null);
        if (full == null) return;
        CompoundTag patch = new CompoundTag();
        String key = findExistingKey(full, candidates);
        if (key != null) {
            patch.putInt(key, value);
        } else if (full.contains("FluxData", Tag.TAG_COMPOUND)) {
            CompoundTag sub = full.getCompound("FluxData").copy();
            String subKey = findExistingKey(sub, candidates);
            sub.putInt(subKey != null ? subKey : candidates[0], value);
            patch.put("FluxData", sub);
        } else {
            patch.putInt(candidates[0], value);
        }
        ReflectiveBridge.writeConfigDeltaNbt(be, patch, registries);
    }

    private static void patchFluxNbtBoolean(BlockEntity be, HolderLookup.Provider registries, String[] candidates, boolean value) {
        CompoundTag full = ReflectiveBridge.readConfigViewNbt(be, registries).orElse(null);
        if (full == null) return;
        CompoundTag patch = new CompoundTag();
        String key = findExistingKey(full, candidates);
        if (key != null) {
            patch.putBoolean(key, value);
        } else if (full.contains("FluxData", Tag.TAG_COMPOUND)) {
            CompoundTag sub = full.getCompound("FluxData").copy();
            String subKey = findExistingKey(sub, candidates);
            sub.putBoolean(subKey != null ? subKey : candidates[0], value);
            patch.put("FluxData", sub);
        } else {
            patch.putBoolean(candidates[0], value);
        }
        ReflectiveBridge.writeConfigDeltaNbt(be, patch, registries);
    }

    private static void writeFluxNbtKey(
        BlockEntity be,
        HolderLookup.Provider registries,
        String[] candidates,
        java.util.function.Consumer<CompoundTag> defaultWriter,
        int intValue
    ) {
        CompoundTag full = ReflectiveBridge.readConfigViewNbt(be, registries).orElse(null);
        if (full == null) return;
        CompoundTag patch = new CompoundTag();
        String key = findExistingKey(full, candidates);
        if (key != null) {
            patch.putInt(key, intValue);
        } else {
            defaultWriter.accept(patch);
        }
        ReflectiveBridge.writeConfigDeltaNbt(be, patch, registries);
    }

    private static String findExistingKey(CompoundTag tag, String[] candidates) {
        for (String c : candidates) {
            if (tag.contains(c)) return c;
        }
        return null;
    }

    private static boolean canAccess(BlockEntity be, Player player) {
        if (player == null) {
            return false;
        }
        if (player.hasPermissions(2)) {
            return true;
        }
        return ReflectiveBridge.asBoolean(
            ReflectiveBridge.invokeAny(be, "canPlayerAccess", player).orElse(true),
            true
        );
    }

    private static boolean canToggleChunkLoad(BlockEntity be, Player player) {
        if (player == null) {
            return false;
        }
        if (player.hasPermissions(2)) {
            return true;
        }
        return ReflectiveBridge.asBoolean(
            ReflectiveBridge.invokeAny(be, "canPlayerAccess", player).orElse(false),
            false
        );
    }

    private static void compareInt(List<ConfigDiff.DiffEntry> out, String key, int cur, int want) {
        if (cur != want) out.add(new ConfigDiff.DiffEntry(key, String.valueOf(cur), String.valueOf(want)));
    }

    private static void compareLong(List<ConfigDiff.DiffEntry> out, String key, long cur, long want) {
        if (cur != want) out.add(new ConfigDiff.DiffEntry(key, String.valueOf(cur), String.valueOf(want)));
    }

    private static void compareBool(List<ConfigDiff.DiffEntry> out, String key, boolean cur, boolean want) {
        if (cur != want) out.add(new ConfigDiff.DiffEntry(key, String.valueOf(cur), String.valueOf(want)));
    }
}
