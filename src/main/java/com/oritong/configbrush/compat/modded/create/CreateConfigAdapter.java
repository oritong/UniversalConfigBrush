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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.Property;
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
    private static final String CLS_LINK_TYPE = "com.simibubi.create.content.redstone.link.LinkBehaviour";
    private static final String CLS_LINK_TYPE_LEGACY = "com.simibubi.create.foundation.blockEntity.behaviour.linked.LinkBehaviour";

    private static final String KEY_FILTER = "filter_item";
    private static final String KEY_SCROLL = "scroll_value";
    private static final String KEY_LINK_FIRST = "link_first";
    private static final String KEY_LINK_SECOND = "link_second";
    private static final String KEY_LINK_RECEIVER = "link_receiver";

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
            || getLinkBehaviour(be) != null;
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

        Object link = getLinkBehaviour(be);
        if (link != null) {
            ItemStack first = readLinkFrequency(link, true);
            ItemStack second = readLinkFrequency(link, false);
            saveGhost(payload, KEY_LINK_FIRST, first, ctx);
            saveGhost(payload, KEY_LINK_SECOND, second, ctx);
            if (!first.isEmpty()) {
                summary.put("freq_1", first.getHoverName().getString());
            }
            if (!second.isEmpty()) {
                summary.put("freq_2", second.getHoverName().getString());
            }
            BooleanProperty receiverProp = findReceiverProperty(ctx.state());
            if (receiverProp != null) {
                boolean isReceiver = ctx.state().getValue(receiverProp);
                payload.putBoolean(KEY_LINK_RECEIVER, isReceiver);
                summary.put("link_mode", isReceiver ? "receive" : "transmit");
            } else {
                Object listening = ReflectiveBridge.invoke(link, "isListening").orElse(null);
                if (listening instanceof Boolean b) {
                    summary.put("link_mode", b ? "receive" : "transmit");
                }
            }
            if (summary.isEmpty()) {
                summary.put("redstone_link", "empty");
            }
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
                ItemStack cur = ReflectiveBridge.invoke(filter, "getFilter").orElse(null) instanceof ItemStack s
                    ? ReflectiveBridge.stripToGhost(s)
                    : ItemStack.EMPTY;
                ItemStack want = readGhost(payload.getCompound(KEY_FILTER), ctx);
                if (!sameGhostStack(cur, want)) {
                    changes.add(new ConfigDiff.DiffEntry(
                        "filter",
                        stackLabel(cur),
                        stackLabel(want)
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

        if (payload.contains(KEY_LINK_FIRST) || payload.contains(KEY_LINK_SECOND) || payload.contains(KEY_LINK_RECEIVER)) {
            Object link = getLinkBehaviour(be);
            if (link != null) {
                comparedAny = true;
                ItemStack curFirst = readLinkFrequency(link, true);
                ItemStack curSecond = readLinkFrequency(link, false);
                ItemStack wantFirst = readGhost(payload.getCompound(KEY_LINK_FIRST), ctx);
                ItemStack wantSecond = readGhost(payload.getCompound(KEY_LINK_SECOND), ctx);
                if (!sameGhostStack(curFirst, wantFirst)) {
                    changes.add(new ConfigDiff.DiffEntry("freq_1", stackLabel(curFirst), stackLabel(wantFirst)));
                }
                if (!sameGhostStack(curSecond, wantSecond)) {
                    changes.add(new ConfigDiff.DiffEntry("freq_2", stackLabel(curSecond), stackLabel(wantSecond)));
                }
                if (payload.contains(KEY_LINK_RECEIVER)) {
                    BooleanProperty receiverProp = findReceiverProperty(ctx.state());
                    if (receiverProp != null) {
                        boolean curReceiver = ctx.state().getValue(receiverProp);
                        boolean wantReceiver = payload.getBoolean(KEY_LINK_RECEIVER);
                        if (curReceiver != wantReceiver) {
                            changes.add(new ConfigDiff.DiffEntry(
                                "link_mode",
                                curReceiver ? "receive" : "transmit",
                                wantReceiver ? "receive" : "transmit"
                            ));
                        }
                    }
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
                ItemStack cur = ReflectiveBridge.invoke(filter, "getFilter").orElse(null) instanceof ItemStack s
                    ? ReflectiveBridge.stripToGhost(s)
                    : ItemStack.EMPTY;
                ItemStack want = readGhost(payload.getCompound(KEY_FILTER), ctx);
                if (!sameGhostStack(cur, want)) {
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

        if (payload.contains(KEY_LINK_FIRST) || payload.contains(KEY_LINK_SECOND) || payload.contains(KEY_LINK_RECEIVER)) {
            Object link = getLinkBehaviour(be);
            if (link != null) {
                comparedAny = true;
                BlockEntity activeBe = be;
                Object activeLink = link;

                // Apply Redstone Link receive/transmit BlockState first so LinkBehaviour rebinds cleanly.
                if (payload.contains(KEY_LINK_RECEIVER)) {
                    BlockState state = ctx.level().getBlockState(ctx.pos());
                    BooleanProperty receiverProp = findReceiverProperty(state);
                    if (receiverProp != null) {
                        boolean curReceiver = state.getValue(receiverProp);
                        boolean wantReceiver = payload.getBoolean(KEY_LINK_RECEIVER);
                        if (curReceiver != wantReceiver) {
                            ctx.level().setBlock(ctx.pos(), state.setValue(receiverProp, wantReceiver), Block.UPDATE_ALL);
                            BlockEntity refreshed = ctx.level().getBlockEntity(ctx.pos());
                            if (refreshed != null) {
                                activeBe = refreshed;
                                ReflectiveBridge.invoke(activeBe, "createLink");
                                Object refreshedLink = getLinkBehaviour(activeBe);
                                if (refreshedLink != null) {
                                    activeLink = refreshedLink;
                                }
                            }
                            modified = true;
                        }
                    }
                }

                ItemStack curFirst = readLinkFrequency(activeLink, true);
                ItemStack curSecond = readLinkFrequency(activeLink, false);
                ItemStack wantFirst = readGhost(payload.getCompound(KEY_LINK_FIRST), ctx);
                ItemStack wantSecond = readGhost(payload.getCompound(KEY_LINK_SECOND), ctx);

                if (!sameGhostStack(curFirst, wantFirst)) {
                    ReflectiveBridge.invokeAny(activeLink, "setFrequency", true, wantFirst);
                    modified = true;
                }
                if (!sameGhostStack(curSecond, wantSecond)) {
                    ReflectiveBridge.invokeAny(activeLink, "setFrequency", false, wantSecond);
                    modified = true;
                }
                if (modified) {
                    ReflectiveBridge.invoke(activeBe, "updateTransmittedSignal");
                    be = activeBe;
                }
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

    private static @Nullable Object getLinkBehaviour(BlockEntity be) {
        Object link = getBehaviour(be, CLS_LINK_TYPE);
        if (link != null) {
            return link;
        }
        return getBehaviour(be, CLS_LINK_TYPE_LEGACY);
    }

    private static @Nullable Object getBehaviour(BlockEntity be, String behaviourClassName) {
        Object typeObj = ReflectiveBridge.getStaticField(behaviourClassName, "TYPE").orElse(null);
        if (typeObj == null) {
            return null;
        }
        return ReflectiveBridge.invokeAny(be, "getBehaviour", typeObj).orElse(null);
    }

    private static @Nullable BooleanProperty findReceiverProperty(BlockState state) {
        for (Property<?> prop : state.getProperties()) {
            if (prop instanceof BooleanProperty bp && "receiver".equals(bp.getName())) {
                return bp;
            }
        }
        return null;
    }

    private static ItemStack readLinkFrequency(Object link, boolean first) {
        Object freqObj = ReflectiveBridge.getField(link, first ? "frequencyFirst" : "frequencyLast").orElse(null);
        if (freqObj == null) {
            Object couple = ReflectiveBridge.invoke(link, "getNetworkKey").orElse(null);
            if (couple != null) {
                freqObj = ReflectiveBridge.invoke(couple, first ? "getFirst" : "getSecond").orElse(null);
            }
        }
        return readFreqStack(freqObj);
    }

    private static void saveGhost(CompoundTag payload, String key, ItemStack stack, BrushContext ctx) {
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

    private static boolean sameGhostStack(ItemStack a, ItemStack b) {
        if (a.isEmpty() && b.isEmpty()) {
            return true;
        }
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        return ItemStack.isSameItemSameComponents(a, b);
    }

    private static String stackLabel(ItemStack stack) {
        return stack.isEmpty() ? "empty" : stack.getHoverName().getString();
    }
}
