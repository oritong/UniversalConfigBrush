package com.oritong.configbrush.api;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.Optional;

/**
 * Version-neutral description of a physical consumable item required to apply a configuration
 * (e.g. upgrade cards, covers, glow ink sacs, honeycomb).
 */
public record ConsumableRequirement(
    String slotKey,
    ResourceLocation itemOrTagId,
    boolean isTag,
    int count,
    @Nullable CompoundTag requiredMeta,
    boolean allowPartial
) {
    public static final Codec<ConsumableRequirement> CODEC = RecordCodecBuilder.create(instance -> instance.group(
        Codec.STRING.fieldOf("slot_key").forGetter(ConsumableRequirement::slotKey),
        ResourceLocation.CODEC.fieldOf("item_or_tag_id").forGetter(ConsumableRequirement::itemOrTagId),
        Codec.BOOL.optionalFieldOf("is_tag", false).forGetter(ConsumableRequirement::isTag),
        Codec.INT.fieldOf("count").forGetter(ConsumableRequirement::count),
        CompoundTag.CODEC.optionalFieldOf("required_meta").forGetter(req -> Optional.ofNullable(req.requiredMeta())),
        Codec.BOOL.optionalFieldOf("allow_partial", false).forGetter(ConsumableRequirement::allowPartial)
    ).apply(instance, (slotKey, id, isTag, count, meta, allowPartial) ->
        new ConsumableRequirement(slotKey, id, isTag, count, meta.orElse(null), allowPartial)
    ));

    public static final StreamCodec<FriendlyByteBuf, ConsumableRequirement> STREAM_CODEC = StreamCodec.of(
        (buf, req) -> req.encode(buf),
        ConsumableRequirement::decode
    );

    public ConsumableRequirement {
        if (slotKey == null || slotKey.isBlank()) {
            throw new IllegalArgumentException("slotKey must not be blank");
        }
        Objects.requireNonNull(itemOrTagId, "itemOrTagId must not be null");
        if (count <= 0) {
            throw new IllegalArgumentException("count must be positive: " + count);
        }
        requiredMeta = requiredMeta == null ? null : requiredMeta.copy();
    }

    @Override
    public @Nullable CompoundTag requiredMeta() {
        return requiredMeta == null ? null : requiredMeta.copy();
    }

    public boolean matches(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (isTag) {
            TagKey<Item> tagKey = TagKey.create(Registries.ITEM, itemOrTagId);
            if (!stack.is(tagKey)) {
                return false;
            }
        } else {
            ResourceLocation actualId = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (!itemOrTagId.equals(actualId)) {
                return false;
            }
        }
        if (requiredMeta != null && !requiredMeta.isEmpty()) {
            CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
            if (customData == null) {
                return false;
            }
            CompoundTag actualTag = customData.copyTag();
            if (!NbtUtils.compareNbt(requiredMeta, actualTag, true)) {
                return false;
            }
        }
        return true;
    }

    public ItemStack createCreativeStack(int desiredCount) {
        int clamped = Math.max(1, desiredCount);
        Item item = null;
        if (isTag) {
            TagKey<Item> tagKey = TagKey.create(Registries.ITEM, itemOrTagId);
            var tagOpt = BuiltInRegistries.ITEM.getTag(tagKey);
            if (tagOpt.isPresent() && tagOpt.get().size() > 0) {
                item = tagOpt.get().get(0).value();
            }
        } else if (BuiltInRegistries.ITEM.containsKey(itemOrTagId)) {
            item = BuiltInRegistries.ITEM.get(itemOrTagId);
        }
        if (item == null) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = new ItemStack(item, clamped);
        stack.getItem().verifyComponentsAfterLoad(stack);
        if (requiredMeta != null && !requiredMeta.isEmpty()) {
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(requiredMeta.copy()));
        }
        return stack;
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(slotKey);
        buf.writeResourceLocation(itemOrTagId);
        buf.writeBoolean(isTag);
        buf.writeVarInt(count);
        buf.writeBoolean(requiredMeta != null);
        if (requiredMeta != null) {
            buf.writeNbt(requiredMeta);
        }
        buf.writeBoolean(allowPartial);
    }

    public static ConsumableRequirement decode(FriendlyByteBuf buf) {
        String slotKey = buf.readUtf();
        ResourceLocation itemOrTagId = buf.readResourceLocation();
        boolean isTag = buf.readBoolean();
        int count = buf.readVarInt();
        CompoundTag meta = buf.readBoolean() ? buf.readNbt() : null;
        boolean allowPartial = buf.readBoolean();
        return new ConsumableRequirement(slotKey, itemOrTagId, isTag, count, meta, allowPartial);
    }
}
