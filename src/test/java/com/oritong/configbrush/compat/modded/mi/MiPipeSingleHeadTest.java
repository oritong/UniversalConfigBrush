package com.oritong.configbrush.compat.modded.mi;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for Modern Industrialization stacked-pipe single-head geometric selection
 * and single-head / legacy payload compatibility.
 */
class MiPipeSingleHeadTest {

    private static ModernIndustrializationAdapter.PipePartCandidate candidate(
        String typeId,
        Direction dir,
        boolean opensGui,
        AABB box
    ) {
        return new ModernIndustrializationAdapter.PipePartCandidate(
            new Object(),
            typeId,
            typeId,
            dir,
            opensGui,
            List.of(box),
            box
        );
    }

    @Test
    void selectsIndividualStackedPipeHeadWithoutCrossTalk() {
        // Two pipes stacked in the same block, both connecting NORTH with distinct offset heads
        AABB itemHead = new AABB(0.125, 0.125, 0.0, 0.4375, 0.4375, 0.125);
        AABB fluidHead = new AABB(0.5625, 0.5625, 0.0, 0.875, 0.875, 0.125);
        AABB itemArm = new AABB(0.1875, 0.1875, 0.125, 0.375, 0.375, 0.5);

        var itemHeadCand = candidate("modern_industrialization:item_pipe", Direction.NORTH, true, itemHead);
        var fluidHeadCand = candidate("modern_industrialization:fluid_pipe", Direction.NORTH, true, fluidHead);
        var itemArmCand = candidate("modern_industrialization:item_pipe", Direction.NORTH, false, itemArm);

        List<ModernIndustrializationAdapter.PipePartCandidate> parts = List.of(itemArmCand, fluidHeadCand, itemHeadCand);

        // Aiming at the item pipe head picks ONLY the item pipe head
        var hitItem = ModernIndustrializationAdapter.selectBestPartShape(parts, new Vec3(0.25, 0.25, 0.06), Direction.NORTH);
        assertSame(itemHeadCand, hitItem);

        // Aiming at the fluid pipe head picks ONLY the fluid pipe head
        var hitFluid = ModernIndustrializationAdapter.selectBestPartShape(parts, new Vec3(0.75, 0.75, 0.06), Direction.NORTH);
        assertSame(fluidHeadCand, hitFluid);

        // Aiming at the seam between item arm and item head prefers the configurable head (opensGui == true)
        var hitSeam = ModernIndustrializationAdapter.selectBestPartShape(parts, new Vec3(0.25, 0.25, 0.125), Direction.NORTH);
        assertSame(itemHeadCand, hitSeam);

        // Aiming at the middle of the pipe arm selects the arm (opensGui == false) rather than jumping to a head
        var hitArm = ModernIndustrializationAdapter.selectBestPartShape(parts, new Vec3(0.25, 0.25, 0.35), Direction.UP);
        assertSame(itemArmCand, hitArm);
    }

    @Test
    void supportsSingleHeadAndLegacyListPipePayloads() {
        // New single-head item payload
        CompoundTag singleItem = new CompoundTag();
        singleItem.putString("kind", "pipe");
        singleItem.putString("pipe_kind", "item");
        CompoundTag head = new CompoundTag();
        head.putString("type", "INSERT");
        head.putBoolean("whitelist", false);
        head.putInt("insert_priority", 5);
        singleItem.put("pipe_head", head);

        assertEquals("item", ModernIndustrializationAdapter.extractPayloadPipeKind(singleItem));
        CompoundTag extracted = ModernIndustrializationAdapter.extractPayloadPipeHead(singleItem, "item");
        assertNotNull(extracted);
        assertEquals("INSERT", extracted.getString("type"));
        assertEquals(5, extracted.getInt("insert_priority"));

        // Legacy list-based fluid payload remains readable
        CompoundTag legacyFluid = new CompoundTag();
        legacyFluid.putString("kind", "pipe");
        ListTag fluidList = new ListTag();
        CompoundTag legacyEntry = new CompoundTag();
        legacyEntry.putString("type", "EXTRACT");
        legacyEntry.putInt("priority", 12);
        fluidList.add(legacyEntry);
        legacyFluid.put("fluid_pipes", fluidList);

        assertEquals("fluid", ModernIndustrializationAdapter.extractPayloadPipeKind(legacyFluid));
        CompoundTag extractedLegacy = ModernIndustrializationAdapter.extractPayloadPipeHead(legacyFluid, "fluid");
        assertNotNull(extractedLegacy);
        assertEquals(12, extractedLegacy.getInt("priority"));

        // Empty payload safely returns null
        assertNull(ModernIndustrializationAdapter.extractPayloadPipeKind(new CompoundTag()));
        assertTrue(ModernIndustrializationAdapter.minDistanceSqToBoxes(
            new Vec3(0.25, 0.25, 0.05),
            List.of(new AABB(0.125, 0.125, 0.0, 0.4375, 0.4375, 0.125))
        ) == 0.0D);
    }
}
