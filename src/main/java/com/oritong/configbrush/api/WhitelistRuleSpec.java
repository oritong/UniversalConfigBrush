package com.oritong.configbrush.api;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Immutable specification of a Datapack JSON whitelist rule, shared between server loader
 * and client preview sync packet.
 */
public record WhitelistRuleSpec(
    ResourceLocation ruleId,
    int priority,
    List<ResourceLocation> targetBlocks,
    List<ResourceLocation> targetBlockTags,
    List<String> allowedNbtPaths,
    boolean stripItemCounts,
    int maxCollectionSize,
    String displayName
) {
    public static final int DEFAULT_PRIORITY = 150;
    public static final int DEFAULT_MAX_COLLECTION_SIZE = 64;

    public WhitelistRuleSpec {
        Objects.requireNonNull(ruleId, "ruleId must not be null");
        priority = Math.max(IConfigAdapter.PRIORITY_DATAPACK_MIN, Math.min(IConfigAdapter.PRIORITY_DATAPACK_MAX, priority));
        targetBlocks = targetBlocks == null ? List.of() : List.copyOf(targetBlocks);
        targetBlockTags = targetBlockTags == null ? List.of() : List.copyOf(targetBlockTags);
        allowedNbtPaths = allowedNbtPaths == null ? List.of() : List.copyOf(allowedNbtPaths);
        maxCollectionSize = Math.max(1, Math.min(DEFAULT_MAX_COLLECTION_SIZE, maxCollectionSize));
        displayName = displayName == null ? "" : displayName;
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeResourceLocation(ruleId);
        buf.writeVarInt(priority);
        buf.writeVarInt(targetBlocks.size());
        for (ResourceLocation block : targetBlocks) {
            buf.writeResourceLocation(block);
        }
        buf.writeVarInt(targetBlockTags.size());
        for (ResourceLocation tag : targetBlockTags) {
            buf.writeResourceLocation(tag);
        }
        buf.writeVarInt(allowedNbtPaths.size());
        for (String path : allowedNbtPaths) {
            buf.writeUtf(path);
        }
        buf.writeBoolean(stripItemCounts);
        buf.writeVarInt(maxCollectionSize);
        buf.writeUtf(displayName);
    }

    public static WhitelistRuleSpec decode(FriendlyByteBuf buf) {
        ResourceLocation ruleId = buf.readResourceLocation();
        int priority = buf.readVarInt();
        int blockCount = buf.readVarInt();
        List<ResourceLocation> blocks = new ArrayList<>(Math.max(0, blockCount));
        for (int i = 0; i < blockCount; i++) {
            blocks.add(buf.readResourceLocation());
        }
        int tagCount = buf.readVarInt();
        List<ResourceLocation> tags = new ArrayList<>(Math.max(0, tagCount));
        for (int i = 0; i < tagCount; i++) {
            tags.add(buf.readResourceLocation());
        }
        int pathCount = buf.readVarInt();
        List<String> paths = new ArrayList<>(Math.max(0, pathCount));
        for (int i = 0; i < pathCount; i++) {
            paths.add(buf.readUtf());
        }
        boolean stripCounts = buf.readBoolean();
        int maxCol = buf.readVarInt();
        String displayName = buf.readUtf();
        return new WhitelistRuleSpec(ruleId, priority, blocks, tags, paths, stripCounts, maxCol, displayName);
    }
}
