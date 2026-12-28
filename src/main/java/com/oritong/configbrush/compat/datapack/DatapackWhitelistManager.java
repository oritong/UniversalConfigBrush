package com.oritong.configbrush.compat.datapack;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.oritong.configbrush.ConfigBrushMod;
import com.oritong.configbrush.api.ConfigAdapterRegistry;
import com.oritong.configbrush.api.IConfigAdapter;
import com.oritong.configbrush.api.WhitelistRuleSpec;
import com.oritong.configbrush.network.BrushNetwork;
import com.oritong.configbrush.network.S2CDatapackRulesSyncPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.event.OnDatapackSyncEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Hot-reloading datapack JSON manager for {@code data/<namespace>/config_brush/whitelist/*.json}.
 * Validates every rule through {@link WhitelistSecurityValidator}, skips invalid rules with warnings,
 * updates {@link ConfigAdapterRegistry}, and syncs validated rules to clients on login or {@code /reload}.
 */
public final class DatapackWhitelistManager extends SimpleJsonResourceReloadListener {
    public static final String FOLDER = "config_brush/whitelist";
    private static final Gson GSON = new Gson();
    private static final DatapackWhitelistManager INSTANCE = new DatapackWhitelistManager();

    private volatile List<WhitelistRuleSpec> currentRules = List.of();

    public record LoadReport(List<WhitelistRuleSpec> accepted, Map<ResourceLocation, String> rejected) {
        public LoadReport {
            accepted = accepted == null ? List.of() : List.copyOf(accepted);
            rejected = rejected == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(rejected));
        }
    }

    private DatapackWhitelistManager() {
        super(GSON, FOLDER);
    }

    public static DatapackWhitelistManager getInstance() {
        return INSTANCE;
    }

    public List<WhitelistRuleSpec> currentRules() {
        return currentRules;
    }

    public static void registerEvents() {
        MinecraftForge.EVENT_BUS.addListener(DatapackWhitelistManager::onAddReloadListeners);
        MinecraftForge.EVENT_BUS.addListener(DatapackWhitelistManager::onDatapackSync);
    }

    public static void handleClientSync(S2CDatapackRulesSyncPacket packet) {
        if (packet == null) {
            return;
        }
        List<WhitelistRuleSpec> validated = new ArrayList<>();
        List<DatapackWhitelistAdapter> adapters = new ArrayList<>();
        for (WhitelistRuleSpec spec : packet.rules()) {
            WhitelistSecurityValidator.ValidationResult result = WhitelistSecurityValidator.validate(spec);
            if (!result.valid()) {
                ConfigBrushMod.LOGGER.warn("Skipped invalid synced whitelist rule {}: {}", spec.ruleId(), result.rejectionReason());
                continue;
            }
            validated.add(spec);
            adapters.add(new DatapackWhitelistAdapter(spec));
        }
        INSTANCE.currentRules = Collections.unmodifiableList(validated);
        ConfigAdapterRegistry.get().replaceDynamicAdapters(adapters);
    }

    private static void onAddReloadListeners(AddReloadListenerEvent event) {
        event.addListener(INSTANCE);
    }

    private static void onDatapackSync(OnDatapackSyncEvent event) {
        S2CDatapackRulesSyncPacket packet = new S2CDatapackRulesSyncPacket(INSTANCE.currentRules());
        ServerPlayer target = event.getPlayer();
        if (target != null) {
            BrushNetwork.sendToPlayer(target, packet);
            return;
        }
        for (ServerPlayer player : event.getPlayerList().getPlayers()) {
            BrushNetwork.sendToPlayer(player, packet);
        }
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> objects, ResourceManager resourceManager, ProfilerFiller profiler) {
        LoadReport report = loadRulesFromJson(objects);
        ConfigBrushMod.LOGGER.info(
            "Loaded {} datapack config whitelist rule(s) ({} rejected).",
            report.accepted().size(),
            report.rejected().size()
        );
    }

    /**
     * Parses, validates, and atomically installs dynamic whitelist adapters into {@link ConfigAdapterRegistry}.
     * Exposed directly so unit tests can verify hot-reload filtering without booting a server.
     */
    public LoadReport loadRulesFromJson(Map<ResourceLocation, JsonElement> rawRules) {
        List<WhitelistRuleSpec> accepted = new ArrayList<>();
        Map<ResourceLocation, String> rejected = new LinkedHashMap<>();
        List<DatapackWhitelistAdapter> adapters = new ArrayList<>();

        if (rawRules != null) {
            for (Map.Entry<ResourceLocation, JsonElement> entry : rawRules.entrySet()) {
                ResourceLocation fileId = entry.getKey();
                JsonElement element = entry.getValue();
                try {
                    ParsedRule parsed = parseRule(fileId, element);
                    WhitelistSecurityValidator.ValidationResult validation = WhitelistSecurityValidator.validate(
                        parsed.allowedPaths,
                        parsed.maxCollectionSize,
                        parsed.blocks.isEmpty() && parsed.blockTags.isEmpty()
                    );
                    if (!validation.valid()) {
                        rejected.put(fileId, validation.rejectionReason());
                        ConfigBrushMod.LOGGER.warn("Rejected datapack whitelist rule {}: {}", fileId, validation.rejectionReason());
                        continue;
                    }

                    WhitelistRuleSpec spec = new WhitelistRuleSpec(
                        parsed.ruleId,
                        parsed.priority,
                        parsed.blocks,
                        parsed.blockTags,
                        parsed.allowedPaths,
                        parsed.stripItemCounts,
                        parsed.maxCollectionSize,
                        parsed.displayName
                    );
                    accepted.add(spec);
                    adapters.add(new DatapackWhitelistAdapter(spec));
                } catch (Exception ex) {
                    String reason = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
                    rejected.put(fileId, reason);
                    ConfigBrushMod.LOGGER.warn("Rejected malformed datapack whitelist rule {}: {}", fileId, reason);
                }
            }
        }

        this.currentRules = Collections.unmodifiableList(accepted);
        ConfigAdapterRegistry.get().replaceDynamicAdapters(adapters);
        return new LoadReport(accepted, rejected);
    }

    private record ParsedRule(
        ResourceLocation ruleId,
        int priority,
        String displayName,
        List<ResourceLocation> blocks,
        List<ResourceLocation> blockTags,
        List<String> allowedPaths,
        boolean stripItemCounts,
        int maxCollectionSize
    ) {
    }

    private static ParsedRule parseRule(ResourceLocation ruleId, JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            throw new IllegalArgumentException("Rule JSON must be an object");
        }
        JsonObject obj = element.getAsJsonObject();

        int priority = WhitelistRuleSpec.DEFAULT_PRIORITY;
        if (obj.has("priority") && obj.get("priority").isJsonPrimitive()) {
            int rawPriority = obj.get("priority").getAsInt();
            priority = Math.max(IConfigAdapter.PRIORITY_DATAPACK_MIN, Math.min(IConfigAdapter.PRIORITY_DATAPACK_MAX, rawPriority));
        }

        String displayName = "";
        if (obj.has("display_name") && obj.get("display_name").isJsonPrimitive()) {
            displayName = obj.get("display_name").getAsString();
        }

        List<ResourceLocation> blocks = readResourceLocationList(obj, "blocks", "target_blocks");
        List<ResourceLocation> blockTags = readResourceLocationList(obj, "block_tags", "target_block_tags");
        List<String> allowedPaths = readStringList(obj, "allowed_paths", "allowed_nbt_paths", "whitelist");

        boolean stripItemCounts = true;
        if (obj.has("strip_item_counts") && obj.get("strip_item_counts").isJsonPrimitive()) {
            stripItemCounts = obj.get("strip_item_counts").getAsBoolean();
        }

        int maxCollectionSize = WhitelistRuleSpec.DEFAULT_MAX_COLLECTION_SIZE;
        if (obj.has("max_collection_size") && obj.get("max_collection_size").isJsonPrimitive()) {
            maxCollectionSize = obj.get("max_collection_size").getAsInt();
        }

        return new ParsedRule(
            ruleId,
            priority,
            displayName,
            blocks,
            blockTags,
            allowedPaths,
            stripItemCounts,
            maxCollectionSize
        );
    }

    private static List<ResourceLocation> readResourceLocationList(JsonObject obj, String... keys) {
        List<String> raw = readStringList(obj, keys);
        List<ResourceLocation> result = new ArrayList<>(raw.size());
        for (String entry : raw) {
            ResourceLocation parsed = ResourceLocation.tryParse(entry);
            if (parsed == null) {
                throw new IllegalArgumentException("Invalid ResourceLocation: '" + entry + "'");
            }
            result.add(parsed);
        }
        return result;
    }

    private static List<String> readStringList(JsonObject obj, String... keys) {
        for (String key : keys) {
            if (!obj.has(key)) {
                continue;
            }
            JsonElement el = obj.get(key);
            if (!el.isJsonArray()) {
                throw new IllegalArgumentException("Field '" + key + "' must be a JSON array");
            }
            JsonArray arr = el.getAsJsonArray();
            List<String> out = new ArrayList<>(arr.size());
            for (JsonElement item : arr) {
                if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) {
                    throw new IllegalArgumentException("Field '" + key + "' must contain only strings");
                }
                out.add(item.getAsString());
            }
            return out;
        }
        return List.of();
    }
}
