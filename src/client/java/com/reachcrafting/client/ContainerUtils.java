package com.reachcrafting.client;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;

/**
 * Shared utility methods for container interaction, block distance,
 * and formatting used by NearbyContainerDryRun, NearbyContainerCache,
 * and other container-related classes.
 */
public final class ContainerUtils {
	private ContainerUtils() {
	}

	public static void handleAutoCraftKeyPress() {
		AutoCraftController.handleKeyPress();
	}

	public static void handleAutoCraftKeyReleased() {
		AutoCraftController.handleKeyReleased();
	}

	public static void cancelAutoCraftToggle() {
		AutoCraftController.cancelToggle();
	}

	public static void consumeAutoCraftToggle() {
		AutoCraftController.consumeQuickCraft();
	}

	public static void clearHoldSession() {
		AutoCraftController.clearHoldSession();
	}

	public static boolean isAutoCraftTogglePending() {
		return AutoCraftController.isTogglePending();
	}

	public static boolean isAutoCraftEnabled() {
		return AutoCraftController.isEnabled();
	}

	public static boolean isBulkAutoCraftModeEnabled() {
		return AutoCraftController.isBulkModeEnabled();
	}

	public static void toggleAutoCraftEnabledModeViaArrow() {
		AutoCraftController.toggleEnabledModeViaArrow();
	}

	public static void clearBulkAutoCraft() {
		BulkAutoCraftController.clear();
	}

	public static void tickAutoCraftController() {
		AutoCraftController.tick();
	}

	public static void scheduleAutoMove(ItemStack expectedStack) {
		AutoMoveController.scheduleAutoMove(expectedStack);
	}

	public static boolean isAutoMovePending() {
		return AutoMoveController.isAutoMovePending();
	}

	public static boolean isAutomatedInteractionRunning() {
		return AutoMoveController.isAutomatedInteractionRunning();
	}

	public static boolean isSupportedContainer(BlockState state) {
		// Runs for every container a nearby scan looks at: only build the id
		// when there is a blacklist to check it against.
		java.util.Set<String> blacklisted = ReachCraftingConfig.get().blacklistedContainerIds();
		if (!blacklisted.isEmpty() && blacklisted.contains(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString())) {
			return false;
		}
		return isPotentiallySupportedContainer(state);
	}

	public static boolean isPotentiallySupportedContainer(BlockState state) {
		Block block = state.getBlock();
		if (block instanceof ChestBlock || block instanceof BarrelBlock || block instanceof ShulkerBoxBlock || block instanceof EnderChestBlock || block instanceof HopperBlock) {
			return true;
		}
		if (isFurnace(state)) {
			return true;
		}
		
		String blockId = BuiltInRegistries.BLOCK.getKey(block).toString();
		return blockId.endsWith("chest") || blockId.endsWith("barrel") || blockId.endsWith("shulker_box") || blockId.endsWith("hopper") || blockId.contains("container");
	}

	/** Furnace, blast furnace, smoker, and modded blocks built on the same base. */
	public static boolean isFurnace(BlockState state) {
		return state.getBlock() instanceof AbstractFurnaceBlock;
	}

	/**
	 * True for a container-side slot that may be pulled from. Player
	 * inventory slots never are; a furnace menu only offers the slots the
	 * Furnace Slots setting allows (output always, input and fuel on
	 * request), so a running smelt is never disturbed by default.
	 */
	public static boolean isPullableContainerSlot(AbstractContainerMenu menu, Slot slot) {
		if (slot.container instanceof Inventory) {
			return false;
		}
		if (!(menu instanceof AbstractFurnaceMenu)) {
			return true;
		}
		return switch (slot.getContainerSlot()) {
			case AbstractFurnaceMenu.RESULT_SLOT -> true;
			case AbstractFurnaceMenu.INGREDIENT_SLOT -> ReachCraftingConfig.get().furnaceSlotAccess() != ReachCraftingConfig.FurnaceSlotAccess.OUTPUT_ONLY;
			case AbstractFurnaceMenu.FUEL_SLOT -> ReachCraftingConfig.get().furnaceSlotAccess() == ReachCraftingConfig.FurnaceSlotAccess.ALL_SLOTS;
			default -> false;
		};
	}

	public static boolean canAttemptOpen(Level level, BlockPos pos, BlockState state) {
		BlockEntity blockEntity = level.getBlockEntity(pos);
		if (!(blockEntity instanceof Container) && !(state.getBlock() instanceof EnderChestBlock)) {
			return false;
		}
		if (state.getBlock() instanceof ChestBlock || state.getBlock() instanceof EnderChestBlock) {
			if (ChestBlock.isChestBlockedAt(level, pos)) {
				return false;
			}
			return getOtherHalfOfLargeChest(level, pos, state)
				.map(otherHalf -> !ChestBlock.isChestBlockedAt(level, otherHalf))
				.orElse(true);
		}
		return true;
	}

	public static Optional<BlockPos> getOtherHalfOfLargeChest(Level level, BlockPos pos) {
		return getOtherHalfOfLargeChest(level, pos, level.getBlockState(pos));
	}

	/** For a caller that already holds the state at pos (a nearby scan does, per container). */
	public static Optional<BlockPos> getOtherHalfOfLargeChest(Level level, BlockPos pos, BlockState state) {
		if (!(state.getBlock() instanceof ChestBlock) || state.getValue(ChestBlock.TYPE) == ChestType.SINGLE) {
			return Optional.empty();
		}

		BlockPos otherHalfPos = pos.relative(ChestBlock.getConnectedDirection(state));
		BlockState otherHalf = level.getBlockState(otherHalfPos);
		if (!(otherHalf.getBlock() instanceof ChestBlock)) {
			return Optional.empty();
		}
		if (state.getValue(ChestBlock.FACING) != otherHalf.getValue(ChestBlock.FACING)) {
			return Optional.empty();
		}
		if (ChestBlock.getConnectedDirection(state) != ChestBlock.getConnectedDirection(otherHalf).getOpposite()) {
			return Optional.empty();
		}
		return Optional.of(otherHalfPos.immutable());
	}

	public static Map<String, Integer> collectAllItems(AbstractContainerMenu menu) {
		Map<String, Integer> allItems = new LinkedHashMap<>();
		for (Slot slot : menu.slots) {
			if (!isPullableContainerSlot(menu, slot) || !slot.hasItem()) {
				continue;
			}

			String itemId = BuiltInRegistries.ITEM.getKey(slot.getItem().getItem()).toString();
			allItems.merge(itemId, slot.getItem().getCount(), Integer::sum);
		}
		return allItems;
	}

	/**
	 * collectAllItems plus each flagged stack's StackReasons mask, for the
	 * container cache. Runs every tick while a container is open, so a stack
	 * without components costs one empty-patch check.
	 */
	public static NearbyContainerCache.ContainerContents collectContents(AbstractContainerMenu menu) {
		Map<String, Integer> allItems = new LinkedHashMap<>();
		Map<String, Map<Integer, Integer>> flagged = new LinkedHashMap<>();
		for (Slot slot : menu.slots) {
			if (!isPullableContainerSlot(menu, slot) || !slot.hasItem()) {
				continue;
			}

			ItemStack stack = slot.getItem();
			String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
			allItems.merge(itemId, stack.getCount(), Integer::sum);
			int mask = StackReasons.of(stack);
			if (mask != 0) {
				flagged.computeIfAbsent(itemId, id -> new LinkedHashMap<>()).merge(mask, stack.getCount(), Integer::sum);
			}
		}
		return new NearbyContainerCache.ContainerContents(allItems, flagged);
	}

	public static double squaredDistanceToBlock(Vec3 eyePos, BlockPos pos) {
		return closestPointOnUnitBlock(eyePos, pos).distanceToSqr(eyePos);
	}

	public static Vec3 closestPointOnUnitBlock(Vec3 origin, BlockPos pos) {
		double x = Mth.clamp(origin.x, pos.getX(), pos.getX() + 1.0D);
		double y = Mth.clamp(origin.y, pos.getY(), pos.getY() + 1.0D);
		double z = Mth.clamp(origin.z, pos.getZ(), pos.getZ() + 1.0D);
		return new Vec3(x, y, z);
	}

	public static BlockPos findNearestCraftingTable(Level level, Vec3 eyePos, double reach) {
		double minSqDist = reach * reach;
		BlockPos nearest = null;
		int radius = Mth.ceil(reach);
		BlockPos center = BlockPos.containing(eyePos);

		for (BlockPos pos : BlockPos.betweenClosed(
			center.offset(-radius, -radius, -radius),
			center.offset(radius, radius, radius)
		)) {
			BlockState state = level.getBlockState(pos);
			if (state.is(Blocks.CRAFTING_TABLE)) {
				double distSq = squaredDistanceToBlock(eyePos, pos);
				if (distSq <= minSqDist) {
					minSqDist = distSq;
					nearest = pos.immutable();
				}
			}
		}
		return nearest;
	}

	public static String formatPos(BlockPos pos) {
		if (pos == null) {
			return "<none>";
		}
		return pos.getX() + "," + pos.getY() + "," + pos.getZ();
	}

	public static String formatStack(ItemStack stack) {
		if (stack.isEmpty()) {
			return "<empty>";
		}
		return stack.getCount() + "x " + BuiltInRegistries.ITEM.getKey(stack.getItem());
	}

	/**
	 * Computes the minimum count across non-empty stacks in a grid.
	 * Returns 0 if all stacks are empty (no reserved items).
	 */
	public static int currentReservedCraftCopies(java.util.List<ItemStack> gridStacks) {
		int minCount = Integer.MAX_VALUE;
		for (ItemStack stack : gridStacks) {
			if (stack.isEmpty()) {
				continue;
			}
			minCount = Math.min(minCount, stack.getCount());
		}
		return minCount == Integer.MAX_VALUE ? 0 : minCount;
	}

	public static BlockPos canonicalizeContainerPos(Level level, BlockPos pos, BlockState state) {
		if (state.getBlock() instanceof ChestBlock) {
			Optional<BlockPos> otherHalf = ContainerUtils.getOtherHalfOfLargeChest(level, pos);
			if (otherHalf.isPresent()) {
				BlockPos other = otherHalf.get();
				return compareBlockPos(pos, other) <= 0 ? pos.immutable() : other.immutable();
			}
		}
		return pos.immutable();
	}

	public static int compareBlockPos(BlockPos left, BlockPos right) {
		if (left.getX() != right.getX()) {
			return Integer.compare(left.getX(), right.getX());
		}
		if (left.getY() != right.getY()) {
			return Integer.compare(left.getY(), right.getY());
		}
		return Integer.compare(left.getZ(), right.getZ());
	}

	public static void autoMoveResult(net.minecraft.client.Minecraft client) {
		AutoMoveController.autoMoveResult(client);
	}

	public static boolean isGridEmpty(AbstractContainerMenu menu) {
		for (int i = 0; i < menu.slots.size(); i++) {
			if (InventoryGridRestoreTracker.isGridSlot(menu, i)) {
				if (menu.getSlot(i).hasItem()) {
					return false;
				}
			}
		}
		return true;
	}

	public static void flushCraftingGrid(net.minecraft.client.Minecraft client, boolean allowScreenChange, boolean isStartingNewCraft) {
		CraftingGridCleaner.flushCraftingGrid(client, allowScreenChange, isStartingNewCraft);
	}

	public static void flushCraftingGrid(net.minecraft.client.Minecraft client, boolean allowScreenChange, boolean isStartingNewCraft, boolean reopenScreen) {
		CraftingGridCleaner.flushCraftingGrid(client, allowScreenChange, isStartingNewCraft, reopenScreen);
	}

	public static boolean isInputQueueActive() {
		return RecipeBookInputController.getInstance().isInputQueueActive();
	}

	public static boolean isExistingOutputRetrievalEnabled() {
		return ExistingOutputRetrievalController.isEnabled();
	}

	public static void toggleExistingOutputRetrievalViaResultSlot() {
		ExistingOutputRetrievalController.toggleViaResultSlot();
	}

	public static void disableExistingOutputRetrieval() {
		ExistingOutputRetrievalController.setEnabled(false);
	}

	public static void tickExistingOutputRetrievalController(net.minecraft.client.Minecraft client) {
		ExistingOutputRetrievalController.tick(client);
	}

	public static void clearInputQueue() {
		RecipeBookInputController.getInstance().clearInputQueue();
	}

	/**
	 * Accepted item ids of whichever bulk session is running: the flat bulk
	 * session's recipe ingredients, or the union of the active chain plan's
	 * step inputs/outputs during a bulk chain session. Null when no bulk
	 * session can vouch for what is needed — callers must not eject then.
	 */
	static java.util.Set<String> bulkSessionAcceptedItemIds() {
		java.util.Set<String> flatSessionIds = BulkAutoCraftController.getAcceptedItemIds();
		if (flatSessionIds != null) {
			return flatSessionIds;
		}
		if (BulkChainCraftController.isActive()) {
			return ChainCraftController.getActivePlanAcceptedItemIds();
		}
		return null;
	}

	/**
	 * Chain planning counts are id-keyed, but non-pristine stacks (filled
	 * bundles or shulker boxes, renamed items) are refused as crafting
	 * inputs by the manual self-referential placer. Subtracting the player's
	 * non-pristine stacks keeps replans from perpetually counting an
	 * unusable item as available. AvailableItemSnapshot already left out the
	 * stacks no craft takes (damaged, enchanted, renamed), so only the
	 * usable non-pristine ones are subtracted here; nearby chests are
	 * excluded by the cache itself (ReachableView.chainCraftableCounts).
	 */
	static Map<String, Integer> subtractNonPristineLocalStacks(net.minecraft.client.Minecraft client, Map<String, Integer> counts) {
		if (client.player == null || client.player.containerMenu == null) {
			return counts;
		}
		Map<String, Integer> adjusted = new java.util.LinkedHashMap<>(counts);
		for (net.minecraft.world.inventory.Slot slot : client.player.containerMenu.slots) {
			if (!(slot.container instanceof net.minecraft.world.entity.player.Inventory) || !slot.hasItem()) {
				continue;
			}
			net.minecraft.world.item.ItemStack stack = slot.getItem();
			if (ManualRecipePlacer.isPristine(stack) || !ManualRecipePlacer.isUsableForCrafting(stack)) {
				continue;
			}
			String itemId = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
			adjusted.computeIfPresent(itemId, (id, current) -> {
				int updated = current - stack.getCount();
				return updated > 0 ? updated : null;
			});
		}
		return adjusted;
	}

	public static boolean isAnySessionActive() {
		return RecipeBookInputController.getInstance().isInputQueueActive()
			|| AutoMoveController.isAutomatedInteractionRunning()
			|| NearbyContainerDryRun.isActiveSessionRunning()
			|| InventoryGridRestoreTracker.isRestoring()
			|| BulkAutoCraftController.isActive()
			|| ChainCraftController.isActive()
			|| BulkChainCraftController.isActive();
	}

	public static boolean isAnySessionActiveExcludingRetrievalMode() {
		return RecipeBookInputController.getInstance().isInputQueueActive()
			|| AutoMoveController.isAutomatedInteractionRunning()
			|| NearbyContainerDryRun.isActiveSessionRunning()
			|| InventoryGridRestoreTracker.isRestoring()
			|| BulkAutoCraftController.isActive()
			|| ChainCraftController.isActive()
			|| BulkChainCraftController.isActive();
	}

	public static boolean isChainCraftActive() {
		return ChainCraftController.isActive();
	}

	public static void abortAllSessions() {
		AutoMoveController.settleCompletedWork(net.minecraft.client.Minecraft.getInstance());
		OutputVariantContinuationController.clear();
		GridPreview.clearCommitment();
		// Placements still queued on the packet budget are live work too: the
		// craft they belong to has not happened yet. Counting them here means
		// Esc during a budget-throttled placement reports as an abort instead
		// of silently leaving the queue to expire.
		int pendingPlacements = PlaceRecipeBudget.pendingCount();
		boolean wasAnyActive = isAnySessionActive() || pendingPlacements > 0;
		// This runs from EVERY container screen onClose, not just an Esc with
		// work in flight, so only speak up when something was really aborted.
		if (wasAnyActive) {
			com.reachcrafting.ReachCraftingMod.diag(
				"[abort] aborting pending_placements={} input_queue={} auto_move={} dry_run={} bulk={} chain={} bulk_chain={}",
				pendingPlacements,
				RecipeBookInputController.getInstance().isInputQueueActive(),
				AutoMoveController.isAutomatedInteractionRunning(),
				NearbyContainerDryRun.isActiveSessionRunning(),
				BulkAutoCraftController.isActive(),
				ChainCraftController.isActive(),
				BulkChainCraftController.isActive()
			);
		} else {
			com.reachcrafting.ReachCraftingMod.LOGGER.debug("[abort] abortAllSessions with nothing active");
		}
		if (pendingPlacements > 0) {
			com.reachcrafting.ReachCraftingMod.diag(
				"[abort] discarded {} queued placement(s)", PlaceRecipeBudget.clearDeferred());
		}

		AutoCraftController.clearHoldSession();
		clearInputQueue();
		AutoMoveController.abort();
		if (BulkAutoCraftController.isActive()) {
			BulkAutoCraftController.stop(true);
		} else {
			BulkAutoCraftController.clear();
		}
		if (BulkChainCraftController.isActive()) {
			BulkChainCraftController.stop(true, "abort_all_sessions");
		}
		ChainCraftController.abort(false);
		NearbyContainerDryRun.abortActiveSession();
		// Retrieval Mode is cleared here, which is what makes it end when the
		// crafting screen closes: the close hook runs abortAllSessions. Without
		// this the mode would still be latched on the next open.
		ExistingOutputRetrievalController.setEnabled(false);
		InventoryGridRestoreTracker.clear();
		OffhandConsolidationController.swapBack(net.minecraft.client.Minecraft.getInstance());

		if (wasAnyActive) {
			ReachCraftingModClient.sendAbortedChat("Crafting session aborted.");
		}
	}

	public static String formatStackBreakdown(int count) {
		if (count <= 64) {
			return String.valueOf(count);
		}
		int stacks = count / 64;
		int remainder = count % 64;
		String breakdown = (stacks == 1 ? "64" : (stacks + "x64"));
		if (remainder > 0) {
			return count + " (" + breakdown + "+" + remainder + ")";
		} else {
			return count + " (" + breakdown + ")";
		}
	}

	public static String getItemName(String itemId) {
		try {
			net.minecraft.resources.ResourceLocation resourceLocation = net.minecraft.resources.ResourceLocation.parse(itemId);
			if (!net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(resourceLocation)) {
				return itemId;
			}
			return new net.minecraft.world.item.ItemStack(
				net.minecraft.core.registries.BuiltInRegistries.ITEM.get(resourceLocation)
			).getHoverName().getString();
		} catch (Exception e) {
			return itemId;
		}
	}

	public static void tickContainerScreen() {
		if (!ReachCraftingConfig.get().enabled()) {
			return;
		}
		long window = Minecraft.getInstance().getWindow().getWindow();
		boolean altDown = InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_ALT)
			|| InputConstants.isKeyDown(window, GLFW.GLFW_KEY_RIGHT_ALT);
		ExistingOutputRetrievalController.tick(Minecraft.getInstance());
		tickAutoCraftController();

		if (!Minecraft.getInstance().isWindowActive() && !ReproHarness.suppressFocusGuard()) {
			if (isAutoCraftTogglePending()) {
				cancelAutoCraftToggle();
			}
			if (isInputQueueActive()) {
				clearInputQueue();
			}
		}

		if (!altDown && isAutoCraftTogglePending()) {
			handleAutoCraftKeyReleased();
		}

		if (isAutoMovePending()) {
			autoMoveResult(Minecraft.getInstance());
		}

		if (BulkAutoCraftController.isActive()) {
			BulkAutoCraftController.tick(Minecraft.getInstance());
		}

		OffhandConsolidationController.tick(Minecraft.getInstance());
	}
}
