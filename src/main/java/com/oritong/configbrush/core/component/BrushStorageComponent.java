package com.oritong.configbrush.core.component;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.oritong.configbrush.ConfigBrushMod;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushMode;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Immutable payload storing the Universal Config Brush's active configuration,
 * 8 preset slots, painting mode, toggles, and 3D box selection anchor.
 * Serialized to ItemStack NBT on Minecraft 1.20.1 Forge.
 */
public record BrushStorageComponent(
    Optional<BrushConfigData> activeConfig,
    int selectedPresetIndex,
    int activePresetSlot,
    List<Optional<BrushConfigData>> presets,
    BrushMode mode,
    boolean applyConsumables,
    boolean relativeFacing,
    Optional<BlockPos> boxAnchorPos
) {
    public static final int PRESET_COUNT = 8;
    public static final int NO_ACTIVE_PRESET = -1;

    private static final Codec<Optional<BrushConfigData>> PRESET_SLOT_CODEC = RecordCodecBuilder.create(instance ->
        instance.group(
            BrushConfigData.CODEC.optionalFieldOf("data").forGetter(opt -> opt)
        ).apply(instance, opt -> opt)
    );

    public static final Codec<BrushStorageComponent> CODEC = RecordCodecBuilder.create(instance -> instance.group(
        BrushConfigData.CODEC.optionalFieldOf("active_config").forGetter(BrushStorageComponent::activeConfig),
        Codec.INT.optionalFieldOf("selected_preset_index", 0).forGetter(BrushStorageComponent::selectedPresetIndex),
        Codec.INT.optionalFieldOf("active_preset_slot", NO_ACTIVE_PRESET).forGetter(BrushStorageComponent::activePresetSlot),
        PRESET_SLOT_CODEC.listOf().optionalFieldOf("presets", emptyPresets()).forGetter(BrushStorageComponent::presets),
        BrushMode.CODEC.optionalFieldOf("mode", BrushMode.SINGLE).forGetter(BrushStorageComponent::mode),
        Codec.BOOL.optionalFieldOf("apply_consumables", true).forGetter(BrushStorageComponent::applyConsumables),
        Codec.BOOL.optionalFieldOf("relative_facing", false).forGetter(BrushStorageComponent::relativeFacing),
        BlockPos.CODEC.optionalFieldOf("box_anchor_pos").forGetter(BrushStorageComponent::boxAnchorPos)
    ).apply(instance, BrushStorageComponent::new));

    public static final BrushStorageComponent EMPTY = new BrushStorageComponent(
        Optional.empty(),
        0,
        NO_ACTIVE_PRESET,
        emptyPresets(),
        BrushMode.SINGLE,
        true,
        false,
        Optional.empty()
    );

    public BrushStorageComponent {
        activeConfig = activeConfig == null ? Optional.empty() : activeConfig;
        selectedPresetIndex = normalizeSlot(selectedPresetIndex);
        if (activeConfig.isEmpty() || activePresetSlot < 0 || activePresetSlot >= PRESET_COUNT) {
            activePresetSlot = NO_ACTIVE_PRESET;
        }
        presets = normalizePresets(presets);
        mode = mode == null ? BrushMode.SINGLE : mode;
        boxAnchorPos = boxAnchorPos == null ? Optional.empty() : boxAnchorPos.map(BlockPos::immutable);
    }

    public static int normalizeSlot(int slotIndex) {
        return Math.floorMod(slotIndex, PRESET_COUNT);
    }

    public static List<Optional<BrushConfigData>> emptyPresets() {
        List<Optional<BrushConfigData>> list = new ArrayList<>(PRESET_COUNT);
        for (int i = 0; i < PRESET_COUNT; i++) {
            list.add(Optional.empty());
        }
        return Collections.unmodifiableList(list);
    }

    private static List<Optional<BrushConfigData>> normalizePresets(List<Optional<BrushConfigData>> source) {
        List<Optional<BrushConfigData>> normalized = new ArrayList<>(PRESET_COUNT);
        for (int i = 0; i < PRESET_COUNT; i++) {
            Optional<BrushConfigData> entry = (source != null && i < source.size() && source.get(i) != null)
                ? source.get(i)
                : Optional.empty();
            normalized.add(entry);
        }
        return Collections.unmodifiableList(normalized);
    }

    public boolean hasActiveConfig() {
        return activeConfig.isPresent();
    }

    /**
     * Maps current brush state to item model override predicate value:
     * 0.0 = empty, 1.0 = temporary copied config (black), 2.0..9.0 = active preset slots 0..7.
     */
    public float itemModelState() {
        if (activeConfig.isEmpty()) {
            return 0.0F;
        }
        if (activePresetSlot >= 0 && activePresetSlot < PRESET_COUNT) {
            return 2.0F + activePresetSlot;
        }
        return 1.0F;
    }

    public Optional<BrushConfigData> presetAt(int slotIndex) {
        return presets.get(normalizeSlot(slotIndex));
    }

    public int filledPresetCount() {
        int count = 0;
        for (Optional<BrushConfigData> preset : presets) {
            if (preset.isPresent()) {
                count++;
            }
        }
        return count;
    }

    public BrushStorageComponent withActiveConfig(Optional<BrushConfigData> newActive) {
        return new BrushStorageComponent(
            newActive == null ? Optional.empty() : newActive,
            selectedPresetIndex,
            NO_ACTIVE_PRESET,
            presets,
            mode,
            applyConsumables,
            relativeFacing,
            boxAnchorPos
        );
    }

    public BrushStorageComponent clearActiveConfig() {
        return withActiveConfig(Optional.empty()).withBoxAnchorPos(Optional.empty());
    }

    public BrushStorageComponent withSelectedPresetIndex(int slotIndex) {
        return new BrushStorageComponent(
            activeConfig,
            normalizeSlot(slotIndex),
            activePresetSlot,
            presets,
            mode,
            applyConsumables,
            relativeFacing,
            boxAnchorPos
        );
    }

    public BrushStorageComponent withPreset(int slotIndex, Optional<BrushConfigData> data) {
        int slot = normalizeSlot(slotIndex);
        Optional<BrushConfigData> safeData = data == null ? Optional.empty() : data;
        List<Optional<BrushConfigData>> updated = new ArrayList<>(presets);
        updated.set(slot, safeData);
        int nextActivePreset = (safeData.isEmpty() && activePresetSlot == slot) ? NO_ACTIVE_PRESET : activePresetSlot;
        return new BrushStorageComponent(
            activeConfig,
            selectedPresetIndex,
            nextActivePreset,
            updated,
            mode,
            applyConsumables,
            relativeFacing,
            boxAnchorPos
        );
    }

    public BrushStorageComponent loadPresetToActive(int slotIndex) {
        int slot = normalizeSlot(slotIndex);
        Optional<BrushConfigData> loaded = presets.get(slot);
        return new BrushStorageComponent(
            loaded,
            slot,
            loaded.isPresent() ? slot : NO_ACTIVE_PRESET,
            presets,
            mode,
            applyConsumables,
            relativeFacing,
            Optional.empty()
        );
    }

    public BrushStorageComponent saveActiveToPreset(int slotIndex) {
        int slot = normalizeSlot(slotIndex);
        if (activeConfig.isEmpty()) {
            return withSelectedPresetIndex(slot);
        }
        List<Optional<BrushConfigData>> updated = new ArrayList<>(presets);
        updated.set(slot, activeConfig);
        return new BrushStorageComponent(
            activeConfig,
            slot,
            slot,
            updated,
            mode,
            applyConsumables,
            relativeFacing,
            boxAnchorPos
        );
    }

    public BrushStorageComponent deletePreset(int slotIndex) {
        int slot = normalizeSlot(slotIndex);
        List<Optional<BrushConfigData>> updated = new ArrayList<>(presets);
        updated.set(slot, Optional.empty());
        int nextActivePreset = (activePresetSlot == slot) ? NO_ACTIVE_PRESET : activePresetSlot;
        return new BrushStorageComponent(
            activeConfig,
            slot,
            nextActivePreset,
            updated,
            mode,
            applyConsumables,
            relativeFacing,
            boxAnchorPos
        );
    }

    public BrushStorageComponent withMode(BrushMode newMode) {
        BrushMode resolved = newMode == null ? BrushMode.SINGLE : newMode;
        Optional<BlockPos> anchor = resolved == BrushMode.BOX_SELECT ? boxAnchorPos : Optional.empty();
        return new BrushStorageComponent(
            activeConfig,
            selectedPresetIndex,
            activePresetSlot,
            presets,
            resolved,
            applyConsumables,
            relativeFacing,
            anchor
        );
    }

    public BrushStorageComponent withNextMode() {
        return withMode(mode.next());
    }

    public BrushStorageComponent withApplyConsumables(boolean enabled) {
        return new BrushStorageComponent(
            activeConfig,
            selectedPresetIndex,
            activePresetSlot,
            presets,
            mode,
            enabled,
            relativeFacing,
            boxAnchorPos
        );
    }

    public BrushStorageComponent withRelativeFacing(boolean enabled) {
        return new BrushStorageComponent(
            activeConfig,
            selectedPresetIndex,
            activePresetSlot,
            presets,
            mode,
            applyConsumables,
            enabled,
            boxAnchorPos
        );
    }

    public BrushStorageComponent withBoxAnchorPos(Optional<BlockPos> anchor) {
        return new BrushStorageComponent(
            activeConfig,
            selectedPresetIndex,
            activePresetSlot,
            presets,
            mode,
            applyConsumables,
            relativeFacing,
            anchor == null ? Optional.empty() : anchor.map(BlockPos::immutable)
        );
    }

    public CompoundTag toTag() {
        return CODEC.encodeStart(NbtOps.INSTANCE, this)
            .resultOrPartial(err -> ConfigBrushMod.LOGGER.error(
                "BrushStorageComponent.toTag() CODEC encode error: {}", err
            ))
            .filter(tag -> tag instanceof CompoundTag)
            .map(tag -> (CompoundTag) tag)
            .orElseGet(CompoundTag::new);
    }

    public static BrushStorageComponent fromTag(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            return EMPTY;
        }
        return CODEC.parse(NbtOps.INSTANCE, tag)
            .resultOrPartial(err -> ConfigBrushMod.LOGGER.error(
                "BrushStorageComponent.fromTag() CODEC decode error: {}", err
            ))
            .orElse(EMPTY);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBoolean(activeConfig.isPresent());
        activeConfig.ifPresent(cfg -> cfg.encode(buf));
        buf.writeVarInt(selectedPresetIndex);
        buf.writeVarInt(activePresetSlot);
        for (int i = 0; i < PRESET_COUNT; i++) {
            Optional<BrushConfigData> preset = presets.get(i);
            buf.writeBoolean(preset.isPresent());
            preset.ifPresent(cfg -> cfg.encode(buf));
        }
        buf.writeEnum(mode);
        buf.writeBoolean(applyConsumables);
        buf.writeBoolean(relativeFacing);
        buf.writeBoolean(boxAnchorPos.isPresent());
        boxAnchorPos.ifPresent(buf::writeBlockPos);
    }

    public static BrushStorageComponent decode(FriendlyByteBuf buf) {
        Optional<BrushConfigData> active = buf.readBoolean()
            ? Optional.of(BrushConfigData.decode(buf))
            : Optional.empty();
        int selectedIndex = buf.readVarInt();
        int activePreset = buf.readVarInt();
        List<Optional<BrushConfigData>> presets = new ArrayList<>(PRESET_COUNT);
        for (int i = 0; i < PRESET_COUNT; i++) {
            presets.add(buf.readBoolean() ? Optional.of(BrushConfigData.decode(buf)) : Optional.empty());
        }
        BrushMode mode = buf.readEnum(BrushMode.class);
        boolean applyConsumables = buf.readBoolean();
        boolean relativeFacing = buf.readBoolean();
        Optional<BlockPos> boxAnchor = buf.readBoolean()
            ? Optional.of(buf.readBlockPos().immutable())
            : Optional.empty();
        return new BrushStorageComponent(
            active,
            selectedIndex,
            activePreset,
            presets,
            mode,
            applyConsumables,
            relativeFacing,
            boxAnchor
        );
    }
}
