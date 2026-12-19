package com.reachcrafting.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.reachcrafting.ReachCraftingMod;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeSet;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

/**
 * The one-time chat line on a proxy network: Remember Containers only lasts
 * the session there (see {@link ContainerCacheStore}). Shown once per server
 * address, the first time the player is on one with the setting on; the
 * addresses already told are kept in a small file in the config folder.
 */
final class NetworkNotice {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path PATH = FabricLoader.getInstance().getConfigDir()
		.resolve("effortless-crafting-network-notices.json");
	private static final String MESSAGE = "This server is a network of several worlds behind one address, "
		+ "and since 26.4 the client can't tell them apart. "
		+ "Containers here are only remembered until you switch servers, use a portal, or leave.";

	private static TreeSet<String> shown;

	private NetworkNotice() {
	}

	static void showIfNeeded(Minecraft client) {
		if (client.player == null || !ContainerCacheStore.enabled() || !ContainerCacheStore.behindProxy(client)) {
			return;
		}
		String address = ContainerCacheStore.serverAddress(client);
		if (address == null) {
			return;
		}
		ensureLoaded();
		if (!shown.add(address)) {
			return;
		}
		ReachCraftingMod.diag("[container_store] network_notice address={} brand='{}'",
			address, ContainerCacheStore.serverBrand(client));
		ReachCraftingModClient.sendChat(MESSAGE);
		try {
			Files.writeString(PATH, GSON.toJson(shown));
		} catch (Exception e) {
			ReachCraftingMod.LOGGER.warn("[container_store] failed to save network notices: {}", e.toString());
		}
	}

	private static void ensureLoaded() {
		if (shown != null) {
			return;
		}
		shown = new TreeSet<>();
		try {
			if (Files.exists(PATH)) {
				TreeSet<String> read = GSON.fromJson(Files.readString(PATH), new TypeToken<TreeSet<String>>() {
				}.getType());
				if (read != null) {
					shown = read;
				}
			}
		} catch (Exception e) {
			ReachCraftingMod.LOGGER.warn("[container_store] unreadable network notices (showing again): {}", e.toString());
		}
	}
}
