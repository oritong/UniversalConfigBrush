package com.oritong.configbrush.network;

import com.oritong.chocomocha_core.api.network.NetworkPacket;
import com.oritong.configbrush.ConfigBrushMod;
import com.oritong.configbrush.api.WhitelistRuleSpec;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * Server-to-client synchronization of validated Datapack JSON whitelist rules so client HUD
 * and 3D box preview reflect live server rules after login or {@code /reload}.
 */
public record S2CDatapackRulesSyncPacket(List<WhitelistRuleSpec> rules) implements NetworkPacket {
    public static final ResourceLocation TYPE_ID = ConfigBrushMod.id("s2c_datapack_rules_sync");

    public S2CDatapackRulesSyncPacket {
        rules = rules == null ? List.of() : List.copyOf(rules);
    }

    @Override
    public ResourceLocation typeId() {
        return TYPE_ID;
    }

    @Override
    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(rules.size());
        for (WhitelistRuleSpec rule : rules) {
            rule.encode(buf);
        }
    }

    public static S2CDatapackRulesSyncPacket decode(FriendlyByteBuf buf) {
        int count = Math.max(0, buf.readVarInt());
        List<WhitelistRuleSpec> rules = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            rules.add(WhitelistRuleSpec.decode(buf));
        }
        return new S2CDatapackRulesSyncPacket(rules);
    }
}
