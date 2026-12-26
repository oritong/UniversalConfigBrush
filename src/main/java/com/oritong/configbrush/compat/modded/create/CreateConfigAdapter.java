package com.oritong.configbrush.compat.modded.create;

import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Native soft-compat adapter for Create 1.21.1 ({@code SmartBlockEntity} behaviours).
 *
 * <p>Supports pure virtual configs (zero physical item duplication):
 * <ul>
 *   <li>{@code FilteringBehaviour}: ghost filter item (count strictly stripped to 1)</li>
 *   <li>{@code ScrollValueBehaviour}: numeric settings (e.g. Rotation Speed Controller target RPM)</li>
 *   <li>{@code LinkBehaviour}: Redstone Link frequency pair + receive/transmit mode</li>
 * </ul>
 */
public final class CreateConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("config_brush", "create");

    private static final String CLS_SMART_BE = "com.simibubi.create.foundation.blockEntity.SmartBlockEntity";
    private static final String CLS_FILTER_TYPE = "com.simibubi.create.foundation.blockEntity.behaviour.filtering.FilteringBehaviour";
    private static final String CLS_SCROLL_TYPE = "com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour";
    private static final String CLS_LINK_TYPE = "com.simibubi.create.foundation.blockEntity.behaviour.linked.LinkBehaviour";

    private static final String KEY_FILTER = "filter_item";
    private static final String KEY_SCROLL = "scroll_value";
    private static final String KEY_LINK_FIRST = "link_first";
    private static final String KEY_LINK_SECOND = "link_second";
    private static final String KEY_LINK_MODE = "link_mode";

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
        if (!ReflectiveBridge.isInstance(be, CLS_SMART_BE)) {
            return false;
        }
        return getBehaviour(be, CLS_FILTER_TYPE) != null
            || getBehaviour(be, CLS_SCROLL_TYPE) != null
            || getBehaviour(be, CLS_LINK_TYPE) != null;
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        BlockEntity be = ctx.blockEntity();
        if (!supports(ctx) || be == null) {
            return Optional.empty();
        }
        CompoundTag payload = new CompoundTag();
        Map<String, String> summary = new LinkedHashMap<>();

        Object filter = getBehaviour(be, CLS_FILTER_TYPE);
        if (filter != null) {
            Object stackObj = ReflectiveBridge.invoke(filter, "getFilter").orElse(null);
            if (stackObj instanceof ItemStack stack) {
                ItemStack ghost = ReflectiveBridge.stripToGhost(stack);
                if (!ghost.isEmpty()) {
                    payload.put(KEY_FILTER, ghost.save(ctx.level().registryAccess()));
                    summary.put("filter", ghost.getHoverName().getString());
                } else {
                    payload.put(KEY_FILTER, new CompoundTag());
                    summary.put("filter", "empty");
                }
            }
        }

        Object scroll = getBehaviour(be, CLS_SCROLL_TYPE);
        if (scroll != null) {
            int val = ReflectiveBridge.asInt(ReflectiveBridge.invoke(scroll, "getValue").orElse(0), 0);
            payload.putInt(KEY_SCROLL, val);
            summary.put("value", String.valueOf(val));
        }

        Object link = getBehaviour(be, CLS_LINK_TYPE);
        if (link != null) {
            Object freqFirst = ReflectiveBridge.getField(link, "frequencyFirst").orElse(null);
            Object freqSecond = ReflectiveBridge.getField(link, "frequencyLast").orElse(null);
            saveFrequency(payload, KEY_LINK_FIRST, freqFirst, ctx);
            saveFrequency(payload, KEY_LINK_SECOND, freqSecond, ctx);
            Object mode = ReflectiveBridge.invoke(link, "getMode").orElse(null);
            if (mode instanceof Enum<?> e) {
                payload.putString(KEY_LINK_MODE, e.name());
                summary.put("link_mode", e.name());
            }
            summary.put("redstone_link", "configured");
        }

        if (payload.isEmpty()) {
            return Optional.empty();
        }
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
            return ConfigDiff.incompatible("Incompatible Create configuration target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ConfigDiff.incompatible("Not a configurable Create SmartBlockEntity");
        }
        CompoundTag payload = data.virtualPayload();
        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        boolean comparedAny = false;

        if (payload.contains(KEY_FILTER, Tag.TAG_COMPOUND)) {
            Object filter = getBehaviour(be, CLS_FILTER_TYPE);
            if (filter != null) {
                comparedAny = true;
                ItemStack cur = ReflectiveBridge.invoke(filter, "getFilter").orElse(null) instanceof ItemStack s ? s : ItemStack.EMPTY;
                ItemStack want = readGhost(payload.getCompound(KEY_FILTER), ctx);
                if (!ItemStack.isSameItemSameComponents(cur, want)) {
                    changes.add(new ConfigDiff.DiffEntry(
                        "filter",
                        cur.isEmpty() ? "empty" : cur.getHoverName().getString(),
                        want.isEmpty() ? "empty" : want.getHoverName().getString()
                    ));
                }
            }
        }

        if (payload.contains(KEY_SCROLL)) {
            Object scroll = getBehaviour(be, CLS_SCROLL_TYPE);
            if (scroll != null) {
                comparedAny = true;
                int cur = ReflectiveBridge.asInt(ReflectiveBridge.invoke(scroll, "getValue").orElse(0), 0);
                int want = payload.getInt(KEY_SCROLL);
                if (cur != want) {
                    changes.add(new ConfigDiff.DiffEntry("value", String.valueOf(cur), String.valueOf(want)));
                }
            }
        }

        if ((payload.contains(KEY_LINK_FIRST) || payload.contains(KEY_LINK_SECOND))) {
            Object link = getBehaviour(be, CLS_LINK_TYPE);
            if (link != null) {
                comparedAny = true;
                ItemStack curFirst = readFreqStack(ReflectiveBridge.getField(link, "frequencyFirst").orElse(null));
                ItemStack curSecond = readFreqStack(ReflectiveBridge.getField(link, "frequencyLast").orElse(null));
                ItemStack wantFirst = readGhost(payload.getCompound(KEY_LINK_FIRST), ctx);
                ItemStack wantSecond = readGhost(payload.getCompound(KEY_LINK_SECOND), ctx);
                if (!ItemStack.isSameItemSameComponents(curFirst, wantFirst)
                    || !ItemStack.isSameItemSameComponents(curSecond, wantSecond)) {
                    changes.add(new ConfigDiff.DiffEntry("link_frequency", "current", "blueprint"));
                }
            }
        }

        if (!comparedAny) {
            return ConfigDiff.incompatible("Create block lacks matching behaviour");
        }
        if (changes.isEmpty()) {
            return ConfigDiff.noChange("Create configuration already matches");
        }
        return ConfigDiff.compatible(changes, "Create configuration ready (" + changes.size() + " changes)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data)) {
            return ApplyResult.incompatible("Incompatible Create configuration target");
        }
        BlockEntity be = ctx.blockEntity();
        if (be == null) {
            return ApplyResult.incompatible("Not a configurable Create SmartBlockEntity");
        }
        BrushConfigData previous = capture(ctx).orElse(null);
        CompoundTag payload = data.virtualPayload();
        boolean modified = false;
        boolean comparedAny = false;

        if (payload.contains(KEY_FILTER, Tag.TAG_COMPOUND)) {
            Object filter = getBehaviour(be, CLS_FILTER_TYPE);
            if (filter != null) {
                comparedAny = true;
                ItemStack cur = ReflectiveBridge.invoke(filter, "getFilter").orElse(null) instanceof ItemStack s ? s : ItemStack.EMPTY;
                ItemStack want = readGhost(payload.getCompound(KEY_FILTER), ctx);
                if (!ItemStack.isSameItemSameComponents(cur, want)) {
                    ReflectiveBridge.invokeAny(filter, "setFilter", want);
                    modified = true;
                }
            }
        }

        if (payload.contains(KEY_SCROLL)) {
            Object scroll = getBehaviour(be, CLS_SCROLL_TYPE);
            if (scroll != null) {
                comparedAny = true;
                int cur = ReflectiveBridge.asInt(ReflectiveBridge.invoke(scroll, "getValue").orElse(0), 0);
                int want = payload.getInt(KEY_SCROLL);
                if (cur != want) {
                    ReflectiveBridge.invokeAny(scroll, "setValue", want);
                    modified = true;
                }
            }
        }

        if (payload.contains(KEY_LINK_FIRST) || payload.contains(KEY_LINK_SECOND)) {
            Object link = getBehaviour(be, CLS_LINK_TYPE);
            if (link != null) {
                comparedAny = true;
                ItemStack wantFirst = readGhost(payload.getCompound(KEY_LINK_FIRST), ctx);
                ItemStack wantSecond = readGhost(payload.getCompound(KEY_LINK_SECOND), ctx);
                ReflectiveBridge.invokeAny(link, "setFrequency", true, wantFirst);
                ReflectiveBridge.invokeAny(link, "setFrequency", false, wantSecond);
                modified = true;
            }
        }

        if (!comparedAny) {
            return ApplyResult.incompatible("Create block lacks matching behaviour");
        }
        if (!modified) {
            return ApplyResult.noChange("Create configuration unchanged");
        }
        ReflectiveBridge.invoke(be, "sendData");
        markDirtyAndSync(ctx);
        return ApplyResult.success(previous, "Applied Create configuration");
    }

    private static @Nullable Object getBehaviour(BlockEntity be, String behaviourClassName) {
        Object typeObj = ReflectiveBridge.getStaticField(behaviourClassName, "TYPE").orElse(null);
        if (typeObj == null) {
            return null;
        }
        return ReflectiveBridge.invokeAny(be, "getBehaviour", typeObj).orElse(null);
    }

    private static void saveFrequency(CompoundTag payload, String key, @Nullable Object freq, BrushContext ctx) {
        ItemStack stack = readFreqStack(freq);
        if (stack.isEmpty()) {
            payload.put(key, new CompoundTag());
        } else {
            payload.put(key, stack.save(ctx.level().registryAccess()));
        }
    }

    private static ItemStack readFreqStack(@Nullable Object freq) {
        if (freq == null) {
            return ItemStack.EMPTY;
        }
        Object stackObj = ReflectiveBridge.invoke(freq, "getStack").orElse(null);
        return stackObj instanceof ItemStack s ? ReflectiveBridge.stripToGhost(s) : ItemStack.EMPTY;
    }

    private static ItemStack readGhost(CompoundTag tag, BrushContext ctx) {
        if (tag == null || tag.isEmpty()) {
            return ItemStack.EMPTY;
        }
        return ReflectiveBridge.stripToGhost(ItemStack.parseOptional(ctx.level().registryAccess(), tag));
    }
}
