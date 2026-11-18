package com.reachcrafting.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

abstract class BaseCraftSession implements CraftSession {
	protected final NearbyCraftCoordinator coordinator;
	protected final Minecraft client;
	protected final LocalPlayer player;
	protected final Level level;
	protected final MultiPlayerGameMode gameMode;
	protected final Entity cameraEntity;

	protected BaseCraftSession(
		NearbyCraftCoordinator coordinator,
		Minecraft client,
		LocalPlayer player,
		Level level,
		MultiPlayerGameMode gameMode,
		Entity cameraEntity
	) {
		this.coordinator = coordinator;
		this.client = client;
		this.player = player;
		this.level = level;
		this.gameMode = gameMode;
		this.cameraEntity = cameraEntity;
	}

	protected void sendChat(String message) {
		ReachCraftingModClient.sendChat(message);
	}

	protected void sendDebugChat(String message) {
		ReachCraftingModClient.sendDebugChat(message);
	}

	protected void sendAbortedChat(String message) {
		ReachCraftingModClient.sendAbortedChat(message);
	}

	protected void sendBulkSummaryChat(String message) {
		ReachCraftingModClient.sendBulkSummaryChat(message);
	}

	protected void sendMissingIngredientsChat(String message, boolean scanLink) {
		ReachCraftingModClient.sendMissingIngredientsChat(message, scanLink);
	}

	protected void sendMissingIngredientsChat(String message) {
		ReachCraftingModClient.sendMissingIngredientsChat(message);
	}

	protected void resumeOriginalContext(ScreenContextSnapshot context) {
		ScreenContextRestorer.resumeOriginalContext(context, client, player, level, gameMode, cameraEntity, coordinator);
	}

	protected void withSuppressedSecondaryUse(Runnable action) {
		coordinator.withSuppressedSecondaryUse(action);
	}

	protected void sendShiftOverride(Minecraft client, LocalPlayer player, boolean shiftDown) {
		coordinator.sendShiftOverride(client, player, shiftDown);
	}

	protected boolean isOriginalContextReady(ScreenContextSnapshot context) {
		return ScreenContextRestorer.isOriginalContextReady(context, client.gui.screen());
	}

	protected void restoreRecipeBookState(ScreenContextSnapshot context) {
		ScreenContextRestorer.restoreRecipeBookState(context, client.gui.screen());
	}

	protected void restoreMousePosition(ScreenContextSnapshot context) {
		ScreenContextRestorer.restoreMousePosition(context, client);
	}

	protected static BlockPos findNearestCraftingTable(Level level, Entity cameraEntity, double reachDistance) {
		if (level == null) {
			return null;
		}
		return ContainerUtils.findNearestCraftingTable(level, cameraEntity.getEyePosition(0), reachDistance);
	}

	protected final void finishSession(boolean closeContainer) {
		stop(closeContainer);
		coordinator.onSessionFinished(this);
		RecipeBookChunkedScheduler.forceVisibleRecipeBookRefresh();
	}
}
