package com.reachcrafting.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.reachcrafting.ReachCraftingMod;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.ResourceLocation;
// import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import org.lwjgl.glfw.GLFW;

public class ReachCraftingModClient implements ClientModInitializer {
	public static KeyMapping showFilterOutlinesKey;
	public static KeyMapping quickCraftKey;
	public static KeyMapping toggleCraftableFilterKey;
	public static boolean forceNextInventorySearchFocus = false;
	
	public static void sendChat(String message) {
		net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
		if (client.player != null) {
			client.player.displayClientMessage(net.minecraft.network.chat.Component.literal("[Effortless Crafting] " + message).withStyle(net.minecraft.ChatFormatting.GOLD), false);
		}
	}

	public static void sendDebugChat(String message) {
		if (ReachCraftingConfig.get().debugMessagesEnabled()) {
			sendChat(message);
		}
	}

	public static void sendAbortedChat(String message) {
		if (ReachCraftingConfig.get().showCraftAbortedMessage()) {
			sendChat(message);
		}
	}

	public static void sendBulkSummaryChat(String message) {
		if (ReachCraftingConfig.get().showBulkCraftSummaryMessage()) {
			sendChat(message);
		}
	}

	/** The gold mod line with a component (a clickable link) appended. */
	public static void sendChat(String message, net.minecraft.network.chat.Component suffix) {
		net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
		if (client.player != null) {
			client.player.displayClientMessage(net.minecraft.network.chat.Component.literal("[Effortless Crafting] " + message)
				.withStyle(net.minecraft.ChatFormatting.GOLD).append(suffix), false);
		}
	}

	/** A missing-ingredients line ending in [Scan for more] when nearby containers were in play. */
	public static void sendMissingIngredientsChat(String message, boolean scanLink) {
		if (!scanLink || !ScanForMore.available()) {
			sendMissingIngredientsChat(message);
			return;
		}
		if (ReachCraftingConfig.get().showMissingIngredientsMessage()) {
			// Only what the cache knew: say so, rather than a flat "Missing".
			String hedged = message.startsWith("Missing: ") ? "Not found nearby: " + message.substring("Missing: ".length()) : message;
			sendChat(hedged, ScanForMore.link());
		}
	}

	/** A chain line ending in [Scan for more] when nearby containers were in play. */
	public static void sendChainCraftChat(String message, boolean scanLink) {
		if (!scanLink || !ScanForMore.available()) {
			sendChainCraftChat(message);
			return;
		}
		if (ReachCraftingConfig.get().showChainCraftMessages()) {
			sendChat(message, ScanForMore.link());
		}
	}

	public static void sendMissingIngredientsChat(String message) {
		if (ReachCraftingConfig.get().showMissingIngredientsMessage()) {
			sendChat(message);
		}
	}

	public static void sendChainCraftChat(String message) {
		if (ReachCraftingConfig.get().showChainCraftMessages()) {
			sendChat(message);
		}
	}

	@Override
	public void onInitializeClient() {
		ReachCraftingConfig.load();
		com.reachcrafting.ReachCraftingMod.setDiagnosticLoggingGate(
			() -> ReachCraftingConfig.get().diagnosticLoggingEnabled());
		NearbyContainerCache.init();
		RecipeBookClickCapture.init();
		NearbyContainerDryRun.init();
		RecipeBookChunkedScheduler.init();
		ChainCraftabilityCache.init();
		StandInRecipes.init();
		MoreResourcesFollowUp.init();
		ChainCraftPopupController.init();
		ChainCraftController.init();
		BulkChainCraftController.init();
		GridExtractor.init();
		CursorRescueWatchdog.init();
		TickStallWatchdog.init();
		ContainerFilterRenderer.init();
		PlaceRecipeBudget.init();
		ClickStageUpgrade.init();
		ReproHarness.init();
		HelpCommand.init();
		


		KeyMapping.Category reachCraftingCategory = KeyMapping.Category.register(
			ResourceLocation.fromNamespaceAndPath(ReachCraftingMod.MOD_ID, "debug")
		);

		showFilterOutlinesKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
			"key.reachcrafting.show_filter_outlines",
			InputConstants.Type.KEYSYM,
			InputConstants.UNKNOWN.getValue(),
			reachCraftingCategory
		));

		quickCraftKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
			"key.reachcrafting.quick_craft",
			InputConstants.Type.KEYSYM,
			GLFW.GLFW_KEY_B,
			reachCraftingCategory
		));

		toggleCraftableFilterKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
			"key.reachcrafting.toggle_craftable_filter",
			InputConstants.Type.KEYSYM,
			GLFW.GLFW_KEY_SPACE,
			reachCraftingCategory
		));



		net.fabricmc.fabric.api.client.recipe.v1.sync.ClientRecipeSynchronizedEvent.EVENT.register(
			(client, recipes) -> ChainCraftPlanner.onRecipesSynchronized());

		int[] tickCounter = {0};
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			// /effortlesscrafting settings opens on the tick after the command,
			// and must work even while the mod is switched off.
			HelpCommand.tickPendingSettings(client);
			InWorldFilterManager.tickWarmUp(client);
			VirtualRetrievalRecipeBookEntries.tickWarmUp(client);
			tickCounter[0]++;
			if (tickCounter[0] >= 200) {
				tickCounter[0] = 0;
				InWorldFilterManager.validateFilters(client.level);
				InWorldFilterManager.saveIfDirty();
			}

			if (!ReachCraftingConfig.get().enabled()) {
				// Flush any pending clicks/keys just in case
				while (quickCraftKey.consumeClick());
				while (toggleCraftableFilterKey.consumeClick());
				return;
			}

			while (quickCraftKey.consumeClick()) {
				attemptQuickCraft(client);
			}

			// toggleCraftableFilterKey is handled in RecipeBookComponentMixin for screens
			// but we consume it here to prevent it from piling up if pressed outside screens
			while (toggleCraftableFilterKey.consumeClick());
		});
	}

	private void attemptQuickCraft(net.minecraft.client.Minecraft client) {
		if (client.player == null || client.level == null) return;

		net.minecraft.world.phys.Vec3 eyePos = client.player.getEyePosition(0);
		double reach = client.player.blockInteractionRange();
		net.minecraft.core.BlockPos tablePos = ContainerUtils.findNearestCraftingTable(client.level, eyePos, reach);

		if (tablePos != null) {
			net.minecraft.world.phys.Vec3 hitPos = ContainerUtils.closestPointOnUnitBlock(eyePos, tablePos);
			net.minecraft.core.Direction face = net.minecraft.core.Direction.getApproximateNearest(hitPos.subtract(eyePos)).getOpposite();
			net.minecraft.world.phys.BlockHitResult hitResult = new net.minecraft.world.phys.BlockHitResult(hitPos, face, tablePos, false);
			client.gameMode.useItemOn(client.player, net.minecraft.world.InteractionHand.MAIN_HAND, hitResult);
		} else {
			forceNextInventorySearchFocus = true;
			client.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(client.player));
		}
	}
}
