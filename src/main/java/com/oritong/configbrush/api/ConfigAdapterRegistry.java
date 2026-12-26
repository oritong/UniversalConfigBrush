package com.oritong.configbrush.api;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Thread-safe registry for {@link IConfigAdapter} implementations sorted by descending priority.
 */
public final class ConfigAdapterRegistry {
    private static final ConfigAdapterRegistry INSTANCE = new ConfigAdapterRegistry();

    private static final Comparator<IConfigAdapter> ADAPTER_ORDER = Comparator
        .comparingInt(IConfigAdapter::priority).reversed()
        .thenComparing(adapter -> adapter.id().toString());

    private final Object lock = new Object();
    private final Map<ResourceLocation, IConfigAdapter> staticAdapters = new HashMap<>();
    private final Map<ResourceLocation, IConfigAdapter> dynamicAdapters = new HashMap<>();
    private volatile List<IConfigAdapter> sortedSnapshot = List.of();
    private volatile Map<ResourceLocation, IConfigAdapter> byIdSnapshot = Map.of();

    private ConfigAdapterRegistry() {
    }

    public static ConfigAdapterRegistry get() {
        return INSTANCE;
    }

    public void register(IConfigAdapter adapter) {
        Objects.requireNonNull(adapter, "adapter must not be null");
        synchronized (lock) {
            staticAdapters.put(adapter.id(), adapter);
            rebuildSnapshotsLocked();
        }
    }

    public void unregister(ResourceLocation id) {
        Objects.requireNonNull(id, "id must not be null");
        synchronized (lock) {
            staticAdapters.remove(id);
            dynamicAdapters.remove(id);
            rebuildSnapshotsLocked();
        }
    }

    /**
     * Atomically replaces all datapack/dynamic adapters without affecting built-in static adapters.
     */
    public void replaceDynamicAdapters(Collection<? extends IConfigAdapter> replacements) {
        Objects.requireNonNull(replacements, "replacements must not be null");
        synchronized (lock) {
            dynamicAdapters.clear();
            for (IConfigAdapter adapter : replacements) {
                if (adapter != null) {
                    dynamicAdapters.put(adapter.id(), adapter);
                }
            }
            rebuildSnapshotsLocked();
        }
    }

    public Optional<IConfigAdapter> findAdapter(BrushContext ctx) {
        return findAdapter(ctx, id -> false);
    }

    public Optional<IConfigAdapter> findAdapter(BrushContext ctx, Predicate<ResourceLocation> isDisabled) {
        Objects.requireNonNull(ctx, "ctx must not be null");
        Predicate<ResourceLocation> disabledCheck = isDisabled == null ? id -> false : isDisabled;
        for (IConfigAdapter adapter : sortedSnapshot) {
            if (disabledCheck.test(adapter.id())) {
                continue;
            }
            try {
                if (adapter.supports(ctx)) {
                    return Optional.of(adapter);
                }
            } catch (Throwable ignored) {
                // Soft-compat guard: never crash tick/preview if an optional mod adapter throws.
            }
        }
        return Optional.empty();
    }

    public Optional<IConfigAdapter> getById(ResourceLocation id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(byIdSnapshot.get(id));
    }

    public List<IConfigAdapter> all() {
        return sortedSnapshot;
    }

    /**
     * Outcome of unified dispatch apply, pairing the resolved adapter (if any) with its result.
     */
    public record DispatchApplyResult(@Nullable IConfigAdapter adapter, ApplyResult result) {
    }

    /**
     * Unified 4-step compatibility gate shared by server apply and client preview:
     * <ol>
     *   <li>Source adapter exists in registry and is not disabled.</li>
     *   <li>Highest-priority target adapter exists and has the exact same {@link IConfigAdapter#id()}.</li>
     *   <li>{@code sourceAdapter.supports(targetCtx)} is {@code true}.</li>
     *   <li>{@code sourceAdapter.isCompatibleTarget(targetCtx, data)} is {@code true}.</li>
     * </ol>
     */
    public Optional<IConfigAdapter> resolveCompatibleAdapter(
        BrushContext targetCtx,
        BrushConfigData data,
        Predicate<ResourceLocation> isDisabled
    ) {
        if (targetCtx == null || data == null) {
            return Optional.empty();
        }
        Predicate<ResourceLocation> disabledCheck = isDisabled == null ? id -> false : isDisabled;
        ResourceLocation sourceAdapterId = data.adapterId();
        if (disabledCheck.test(sourceAdapterId)) {
            return Optional.empty();
        }
        Optional<IConfigAdapter> sourceOpt = getById(sourceAdapterId);
        if (sourceOpt.isEmpty()) {
            return Optional.empty();
        }
        IConfigAdapter sourceAdapter = sourceOpt.get();
        Optional<IConfigAdapter> targetOpt = findAdapter(targetCtx, disabledCheck);
        if (targetOpt.isEmpty() || !targetOpt.get().id().equals(sourceAdapter.id())) {
            return Optional.empty();
        }
        try {
            if (!sourceAdapter.supports(targetCtx)) {
                return Optional.empty();
            }
            if (!sourceAdapter.isCompatibleTarget(targetCtx, data)) {
                return Optional.empty();
            }
        } catch (Throwable ignored) {
            return Optional.empty();
        }
        return Optional.of(sourceAdapter);
    }

    public ConfigDiff dispatchPreviewDiff(
        BrushContext targetCtx,
        BrushConfigData data,
        ApplyOptions options,
        Predicate<ResourceLocation> isDisabled
    ) {
        Optional<IConfigAdapter> adapterOpt = resolveCompatibleAdapter(targetCtx, data, isDisabled);
        if (adapterOpt.isEmpty()) {
            return ConfigDiff.incompatible("Incompatible target block");
        }
        try {
            ConfigDiff diff = adapterOpt.get().previewDiff(targetCtx, data, options);
            return diff == null ? ConfigDiff.incompatible("Incompatible target block") : diff;
        } catch (Throwable ignored) {
            return ConfigDiff.incompatible("Incompatible target block");
        }
    }

    public DispatchApplyResult dispatchApply(
        BrushContext targetCtx,
        BrushConfigData data,
        ApplyOptions options,
        IConsumableProvider consumables,
        Predicate<ResourceLocation> isDisabled
    ) {
        Optional<IConfigAdapter> adapterOpt = resolveCompatibleAdapter(targetCtx, data, isDisabled);
        if (adapterOpt.isEmpty()) {
            return new DispatchApplyResult(null, ApplyResult.incompatible("Incompatible target block"));
        }
        IConfigAdapter adapter = adapterOpt.get();
        try {
            ApplyResult result = adapter.apply(targetCtx, data, options, consumables);
            return new DispatchApplyResult(
                adapter,
                result == null ? ApplyResult.incompatible("Incompatible target block") : result
            );
        } catch (Throwable ignored) {
            return new DispatchApplyResult(adapter, ApplyResult.incompatible("Incompatible target block"));
        }
    }

    public void clearForTests() {
        synchronized (lock) {
            staticAdapters.clear();
            dynamicAdapters.clear();
            rebuildSnapshotsLocked();
        }
    }

    private void rebuildSnapshotsLocked() {
        Map<ResourceLocation, IConfigAdapter> merged = new HashMap<>(dynamicAdapters);
        merged.putAll(staticAdapters);
        List<IConfigAdapter> sorted = new ArrayList<>(merged.values());
        sorted.sort(ADAPTER_ORDER);
        this.sortedSnapshot = Collections.unmodifiableList(sorted);
        this.byIdSnapshot = Collections.unmodifiableMap(merged);
    }
}
