package com.oritong.configbrush.compat.modded.ae2;

import com.mojang.serialization.DataResult;
import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushItemAccess;
import com.oritong.configbrush.api.BrushSoundCue;
import com.oritong.configbrush.api.CompatibilityStatus;
import com.oritong.configbrush.compat.modded.util.ReflectiveBridge;
import com.oritong.configbrush.core.component.BrushComponents;
import com.oritong.configbrush.core.component.BrushStorageComponent;
import com.oritong.configbrush.core.security.BrushPermissionGuard;
import com.oritong.configbrush.network.BrushNetwork;
import com.oritong.configbrush.network.S2CBrushFeedbackPacket;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Soft-compat bridge delegating AE2 P2P tunnel interactions (including addon P2Ps such as
 * MAE2 Multi-P2P, Pattern P2P, AppMek P2P, etc.) directly to vanilla {@code ae2:memory_card}
 * behavior using a sandboxed virtual Memory Card {@link ItemStack} backed by the brush's
 * active {@link BrushConfigData}.
 */
public final class Ae2P2pMemoryCardBridge {
    public static final String KEY_P2P_MEMORY_CARD = "p2p_memory_card";
    public static final String KEY_P2P_PART_NAME = "p2p_part_name";

    private static final ResourceLocation AE2_MEMORY_CARD_ID = ResourceLocation.fromNamespaceAndPath("ae2", "memory_card");
    private static final String CLS_P2P_TUNNEL_PART = "appeng.parts.p2p.P2PTunnelPart";

    private Ae2P2pMemoryCardBridge() {
    }

    public static boolean isP2pPart(@Nullable Object part) {
        if (part == null) {
            return false;
        }
        if (ReflectiveBridge.isInstance(part, CLS_P2P_TUNNEL_PART)) {
            return true;
        }
        String simpleName = part.getClass().getSimpleName();
        return simpleName.contains("P2PTunnel")
            && ReflectiveBridge.findMethod(part.getClass(), "getFrequency").isPresent();
    }

    public static boolean isP2pPayload(@Nullable BrushConfigData data) {
        return data != null
            && Ae2ConfigAdapter.ID.equals(data.adapterId())
            && data.virtualPayload().contains(KEY_P2P_MEMORY_CARD, Tag.TAG_COMPOUND);
    }

    public static boolean isAimingAtP2p(
        @Nullable Level level,
        @Nullable BlockPos pos,
        @Nullable Direction clickedFace,
        @Nullable Vec3 hitLocation
    ) {
        if (level == null || pos == null) {
            return false;
        }
        Ae2ConfigAdapter.SelectedTarget selected = Ae2ConfigAdapter.resolveSelectedTarget(
            level, pos, clickedFace, hitLocation
        );
        return selected != null && selected.isPart() && isP2pPart(selected.target());
    }

    /**
     * Executes vanilla AE2 Memory Card interaction when the player interacts with an AE2 P2P
     * tunnel (including Multi-P2P and other addon P2Ps).
     *
     * @return non-null {@link InteractionResult} if the target was a P2P tunnel and handled here,
     *         or {@code null} if the target is not a P2P tunnel and normal brush logic should run.
     */
    public static @Nullable InteractionResult tryHandleP2pInteraction(
        ServerPlayer player,
        InteractionHand hand,
        UseOnContext context
    ) {
        ItemStack realBrush = player.getItemInHand(hand);
        if (!BrushItemAccess.isBrush(realBrush)) {
            return null;
        }

        ServerLevel level = player.serverLevel();
        BlockPos pos = context.getClickedPos().immutable();
        Direction face = context.getClickedFace();
        Vec3 hitLocation = context.getClickLocation();

        Ae2ConfigAdapter.SelectedTarget selected = Ae2ConfigAdapter.resolveSelectedTarget(level, pos, face, hitLocation);
        if (selected == null || !selected.isPart() || !isP2pPart(selected.target())) {
            return null;
        }

        boolean allowed = player.isShiftKeyDown()
            ? BrushPermissionGuard.canCapture(player, level, pos)
            : BrushPermissionGuard.canApplySingleOrDrag(player, level, pos);
        if (!allowed) {
            BrushNetwork.sendToPlayer(player, S2CBrushFeedbackPacket.singleBlock(
                BrushSoundCue.FAILED, 0, pos, CompatibilityStatus.REJECTED_NO_PERMISSION,
                "message.config_brush.no_permission"
            ));
            return InteractionResult.CONSUME;
        }

        Optional<Item> memoryCardOpt = BuiltInRegistries.ITEM.getOptional(AE2_MEMORY_CARD_ID);
        if (memoryCardOpt.isEmpty() || memoryCardOpt.get() == Items.AIR) {
            return null;
        }

        ItemStack virtualCard = new ItemStack(memoryCardOpt.get(), 1);
        BrushStorageComponent storage = BrushComponents.get(realBrush);
        HolderLookup.Provider registries = level.registryAccess();

        if (storage.activeConfig().isPresent() && isP2pPayload(storage.activeConfig().get())) {
            CompoundTag savedPatchTag = storage.activeConfig().get().virtualPayload().getCompound(KEY_P2P_MEMORY_CARD);
            DataComponentPatch restoredPatch = decodeComponentPatch(savedPatchTag, registries);
            if (restoredPatch != null && !restoredPatch.isEmpty()) {
                virtualCard.applyComponents(restoredPatch);
            }
        }

        DataComponentPatch beforePatch = virtualCard.getComponentsPatch();
        BlockHitResult hitResult = new BlockHitResult(hitLocation, face, pos, context.isInside());
        BlockState blockState = level.getBlockState(pos);
        InteractionResult result = InteractionResult.PASS;

        try {
            player.setItemInHand(hand, virtualCard);
            UseOnContext cardUseContext = new UseOnContext(player, hand, hitResult);
            result = virtualCard.onItemUseFirst(cardUseContext);
            if (result == InteractionResult.PASS) {
                ItemInteractionResult blockResult = blockState.useItemOn(virtualCard, level, player, hand, hitResult);
                result = blockResult.result();
                if (result == InteractionResult.PASS) {
                    result = virtualCard.useOn(cardUseContext);
                }
            }
        } finally {
            // Always restore the real Universal Config Brush immediately so it can never be lost or replaced.
            player.setItemInHand(hand, realBrush);
        }

        DataComponentPatch afterPatch = virtualCard.getComponentsPatch();
        boolean patchChanged = !afterPatch.equals(beforePatch);
        if (patchChanged || (player.isShiftKeyDown() && !afterPatch.isEmpty())) {
            if (afterPatch.isEmpty()) {
                BrushComponents.update(realBrush, current -> current
                    .withActiveConfig(Optional.empty())
                    .withBoxAnchorPos(Optional.empty()));
            } else {
                CompoundTag encodedPatch = encodeComponentPatch(afterPatch, registries);
                if (encodedPatch != null && !encodedPatch.isEmpty()) {
                    BrushConfigData p2pConfig = buildP2pConfigData(
                        blockState, selected.target(), encodedPatch
                    );
                    BrushComponents.update(realBrush, current -> current
                        .withActiveConfig(Optional.of(p2pConfig))
                        .withBoxAnchorPos(Optional.empty()));
                }
            }
            player.inventoryMenu.broadcastChanges();
        }

        // Send a silent panel-only highlight flash without clobbering AE2's native P2P messages/sounds.
        List<AABB> partBoxes = Ae2ConfigAdapter.collectPartBoxes(selected.target(), selected.partSide(), pos);
        AABB highlightBox = partBoxes.isEmpty() ? null : partBoxes.get(0);
        BrushNetwork.sendToPlayer(player, new S2CBrushFeedbackPacket(
            BrushSoundCue.NONE,
            0,
            List.of(new S2CBrushFeedbackPacket.HighlightEntry(
                pos,
                CompatibilityStatus.COMPATIBLE,
                S2CBrushFeedbackPacket.DEFAULT_HIGHLIGHT_TICKS,
                highlightBox
            )),
            null,
            List.of()
        ));

        return result == InteractionResult.PASS ? InteractionResult.CONSUME : result;
    }

    private static BrushConfigData buildP2pConfigData(
        BlockState state,
        Object part,
        CompoundTag encodedPatch
    ) {
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        String partName = Ae2ConfigAdapter.resolvePartDisplayName(part, state);

        CompoundTag payload = new CompoundTag();
        payload.put(KEY_P2P_MEMORY_CARD, encodedPatch.copy());
        payload.putString(KEY_P2P_PART_NAME, partName);

        Map<String, String> summary = new LinkedHashMap<>();
        summary.put("mode", "memory_card");
        summary.put("part", partName);

        return new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            Ae2ConfigAdapter.ID,
            blockId,
            partName,
            payload,
            List.of(),
            summary
        );
    }

    private static @Nullable CompoundTag encodeComponentPatch(
        DataComponentPatch patch,
        HolderLookup.Provider registries
    ) {
        if (patch == null || patch.isEmpty()) {
            return null;
        }
        RegistryOps<Tag> ops = RegistryOps.create(NbtOps.INSTANCE, registries);
        DataResult<Tag> encoded = DataComponentPatch.CODEC.encodeStart(ops, patch);
        Optional<Tag> tagOpt = encoded.result();
        if (tagOpt.isPresent() && tagOpt.get() instanceof CompoundTag compound) {
            return compound;
        }
        return null;
    }

    private static @Nullable DataComponentPatch decodeComponentPatch(
        CompoundTag patchTag,
        HolderLookup.Provider registries
    ) {
        if (patchTag == null || patchTag.isEmpty()) {
            return null;
        }
        RegistryOps<Tag> ops = RegistryOps.create(NbtOps.INSTANCE, registries);
        DataResult<DataComponentPatch> decoded = DataComponentPatch.CODEC.parse(ops, patchTag);
        return decoded.result().orElse(null);
    }
}
