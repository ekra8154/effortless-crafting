package com.reachcrafting.client;

import com.reachcrafting.ReachCraftingMod;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * "[Scan for more]": the link at the end of a shortfall message. The
 * container cache only knows what each container held the last time it was
 * opened, so a chest a hopper keeps filling looks emptier than it is, and a
 * request can come up short (or find nothing) without ever looking again.
 * The link runs {@code /effortlesscrafting scan}, which opens every container
 * in reach again and says what turned up; requesting again then plans from
 * the fresh counts.
 *
 * <p>Chat is only clickable from the chat screen, so the table is closed by
 * the time this runs; the scan works from the world and the player reopens
 * the table to request again.</p>
 */
final class ScanForMore {
	private static final String COMMAND = "/effortlesscrafting scan";
	/** At most this many items in the report. */
	private static final int REPORT_ITEMS = 4;

	/** Items the last short request needed, listed first in the report. */
	private static Set<String> lastRequestItems = Set.of();
	private static boolean scanning;

	private ScanForMore() {
	}

	/** Only worth offering when the mod uses nearby containers and caches them. */
	static boolean available() {
		ReachCraftingConfig config = ReachCraftingConfig.get();
		return config.enabled() && config.enableNearbyContainerUsage() && config.cacheContainersForFasterSearch();
	}

	/** Remembers what a short request needed, so the report names those first. */
	static void noteShortRequest(Set<String> itemIds) {
		lastRequestItems = itemIds == null ? Set.of() : Set.copyOf(itemIds);
	}

	static Component link() {
		return Component.literal(" [Scan for more]").withStyle(style -> style
			.withColor(ChatFormatting.AQUA)
			.withUnderlined(true)
			.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, COMMAND))
			.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(
				"Open every container in reach again: the cache only knows what each held when last opened."))));
	}

	static int run() {
		Minecraft client = Minecraft.getInstance();
		if (client.player == null || client.level == null || client.getCameraEntity() == null) {
			return 0;
		}
		if (!available()) {
			ReachCraftingModClient.sendChat("Scanning needs Nearby Container Usage and the container cache turned on.");
			return 0;
		}
		if (scanning || NearbyContainerDryRun.isActiveSessionRunning() || ChainCraftController.isActive()
			|| BulkChainCraftController.isActive() || BulkAutoCraftController.isActive()) {
			ReachCraftingModClient.sendChat("Busy crafting or scanning; try again when it is done.");
			return 0;
		}
		Map<String, Integer> before = new HashMap<>(reachableCounts(client));
		scanning = true;
		ReachCraftingMod.diag("[scan_more] start known_items={} request_items={}", before.size(), lastRequestItems);
		ReachCraftingModClient.sendChat("Scanning containers in reach...");
		NearbyContainerDryRun.startRescan("scan_for_more", scanned -> {
			scanning = false;
			report(client, scanned, before);
		});
		return 1;
	}

	private static Map<String, Integer> reachableCounts(Minecraft client) {
		return NearbyContainerCache.getReachableView(client.level, client.getCameraEntity(), client.player.blockInteractionRange())
			.craftableCounts();
	}

	private static void report(Minecraft client, int scanned, Map<String, Integer> before) {
		if (client.player == null || client.level == null || client.getCameraEntity() == null) {
			return;
		}
		Map<String, Integer> after = reachableCounts(client);
		Set<String> wanted = withChainInputs(client, lastRequestItems);
		List<Map.Entry<String, Integer>> gained = new ArrayList<>();
		for (Map.Entry<String, Integer> entry : after.entrySet()) {
			int more = entry.getValue() - before.getOrDefault(entry.getKey(), 0);
			if (more > 0) {
				gained.add(Map.entry(entry.getKey(), more));
			}
		}
		// What the last short request needed first, then the biggest finds.
		gained.sort((a, b) -> {
			boolean aWanted = wanted.contains(a.getKey());
			boolean bWanted = wanted.contains(b.getKey());
			if (aWanted != bWanted) {
				return aWanted ? -1 : 1;
			}
			return Integer.compare(b.getValue(), a.getValue());
		});
		boolean foundWanted = !gained.isEmpty() && wanted.contains(gained.get(0).getKey());
		ReachCraftingMod.diag("[scan_more] finish scanned={} gained={} found_wanted={}", scanned, gained.size(), foundWanted);
		String containers = scanned == 1 ? "1 container" : scanned + " containers";
		if (gained.isEmpty()) {
			ReachCraftingModClient.sendChat("Scanned " + containers + ". Nothing new found.");
			return;
		}
		Set<String> parts = new LinkedHashSet<>();
		for (Map.Entry<String, Integer> entry : gained) {
			if (parts.size() >= REPORT_ITEMS) {
				break;
			}
			parts.add(entry.getValue() + " " + itemName(entry.getKey()));
		}
		String more = gained.size() > REPORT_ITEMS ? " and " + (gained.size() - REPORT_ITEMS) + " more kinds" : "";
		ReachCraftingModClient.sendChat("Scanned " + containers + ". Found " + String.join(", ", parts) + more + " more than known."
			+ (foundWanted ? " Request again to use them." : ""));
	}

	/**
	 * The request's items plus what the book's recipes make them from, a few
	 * levels down: a "Not found nearby: 9x Bow" request wants string too, and
	 * planks want logs.
	 */
	private static Set<String> withChainInputs(Minecraft client, Set<String> requestItems) {
		if (requestItems.isEmpty()) {
			return Set.of();
		}
		Map<String, Set<String>> inputsByOutput = new HashMap<>();
		net.minecraft.util.context.ContextMap context = net.minecraft.world.item.crafting.display.SlotDisplayContext.fromLevel(client.level);
		for (net.minecraft.client.gui.screens.recipebook.RecipeCollection collection : client.player.getRecipeBook().getCollections()) {
			for (net.minecraft.world.item.crafting.display.RecipeDisplayEntry entry : collection.getRecipes()) {
				ItemStack output = RecipeVariantResolver.resolveDisplayStack(entry.display(), context);
				if (output.isEmpty()) {
					continue;
				}
				String outputId = BuiltInRegistries.ITEM.getKey(output.getItem()).toString();
				inputsByOutput.computeIfAbsent(outputId, k -> new LinkedHashSet<>())
					.addAll(RecipeIngredientSummary.fromDisplay(entry.display(), context).acceptedItemIds());
			}
		}
		Set<String> wanted = new LinkedHashSet<>(requestItems);
		Set<String> frontier = new LinkedHashSet<>(requestItems);
		for (int depth = 0; depth < 4 && !frontier.isEmpty(); depth++) {
			Set<String> next = new LinkedHashSet<>();
			for (String itemId : frontier) {
				for (String input : inputsByOutput.getOrDefault(itemId, Set.of())) {
					if (wanted.add(input)) {
						next.add(input);
					}
				}
			}
			frontier = next;
		}
		return wanted;
	}

	private static String itemName(String itemId) {
		ResourceLocation id = ResourceLocation.tryParse(itemId);
		if (id == null) {
			return itemId;
		}
		return new ItemStack(BuiltInRegistries.ITEM.getValue(id)).getHoverName().getString();
	}
}
