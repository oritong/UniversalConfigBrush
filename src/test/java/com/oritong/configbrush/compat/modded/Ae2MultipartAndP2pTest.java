package com.oritong.configbrush.compat.modded;

import com.oritong.configbrush.api.BrushConfigData;
import com.oritong.configbrush.api.BrushSoundCue;
import com.oritong.configbrush.api.CompatibilityStatus;
import com.oritong.configbrush.compat.modded.ae2.Ae2ConfigAdapter;
import com.oritong.configbrush.compat.modded.ae2.Ae2P2pMemoryCardBridge;
import com.oritong.configbrush.core.undo.UndoSnapshot;
import com.oritong.configbrush.network.C2SDragPaintPacket;
import com.oritong.configbrush.network.S2CBrushFeedbackPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for AE2 multipart selection helpers, six-way part bounding box rotation,
 * P2P Memory Card payload detection, and sub-block packet/undo serialization.
 */
class Ae2MultipartAndP2pTest {

    private static final class MockMultiP2PTunnelPart {
        @SuppressWarnings("unused")
        public short getFrequency() {
            return 0x1234;
        }
    }

    @Test
    void p2pDetectionCoversAddonMultiP2pFallbackAndRejectsRegularObjects() {
        assertFalse(Ae2P2pMemoryCardBridge.isP2pPart(null));
        assertFalse(Ae2P2pMemoryCardBridge.isP2pPart(new Object()));
        assertTrue(Ae2P2pMemoryCardBridge.isP2pPart(new MockMultiP2PTunnelPart()));
    }

    @Test
    void p2pPayloadDetectionMatchesOnlyAe2MemoryCardPayloads() {
        CompoundTag p2pPayload = new CompoundTag();
        CompoundTag patchTag = new CompoundTag();
        patchTag.putShort("ae2:exported_p2p_frequency", (short) 42);
        p2pPayload.put(Ae2P2pMemoryCardBridge.KEY_P2P_MEMORY_CARD, patchTag);

        BrushConfigData p2pData = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            Ae2ConfigAdapter.ID,
            ResourceLocation.fromNamespaceAndPath("ae2", "cable_bus"),
            "ME P2P Tunnel",
            p2pPayload,
            List.of(),
            Map.of("mode", "memory_card")
        );
        assertTrue(Ae2P2pMemoryCardBridge.isP2pPayload(p2pData));

        BrushConfigData normalAe2Data = new BrushConfigData(
            BrushConfigData.CURRENT_SCHEMA_VERSION,
            Ae2ConfigAdapter.ID,
            ResourceLocation.fromNamespaceAndPath("ae2", "cable_bus"),
            "ME Interface",
            new CompoundTag(),
            List.of(),
            Map.of()
        );
        assertFalse(Ae2P2pMemoryCardBridge.isP2pPayload(normalAe2Data));
        assertFalse(Ae2P2pMemoryCardBridge.isP2pPayload(null));
    }

    @Test
    void ae2AdapterNamespaceIncludesMae2AndPartBoxCollectorIsSafeWithoutAe2() {
        Ae2ConfigAdapter adapter = new Ae2ConfigAdapter();
        assertTrue(adapter.isCompatibleNamespace("mae2", "ae2"));
        assertTrue(adapter.isCompatibleNamespace("ae2", "mae2"));
        assertTrue(Ae2ConfigAdapter.collectPartBoxes(null, Direction.SOUTH, BlockPos.ZERO).isEmpty());
        assertTrue(Ae2ConfigAdapter.collectPartBoxes(new Object(), Direction.NORTH, BlockPos.ZERO).isEmpty());
    }

    @Test
    void rotateLocalPartBoxOrientsFlatPanelCorrectlyAcrossAllSixSides() {
        BlockPos origin = new BlockPos(10, 20, 30);
        // Standard flat ME Interface panel in AE2 local +Z space: (2, 2, 14) -> (14, 14, 16)
        AABB south = Ae2ConfigAdapter.rotateLocalPartBox(2, 2, 14, 14, 14, 16, Direction.SOUTH, origin);
        assertEquals(new AABB(10.125, 20.125, 30.875, 10.875, 20.875, 31.0), south);

        AABB north = Ae2ConfigAdapter.rotateLocalPartBox(2, 2, 14, 14, 14, 16, Direction.NORTH, origin);
        assertEquals(new AABB(10.125, 20.125, 30.0, 10.875, 20.875, 30.125), north);

        AABB east = Ae2ConfigAdapter.rotateLocalPartBox(2, 2, 14, 14, 14, 16, Direction.EAST, origin);
        assertEquals(new AABB(10.875, 20.125, 30.125, 11.0, 20.875, 30.875), east);

        AABB west = Ae2ConfigAdapter.rotateLocalPartBox(2, 2, 14, 14, 14, 16, Direction.WEST, origin);
        assertEquals(new AABB(10.0, 20.125, 30.125, 10.125, 20.875, 30.875), west);

        AABB up = Ae2ConfigAdapter.rotateLocalPartBox(2, 2, 14, 14, 14, 16, Direction.UP, origin);
        assertEquals(new AABB(10.125, 20.875, 30.125, 10.875, 21.0, 30.875), up);

        AABB down = Ae2ConfigAdapter.rotateLocalPartBox(2, 2, 14, 14, 14, 16, Direction.DOWN, origin);
        assertEquals(new AABB(10.125, 20.0, 30.125, 10.875, 20.125, 30.875), down);
    }

    @Test
    void feedbackHighlightPacketRoundTripsOptionalSubBlockBox() {
        AABB panelBox = new AABB(10.125, 64.125, 20.875, 10.875, 64.875, 21.0);
        S2CBrushFeedbackPacket packet = new S2CBrushFeedbackPacket(
            BrushSoundCue.CAPTURE,
            0,
            List.of(
                new S2CBrushFeedbackPacket.HighlightEntry(new BlockPos(10, 64, 20), CompatibilityStatus.COMPATIBLE, 12, panelBox),
                new S2CBrushFeedbackPacket.HighlightEntry(new BlockPos(11, 64, 20), CompatibilityStatus.NO_CHANGE, 12)
            ),
            "message.config_brush.captured",
            List.of("ME Interface")
        );

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        packet.encode(buf);
        S2CBrushFeedbackPacket decoded = S2CBrushFeedbackPacket.decode(buf);

        assertEquals(2, decoded.highlights().size());
        assertEquals(panelBox, decoded.highlights().get(0).customBox());
        assertNull(decoded.highlights().get(1).customBox());
    }

    @Test
    void dragPaintPacketRoundTripsOptionalHitLocation() {
        Vec3 hit = new Vec3(22.5, -59.5, 13.95);
        C2SDragPaintPacket packet = new C2SDragPaintPacket(
            99L,
            InteractionHand.MAIN_HAND,
            List.of(
                new C2SDragPaintPacket.Target(new BlockPos(22, -60, 13), Direction.SOUTH, hit),
                new C2SDragPaintPacket.Target(new BlockPos(23, -60, 13), Direction.NORTH)
            ),
            true
        );

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        packet.encode(buf);
        C2SDragPaintPacket decoded = C2SDragPaintPacket.decode(buf);

        assertEquals(2, decoded.targets().size());
        assertEquals(hit, decoded.targets().get(0).hitLocation());
        assertNull(decoded.targets().get(1).hitLocation());
    }

    @Test
    void undoSnapshotPreservesMultipartTargetMetadata() {
        Vec3 hit = new Vec3(1.5, 2.5, 3.9);
        UndoSnapshot snapshot = new UndoSnapshot(
            new BlockPos(1, 2, 3),
            ResourceLocation.fromNamespaceAndPath("ae2", "cable_bus"),
            Ae2ConfigAdapter.ID,
            null,
            List.of(),
            false,
            Direction.SOUTH,
            hit
        );
        assertEquals(Direction.SOUTH, snapshot.clickedFace());
        assertNotNull(snapshot.hitLocation());
        assertEquals(hit, snapshot.hitLocation());
    }
}
