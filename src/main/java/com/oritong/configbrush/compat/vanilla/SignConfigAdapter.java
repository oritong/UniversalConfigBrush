package com.oritong.configbrush.compat.vanilla;

import com.oritong.configbrush.ConfigBrushMod;
import com.oritong.configbrush.api.ApplyOptions;
import com.oritong.configbrush.api.ApplyResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushContext;
import com.oritong.configbrush.api.ConfigDiff;
import com.oritong.configbrush.api.ConsumableRequirement;
import com.oritong.configbrush.api.ConsumedDelta;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.api.IConsumableProvider;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.HangingSignBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Vanilla 1.21 {@link SignBlockEntity} adapter (covers standing, wall, and hanging signs).
 * Text and dye color are virtual; upgrading to glowing text consumes {@code minecraft:glow_ink_sac},
 * and applying wax consumes {@code minecraft:honeycomb}. Neither is refundable on undo.
 */
public final class SignConfigAdapter implements IConfigAdapter {
    public static final ResourceLocation ID = ConfigBrushMod.id("vanilla_sign");
    public static final ResourceLocation GLOW_INK_SAC_ID = ResourceLocation.withDefaultNamespace("glow_ink_sac");
    public static final ResourceLocation HONEYCOMB_ID = ResourceLocation.withDefaultNamespace("honeycomb");

    public static final String SLOT_GLOW_FRONT = "glow_ink_front";
    public static final String SLOT_GLOW_BACK = "glow_ink_back";
    public static final String SLOT_WAX = "wax";

    private static final String KEY_FRONT = "front";
    private static final String KEY_BACK = "back";
    private static final String KEY_WAXED = "waxed";
    private static final String KEY_MESSAGES = "messages";
    private static final String KEY_FILTERED_MESSAGES = "filtered_messages";
    private static final String KEY_COLOR = "color";
    private static final String KEY_GLOWING = "glowing";

    private static final ConsumableRequirement REQ_GLOW_FRONT =
        new ConsumableRequirement(SLOT_GLOW_FRONT, GLOW_INK_SAC_ID, false, 1, null, true);
    private static final ConsumableRequirement REQ_GLOW_BACK =
        new ConsumableRequirement(SLOT_GLOW_BACK, GLOW_INK_SAC_ID, false, 1, null, true);
    private static final ConsumableRequirement REQ_WAX =
        new ConsumableRequirement(SLOT_WAX, HONEYCOMB_ID, false, 1, null, true);

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public int priority() {
        return PRIORITY_VANILLA;
    }

    @Override
    public boolean supports(BrushContext ctx) {
        return ctx.blockEntity() instanceof SignBlockEntity;
    }

    @Override
    public boolean isCompatibleNamespace(String targetNamespace, String sourceNamespace) {
        // Any SignBlockEntity (vanilla or modded wood sign) shares the same sign text schema.
        return true;
    }

    @Override
    public Optional<BrushConfigData> capture(BrushContext ctx) {
        if (!(ctx.blockEntity() instanceof SignBlockEntity sign)) {
            return Optional.empty();
        }
        return Optional.of(snapshot(ctx, sign));
    }

    @Override
    public ConfigDiff previewDiff(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        if (!isCompatibleTarget(ctx, data) || !(ctx.blockEntity() instanceof SignBlockEntity sign)) {
            return ConfigDiff.incompatible("Incompatible config for Sign");
        }

        HolderLookup.Provider registries = ctx.level().registryAccess();
        CompoundTag payload = data.virtualPayload();
        if (!payload.contains(KEY_FRONT) && !payload.contains(KEY_BACK) && !payload.contains(KEY_WAXED)) {
            return ConfigDiff.incompatible("Missing sign configuration data");
        }
        SignText targetFront = deserializeSignText(payload.getCompound(KEY_FRONT), registries);
        SignText targetBack = deserializeSignText(payload.getCompound(KEY_BACK), registries);
        boolean targetWaxed = payload.getBoolean(KEY_WAXED);

        List<ConfigDiff.DiffEntry> changes = new ArrayList<>();
        diffFace("front", sign.getFrontText(), targetFront, changes);
        diffFace("back", sign.getBackText(), targetBack, changes);
        if (sign.isWaxed() != targetWaxed) {
            changes.add(new ConfigDiff.DiffEntry("waxed", String.valueOf(sign.isWaxed()), String.valueOf(targetWaxed)));
        }

        if (changes.isEmpty()) {
            return ConfigDiff.noChange("Sign text and state unchanged");
        }

        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        if (options.applyConsumables() && !options.creativeMode()) {
            IConsumableProvider previewProvider = IConsumableProvider.readOnlyPreview(ctx.player(), false);
            checkConsumableAvailability(
                previewProvider,
                sign,
                targetFront,
                targetBack,
                targetWaxed,
                missing
            );
        }

        if (!missing.isEmpty()) {
            return ConfigDiff.partial(changes, missing, "Sign updated (missing " + missing.size() + " consumable(s))");
        }
        return ConfigDiff.compatible(changes, changes.size() + " sign property change(s)");
    }

    @Override
    public ApplyResult apply(BrushContext ctx, BrushConfigData data, ApplyOptions options) {
        IConsumableProvider provider = options.creativeMode()
            ? IConsumableProvider.readOnlyPreview(ctx.player(), true)
            : IConsumableProvider.empty();
        return apply(ctx, data, options, provider);
    }

    @Override
    public ApplyResult apply(
        BrushContext ctx,
        BrushConfigData data,
        ApplyOptions options,
        IConsumableProvider consumables
    ) {
        if (!isCompatibleTarget(ctx, data) || !(ctx.blockEntity() instanceof SignBlockEntity sign)) {
            return ApplyResult.incompatible("Incompatible config for Sign");
        }

        HolderLookup.Provider registries = ctx.level().registryAccess();
        CompoundTag payload = data.virtualPayload();
        if (!payload.contains(KEY_FRONT) && !payload.contains(KEY_BACK) && !payload.contains(KEY_WAXED)) {
            return ApplyResult.incompatible("Missing sign configuration data");
        }
        SignText targetFront = deserializeSignText(payload.getCompound(KEY_FRONT), registries);
        SignText targetBack = deserializeSignText(payload.getCompound(KEY_BACK), registries);
        boolean targetWaxed = payload.getBoolean(KEY_WAXED);

        SignText currentFront = sign.getFrontText();
        SignText currentBack = sign.getBackText();
        boolean wasWaxed = sign.isWaxed();

        List<ConsumedDelta> consumed = new ArrayList<>();
        List<ConfigDiff.MissingConsumable> missing = new ArrayList<>();
        boolean canConsume = options.applyConsumables() && !options.creativeMode() && consumables != null && !consumables.isDryRun();

        boolean finalFrontGlow = resolveUpgradeToggle(
            targetFront.hasGlowingText(),
            currentFront.hasGlowingText(),
            REQ_GLOW_FRONT,
            options,
            consumables,
            canConsume,
            consumed,
            missing
        );
        boolean finalBackGlow = resolveUpgradeToggle(
            targetBack.hasGlowingText(),
            currentBack.hasGlowingText(),
            REQ_GLOW_BACK,
            options,
            consumables,
            canConsume,
            consumed,
            missing
        );
        boolean finalWaxed = resolveUpgradeToggle(
            targetWaxed,
            wasWaxed,
            REQ_WAX,
            options,
            consumables,
            canConsume,
            consumed,
            missing
        );

        SignText appliedFront = targetFront.setHasGlowingText(finalFrontGlow);
        SignText appliedBack = targetBack.setHasGlowingText(finalBackGlow);

        boolean textChanged = !signTextsEqual(currentFront, appliedFront) || !signTextsEqual(currentBack, appliedBack);
        boolean waxChanged = wasWaxed != finalWaxed;

        if (!textChanged && !waxChanged) {
            return ApplyResult.noChange("Sign text and state unchanged");
        }

        BrushConfigData previous = snapshot(ctx, sign);

        if (wasWaxed && textChanged) {
            // Temporarily unwax to apply clean text/color edits without charging honeycomb again.
            sign.setWaxed(false);
        }
        if (textChanged) {
            sign.setText(appliedFront, true);
            sign.setText(appliedBack, false);
        }
        sign.setWaxed(finalWaxed);

        markDirtyAndSync(ctx);

        String label = formatLabel(sign);
        if (!missing.isEmpty()) {
            return ApplyResult.partial(
                previous,
                consumed,
                missing,
                label + " (missing " + missing.size() + " consumable(s))"
            );
        }
        return ApplyResult.success(previous, consumed, label);
    }

    @Override
    public List<ItemStack> extractConsumablesForUndo(BrushContext ctx, List<ConsumedDelta> deltas) {
        // Glow ink sacs and honeycomb are permanently consumed on signs; never duplicate on undo.
        return List.of();
    }

    private static boolean resolveUpgradeToggle(
        boolean targetValue,
        boolean currentValue,
        ConsumableRequirement req,
        ApplyOptions options,
        IConsumableProvider consumables,
        boolean canConsume,
        List<ConsumedDelta> consumed,
        List<ConfigDiff.MissingConsumable> missing
    ) {
        if (!targetValue || currentValue) {
            return targetValue;
        }
        if (options.creativeMode()) {
            return true;
        }
        if (!options.applyConsumables()) {
            return false;
        }
        if (canConsume) {
            int available = consumables.countAvailable(req);
            if (available >= req.count()) {
                ItemStack taken = consumables.consume(req, req.count());
                if (!taken.isEmpty()) {
                    ConsumedDelta delta = ConsumedDelta.inserted(req.slotKey(), taken);
                    consumables.recordDelta(delta);
                    consumed.add(delta);
                    return true;
                }
            }
            missing.add(new ConfigDiff.MissingConsumable(req, available, req.count()));
            return false;
        }
        int available = consumables == null ? 0 : consumables.countAvailable(req);
        missing.add(new ConfigDiff.MissingConsumable(req, available, req.count()));
        return false;
    }

    private static void checkConsumableAvailability(
        IConsumableProvider provider,
        SignBlockEntity sign,
        SignText targetFront,
        SignText targetBack,
        boolean targetWaxed,
        List<ConfigDiff.MissingConsumable> missing
    ) {
        int remainingGlowInk = provider.countAvailable(REQ_GLOW_FRONT);
        if (targetFront.hasGlowingText() && !sign.getFrontText().hasGlowingText()) {
            if (remainingGlowInk < 1) {
                missing.add(new ConfigDiff.MissingConsumable(REQ_GLOW_FRONT, 0, 1));
            } else {
                remainingGlowInk--;
            }
        }
        if (targetBack.hasGlowingText() && !sign.getBackText().hasGlowingText()) {
            if (remainingGlowInk < 1) {
                missing.add(new ConfigDiff.MissingConsumable(REQ_GLOW_BACK, 0, 1));
            }
        }
        if (targetWaxed && !sign.isWaxed()) {
            int waxAvailable = provider.countAvailable(REQ_WAX);
            if (waxAvailable < 1) {
                missing.add(new ConfigDiff.MissingConsumable(REQ_WAX, 0, 1));
            }
        }
    }

    private BrushConfigData snapshot(BrushContext ctx, SignBlockEntity sign) {
        HolderLookup.Provider registries = ctx.level().registryAccess();
        SignText front = sign.getFrontText();
        SignText back = sign.getBackText();
        boolean waxed = sign.isWaxed();

        CompoundTag payload = new CompoundTag();
        payload.put(KEY_FRONT, serializeSignText(front, registries));
        payload.put(KEY_BACK, serializeSignText(back, registries));
        payload.putBoolean(KEY_WAXED, waxed);

        List<ConsumableRequirement> consumables = new ArrayList<>();
        if (front.hasGlowingText()) {
            consumables.add(REQ_GLOW_FRONT);
        }
        if (back.hasGlowingText()) {
            consumables.add(REQ_GLOW_BACK);
        }
        if (waxed) {
            consumables.add(REQ_WAX);
        }

        Map<String, String> summary = new LinkedHashMap<>();
        summary.put("front_lines", String.valueOf(countNonBlankLines(front)));
        summary.put("front_color", front.getColor().getName());
        summary.put("front_glow", String.valueOf(front.hasGlowingText()));
        summary.put("back_lines", String.valueOf(countNonBlankLines(back)));
        summary.put("back_color", back.getColor().getName());
        summary.put("back_glow", String.valueOf(back.hasGlowingText()));
        summary.put("waxed", String.valueOf(waxed));

        return new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ID,
            ctx.blockId(),
            formatLabel(sign),
            payload,
            consumables,
            summary
        );
    }

    private static CompoundTag serializeSignText(SignText text, HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        ListTag messages = new ListTag();
        ListTag filtered = new ListTag();
        for (int i = 0; i < SignText.LINES; i++) {
            messages.add(StringTag.valueOf(Component.Serializer.toJson(text.getMessage(i, false), registries)));
            filtered.add(StringTag.valueOf(Component.Serializer.toJson(text.getMessage(i, true), registries)));
        }
        tag.put(KEY_MESSAGES, messages);
        tag.put(KEY_FILTERED_MESSAGES, filtered);
        tag.putString(KEY_COLOR, text.getColor().getName());
        tag.putBoolean(KEY_GLOWING, text.hasGlowingText());
        return tag;
    }

    private static SignText deserializeSignText(CompoundTag tag, HolderLookup.Provider registries) {
        Component[] messages = new Component[SignText.LINES];
        Component[] filtered = new Component[SignText.LINES];
        Arrays.fill(messages, Component.empty());
        Arrays.fill(filtered, Component.empty());

        ListTag msgList = tag.getList(KEY_MESSAGES, Tag.TAG_STRING);
        ListTag filtList = tag.contains(KEY_FILTERED_MESSAGES, Tag.TAG_LIST)
            ? tag.getList(KEY_FILTERED_MESSAGES, Tag.TAG_STRING)
            : msgList;

        for (int i = 0; i < SignText.LINES; i++) {
            if (i < msgList.size()) {
                Component parsed = Component.Serializer.fromJson(msgList.getString(i), registries);
                messages[i] = parsed != null ? parsed : Component.empty();
            }
            if (i < filtList.size()) {
                Component parsed = Component.Serializer.fromJson(filtList.getString(i), registries);
                filtered[i] = parsed != null ? parsed : messages[i];
            } else {
                filtered[i] = messages[i];
            }
        }

        DyeColor color = DyeColor.byName(tag.getString(KEY_COLOR), DyeColor.BLACK);
        boolean glowing = tag.getBoolean(KEY_GLOWING);
        return new SignText(messages, filtered, color, glowing);
    }

    private static void diffFace(String prefix, SignText current, SignText target, List<ConfigDiff.DiffEntry> changes) {
        for (int i = 0; i < SignText.LINES; i++) {
            String curLine = current.getMessage(i, false).getString();
            String tgtLine = target.getMessage(i, false).getString();
            if (!curLine.equals(tgtLine)) {
                changes.add(new ConfigDiff.DiffEntry(prefix + "_line_" + (i + 1), curLine, tgtLine));
            }
        }
        if (current.getColor() != target.getColor()) {
            changes.add(new ConfigDiff.DiffEntry(prefix + "_color", current.getColor().getName(), target.getColor().getName()));
        }
        if (current.hasGlowingText() != target.hasGlowingText()) {
            changes.add(new ConfigDiff.DiffEntry(
                prefix + "_glowing",
                String.valueOf(current.hasGlowingText()),
                String.valueOf(target.hasGlowingText())
            ));
        }
    }

    private static boolean signTextsEqual(SignText a, SignText b) {
        if (a.getColor() != b.getColor() || a.hasGlowingText() != b.hasGlowingText()) {
            return false;
        }
        for (int i = 0; i < SignText.LINES; i++) {
            if (!a.getMessage(i, false).equals(b.getMessage(i, false))) {
                return false;
            }
            if (!a.getMessage(i, true).equals(b.getMessage(i, true))) {
                return false;
            }
        }
        return true;
    }

    private static int countNonBlankLines(SignText text) {
        int count = 0;
        for (int i = 0; i < SignText.LINES; i++) {
            if (!text.getMessage(i, false).getString().isBlank()) {
                count++;
            }
        }
        return count;
    }

    private static String formatLabel(SignBlockEntity sign) {
        String kind = sign instanceof HangingSignBlockEntity ? "Hanging Sign" : "Sign";
        String preview = firstNonBlankLine(sign.getFrontText());
        if (preview.isEmpty()) {
            preview = firstNonBlankLine(sign.getBackText());
        }
        String suffix = preview.isEmpty() ? "Blank" : trim(preview, 20);
        return kind + " · " + suffix + (sign.isWaxed() ? " (Wax)" : "");
    }

    private static String firstNonBlankLine(SignText text) {
        for (int i = 0; i < SignText.LINES; i++) {
            String line = text.getMessage(i, false).getString().trim();
            if (!line.isEmpty()) {
                return line;
            }
        }
        return "";
    }

    private static String trim(String text, int maxLen) {
        return text.length() <= maxLen ? text : text.substring(0, maxLen - 1) + "…";
    }
}
