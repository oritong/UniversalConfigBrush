package com.oritong.configbrush.compat.modded.secondtier;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Soft-compat adapter for {@code vaartemis/oritech-forge-1.20.1}.
 *
 * <p>Verified directly against {@code oritech-forge-1.20.1} source:
 * <ul>
 *   <li>{@code rearth.oritech.block.base.entity.MachineBlockEntity}:
 *       {@code inventoryInputMode} ({@code oritech.machine_input_mode}),
 *       {@code disabledViaRedstone} ({@code oritech.redstone}),
 *       {@code currentColor} ({@code getCurrentColor} / {@code setCurrentColor})</li>
 *   <li>{@code rearth.oritech.block.entity.pipes.ItemFilterBlockEntity}:
 *       {@code whitelist}, {@code useNbt}, {@code useComponents}, {@code filterItems}
 *       (1.20.1 {@code saveAdditional(CompoundTag)} / {@code load(CompoundTag)})</li>
 *   <li>{@code rearth.oritech.block.entity.addons.RedstoneAddonBlockEntity}:
 *       {@code activeMode} ({@code mode}), {@code monitoredSlot} ({@code slot}),
 *       syncs via {@code sendDataToClient()}</li>
 * </ul>
 */
public final class OritechConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = new ResourceLocation("config_brush", "oritech");

    private static final String CLS_MACHINE = "rearth.oritech.block.base.entity.MachineBlockEntity";
    private static final String CLS_ITEM_FILTER = "rearth.oritech.block.entity.pipes.ItemFilterBlockEntity";
    private static final String CLS_REDSTONE_ADDON = "rearth.oritech.block.entity.addons.RedstoneAddonBlockEntity";
    private static final String CLS_COLOR_VARIANT = "rearth.oritech.util.ColorableMachine$ColorVariant";
    private static final String CLS_SYNC_TYPE = "rearth.oritech.api.networking.SyncType";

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
        BlockEntity be = ctx.blockEntity();
        return ReflectiveBridge.isInstance(be, CLS_MACHINE)
            || ReflectiveBridge.isInstance(be, CLS_ITEM_FILTER)
            || ReflectiveBridge.isInstance(be, CLS_REDSTONE_ADDON);
    }

    @Override
    public boolean isCompatibleTarget(BrushContext targetCtx, BrushConfigData data) {
        if (!IConfigAdapter.super.isCompatibleTarget(targetCtx, data)) {
            return false;
        }
        BlockEntity be = targetCtx.blockEntity();
        if (be == null) {
            return false;
        }
        String kind = data.virtualPayload().getString("kind");
        return switch (kind) {
            case "machine" -> ReflectiveBridge.isInstance(be, CLS_MACHINE);
            case "filter" -> ReflectiveBridge.isInstance(be, CLS_ITEM_FILTER);
            case "redstone_addon" -> ReflectiveBridge.isInstance(be, CLS_REDSTONE_ADDON);
            default -> false;
        };
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (be == null || !supports(ctx)) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        if (ReflectiveBridge.isInstance(be, CLS_MACHINE)) {
            payload.putString("kind", "machine");
            Object inputMode = ReflectiveBridge.invoke(be, "getInventoryInputMode")
                .or(() -> ReflectiveBridge.getField(be, "inventoryInputMode")).orElse(null);
            if (inputMode instanceof Enum<?> e) {
                payload.putString("input_mode", e.name());
                summary.put("input_mode", e.name());
            }
            Object color = ReflectiveBridge.invoke(be, "getCurrentColor")
                .or(() -> ReflectiveBridge.getField(be, "currentColor")).orElse(null);
            if (color instanceof Enum<?> e) {
                payload.putString("color", e.name());
                summary.put("color", e.name());
            }
            boolean rsDisabled = ReflectiveBridge.asBoolean(
                ReflectiveBridge.getField(be, "disabledViaRedstone").orElse(false), false
            );
            payload.putBoolean("redstone_disabled", rsDisabled);
        } else if (ReflectiveBridge.isInstance(be, CLS_ITEM_FILTER)) {
            payload.putString("kind", "filter");
            ReflectiveBridge.readConfigViewNbt(be).ifPresent(full -> {
                if (full.contains("whitelist")) payload.putBoolean("whitelist", full.getBoolean("whitelist"));
                if (full.contains("useNbt")) payload.putBoolean("useNbt", full.getBoolean("useNbt"));
                if (full.contains("useComponents")) payload.putBoolean("useComponents", full.getBoolean("useComponents"));
                if (full.contains("filterItems")) payload.put("filterItems", full.get("filterItems").copy());
            });
            summary.put("whitelist", String.valueOf(payload.getBoolean("whitelist")));
        } else if (ReflectiveBridge.isInstance(be, CLS_REDSTONE_ADDON)) {
            payload.putString("kind", "redstone_addon");
            Object mode = ReflectiveBridge.getField(be, "activeMode").orElse(null);
            if (mode instanceof Enum<?> e) {
                payload.putString("active_mode", e.name());
                summary.put("mode", e.name());
            }
            int slot = ReflectiveBridge.asInt(ReflectiveBridge.getField(be, "monitoredSlot").orElse(0), 0);
            payload.putInt("monitored_slot", slot);
            summary.put("slot", String.valueOf(slot));
        }

        BrushConfigData candidate = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            ctx.state().getBlock().getName().getString(),
            payload,
            List.of(),
            summary
        );
        return candidate.hasEffectiveConfig() ? Optional.of(candidate) : Optional.empty();
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ConfigDiff.incompatible("Incompatible Oritech target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not a configurable Oritech block");
        }
        CompoundTag payload = data.virtualPayload();
        String kind = payload.getString("kind");
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        boolean comparedAny = false;

        if ("machine".equals(kind) && ReflectiveBridge.isInstance(be, CLS_MACHINE)) {
            Object curMode = ReflectiveBridge.invoke(be, "getInventoryInputMode")
                .or(() -> ReflectiveBridge.getField(be, "inventoryInputMode")).orElse(null);
            if (payload.contains("input_mode") && curMode instanceof Enum<?> e) {
                comparedAny = true;
                if (!e.name().equals(payload.getString("input_mode"))) {
                    changes.add(new ConfigDiff.DiffEntry("input_mode", e.name(), payload.getString("input_mode")));
                }
            }
            Object curColor = ReflectiveBridge.invoke(be, "getCurrentColor")
                .or(() -> ReflectiveBridge.getField(be, "currentColor")).orElse(null);
            if (payload.contains("color") && curColor instanceof Enum<?> e) {
                comparedAny = true;
                if (!e.name().equals(payload.getString("color"))) {
                    changes.add(new ConfigDiff.DiffEntry("color", e.name(), payload.getString("color")));
                }
            }
        } else if ("filter".equals(kind) && ReflectiveBridge.isInstance(be, CLS_ITEM_FILTER)) {
            if (payload.contains("whitelist") || payload.contains("useNbt")
                || payload.contains("useComponents") || payload.contains("filterItems")) {
                comparedAny = true;
                CompoundTag cur = ReflectiveBridge.readConfigViewNbt(be).orElseGet(CompoundTag::new);
                if (payload.contains("whitelist") && cur.getBoolean("whitelist") != payload.getBoolean("whitelist")) {
                    changes.add(new ConfigDiff.DiffEntry(
                        "whitelist", String.valueOf(cur.getBoolean("whitelist")), String.valueOf(payload.getBoolean("whitelist"))
                    ));
                }
                if (payload.contains("useNbt") && cur.getBoolean("useNbt") != payload.getBoolean("useNbt")) {
                    changes.add(new ConfigDiff.DiffEntry(
                        "useNbt", String.valueOf(cur.getBoolean("useNbt")), String.valueOf(payload.getBoolean("useNbt"))
                    ));
                }
                if (payload.contains("useComponents") && cur.getBoolean("useComponents") != payload.getBoolean("useComponents")) {
                    changes.add(new ConfigDiff.DiffEntry(
                        "useComponents", String.valueOf(cur.getBoolean("useComponents")), String.valueOf(payload.getBoolean("useComponents"))
                    ));
                }
                if (payload.contains("filterItems") && !String.valueOf(cur.get("filterItems")).equals(String.valueOf(payload.get("filterItems")))) {
                    changes.add(new ConfigDiff.DiffEntry("filterItems", "current", "blueprint"));
                }
            }
        } else if ("redstone_addon".equals(kind) && ReflectiveBridge.isInstance(be, CLS_REDSTONE_ADDON)) {
            Object curMode = ReflectiveBridge.getField(be, "activeMode").orElse(null);
            if (payload.contains("active_mode") && curMode instanceof Enum<?> e) {
                comparedAny = true;
                if (!e.name().equals(payload.getString("active_mode"))) {
                    changes.add(new ConfigDiff.DiffEntry("active_mode", e.name(), payload.getString("active_mode")));
                }
            }
            if (payload.contains("monitored_slot")) {
                comparedAny = true;
                int curSlot = ReflectiveBridge.asInt(ReflectiveBridge.getField(be, "monitoredSlot").orElse(0), 0);
                if (curSlot != payload.getInt("monitored_slot")) {
                    changes.add(new ConfigDiff.DiffEntry(
                        "monitored_slot", String.valueOf(curSlot), String.valueOf(payload.getInt("monitored_slot"))
                    ));
                }
            }
        } else {
            return ConfigDiff.incompatible("Oritech target type mismatch");
        }

        if (!comparedAny) return ConfigDiff.incompatible("Oritech target has no matching config fields");
        if (changes.isEmpty()) return ConfigDiff.noChange("Oritech configuration already matches");
        return ConfigDiff.compatible(changes, "Oritech configuration ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Oritech target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not a configurable Oritech block");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        String kind = payload.getString("kind");
        boolean modified = false;
        boolean comparedAny = false;

        if ("machine".equals(kind) && ReflectiveBridge.isInstance(be, CLS_MACHINE)) {
            Object curMode = ReflectiveBridge.invoke(be, "getInventoryInputMode")
                .or(() -> ReflectiveBridge.getField(be, "inventoryInputMode")).orElse(null);
            if (payload.contains("input_mode") && curMode instanceof Enum<?> e) {
                comparedAny = true;
                Object want = ReflectiveBridge.findEnumConstant(e.getDeclaringClass(), payload.getString("input_mode")).orElse(null);
                if (want != null && want != curMode && ReflectiveBridge.setField(be, "inventoryInputMode", want)) {
                    modified = true;
                }
            }
            Object curColor = ReflectiveBridge.invoke(be, "getCurrentColor")
                .or(() -> ReflectiveBridge.getField(be, "currentColor")).orElse(null);
            if (payload.contains("color") && curColor instanceof Enum<?> e) {
                comparedAny = true;
                Object want = ReflectiveBridge.findEnumConstant(e.getDeclaringClass(), payload.getString("color")).orElse(null);
                if (want != null && want != curColor) {
                    Class<?> colorCls = ReflectiveBridge.findClass(CLS_COLOR_VARIANT).orElse(e.getDeclaringClass());
                    boolean setViaMethod = ReflectiveBridge.findMethod(be.getClass(), "setCurrentColor", colorCls)
                        .map(m -> {
                            ReflectiveBridge.invokeMethod(m, be, want);
                            return true;
                        }).orElse(false);
                    if (setViaMethod || ReflectiveBridge.setField(be, "currentColor", want)) {
                        modified = true;
                    }
                }
            }
        } else if ("filter".equals(kind) && ReflectiveBridge.isInstance(be, CLS_ITEM_FILTER)) {
            CompoundTag patch = new CompoundTag();
            if (payload.contains("whitelist")) patch.putBoolean("whitelist", payload.getBoolean("whitelist"));
            if (payload.contains("useNbt")) patch.putBoolean("useNbt", payload.getBoolean("useNbt"));
            if (payload.contains("useComponents")) patch.putBoolean("useComponents", payload.getBoolean("useComponents"));
            if (payload.contains("filterItems")) patch.put("filterItems", payload.get("filterItems").copy());
            if (!patch.isEmpty()) {
                comparedAny = true;
                ReflectiveBridge.writeConfigDeltaNbt(be, patch);
                ReflectiveBridge.findClass(CLS_SYNC_TYPE)
                    .flatMap(cls -> ReflectiveBridge.findEnumConstant(cls, "GUI_OPEN"))
                    .ifPresent(syncType -> ReflectiveBridge.invoke(
                        be, "sendUpdate", new Class<?>[]{syncType.getClass()}, syncType
                    ));
                modified = true;
            }
        } else if ("redstone_addon".equals(kind) && ReflectiveBridge.isInstance(be, CLS_REDSTONE_ADDON)) {
            Object curMode = ReflectiveBridge.getField(be, "activeMode").orElse(null);
            if (payload.contains("active_mode") && curMode instanceof Enum<?> e) {
                comparedAny = true;
                Object want = ReflectiveBridge.findEnumConstant(e.getDeclaringClass(), payload.getString("active_mode")).orElse(null);
                if (want != null && want != curMode && ReflectiveBridge.setField(be, "activeMode", want)) {
                    modified = true;
                }
            }
            if (payload.contains("monitored_slot")) {
                comparedAny = true;
                int wantSlot = payload.getInt("monitored_slot");
                int curSlot = ReflectiveBridge.asInt(ReflectiveBridge.getField(be, "monitoredSlot").orElse(0), 0);
                if (curSlot != wantSlot && ReflectiveBridge.setField(be, "monitoredSlot", wantSlot)) {
                    modified = true;
                }
            }
            if (modified) {
                ReflectiveBridge.invoke(be, "sendDataToClient");
            }
        } else {
            return ApplyResult.incompatible("Oritech target type mismatch");
        }

        if (!comparedAny && !modified) return ApplyResult.incompatible("Oritech target has no matching config fields");
        if (!modified) return ApplyResult.noChange("Oritech configuration unchanged");
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Oritech configuration");
    }
}
