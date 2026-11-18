package com.reachcrafting.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.reachcrafting.ReachCraftingMod;
import com.reachcrafting.client.mixin.ClientRecipeBookAccessor;
import java.util.Map;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

public final class ChainCraftController {
	private static final int STEP_TIMEOUT_TICKS = 200;
	private static final int BATCH_SETTLE_QUIET_TICKS = 8;
	private static final int BATCH_SETTLE_QUIET_TICKS_GRID_LOADED = 100;
	private static ChainCraftRun activeRun;
	private static PendingWarmupRetry pendingWarmupRetry;
	private static RecipeDisplayId activeFinalStepRecipeId;
	// Hotbar slots (0-8) that were empty when the run began, and whether the
	// intermediate leftovers have been moved out of them before the final step.
	private static boolean[] hotbarEmptyAtRunStart;
	private static boolean hotbarTidied;

	private ChainCraftController() {
	}

	public static void init() {
		ClientTickEvents.END_CLIENT_TICK.register(ChainCraftController::tick);
	}

	static void start(ChainCraftPlan plan) {
		if (plan == null || plan.steps().isEmpty()) {
			return;
		}
		abort(false);
		activeRun = ChainCraftRun.start(plan);
		GridPreview.onChainStarted(plan);
		hotbarEmptyAtRunStart = snapshotEmptyHotbar(Minecraft.getInstance());
		hotbarTidied = false;
	}

	private static boolean[] snapshotEmptyHotbar(Minecraft client) {
		if (client.player == null) {
			return null;
		}
		boolean[] empty = new boolean[9];
		for (int h = 0; h < 9; h++) {
			empty[h] = client.player.getInventory().getItem(h).isEmpty();
		}
		return empty;
	}

	static boolean isActive() {
		return activeRun != null || pendingWarmupRetry != null;
	}

	/**
	 * True only while a chain run is actually executing steps. An armed
	 * warmup retry counts as active for isActive() (queue guards must stay
	 * conservative) but must not be mistaken for a running chain: it is a
	 * fallback that fires only if nothing else handled the request.
	 */
	static boolean hasActiveRun() {
		return activeRun != null;
	}

	/**
	 * True when the currently scheduled batch's output is already fully
	 * observable (inventory + cursor + eject credits). A shift-place final
	 * step can craft the whole batch in one server action; the result-wait
	 * must recognize that as done instead of waiting for a result slot that
	 * will never repopulate (that wait timed out and fed a phantom drop into
	 * the place budget's AIMD).
	 */
	static boolean isCurrentBatchObservedComplete() {
		return activeRun != null
			&& activeRun.scheduledBatchCopies() > 0
			&& activeRun.observedProducedRecipeCopies() >= activeRun.scheduledBatchCopies();
	}

	/**
	 * Has the current batch produced ANY observable output? A result-wait
	 * timeout with partial production is an accounting shortfall (e.g. the
	 * materials ran out one copy early), NOT a dropped place packet — a real
	 * drop leaves the batch at zero. Used to spare the AIMD budget.
	 */
	static boolean hasCurrentBatchObservedAnyCopies() {
		return activeRun != null && activeRun.observedProducedRecipeCopies() > 0;
	}

	/**
	 * Does the CURRENT step consume any item a LATER step also consumes?
	 * When it does not, overcrafting the step is harmless surplus (the
	 * planner recounts availability every iteration) and extraction may
	 * craft-all in one shift-click, release-style. When it does (lectern:
	 * planks feed both slabs and bookshelves), extraction must stay
	 * copy-exact or the surplus starves the sibling step.
	 */
	static boolean currentStepSharesIngredientsWithLaterSteps() {
		ChainCraftRun run = activeRun;
		if (run == null) {
			return true; // unknown -> conservative
		}
		java.util.List<ChainCraftPlan.Step> steps = run.plan().steps();
		int index = run.currentStepIndex();
		if (index >= steps.size() - 1) {
			return false; // final step has no later consumers
		}
		java.util.Set<String> current = new java.util.HashSet<>(steps.get(index).ingredientSummary().acceptedItemIds());
		for (int later = index + 1; later < steps.size(); later++) {
			for (String itemId : steps.get(later).ingredientSummary().acceptedItemIds()) {
				if (current.contains(itemId)) {
					return true;
				}
			}
		}
		return false;
	}

	static boolean isRunningIntermediateStep() {
		return activeRun != null && activeRun.currentStepIndex() < activeRun.plan().steps().size() - 1;
	}

	/** Copies the current step's batch was scheduled for (ChainCraftRun.nextBatchCopies at scheduling). */
	static int currentScheduledBatchCopies() {
		return activeRun == null ? 0 : activeRun.scheduledBatchCopies();
	}

	static boolean isRunningFinalStep() {
		return activeRun != null && activeRun.currentStepIndex() == activeRun.plan().steps().size() - 1;
	}

	/**
	 * Final-step output thrown by the bulk chain eject path never reaches the
	 * inventory, so settlement must count it explicitly or the batch would
	 * misread as unproduced and re-craft copies whose inputs are spent.
	 */
	static void noteFinalOutputEjected(int itemCount) {
		if (activeRun == null || itemCount <= 0 || !isRunningFinalStep()) {
			return;
		}
		activeRun = activeRun.withBatchEjectedItems(activeRun.batchEjectedItems() + itemCount);
	}

	/**
	 * Rapid eject loop for the final step: after each result throw, restage
	 * the recipe directly so the next craft is ready a tick later, matching
	 * flat bulk's craft-and-eject pace. Recipes with non-stackable
	 * ingredients (a bow per dispenser) stage only one copy per placement, so
	 * without this each craft would cost a whole settlement round.
	 */
	static boolean restageFinalStepForRapidEject(Minecraft client) {
		if (activeRun == null
			|| client.player == null
			|| client.gameMode == null
			|| activeFinalStepRecipeId == null
			|| !isRunningFinalStep()) {
			return false;
		}
		int remaining = activeRun.scheduledBatchCopies() - activeRun.observedProducedRecipeCopies();
		if (remaining <= 0) {
			return false;
		}
		if (isSelfReferentialStep(activeRun.currentStep())) {
			return ManualRecipePlacer.placeStepCrafts(client, activeRun.currentStep(), remaining) > 0;
		}
		client.gameMode.handlePlaceRecipe(client.player.containerMenu.containerId, activeFinalStepRecipeId, true);
		return true;
	}

	/**
	 * Places the current chain step's planned inputs client-side when the
	 * step's recipe accepts its own output as an ingredient (re-dye family).
	 * Returns true when placement was handled here — callers must then skip
	 * handlePlaceRecipe, which would let the server pick the freshly crafted
	 * output or the player's intentionally dyed variants as inputs. Handled
	 * with zero staged copies is still handled: falling back to the server
	 * placement would be worse than an honest step failure.
	 */
	static boolean tryManualSelfReferentialPlacement(Minecraft client, String outputItemId) {
		if (activeRun == null || client.player == null || client.gameMode == null || !activeRun.waitingForStep()) {
			return false;
		}
		ChainCraftPlan.Step step = activeRun.currentStep();
		if (!isSelfReferentialStep(step)) {
			return false;
		}
		if (outputItemId != null && !outputItemId.equals(itemIdOf(step.displayStack()))) {
			return false;
		}
		int remaining = Math.max(activeRun.scheduledBatchCopies() - activeRun.observedProducedRecipeCopies(), 1);
		int staged = ManualRecipePlacer.placeStepCrafts(client, step, remaining);
		ReachCraftingMod.diag(
			"[chain_execute] manual_self_ref_placement output={} staged={} remaining={}",
			ContainerUtils.formatStack(step.displayStack()),
			staged,
			remaining
		);
		return true;
	}

	/**
	 * Place a chain step's planned inputs client-side when the server's own
	 * recipe placement could substitute a deprioritised item for the planned
	 * one.
	 *
	 * <p>handlePlaceRecipe lets the SERVER fill the grid, and it picks freely
	 * from anything the slot accepts -- so a planks step planned against plain
	 * oak logs would still happily eat the stripped ones. The direct path never
	 * had this problem because SearchSession stages its SlotTargets itself;
	 * nothing in chain execution consumed them. Same shape as the
	 * self-referential case above, same remedy.</p>
	 *
	 * <p>Strictly a fallback-safe optimisation: returns false whenever the step
	 * has no such ambiguity, the click budget is tight, or staging placed
	 * nothing, and the caller then runs its normal placement path. Steps
	 * without a mixed slot (a sticky piston's slime ball and piston) never
	 * reach it, so the counted T1 path is untouched for them.</p>
	 */
	static boolean tryManualLastResortPlacement(Minecraft client, String outputItemId) {
		if (activeRun == null || client.player == null || client.gameMode == null || !activeRun.waitingForStep()) {
			return false;
		}
		ChainCraftPlan.Step step = activeRun.currentStep();
		if (step == null || isSelfReferentialStep(step) || !hasLastResortAmbiguity(step)) {
			return false;
		}
		if (outputItemId != null && !outputItemId.equals(itemIdOf(step.displayStack()))) {
			return false;
		}
		int remaining = Math.max(activeRun.scheduledBatchCopies() - activeRun.observedProducedRecipeCopies(), 1);
		int occupiedSlots = (int) step.ingredientSummary().slots().stream()
			.filter(slot -> !slot.isEmpty())
			.count();
		if (!GridTopUp.clickBudgetAllows(Math.max(occupiedSlots, 1) * 2)) {
			ReachCraftingMod.diag(
				"[chain_execute] manual_last_resort skipped reason=click_budget output={} remaining={}",
				ContainerUtils.formatStack(step.displayStack()),
				remaining
			);
			return false;
		}
		int staged = ManualRecipePlacer.placeStepCrafts(client, step, remaining);
		ReachCraftingMod.diag(
			"[chain_execute] manual_last_resort output={} staged={} remaining={} inputs={}",
			ContainerUtils.formatStack(step.displayStack()),
			staged,
			remaining,
			step.requiredInputs()
		);
		// Unlike the self-referential case, staging nothing here is NOT
		// "handled": the ordinary placement path is a correct craft, just one
		// that may spend the wrong logs. Falling back beats failing the step.
		return staged > 0;
	}

	/**
	 * True when some slot of the step accepts BOTH a deprioritised item and an
	 * ordinary one, which is exactly when the server's free choice can differ
	 * from what the planner picked.
	 */
	private static boolean hasLastResortAmbiguity(ChainCraftPlan.Step step) {
		java.util.Set<String> categories = LastResortIngredients.activeCategories(ReachCraftingConfig.get());
		if (categories.isEmpty()) {
			return false;
		}
		for (RecipeIngredientSummary.IngredientSlot slot : step.ingredientSummary().slots()) {
			if (slot.isEmpty()) {
				continue;
			}
			boolean sawLastResort = false;
			boolean sawOrdinary = false;
			for (String itemId : slot.itemIds()) {
				if (LastResortIngredients.isLastResort(itemId, categories)) {
					sawLastResort = true;
				} else {
					sawOrdinary = true;
				}
			}
			if (sawLastResort && sawOrdinary) {
				return true;
			}
		}
		return false;
	}

	private static boolean isSelfReferentialStep(ChainCraftPlan.Step step) {
		// Same test as the planner's re-dye slots: 26.x re-dye recipes list
		// every color but the output's, so "accepts its own output" alone let
		// the server pick the player's red wool slabs for a magenta one.
		return step != null
			&& !step.displayStack().isEmpty()
			&& ChainCraftPlanner.isRedyeRecipe(step.ingredientSummary(), itemIdOf(step.displayStack()));
	}

	private static String itemIdOf(net.minecraft.world.item.ItemStack stack) {
		return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
	}

	static boolean isUsingPreStagedNearbyResources() {
		return activeRun != null && activeRun.preStagedNearbyResources();
	}

	/**
	 * Union of every plan step's accepted inputs and outputs. Anything outside
	 * this set that appears during the run is a byproduct the plan cannot use
	 * (e.g. empty buckets left in the grid by milk), so bulk ejection may
	 * throw it; anything any step consumes or produces stays protected.
	 */
	static java.util.Set<String> getActivePlanAcceptedItemIds() {
		ChainCraftRun run = activeRun;
		if (run == null) {
			return null;
		}
		java.util.Set<String> acceptedIds = new java.util.HashSet<>();
		for (ChainCraftPlan.Step step : run.plan().steps()) {
			acceptedIds.addAll(step.ingredientSummary().acceptedItemIds());
			if (!step.displayStack().isEmpty()) {
				acceptedIds.add(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(step.displayStack().getItem()).toString());
			}
		}
		return acceptedIds;
	}

	static void abort(boolean report) {
		if (activeRun == null && pendingWarmupRetry == null) {
			return;
		}
		activeRun = null;
		pendingWarmupRetry = null;
		activeFinalStepRecipeId = null;
		if (report) {
			ReachCraftingModClient.sendAbortedChat("Crafting session aborted.");
		}
	}

	static void armRetryAfterNearbyWarmup(
		RecipeBookClickCapture.HeldRecipeAction action,
		int remainingClicks,
		boolean allowNearby,
		boolean craftAll,
		boolean refillableBulkMaxMode,
		ItemStack expectedOutput
	) {
		Minecraft client = Minecraft.getInstance();
		int baselineOutputCount = countAccessibleOutput(client, expectedOutput);
		pendingWarmupRetry = new PendingWarmupRetry(
			action,
			Math.max(remainingClicks, 1),
			allowNearby,
			craftAll,
			refillableBulkMaxMode,
			expectedOutput.copy(),
			baselineOutputCount
		);
		ReachCraftingMod.diag(
			"[chain_retry] armed_after_nearby_warmup recipe={} clicks={} output={} baseline_count={}",
			action.recipeId(),
			remainingClicks,
			ContainerUtils.formatStack(expectedOutput),
			baselineOutputCount
		);
	}

	/**
	 * Called when a flat bulk session stops after crafting at least one copy:
	 * the session owned the request, so the warmup retry must not replay it.
	 * The output-count check at fire time cannot see this on its own — max
	 * bulk ejects its output to the ground, so the accessible count can read
	 * zero after a fully successful run.
	 */
	static void cancelPendingWarmupRetryAfterProgress(ItemStack sessionOutput, int completedCopies) {
		if (pendingWarmupRetry == null || completedCopies <= 0 || sessionOutput == null || sessionOutput.isEmpty()) {
			return;
		}
		if (!ItemStack.isSameItem(sessionOutput, pendingWarmupRetry.expectedOutput())) {
			return;
		}
		ReachCraftingMod.diag(
			"[chain_retry] disarmed reason=flat_bulk_progress recipe={} output={} completed_copies={}",
			pendingWarmupRetry.action().recipeId(),
			ContainerUtils.formatStack(pendingWarmupRetry.expectedOutput()),
			completedCopies
		);
		pendingWarmupRetry = null;
	}

	static void onAutoMoveFinished(Minecraft client, boolean success) {
		if (activeRun == null) {
			return;
		}
		if (!success) {
			failCurrentStep();
			return;
		}
		if (activeRun.needsBatchSettlement()) {
			activeRun = activeRun.withSettlingBatch();
			return;
		}
		advancePastCompletedBatch();
	}

	private static void tick(Minecraft client) {
		ChainCraftPopupController.tick(client);
		RetrieveThenCraftController.tick(client);
		OutputVariantContinuationController.tick(client);
		tickPendingWarmupRetry(client);
		if (activeRun == null) {
			return;
		}
		if (client.player == null) {
			activeRun = null;
			return;
		}
		if (!(client.gui.screen() instanceof CraftingScreen)
			&& !(client.gui.screen() instanceof InventoryScreen)
			&& !NearbyContainerDryRun.isActiveSessionRunning()) {
			ReachCraftingModClient.sendChat(Component.translatable("message.reachcrafting.chain_crafting.context_lost").getString());
			activeRun = null;
			return;
		}
		if (!client.isWindowActive() && !ReproHarness.suppressFocusGuard()) {
			abort(true);
			return;
		}
		if (activeRun.settlingBatch()) {
			tickBatchSettlement(client);
			return;
		}
		if (!activeRun.waitingForStep()) {
			if (activeRun.waitingForStaging()) {
				if (NearbyContainerDryRun.isActiveSessionRunning()) {
					return;
				}
				boolean fullyAvailable = ChainCraftStagingPlanner.isFullyAvailableLocally(client, activeRun.plan());
				ReachCraftingMod.diag(
					"[chain_stage] completed available={} missing={}",
					fullyAvailable,
					AvailableItemSnapshot.formatCounts(ChainCraftStagingPlanner.missingStagingCounts(client, activeRun.plan()))
				);
				activeRun = activeRun.withStagingComplete(fullyAvailable);
				return;
			}
			if (!activeRun.stagingAttempted() && shouldAttemptPreStage(client, activeRun.plan())) {
				Map<String, Integer> missingCounts = ChainCraftStagingPlanner.missingStagingCounts(client, activeRun.plan());
				if (missingCounts.isEmpty()) {
					activeRun = activeRun.withStagingComplete(true);
					return;
				}
				ReachCraftingMod.diag("[chain_stage] request missing={}", AvailableItemSnapshot.formatCounts(missingCounts));
				NearbyContainerDryRun.startCountStaging(missingCounts, "chain_crafting");
				if (NearbyContainerDryRun.isActiveSessionRunning()) {
					activeRun = activeRun.withWaitingForStaging();
					return;
				}
				activeRun = activeRun.withStagingComplete(false);
				return;
			}
			if (!ContainerUtils.isInputQueueActive()
				&& !ContainerUtils.isAutoMovePending()
				&& !NearbyContainerDryRun.isActiveSessionRunning()) {
				// Recipe placement only sees the inventory: a needed
				// ingredient stuck on the cursor (e.g. the last bow) makes
				// the step fail as "missing". Stow it first.
				if (tryStowCarriedStack(client)) {
					return;
				}
				if (tidyIntermediatesOutOfHotbar(client)) {
					return;
				}
				scheduleCurrentStep();
			}
			return;
		}

		int updatedWaitTicks = activeRun.waitTicks() + 1;
		activeRun = activeRun.withWaiting(true, updatedWaitTicks);
		if (updatedWaitTicks > STEP_TIMEOUT_TICKS
			&& !ContainerUtils.isInputQueueActive()
			&& !ContainerUtils.isAutoMovePending()
			&& !NearbyContainerDryRun.isActiveSessionRunning()) {
			failCurrentStep();
		}
	}

	private static void tickBatchSettlement(Minecraft client) {
		if (activeRun == null || client.player == null || client.player.containerMenu == null) {
			activeRun = null;
			return;
		}
		int observedCopies = activeRun.observedProducedRecipeCopies();
		if (observedCopies >= activeRun.scheduledBatchCopies()) {
			ReachCraftingMod.diag(
				"[chain_execute] batch_settled reason=observed_target index={} observed_copies={} scheduled_copies={}",
				activeRun.currentStepIndex(),
				observedCopies,
				activeRun.scheduledBatchCopies()
			);
			completeSettledBatch();
			return;
		}
		if (ContainerUtils.isAutoMovePending()) {
			activeRun = activeRun.withSettlingBatchProgress(observedCopies, 0);
			return;
		}

		Slot resultSlot = client.player.containerMenu.getSlot(0);
		if (!ContainerUtils.isAutoMovePending()
			&& resultSlot.hasItem()
			&& ItemStack.isSameItemSameComponents(resultSlot.getItem(), activeRun.currentStep().displayStack())) {
			ReachCraftingMod.diag(
				"[chain_execute] batch_settle_auto_move index={} observed_copies={} scheduled_copies={} result={}",
				activeRun.currentStepIndex(),
				observedCopies,
				activeRun.scheduledBatchCopies(),
				ContainerUtils.formatStack(resultSlot.getItem())
			);
			ContainerUtils.scheduleAutoMove(activeRun.currentStep().displayStack());
			activeRun = activeRun.withSettlingBatchProgress(observedCopies, 0);
			return;
		}

		int quietTicks = observedCopies > activeRun.settleObservedCopies()
			? 0
			: activeRun.settleQuietTicks() + 1;
		activeRun = activeRun.withSettlingBatchProgress(observedCopies, quietTicks);
		// A grid that still holds the step's staged ingredients means the
		// server has crafts left to deliver; on a laggy server the result
		// arrives later than the short quiet window and the batch used to
		// settle at one observed copy, then fail its second half as
		// "missing". Wait much longer while the grid is loaded; the short
		// window still applies once it is empty.
		boolean gridStillLoaded = !ContainerUtils.isGridEmpty(client.player.containerMenu);
		int quietLimit = gridStillLoaded ? BATCH_SETTLE_QUIET_TICKS_GRID_LOADED : BATCH_SETTLE_QUIET_TICKS;
		if (quietTicks >= quietLimit) {
			ReachCraftingMod.diag(
				"[chain_execute] batch_settled reason=quiet index={} observed_copies={} scheduled_copies={} quiet_ticks={}",
				activeRun.currentStepIndex(),
				observedCopies,
				activeRun.scheduledBatchCopies(),
				quietTicks
			);
			completeSettledBatch();
		}
	}

	private static void completeSettledBatch() {
		if (activeRun == null) {
			return;
		}
		advancePastCompletedBatch();
	}

	/**
	 * Step past the batch just finished, and announce the run when that was
	 * the last one.
	 *
	 * <p>A plain chain had no success signal at all -- only failure and abort
	 * spoke -- so anything driving one had nothing to wait for, and the two
	 * call sites had drifted into identical copies of this logic.</p>
	 */
	private static void advancePastCompletedBatch() {
		if (activeRun == null) {
			return;
		}
		ChainCraftPlan plan = activeRun.plan();
		activeRun = activeRun.withCompletedBatch();
		if (activeRun == null || activeRun.currentStepIndex() >= plan.steps().size()) {
			activeRun = null;
			ReachCraftingMod.diag(
				"[chain_execute] run_complete output={} copies={} steps={}",
				ContainerUtils.formatStack(plan.finalOutput()),
				plan.finalRecipeCopies(),
				plan.steps().size()
			);
			if (!BulkChainCraftController.isActive()) {
				MoreResourcesFollowUp.onChainRunComplete(plan);
			}
			return;
		}
		activeRun = activeRun.withWaiting(false, 0);
	}

	private static void tickPendingWarmupRetry(Minecraft client) {
		if (pendingWarmupRetry == null
			|| activeRun != null
			|| client.player == null
			|| NearbyContainerDryRun.isActiveSessionRunning()
			|| ContainerUtils.isInputQueueActive()
			|| ContainerUtils.isAutoMovePending()) {
			return;
		}
		if (!(client.gui.screen() instanceof CraftingScreen) && !(client.gui.screen() instanceof InventoryScreen)) {
			return;
		}

		PendingWarmupRetry retry = pendingWarmupRetry;
		pendingWarmupRetry = null;
		if (BulkAutoCraftController.isActive()) {
			ReachCraftingMod.diag(
				"[chain_retry] skip_after_warmup reason=flat_bulk_session_active recipe={} output={}",
				retry.action().recipeId(),
				ContainerUtils.formatStack(retry.expectedOutput())
			);
			return;
		}
		int currentOutputCount = countAccessibleOutput(client, retry.expectedOutput());
		if (currentOutputCount > retry.baselineOutputCount()) {
			ReachCraftingMod.diag(
				"[chain_retry] skip_after_warmup reason=output_already_created recipe={} output={} baseline_count={} current_count={}",
				retry.action().recipeId(),
				ContainerUtils.formatStack(retry.expectedOutput()),
				retry.baselineOutputCount(),
				currentOutputCount
			);
			return;
		}
		ReachCraftingMod.diag(
			"[chain_retry] replay_after_nearby_warmup recipe={} clicks={} output={}",
			retry.action().recipeId(),
			retry.remainingClicks(),
			ContainerUtils.formatStack(retry.expectedOutput())
		);
		AutoCraftController.armHoldSessionForCurrentRequest(true);
		RecipeBookClickCapture.scheduleReplay(
			retry.action(),
			retry.remainingClicks(),
			retry.allowNearby(),
			retry.craftAll(),
			retry.refillableBulkMaxMode(),
			true
		);
	}

	private static boolean tryStowCarriedStack(Minecraft client) {
		if (client.player == null || client.gameMode == null || client.player.containerMenu == null) {
			return false;
		}
		ItemStack carried = client.player.containerMenu.getCarried();
		if (carried.isEmpty()) {
			return false;
		}
		String itemId = BuiltInRegistries.ITEM.getKey(carried.getItem()).toString();
		Slot destination = MenuTransferHelper.findPlayerDestinationSlot(client.player, client.player.containerMenu, itemId);
		if (destination == null) {
			return false;
		}
		ReachCraftingMod.diag(
			"[chain_execute] stow_carried item={} count={} dest_slot={}",
			itemId,
			carried.getCount(),
			destination.index
		);
		client.gameMode.handleContainerInput(client.player.containerMenu.containerId, destination.index, 0, ContainerInput.PICKUP, client.player);
		return true;
	}

	/**
	 * Before the final step, moves intermediate leftovers (spare planks,
	 * sticks) out of hotbar slots that were empty when the run began, so the
	 * final output gets the player's first free hotbar slot. Vanilla
	 * shift-click fills the hotbar before the main inventory, so every
	 * harvest path lands intermediates there. Each stack merges into
	 * main-inventory stacks of the same item first, then the first empty
	 * main slot; one with nowhere to go stays put. Moves one stack per tick
	 * and returns true while it still has work.
	 */
	private static boolean tidyIntermediatesOutOfHotbar(Minecraft client) {
		if (hotbarTidied || hotbarEmptyAtRunStart == null || activeRun == null
			|| !isRunningFinalStep() || activeRun.plan().steps().size() < 2) {
			return false;
		}
		if (client.player == null || client.gameMode == null || client.player.containerMenu == null) {
			return false;
		}
		net.minecraft.world.inventory.AbstractContainerMenu menu = client.player.containerMenu;
		if (!menu.getCarried().isEmpty()) {
			return false;
		}
		ItemStack finalOutput = activeRun.plan().finalOutput();
		for (int h = 0; h < 9; h++) {
			if (!hotbarEmptyAtRunStart[h]) {
				continue;
			}
			Slot source = findInventoryMenuSlot(menu, h);
			if (source == null || !source.hasItem() || source.getItem().is(finalOutput.getItem())) {
				continue;
			}
			java.util.List<Slot> targets = mainInventoryTargets(menu, source.getItem());
			if (targets.isEmpty()) {
				continue;
			}
			if (!GridTopUp.clickBudgetAllowsQuietly(targets.size() + 2)) {
				return true;
			}
			ReachCraftingMod.diag(
				"[chain_execute] hotbar_tidy slot={} stack={} targets={}",
				h,
				ContainerUtils.formatStack(source.getItem()),
				targets.size()
			);
			tidyClick(client, menu, source);
			for (Slot target : targets) {
				tidyClick(client, menu, target);
				if (menu.getCarried().isEmpty()) {
					break;
				}
			}
			if (!menu.getCarried().isEmpty()) {
				tidyClick(client, menu, source);
			}
			return true;
		}
		hotbarTidied = true;
		return false;
	}

	private static void tidyClick(Minecraft client, net.minecraft.world.inventory.AbstractContainerMenu menu, Slot slot) {
		client.gameMode.handleContainerInput(menu.containerId, slot.index, 0, ContainerInput.PICKUP, client.player);
		GridTopUp.recordClick();
	}

	private static Slot findInventoryMenuSlot(net.minecraft.world.inventory.AbstractContainerMenu menu, int inventoryIndex) {
		for (Slot slot : menu.slots) {
			if (slot.container instanceof Inventory && slot.getContainerSlot() == inventoryIndex) {
				return slot;
			}
		}
		return null;
	}

	/**
	 * Main-inventory slots (9-35) that can take the stack: partial stacks of
	 * the same item first, then the first empty slot if those fall short.
	 * Empty when the main inventory has no room for any of it.
	 */
	private static java.util.List<Slot> mainInventoryTargets(net.minecraft.world.inventory.AbstractContainerMenu menu, ItemStack stack) {
		java.util.List<Slot> targets = new java.util.ArrayList<>();
		int room = 0;
		for (int i = 9; i < 36 && room < stack.getCount(); i++) {
			Slot slot = findInventoryMenuSlot(menu, i);
			if (slot == null || !slot.hasItem() || !ItemStack.isSameItemSameComponents(slot.getItem(), stack)) {
				continue;
			}
			int free = Math.min(slot.getMaxStackSize(), stack.getMaxStackSize()) - slot.getItem().getCount();
			if (free > 0) {
				targets.add(slot);
				room += free;
			}
		}
		if (room < stack.getCount()) {
			for (int i = 9; i < 36; i++) {
				Slot slot = findInventoryMenuSlot(menu, i);
				if (slot != null && !slot.hasItem()) {
					targets.add(slot);
					break;
				}
			}
		}
		return targets;
	}

	private static boolean shouldAttemptPreStage(Minecraft client, ChainCraftPlan plan) {
		if (client == null || client.player == null || plan == null) {
			return false;
		}
		return plan.steps().stream().anyMatch(ChainCraftPlan.Step::allowNearby)
			&& ReachCraftingConfig.get().enableNearbyContainerUsage();
	}

	private static void scheduleCurrentStep() {
		Minecraft client = Minecraft.getInstance();
		if (activeRun == null || client.player == null || client.gui.screen() == null) {
			activeRun = null;
			return;
		}
		ChainCraftPlan.Step step = activeRun.currentStep();
		int batchCopies = activeRun.nextBatchCopies();
		int baselineOutputCount = countAccessibleOutput(client, step.displayStack());
		RecipeBookClickCapture.HeldRecipeAction action = resolveExecutableAction(client, step);
		if (action == null) {
			ReachCraftingMod.diag(
				"[chain_execute] step_unavailable recipe={} output={} ingredients={} known_recipes={}",
				step.recipeId(),
				ContainerUtils.formatStack(step.displayStack()),
				step.ingredientSummary().compactSummary(),
				((ClientRecipeBookAccessor) client.player.getRecipeBook()).getKnown().size()
			);
			failCurrentStep();
			return;
		}
		ReachCraftingMod.diag(
			"[chain_execute] schedule_step index={} recipe={} output={} batch_copies={} remaining_copies={} final_step={}",
			activeRun.currentStepIndex(),
			step.recipeId(),
			ContainerUtils.formatStack(step.displayStack()),
			batchCopies,
			activeRun.remainingStepCopies(),
			step.finalStep()
		);
		AutoCraftController.armHoldSessionForCurrentRequest(true);
		activeFinalStepRecipeId = step.finalStep() ? action.recipeId() : null;
		RecipeBookClickCapture.scheduleReplay(
			action,
			batchCopies,
			step.allowNearby(),
			false,
			false
		);
		activeRun = activeRun.withScheduledBatch(batchCopies, baselineOutputCount);
	}

	private static RecipeBookClickCapture.HeldRecipeAction resolveExecutableAction(Minecraft client, ChainCraftPlan.Step step) {
		if (client.level == null || client.player == null) {
			return null;
		}
		Map<RecipeDisplayId, RecipeDisplayEntry> knownRecipes = ((ClientRecipeBookAccessor) client.player.getRecipeBook()).getKnown();
		RecipeDisplayEntry directEntry = knownRecipes.get(step.recipeId());
		if (directEntry != null && matchesStep(client, step, directEntry)) {
			RecipeCollection directCollection = resolveCollection(client, step.recipeId());
			if (directCollection != null) {
				return new RecipeBookClickCapture.HeldRecipeAction(
					step.recipeId(),
					directCollection,
					step.displayStack().copy(),
					InputConstants.MOUSE_BUTTON_LEFT,
					true
				);
			}
		}

		for (Map.Entry<RecipeDisplayId, RecipeDisplayEntry> entry : knownRecipes.entrySet()) {
			if (!matchesStep(client, step, entry.getValue())) {
				continue;
			}
			RecipeCollection collection = resolveCollection(client, entry.getKey());
			if (collection == null) {
				continue;
			}
			ReachCraftingMod.diag(
				"[chain_execute] resolved_dynamic planned_recipe={} executable_recipe={} output={}",
				step.recipeId(),
				entry.getKey(),
				ContainerUtils.formatStack(step.displayStack())
			);
			return new RecipeBookClickCapture.HeldRecipeAction(
				entry.getKey(),
				collection,
				step.displayStack().copy(),
				InputConstants.MOUSE_BUTTON_LEFT,
				true
			);
		}
		return null;
	}

	private static boolean matchesStep(Minecraft client, ChainCraftPlan.Step step, RecipeDisplayEntry entry) {
		ContextMap context = SlotDisplayContext.fromLevel(client.level);
		ItemStack output = RecipeVariantResolver.resolveDisplayStack(entry.display(), context);
		if (output.isEmpty()) {
			return false;
		}
		String outputId = BuiltInRegistries.ITEM.getKey(output.getItem()).toString();
		String stepOutputId = BuiltInRegistries.ITEM.getKey(step.displayStack().getItem()).toString();
		if (!outputId.equals(stepOutputId) || output.getCount() != step.displayStack().getCount()) {
			return false;
		}
		RecipeIngredientSummary summary = RecipeIngredientSummary.fromDisplay(entry.display(), context);
		return summary.compactSummary().equals(step.ingredientSummary().compactSummary());
	}

	private static RecipeCollection resolveCollection(Minecraft client, RecipeDisplayId recipeId) {
		for (RecipeCollection collection : client.player.getRecipeBook().getCollections()) {
			if (collection.getRecipes().stream().anyMatch(entry -> entry.id().equals(recipeId))) {
				return collection;
			}
		}
		return null;
	}

	private static void failCurrentStep() {
		if (activeRun == null) {
			return;
		}
		String itemName = activeRun.currentStep().displayStack().getHoverName().getString();
		// During a bulk chain session a failed step is an internal retry
		// event: the outer loop accounts real progress and replans, and its
		// summary is the user-facing outcome. Chatting "stopped" here reads
		// as a false alarm right before "complete".
		if (BulkChainCraftController.isActive()) {
			ReachCraftingMod.diag("[chain_execute] step_failed_during_bulk_chain item={}", itemName);
		} else {
			ReachCraftingModClient.sendChat(Component.translatable("message.reachcrafting.chain_crafting.failed", itemName).getString());
		}
		activeRun = null;
	}

	static int countAccessibleOutput(Minecraft client, ItemStack expectedOutput) {
		if (client == null || client.player == null || expectedOutput == null || expectedOutput.isEmpty()) {
			return 0;
		}
		int count = 0;
		for (Slot slot : client.player.containerMenu.slots) {
			if (!(slot.container instanceof Inventory) || !slot.hasItem()) {
				continue;
			}
			if (ItemStack.isSameItemSameComponents(slot.getItem(), expectedOutput)) {
				count += slot.getItem().getCount();
			}
		}
		ItemStack offhand = client.player.getOffhandItem();
		if (!offhand.isEmpty() && ItemStack.isSameItemSameComponents(offhand, expectedOutput)) {
			count += offhand.getCount();
		}
		// A full inventory can leave a produced item on the cursor; it is
		// still produced, and missing it makes settlement re-craft a copy
		// whose ingredients were already consumed.
		ItemStack carried = client.player.containerMenu.getCarried();
		if (!carried.isEmpty() && ItemStack.isSameItemSameComponents(carried, expectedOutput)) {
			count += carried.getCount();
		}
		return count;
	}

	private record ChainCraftRun(
		ChainCraftPlan plan,
		int currentStepIndex,
		boolean waitingForStep,
		boolean waitingForStaging,
		boolean stagingAttempted,
		boolean preStagedNearbyResources,
		int waitTicks,
		int remainingStepCopies,
		int scheduledBatchCopies,
		int baselineOutputCount,
		boolean settlingBatch,
		int settleObservedCopies,
		int settleQuietTicks,
		int batchEjectedItems
	) {
		private static ChainCraftRun start(ChainCraftPlan plan) {
			return new ChainCraftRun(plan, 0, false, false, false, false, 0, plan.steps().getFirst().recipeCopies(), 0, 0, false, 0, 0, 0);
		}

		ChainCraftPlan.Step currentStep() {
			return plan.steps().get(currentStepIndex);
		}

		int nextBatchCopies() {
			return Math.min(Math.max(remainingStepCopies, 1), maxBatchCopies(currentStep()));
		}

		ChainCraftRun withScheduledBatch(int batchCopies, int outputCountBeforeBatch) {
			return new ChainCraftRun(plan, currentStepIndex, true, false, stagingAttempted, preStagedNearbyResources, 0, remainingStepCopies, Math.max(batchCopies, 1), outputCountBeforeBatch, false, 0, 0, 0);
		}

		ChainCraftRun withWaitingForStaging() {
			return new ChainCraftRun(plan, currentStepIndex, false, true, true, false, 0, remainingStepCopies, scheduledBatchCopies, baselineOutputCount, false, 0, 0, 0);
		}

		ChainCraftRun withStagingComplete(boolean preStaged) {
			return new ChainCraftRun(plan, currentStepIndex, false, false, true, preStaged, 0, remainingStepCopies, scheduledBatchCopies, baselineOutputCount, false, 0, 0, 0);
		}

		ChainCraftRun withBatchEjectedItems(int updatedBatchEjectedItems) {
			return new ChainCraftRun(plan, currentStepIndex, waitingForStep, waitingForStaging, stagingAttempted, preStagedNearbyResources, waitTicks, remainingStepCopies, scheduledBatchCopies, baselineOutputCount, settlingBatch, settleObservedCopies, settleQuietTicks, updatedBatchEjectedItems);
		}

		boolean needsBatchSettlement() {
			return scheduledBatchCopies > 1 && observedProducedRecipeCopies() < scheduledBatchCopies;
		}

		ChainCraftRun withSettlingBatch() {
			int observedCopies = observedProducedRecipeCopies();
			ReachCraftingMod.diag(
				"[chain_execute] batch_settling index={} scheduled_copies={} observed_copies={} remaining_before={}",
				currentStepIndex,
				scheduledBatchCopies,
				observedCopies,
				remainingStepCopies
			);
			return new ChainCraftRun(plan, currentStepIndex, true, false, stagingAttempted, preStagedNearbyResources, 0, remainingStepCopies, scheduledBatchCopies, baselineOutputCount, true, observedCopies, 0, batchEjectedItems);
		}

		ChainCraftRun withSettlingBatchProgress(int observedCopies, int quietTicks) {
			return new ChainCraftRun(plan, currentStepIndex, true, false, stagingAttempted, preStagedNearbyResources, waitTicks + 1, remainingStepCopies, scheduledBatchCopies, baselineOutputCount, true, observedCopies, quietTicks, batchEjectedItems);
		}

		ChainCraftRun withCompletedBatch() {
			int producedCopies = observedProducedRecipeCopies();
			int completedCopies = Math.max(1, Math.min(Math.max(scheduledBatchCopies, 1), producedCopies));
			// Copies observed BEYOND the scheduled batch are real output of
			// this step (an arrival can slide across a batch boundary, and
			// craft-all overshoot lands here too). Discarding the surplus
			// made the step's LAST batch schedule one more copy than the
			// materials could produce; its result wait then timed out and
			// fed a phantom drop into the place budget's AIMD — once per
			// iteration, compounding across runs until the budget pinned at
			// its floor (field: "first run much faster than subsequent").
			int remaining = remainingStepCopies - Math.max(completedCopies, producedCopies);
			ReachCraftingMod.diag(
				"[chain_execute] batch_finished index={} scheduled_copies={} observed_copies={} completed_copies={} remaining_before={}",
				currentStepIndex,
				scheduledBatchCopies,
				producedCopies,
				completedCopies,
				remainingStepCopies
			);
			if (remaining > 0) {
				ReachCraftingMod.diag(
					"[chain_execute] step_batch_complete index={} remaining_copies={}",
					currentStepIndex,
					remaining
				);
				return new ChainCraftRun(plan, currentStepIndex, false, false, stagingAttempted, preStagedNearbyResources, 0, remaining, 0, 0, false, 0, 0, 0);
			}
			int nextIndex = currentStepIndex + 1;
			if (nextIndex >= plan.steps().size()) {
				ReachCraftingConfig.get().noteRecentRecipe(currentStep().recipeId());
				ReachCraftingMod.diag("[chain_execute] complete steps={}", plan.steps().size());
				return null;
			}
			ReachCraftingMod.diag(
				"[chain_execute] step_complete index={} next_index={}",
				currentStepIndex,
				nextIndex
			);
			return new ChainCraftRun(plan, nextIndex, false, false, stagingAttempted, preStagedNearbyResources, 0, plan.steps().get(nextIndex).recipeCopies(), 0, 0, false, 0, 0, 0);
		}

		ChainCraftRun withWaiting(boolean updatedWaitingForStep, int updatedWaitTicks) {
			return new ChainCraftRun(plan, currentStepIndex, updatedWaitingForStep, waitingForStaging, stagingAttempted, preStagedNearbyResources, updatedWaitTicks, remainingStepCopies, scheduledBatchCopies, baselineOutputCount, settlingBatch, settleObservedCopies, settleQuietTicks, batchEjectedItems);
		}

		private static int maxBatchCopies(ChainCraftPlan.Step step) {
			return 64;
		}

		private int observedProducedRecipeCopies() {
			int currentCount = countAccessibleOutput(Minecraft.getInstance(), currentStep().displayStack());
			int producedItems = Math.max(0, currentCount - baselineOutputCount) + batchEjectedItems;
			int outputPerCraft = Math.max(currentStep().displayStack().getCount(), 1);
			return producedItems / outputPerCraft;
		}
	}

	private record PendingWarmupRetry(
		RecipeBookClickCapture.HeldRecipeAction action,
		int remainingClicks,
		boolean allowNearby,
		boolean craftAll,
		boolean refillableBulkMaxMode,
		ItemStack expectedOutput,
		int baselineOutputCount
	) {
	}
}
