package com.oritong.configbrush.compat.datapack;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.oritong.configbrush.api.ConfigAdapterRegistry;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WhitelistSecurityTest {

    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void setUp() {
        ConfigAdapterRegistry.get().clearForTests();
    }

    @AfterEach
    void tearDown() {
        ConfigAdapterRegistry.get().clearForTests();
    }

    @Test
    void maliciousRulesRejectedWhileValidRulesLoadCleanly() {
        Map<ResourceLocation, JsonElement> rules = new LinkedHashMap<>();

        // Valid rules
        ResourceLocation validA = new ResourceLocation("testpack", "valid_machine");
        ResourceLocation validB = new ResourceLocation("testpack", "valid_tag_rule");
        rules.put(validA, JsonParser.parseString("""
            {
              "priority": 160,
              "display_name": "Sample Machine",
              "blocks": ["examplemod:sorter"],
              "allowed_paths": ["Config.Mode", "Filter.GhostSlots"],
              "strip_item_counts": true,
              "max_collection_size": 32
            }
            """));
        rules.put(validB, JsonParser.parseString("""
            {
              "target_block_tags": ["examplemod:machines"],
              "allowed_nbt_paths": ["RedstoneMode", "Settings.SideConfig"]
            }
            """));

        // Malicious / invalid rules
        rules.put(id("bad_items"), ruleJson("Items"));
        rules.put(id("bad_energy"), ruleJson("Energy"));
        rules.put(id("bad_inventory"), ruleJson("Config.Inventory"));
        rules.put(id("bad_forgecaps"), ruleJson("ForgeCaps.something"));
        rules.put(id("bad_attachments"), ruleJson("neoforge:attachments"));
        rules.put(id("bad_attachments_nested"), ruleJson("Data/neoforge:attachments.foo"));
        rules.put(id("bad_owner"), ruleJson("Owner"));
        rules.put(id("bad_wildcard"), ruleJson("*"));
        rules.put(id("bad_wildcard_nested"), ruleJson("Config.*"));
        rules.put(id("bad_blank"), ruleJson("   "));
        rules.put(id("bad_double_dot"), ruleJson("Config..Mode"));
        rules.put(id("bad_empty_list"), JsonParser.parseString("""
            {
              "blocks": ["examplemod:sorter"],
              "allowed_paths": []
            }
            """));
        rules.put(id("bad_cap_too_high"), JsonParser.parseString("""
            {
              "blocks": ["examplemod:sorter"],
              "allowed_paths": ["Config.Mode"],
              "max_collection_size": 65
            }
            """));
        rules.put(id("bad_cap_zero"), JsonParser.parseString("""
            {
              "blocks": ["examplemod:sorter"],
              "allowed_paths": ["Config.Mode"],
              "max_collection_size": 0
            }
            """));

        DatapackWhitelistManager.LoadReport report = DatapackWhitelistManager.getInstance().loadRulesFromJson(rules);

        assertEquals(2, report.accepted().size(), "Exactly the 2 valid rules should load");
        assertEquals(14, report.rejected().size(), "All 14 malicious/invalid rules must be rejected");

        assertTrue(ConfigAdapterRegistry.get().getById(validA).isPresent());
        assertTrue(ConfigAdapterRegistry.get().getById(validB).isPresent());
        assertEquals(160, ConfigAdapterRegistry.get().getById(validA).orElseThrow().priority());

        for (ResourceLocation badId : report.rejected().keySet()) {
            assertFalse(ConfigAdapterRegistry.get().getById(badId).isPresent(), "Rejected rule must not register: " + badId);
        }
    }

    @Test
    void stripItemCountsFlattensNestedItemStacksToOne() {
        CompoundTag modernStack = new CompoundTag();
        modernStack.putString("id", "minecraft:diamond");
        modernStack.putInt("count", 64);

        CompoundTag legacyStack = new CompoundTag();
        legacyStack.putString("id", "minecraft:netherite_ingot");
        legacyStack.putByte("Count", (byte) 16);
        legacyStack.putByte("Slot", (byte) 2);

        CompoundTag unrelatedSetting = new CompoundTag();
        unrelatedSetting.putInt("count", 7);

        ListTag list = new ListTag();
        list.add(modernStack);
        list.add(legacyStack);
        list.add(unrelatedSetting);

        CompoundTag root = new CompoundTag();
        root.put("GhostSlots", list);

        CompoundTag sanitized = (CompoundTag) WhitelistSecurityValidator.sanitizeTag(root, true, 64);
        ListTag sanitizedList = sanitized.getList("GhostSlots", ListTag.TAG_COMPOUND);

        assertEquals(1, sanitizedList.getCompound(0).getInt("count"));
        assertEquals((byte) 1, sanitizedList.getCompound(1).getByte("Count"));
        assertEquals(7, sanitizedList.getCompound(2).getInt("count"), "Non-item compound count should remain untouched");

        // Ensure original input tag was not mutated in place
        assertEquals(64, modernStack.getInt("count"));
        assertEquals((byte) 16, legacyStack.getByte("Count"));

        // Ensure stripItemCounts = false leaves counts intact
        CompoundTag rawCopy = (CompoundTag) WhitelistSecurityValidator.sanitizeTag(root, false, 64);
        assertEquals(64, rawCopy.getList("GhostSlots", ListTag.TAG_COMPOUND).getCompound(0).getInt("count"));
    }

    @Test
    void collectionSizeCapIsStrictlyEnforced() {
        ListTag oversizedList = new ListTag();
        for (int i = 0; i < 65; i++) {
            oversizedList.add(StringTag.valueOf("entry_" + i));
        }

        assertThrows(
            IllegalArgumentException.class,
            () -> WhitelistSecurityValidator.sanitizeTag(oversizedList, true, 64)
        );

        CompoundTag oversizedCompound = new CompoundTag();
        for (int i = 0; i < 10; i++) {
            oversizedCompound.putInt("k" + i, i);
        }

        assertThrows(
            IllegalArgumentException.class,
            () -> WhitelistSecurityValidator.sanitizeTag(oversizedCompound, true, 8)
        );

        assertThrows(
            IllegalArgumentException.class,
            () -> WhitelistSecurityValidator.sanitizeTag(new CompoundTag(), true, 65)
        );

        // Exactly at cap succeeds
        ListTag atCap = new ListTag();
        for (int i = 0; i < 64; i++) {
            atCap.add(StringTag.valueOf("ok_" + i));
        }
        ListTag sanitized = (ListTag) WhitelistSecurityValidator.sanitizeTag(atCap, true, 64);
        assertEquals(64, sanitized.size());
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("testpack", path);
    }

    private static JsonElement ruleJson(String singlePath) {
        return JsonParser.parseString(
            "{\"blocks\":[\"examplemod:sorter\"],\"allowed_paths\":[\"" + singlePath + "\"]}"
        );
    }
}
