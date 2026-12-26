package com.oritong.configbrush.core;

import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.ConsumableRequirement;
import com.oritong.configbrush.api.ConsumedDelta;
import com.oritong.configbrush.core.component.BrushStorageComponent;
import com.oritong.configbrush.core.transaction.ConsumableTransaction;
import com.oritong.configbrush.core.transaction.InventoryBackend;
import com.oritong.configbrush.core.undo.BrushStateUndo;
import com.oritong.configbrush.core.undo.PlayerUndoHistory;
import com.oritong.configbrush.core.undo.UndoEntry;
import com.oritong.configbrush.core.undo.UndoService;
import com.oritong.configbrush.core.undo.UndoSnapshot;
import com.oritong.configbrush.core.undo.WorldBatchUndo;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Anti-dupe and unified undo unit tests.
 */
class AntiDupeUndoTest {
    private static final ResourceLocation MACHINE_BLOCK_ID = ResourceLocation.fromNamespaceAndPath("testmod", "machine");
    private static final ResourceLocation AIR_BLOCK_ID = ResourceLocation.withDefaultNamespace("air");
    private static final ResourceLocation ADAPTER_ID = ResourceLocation.fromNamespaceAndPath("testmod", "machine_adapter");
    private static final ResourceKey<Level> OVERWORLD = Level.OVERWORLD;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void breakMachineThenUndoDoesNotDupeCards() {
        ConsumableRequirement cardReq = cardRequirement(2);
        InventoryBackend.SimpleInventoryBackend playerInv = new InventoryBackend.SimpleInventoryBackend(4);
        playerInv.setSlot(0, new ItemStack(Items.EMERALD, 2));

        FakeMachine machine = new FakeMachine(MACHINE_BLOCK_ID);
        ConsumableTransaction tx = new ConsumableTransaction(playerInv, false, false);

        ItemStack removed = tx.consume(cardReq, 2);
        assertEquals(2, removed.getCount());
        machine.insert(removed);
        tx.recordDelta(ConsumedDelta.inserted("upgrade_slot", removed));
        tx.commit();
        assertEquals(0, playerInv.totalMatching(cardReq));

        BlockPos pos = new BlockPos(10, 64, 10);
        UndoSnapshot snapshot = new UndoSnapshot(
            pos, MACHINE_BLOCK_ID, ADAPTER_ID, dummyConfig("before"), tx.recordedDeltas(), false
        );
        WorldBatchUndo batch = new WorldBatchUndo(UUID.randomUUID(), OVERWORLD, 100L, "apply_single", List.of(snapshot));

        // Simulate breaking the machine (block is now air; machine contents gone/dropped separately).
        machine.currentBlockId = AIR_BLOCK_ID;
        machine.storedCards = ItemStack.EMPTY;

        UndoService.UndoResult result = UndoService.executeWorldUndo(batch, machine.asOps(pos), playerInv::insertOrDrop);

        assertEquals(UndoService.UndoOutcome.SKIPPED, result.outcome());
        assertEquals(0, result.restoredCount());
        assertEquals(1, result.skippedCount());
        assertEquals(0, result.refundedItems());
        assertEquals(0, playerInv.totalMatching(cardReq));
        assertTrue(playerInv.droppedAtFeet().isEmpty());
    }

    @Test
    void manualExtractPartialThenUndoRefundsExactRemainder() {
        ConsumableRequirement cardReq = cardRequirement(4);
        InventoryBackend.SimpleInventoryBackend playerInv = new InventoryBackend.SimpleInventoryBackend(4);
        playerInv.setSlot(0, new ItemStack(Items.EMERALD, 4));

        FakeMachine machine = new FakeMachine(MACHINE_BLOCK_ID);
        ConsumableTransaction tx = new ConsumableTransaction(playerInv, false, false);

        ItemStack removed = tx.consume(cardReq, 4);
        assertEquals(4, removed.getCount());
        machine.insert(removed);
        tx.recordDelta(ConsumedDelta.inserted("upgrade_slot", removed));
        tx.commit();
        assertEquals(0, playerInv.totalMatching(cardReq));

        // Player manually extracts 3 cards directly from the machine GUI before hitting Ctrl+Z.
        ItemStack manuallyTaken = machine.extract(3);
        assertEquals(3, manuallyTaken.getCount());
        assertEquals(1, machine.storedCards.getCount());

        BlockPos pos = new BlockPos(12, 64, 12);
        UndoSnapshot snapshot = new UndoSnapshot(
            pos, MACHINE_BLOCK_ID, ADAPTER_ID, dummyConfig("before"), tx.recordedDeltas(), false
        );
        WorldBatchUndo batch = new WorldBatchUndo(UUID.randomUUID(), OVERWORLD, 200L, "apply_single", List.of(snapshot));

        UndoService.UndoResult result = UndoService.executeWorldUndo(batch, machine.asOps(pos), playerInv::insertOrDrop);

        assertEquals(UndoService.UndoOutcome.SUCCESS, result.outcome());
        assertEquals(1, result.restoredCount());
        assertEquals(1, result.refundedItems());
        assertEquals(1, playerInv.totalMatching(cardReq));
        assertTrue(machine.storedCards.isEmpty());
        assertTrue(playerInv.droppedAtFeet().isEmpty());
    }

    @Test
    void fullInventoryUndoDropsSafelyAtFeet() {
        ConsumableRequirement cardReq = cardRequirement(1);
        InventoryBackend.SimpleInventoryBackend playerInv = new InventoryBackend.SimpleInventoryBackend(1);
        playerInv.setSlot(0, new ItemStack(Items.EMERALD, 1));

        FakeMachine machine = new FakeMachine(MACHINE_BLOCK_ID);
        ConsumableTransaction tx = new ConsumableTransaction(playerInv, false, false);

        ItemStack removed = tx.consume(cardReq, 1);
        assertEquals(1, removed.getCount());
        machine.insert(removed);
        tx.recordDelta(ConsumedDelta.inserted("upgrade_slot", removed));
        tx.commit();

        // Fill the single inventory slot completely so refunded card cannot fit in inventory.
        playerInv.setSlot(0, new ItemStack(Items.COBBLESTONE, 64));

        BlockPos pos = new BlockPos(14, 64, 14);
        UndoSnapshot snapshot = new UndoSnapshot(
            pos, MACHINE_BLOCK_ID, ADAPTER_ID, dummyConfig("before"), tx.recordedDeltas(), false
        );
        WorldBatchUndo batch = new WorldBatchUndo(UUID.randomUUID(), OVERWORLD, 300L, "apply_single", List.of(snapshot));

        UndoService.UndoResult result = UndoService.executeWorldUndo(batch, machine.asOps(pos), playerInv::insertOrDrop);

        assertEquals(UndoService.UndoOutcome.SUCCESS, result.outcome());
        assertEquals(1, result.refundedItems());
        assertEquals(0, playerInv.totalMatching(cardReq));
        assertEquals(1, playerInv.totalDroppedCount());
        assertTrue(playerInv.droppedAtFeet().get(0).is(Items.EMERALD));
        assertEquals(1, playerInv.droppedAtFeet().get(0).getCount());
        assertTrue(machine.storedCards.isEmpty());
    }

    @Test
    void undoRestoresDeletedPresetAndClearedActiveConfig() {
        PlayerUndoHistory history = new PlayerUndoHistory();
        BrushConfigData presetConfig = dummyConfig("speed_profile");

        BrushStorageComponent storage = BrushStorageComponent.EMPTY;
        assertEquals(0.0F, storage.itemModelState());

        // Temporary captured config renders as black filled brush (1.0).
        storage = storage.withActiveConfig(Optional.of(presetConfig));
        assertEquals(1.0F, storage.itemModelState());

        // Saving to preset slot 2 switches to preset 2 color (2.0 + 2 = 4.0).
        storage = storage.saveActiveToPreset(2);
        assertTrue(storage.presetAt(2).isPresent());
        assertTrue(storage.hasActiveConfig());
        assertEquals(4.0F, storage.itemModelState());

        // Scrolling onto empty slot 3 shows empty brush (0.0), scrolling back to slot 2 restores yellow (4.0).
        assertEquals(0.0F, storage.loadPresetToActive(3).itemModelState());
        assertEquals(4.0F, storage.loadPresetToActive(3).loadPresetToActive(2).itemModelState());

        // Step 1: Delete preset slot 2 (record BrushStateUndo first).
        history.push(
            new BrushStateUndo(UUID.randomUUID(), 100L, InteractionHand.MAIN_HAND, storage, "delete_preset_2"),
            100L, 5, 6000L
        );
        storage = storage.deletePreset(2);
        assertFalse(storage.presetAt(2).isPresent());
        assertTrue(storage.hasActiveConfig());
        assertEquals(1.0F, storage.itemModelState());

        // Step 2: Clear active config (record BrushStateUndo first).
        history.push(
            new BrushStateUndo(UUID.randomUUID(), 110L, InteractionHand.MAIN_HAND, storage, "clear_active"),
            110L, 5, 6000L
        );
        storage = storage.clearActiveConfig();
        assertFalse(storage.hasActiveConfig());
        assertFalse(storage.presetAt(2).isPresent());
        assertEquals(0.0F, storage.itemModelState());

        // Undo #1: restores active config (preset slot 2 still deleted at this point).
        Optional<UndoEntry> firstPop = history.popLatestValid(120L, 6000L);
        assertTrue(firstPop.isPresent());
        BrushStateUndo undoClear = assertInstanceOf(BrushStateUndo.class, firstPop.get());
        storage = undoClear.previousState();
        assertTrue(storage.hasActiveConfig());
        assertEquals("speed_profile", storage.activeConfig().get().displayLabel());
        assertFalse(storage.presetAt(2).isPresent());
        assertEquals(1.0F, storage.itemModelState());

        // Undo #2: restores deleted preset slot 2 and its color state.
        Optional<UndoEntry> secondPop = history.popLatestValid(130L, 6000L);
        assertTrue(secondPop.isPresent());
        BrushStateUndo undoDelete = assertInstanceOf(BrushStateUndo.class, secondPop.get());
        storage = undoDelete.previousState();
        assertTrue(storage.presetAt(2).isPresent());
        assertEquals("speed_profile", storage.presetAt(2).get().displayLabel());
        assertEquals(4.0F, storage.itemModelState());
        assertEquals(0, history.size());
    }

    private static ConsumableRequirement cardRequirement(int count) {
        ResourceLocation emeraldId = BuiltInRegistries.ITEM.getKey(Items.EMERALD);
        return new ConsumableRequirement("upgrade_slot", emeraldId, false, count, null, true);
    }

    private static BrushConfigData dummyConfig(String label) {
        return new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            ADAPTER_ID,
            MACHINE_BLOCK_ID,
            label,
            new CompoundTag(),
            List.of(),
            Map.of("profile", label)
        );
    }

    private static final class FakeMachine {
        ResourceLocation currentBlockId;
        ItemStack storedCards = ItemStack.EMPTY;

        FakeMachine(ResourceLocation blockId) {
            this.currentBlockId = blockId;
        }

        void insert(ItemStack stack) {
            if (stack.isEmpty()) {
                return;
            }
            if (storedCards.isEmpty()) {
                storedCards = stack.copy();
            } else {
                storedCards.grow(stack.getCount());
            }
        }

        ItemStack extract(int maxCount) {
            if (storedCards.isEmpty() || maxCount <= 0) {
                return ItemStack.EMPTY;
            }
            int take = Math.min(maxCount, storedCards.getCount());
            ItemStack extracted = storedCards.split(take);
            if (storedCards.isEmpty()) {
                storedCards = ItemStack.EMPTY;
            }
            return extracted;
        }

        UndoService.UndoTargetOps asOps(BlockPos expectedPos) {
            return new UndoService.UndoTargetOps() {
                @Override
                public ResourceKey<Level> dimension() {
                    return OVERWORLD;
                }

                @Override
                public boolean isChunkLoaded(BlockPos pos) {
                    return true;
                }

                @Override
                public @Nullable ResourceLocation blockIdAt(BlockPos pos) {
                    return pos.equals(expectedPos) ? currentBlockId : AIR_BLOCK_ID;
                }

                @Override
                public boolean canUndoAt(BlockPos pos, ResourceLocation blockId) {
                    return true;
                }

                @Override
                public boolean restoreSnapshot(UndoSnapshot snapshot, Consumer<ItemStack> refundConsumer) {
                    int totalInserted = 0;
                    for (ConsumedDelta delta : snapshot.itemDeltas()) {
                        if (delta.hasInsertedItem()) {
                            totalInserted += delta.removedFromPlayer().getCount();
                        }
                    }
                    // Physically extract only what actually remains in the machine right now.
                    ItemStack physicallyExtracted = extract(totalInserted);
                    if (!physicallyExtracted.isEmpty()) {
                        refundConsumer.accept(physicallyExtracted);
                    }
                    return true;
                }
            };
        }
    }
}
