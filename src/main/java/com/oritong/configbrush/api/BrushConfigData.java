package com.oritong.configbrush.api;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Version-neutral configuration payload captured from or applied to a block/block entity.
 * Strictly separates pure virtual configuration from physical consumable item requirements.
 */
public record BrushConfigData(
    int schemaVersion,
    ResourceLocation adapterId,
    ResourceLocation sourceBlockId,
    String displayLabel,
    CompoundTag virtualPayload,
    List<ConsumableRequirement> consumables,
    Map<String, String> previewSummary
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;
    private static final Set<String> METADATA_ONLY_KEYS = Set.of("source_facing", "source_side", "kind");

    public static final Codec<BrushConfigData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
        Codec.INT.optionalFieldOf("schema_version", CURRENT_SCHEMA_VERSION).forGetter(BrushConfigData::schemaVersion),
        ResourceLocation.CODEC.fieldOf("adapter_id").forGetter(BrushConfigData::adapterId),
        ResourceLocation.CODEC.fieldOf("source_block_id").forGetter(BrushConfigData::sourceBlockId),
        Codec.STRING.optionalFieldOf("display_label", "").forGetter(BrushConfigData::displayLabel),
        CompoundTag.CODEC.optionalFieldOf("virtual_payload", new CompoundTag()).forGetter(BrushConfigData::virtualPayload),
        ConsumableRequirement.CODEC.listOf().optionalFieldOf("consumables", List.of()).forGetter(BrushConfigData::consumables),
        Codec.unboundedMap(Codec.STRING, Codec.STRING).optionalFieldOf("preview_summary", Map.of()).forGetter(BrushConfigData::previewSummary)
    ).apply(instance, BrushConfigData::new));

    public static final StreamCodec<FriendlyByteBuf, BrushConfigData> STREAM_CODEC = StreamCodec.of(
        (buf, data) -> data.encode(buf),
        BrushConfigData::decode
    );

    public BrushConfigData {
        Objects.requireNonNull(adapterId, "adapterId must not be null");
        Objects.requireNonNull(sourceBlockId, "sourceBlockId must not be null");
        displayLabel = displayLabel == null ? "" : displayLabel;
        virtualPayload = virtualPayload == null ? new CompoundTag() : virtualPayload.copy();
        consumables = consumables == null ? List.of() : List.copyOf(consumables);
        previewSummary = previewSummary == null
            ? Map.of()
            : Collections.unmodifiableMap(new LinkedHashMap<>(previewSummary));
    }

    @Override
    public CompoundTag virtualPayload() {
        return virtualPayload.copy();
    }

    public int totalConsumableCount() {
        int total = 0;
        for (ConsumableRequirement requirement : consumables) {
            total += requirement.count();
        }
        return total;
    }

    public boolean hasConsumables() {
        return !consumables.isEmpty();
    }

    /**
     * Returns {@code true} if this payload carries at least one real setting, upgrade map
     * (including explicit empty upgrade maps such as {@code "addons": {}}), or consumable
     * requirement beyond pure metadata keys.
     */
    public boolean hasEffectiveConfig() {
        if (!consumables.isEmpty()) {
            return true;
        }
        if (virtualPayload.isEmpty()) {
            return false;
        }
        for (String key : virtualPayload.getAllKeys()) {
            if (!METADATA_ONLY_KEYS.contains(key)) {
                return true;
            }
        }
        return false;
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(schemaVersion);
        buf.writeResourceLocation(adapterId);
        buf.writeResourceLocation(sourceBlockId);
        buf.writeUtf(displayLabel);
        buf.writeNbt(virtualPayload);
        buf.writeVarInt(consumables.size());
        for (ConsumableRequirement requirement : consumables) {
            requirement.encode(buf);
        }
        buf.writeVarInt(previewSummary.size());
        for (Map.Entry<String, String> entry : previewSummary.entrySet()) {
            buf.writeUtf(entry.getKey());
            buf.writeUtf(entry.getValue());
        }
    }

    public static BrushConfigData decode(FriendlyByteBuf buf) {
        int schemaVersion = buf.readVarInt();
        ResourceLocation adapterId = buf.readResourceLocation();
        ResourceLocation sourceBlockId = buf.readResourceLocation();
        String displayLabel = buf.readUtf();
        CompoundTag payload = buf.readNbt();
        int consumableSize = buf.readVarInt();
        List<ConsumableRequirement> consumables = new ArrayList<>(Math.max(0, consumableSize));
        for (int i = 0; i < consumableSize; i++) {
            consumables.add(ConsumableRequirement.decode(buf));
        }
        int summarySize = buf.readVarInt();
        Map<String, String> summary = new LinkedHashMap<>(Math.max(0, summarySize));
        for (int i = 0; i < summarySize; i++) {
            String key = buf.readUtf();
            String value = buf.readUtf();
            summary.put(key, value);
        }
        return new BrushConfigData(
            schemaVersion,
            adapterId,
            sourceBlockId,
            displayLabel,
            payload == null ? new CompoundTag() : payload,
            consumables,
            summary
        );
    }
}
