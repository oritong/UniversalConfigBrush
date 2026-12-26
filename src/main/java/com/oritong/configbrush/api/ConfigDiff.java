package com.oritong.configbrush.api;

import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Result of dry-run comparison between a target block and a {@link BrushConfigData}.
 */
public record ConfigDiff(
    CompatibilityStatus status,
    List<DiffEntry> changes,
    List<MissingConsumable> missingConsumables,
    String summaryMessage
) {
    public ConfigDiff {
        Objects.requireNonNull(status, "status must not be null");
        changes = changes == null ? List.of() : List.copyOf(changes);
        missingConsumables = missingConsumables == null ? List.of() : List.copyOf(missingConsumables);
        summaryMessage = summaryMessage == null ? "" : summaryMessage;
    }

    public record DiffEntry(String key, String beforeValue, String afterValue) {
        public DiffEntry {
            key = key == null ? "" : key;
            beforeValue = beforeValue == null ? "" : beforeValue;
            afterValue = afterValue == null ? "" : afterValue;
        }
    }

    public record MissingConsumable(ConsumableRequirement requirement, int available, int needed) {
        public MissingConsumable {
            Objects.requireNonNull(requirement, "requirement must not be null");
            available = Math.max(0, available);
            needed = Math.max(0, needed);
        }

        public int shortfall() {
            return Math.max(0, needed - available);
        }
    }

    public static ConfigDiff compatible(List<DiffEntry> changes, String summaryMessage) {
        return new ConfigDiff(CompatibilityStatus.COMPATIBLE, changes, List.of(), summaryMessage);
    }

    public static ConfigDiff partial(
        List<DiffEntry> changes,
        List<MissingConsumable> missingConsumables,
        String summaryMessage
    ) {
        return new ConfigDiff(CompatibilityStatus.PARTIAL_MISSING_ITEM, changes, missingConsumables, summaryMessage);
    }

    public static ConfigDiff noChange() {
        return new ConfigDiff(CompatibilityStatus.NO_CHANGE, List.of(), List.of(), "");
    }

    public static ConfigDiff noChange(String summaryMessage) {
        return new ConfigDiff(CompatibilityStatus.NO_CHANGE, List.of(), List.of(), summaryMessage);
    }

    public static ConfigDiff incompatible(String reason) {
        return new ConfigDiff(CompatibilityStatus.INCOMPATIBLE, List.of(), List.of(), reason);
    }

    public static ConfigDiff rejected(String reason) {
        return new ConfigDiff(CompatibilityStatus.REJECTED_NO_PERMISSION, List.of(), List.of(), reason);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeEnum(status);
        buf.writeVarInt(changes.size());
        for (DiffEntry entry : changes) {
            buf.writeUtf(entry.key());
            buf.writeUtf(entry.beforeValue());
            buf.writeUtf(entry.afterValue());
        }
        buf.writeVarInt(missingConsumables.size());
        for (MissingConsumable missing : missingConsumables) {
            missing.requirement().encode(buf);
            buf.writeVarInt(missing.available());
            buf.writeVarInt(missing.needed());
        }
        buf.writeUtf(summaryMessage);
    }

    public static ConfigDiff decode(FriendlyByteBuf buf) {
        CompatibilityStatus status = buf.readEnum(CompatibilityStatus.class);
        int changeCount = buf.readVarInt();
        List<DiffEntry> changes = new ArrayList<>(Math.max(0, changeCount));
        for (int i = 0; i < changeCount; i++) {
            changes.add(new DiffEntry(buf.readUtf(), buf.readUtf(), buf.readUtf()));
        }
        int missingCount = buf.readVarInt();
        List<MissingConsumable> missing = new ArrayList<>(Math.max(0, missingCount));
        for (int i = 0; i < missingCount; i++) {
            ConsumableRequirement req = ConsumableRequirement.decode(buf);
            int available = buf.readVarInt();
            int needed = buf.readVarInt();
            missing.add(new MissingConsumable(req, available, needed));
        }
        String summary = buf.readUtf();
        return new ConfigDiff(status, changes, missing, summary);
    }
}
