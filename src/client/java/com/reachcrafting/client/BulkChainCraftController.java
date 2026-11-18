package com.reachcrafting.client;

import com.reachcrafting.ReachCraftingMod;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.item.ItemStack;

/**
 * Outer loop for bulk chain crafting. Each iteration re-plans a fresh chain
 * batch from live inventory + nearby counts and hands it to
 * ChainCraftController, so leftovers and byproducts from earlier batches are
 * consumed before new intermediates are crafted. The loop ends when the
 * requested total is reached, materials run out, or progress stalls.
 */
public final class BulkChainCraftController {
	// Ceiling for per-iteration copies; the inventory-fit bisect in
	// startNextIteration finds the real batch size below it. Keeping this
	// near the fit limit matters for throughput: each iteration pays a full
	// replan + withdrawal round, so a low ceiling (previously 64) made big
	// runs withdraw a trickle of materials per round no matter how much
	// inventory space was free.
	private static final int MAX_BATCH_FINAL_COPIES = 512;
	// A stalled iteration on a server is usually a place-packet budget hit,
	// which needs several seconds of backoff to clear (see PlaceRecipeBudget)
	// — so allow more consecutive stalls than the old 1-tick retry did.
	private static final int MAX_CONSECUTIVE_STALLED_ITERATIONS = 4;
	private static BulkChainSession activeSession;
	private static int settleDelayTicks;

	private BulkChainCraftController() {
	}

	public static void init() {
		ClientTickEvents.END_CLIENT_TICK.register(BulkChainCraftController::tick);
	}

	/**
	 * The click a bulk chain session came from, kept so the session can move
	 * on to another variant of the same family when the current one runs out
	 * (Output Variant Switching). Null when switching is not allowed for it.
	 */
	public record VariantFamily(
		net.minecraft.world.item.crafting.display.RecipeDisplayId clickedRecipeId,
		net.minecraft.client.gui.screens.recipebook.RecipeCollection collection,
		ItemStack clickedDisplayStack
	) {
	}

	static void start(RecipeVariantResolver.Selection selection, boolean allowNearby, int requestedTotalCopies) {
		start(selection, allowNearby, requestedTotalCopies, null);
	}

	static void start(RecipeVariantResolver.Selection selection, boolean allowNearby, int requestedTotalCopies, VariantFamily family) {
		if (selection == null || selection.displayStack().isEmpty() || requestedTotalCopies <= 0) {
			return;
		}
		activeSession = BulkChainSession.start(selection, allowNearby, requestedTotalCopies, family);
		settleDelayTicks = 0;
		BulkDespawnWarning.noteSessionStart();
		// The user just confirmed a bulk session; if a stray hold-state wipe
		// (popup screen swap, alt-release race) dropped the latch in the
		// meantime, re-assert it rather than dying on the first tick. A real
		// mid-session toggle-off still aborts via the tick check.
		if (!AutoCraftController.isBulkModeEnabled()) {
			ReachCraftingMod.diag("[bulk_chain] re_latching_bulk_mode_for_confirmed_session");
			AutoCraftController.setEnabledMode(ReachCraftingConfig.AutoCraftMode.BULK);
		}
		ReachCraftingMod.diag(
			"[bulk_chain] session_start recipe={} output={} requested_copies={} allow_nearby={}",
			selection.recipeId(),
			ContainerUtils.formatStack(selection.displayStack()),
			requestedTotalCopies,
			allowNearby
		);
	}

	public static boolean isActive() {
		return activeSession != null;
	}

	static void addEjectedOutput(ItemStack ejectedStack, int count) {
		if (activeSession == null || !activeSession.chainRunning() || count <= 0) {
			return;
		}
		// Only the final output counts toward session progress; ejected
		// intermediates are replanned from live counts on the next iteration.
		if (ejectedStack == null
			|| !ItemStack.isSameItemSameComponents(ejectedStack, activeSession.selection().displayStack())) {
			return;
		}
		activeSession = activeSession.withEjected(activeSession.iterationEjectedOutputCount() + count);
		ReachCraftingMod.LOGGER.debug(
			"[bulk_chain] ejected_output_noted count={} iteration_total={}",
			count,
			activeSession.iterationEjectedOutputCount()
		);
	}

	/**
	 * Flat bulk parity for the final chain step: while more iterations
	 * remain, finished output is thrown as it crafts so its slots stay free
	 * for staging; the last iteration keeps its output like FINAL_BATCH_KEEP.
	 */
	static boolean shouldDirectEjectCurrentResult() {
		if (activeSession == null
			|| !activeSession.chainRunning()
			|| !activeSession.allowNearby()
			|| !ChainCraftController.isRunningFinalStep()
			|| !ReachCraftingConfig.get().ejectItemsWhenFull()) {
			return false;
		}
		return activeSession.completedCopies() + activeSession.plannedIterationCopies() < activeSession.requestedTotalCopies();
	}

	static void stop(boolean aborted, String reason) {
		// Never leave an orphaned chain run replaying without an owning session.
		if (ChainCraftController.isActive()) {
			ChainCraftController.abort(false);
		}
		if (activeSession != null) {
			ReachCraftingMod.diag(
				"[bulk_chain] session_stop aborted={} reason={} completed={}/{} output={}",
				aborted,
				reason,
				activeSession.completedCopies(),
				activeSession.requestedTotalCopies(),
				ContainerUtils.formatStack(activeSession.selection().displayStack())
			);
			if ("abort_all_sessions".equals(reason) || "window_focus_lost".equals(reason)) {
				// Make user-initiated stops unmistakable in postmortems: this
				// reason means the screen was closed / focus dropped, i.e. a
				// deliberate interrupt — NOT a mod failure.
				ReachCraftingMod.diag(
					"[bulk_chain] session_stop was USER-INITIATED (screen closed or focus lost), not a crafting failure");
			}
			if (activeSession.completedCopies() > 0) {
				ReachCraftingConfig.get().noteRecentRecipe(activeSession.selection().recipeId());
			}
			MoreResourcesFollowUp.onBulkChainStop(aborted, activeSession.selection(), activeSession.completedCopies());
			String status = aborted ? "terminated" : "complete";
			String itemName = activeSession.selection().displayStack().getHoverName().getString();
			int outputPerCraft = Math.max(activeSession.selection().displayStack().getCount(), 1);
			int craftedItems = activeSession.completedCopies() * outputPerCraft;
			String crafted = activeSession.completedByItem().size() > 1
				? describeCompletedByItem(activeSession.completedByItem())
				: ContainerUtils.formatStackBreakdown(craftedItems) + " " + itemName;
			ReachCraftingModClient.sendBulkSummaryChat(
				"Bulk chain craft " + status + ": Crafted " + crafted
					+ BulkDespawnWarning.elapsedSummarySuffix()
			);
		}
		Minecraft client = Minecraft.getInstance();
		// clear() first: teardown skips itself while a chain session is
		// active (flat sub-sessions ending mid-chain must not reset the
		// latch), so our own flag must drop before we call it.
		clear();
		AutoCraftController.finishBulkSessionTeardown();
		// Return accumulated leftover pulled materials to their chests when
		// the player is still present at the screen. Skipped for the screen
		// close path (its own flush runs right after abortAllSessions and
		// would double-start the return) and for focus loss (the pause
		// screen would immediately abort the return session anyway).
		boolean returnLeftovers = !"abort_all_sessions".equals(reason) && !"window_focus_lost".equals(reason);
		if (returnLeftovers
			&& client.player != null
			&& (client.gui.screen() instanceof CraftingScreen || client.gui.screen() instanceof InventoryScreen)) {
			// The player is still at the table: bring it back after the return.
			ContainerUtils.flushCraftingGrid(client, true, false, true);
		}
	}

	static void clear() {
		activeSession = null;
		settleDelayTicks = 0;
		BulkDespawnWarning.clear();
	}

	private static void tick(Minecraft client) {
		if (activeSession == null) {
			return;
		}
		if (client.player == null) {
			clear();
			return;
		}
		BulkDespawnWarning.tick();
		if (!client.isWindowActive() && !ReproHarness.suppressFocusGuard()) {
			stop(true, "window_focus_lost");
			return;
		}
		if (!AutoCraftController.isBulkModeEnabled()) {
			ReachCraftingMod.diag("[bulk_chain] bulk_mode_disabled_detail {}", AutoCraftController.describeHoldState());
			stop(true, "bulk_mode_disabled");
			return;
		}
		if (ChainCraftController.isActive()
			|| ContainerUtils.isInputQueueActive()
			|| ContainerUtils.isAutoMovePending()
			|| NearbyContainerDryRun.isActiveSessionRunning()
			|| InventoryGridRestoreTracker.isRestoring()) {
			return;
		}
		if (activeSession.chainRunning()) {
			accountFinishedIteration(client);
			return;
		}
		if (settleDelayTicks > 0) {
			settleDelayTicks--;
			return;
		}
		Screen screen = client.gui.screen();
		if (!(screen instanceof CraftingScreen) && !(screen instanceof InventoryScreen)) {
			stop(true, "context_lost");
			return;
		}
		startNextIteration(client);
	}

	private static void accountFinishedIteration(Minecraft client) {
		BulkChainSession session = activeSession;
		int outputPerCraft = Math.max(session.selection().displayStack().getCount(), 1);
		// Bulk's counter also covers the result slot and cursor, so output
		// stranded there by a full inventory still registers as progress.
		int currentOutputCount = BulkAutoCraftController.countAccessibleOutput(client, session.selection().displayStack());
		int inventoryIncrease = Math.max(0, currentOutputCount - session.iterationBaselineOutputCount());
		int gainedOutputCount = inventoryIncrease + session.iterationEjectedOutputCount();
		int craftedCopies = gainedOutputCount / outputPerCraft;
		ReachCraftingMod.diag(
			"[bulk_chain] iteration_finished crafted_copies={} inventory_increase={} ejected={} completed_before={}/{}",
			craftedCopies,
			inventoryIncrease,
			session.iterationEjectedOutputCount(),
			session.completedCopies(),
			session.requestedTotalCopies()
		);

		if (craftedCopies <= 0) {
			int stalled = session.stalledIterations() + 1;
			if (stalled > MAX_CONSECUTIVE_STALLED_ITERATIONS) {
				stop(true, "no_progress_detected");
				return;
			}
			// Retry with a smaller batch after a backoff: on a server a stall
			// usually means the place-packet budget was exhausted and needs
			// seconds to refill; in singleplayer it's an inventory-fit issue
			// and the backoff collapses to a single tick.
			activeSession = session.withIterationAccounted(0, stalled, Math.max(1, session.batchCap() / 2));
			settleDelayTicks = PlaceRecipeBudget.stallBackoffTicks(client);
			ReachCraftingMod.diag(
				"[bulk_chain] stall_backoff stalled={}/{} settle_delay_ticks={}",
				stalled, MAX_CONSECUTIVE_STALLED_ITERATIONS, settleDelayTicks);
			return;
		}

		// Start the next size search near what just fit (doubled so batches
		// can grow as slots free up) instead of re-walking down from the max
		// every iteration — on a cramped inventory that ladder alone cost
		// six planner passes per batch.
		int nextCap = Math.min(MAX_BATCH_FINAL_COPIES, Math.max(4, session.plannedIterationCopies() * 2));
		session.completedByItem().merge(
			net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(session.selection().displayStack().getItem()).toString(),
			craftedCopies * outputPerCraft,
			Integer::sum
		);
		activeSession = session.withIterationAccounted(craftedCopies, 0, nextCap);
		if (activeSession.completedCopies() >= activeSession.requestedTotalCopies()) {
			stop(false, "requested_copies_completed");
			return;
		}
		settleDelayTicks = 1;
	}

	private static String describeCompletedByItem(Map<String, Integer> byItem) {
		StringBuilder text = new StringBuilder();
		for (Map.Entry<String, Integer> entry : byItem.entrySet()) {
			if (!text.isEmpty()) {
				text.append(", ");
			}
			text.append(ContainerUtils.formatStackBreakdown(entry.getValue())).append(' ').append(ContainerUtils.getItemName(entry.getKey()));
		}
		return text.toString();
	}

	/**
	 * The current variant cannot be planned any more. With a family on the
	 * session, find another variant that still has a chain plan against the
	 * same live counts, make it the session's selection, and go again.
	 */
	private static boolean trySwitchVariant(Minecraft client, Map<String, Integer> availableCounts, int batchTarget) {
		BulkChainSession session = activeSession;
		if (session == null || session.family() == null || client.player == null) {
			return false;
		}
		VariantFamily family = session.family();
		java.util.Set<net.minecraft.world.item.crafting.display.RecipeDisplayId> drained = new java.util.HashSet<>(session.drainedRecipeIds());
		drained.add(session.selection().recipeId());
		java.util.List<RecipeVariantResolver.Selection> candidates = RecipeVariantResolver.collectionCandidates(
			client,
			client.player,
			family.clickedRecipeId(),
			family.collection(),
			family.clickedDisplayStack().copy(),
			AvailableItemSnapshot.capture(client.player, client.gui.screen()),
			availableCounts,
			availableCounts,
			true,
			1
		);
		// Same rule as the chain offer: a variant whose only material is
		// last-resort (stripped logs) is never switched to automatically.
		java.util.Set<String> lastResort = LastResortIngredients.activeCategories(ReachCraftingConfig.get());
		Map<net.minecraft.world.item.crafting.display.RecipeDisplayId, Integer> totalScores = ChainVariantRanking.scoreVariants(candidates, availableCounts);
		Map<net.minecraft.world.item.crafting.display.RecipeDisplayId, Integer> ordinaryScores = lastResort.isEmpty()
			? totalScores
			: ChainVariantRanking.scoreVariants(candidates, RecipeClickExecutor.withoutLastResort(availableCounts, lastResort));
		for (RecipeVariantResolver.Selection candidate : candidates) {
			if (candidate == null || drained.contains(candidate.recipeId())) {
				continue;
			}
			if (RecipeClickExecutor.onlyLastResortMaterial(candidate.recipeId(), totalScores, ordinaryScores, lastResort)) {
				ReachCraftingMod.diag("[bulk_chain] variant_switch skip_last_resort_only variant={}", ContainerUtils.formatStack(candidate.displayStack()));
				drained.add(candidate.recipeId());
				continue;
			}
			Optional<ChainCraftPlan> plan = ChainCraftPlanner.planMax(client, client.player, candidate, availableCounts, session.allowNearby(), batchTarget, true);
			if (plan.isEmpty() || plan.get().finalRecipeCopies() <= 0) {
				drained.add(candidate.recipeId());
				continue;
			}
			ReachCraftingMod.diag(
				"[bulk_chain] variant_switch from={} to={} plannable={} completed={}/{}",
				ContainerUtils.formatStack(session.selection().displayStack()),
				ContainerUtils.formatStack(candidate.displayStack()),
				plan.get().finalRecipeCopies(),
				session.completedCopies(),
				session.requestedTotalCopies()
			);
			ReachCraftingModClient.sendChat("Output variant switching: bulk chain crafting "
				+ candidate.displayStack().getHoverName().getString() + ".");
			activeSession = session.withSelection(candidate, drained);
			startNextIteration(client);
			return true;
		}
		ReachCraftingMod.diag("[bulk_chain] variant_switch none_left drained={}", drained.size());
		return false;
	}

	/** Why planIteration found no plan: MATERIALS may switch variant, INVENTORY stops the session. */
	enum IterationFailure {
		MATERIALS,
		INVENTORY
	}

	record IterationPlan(Optional<ChainCraftPlan> plan, IterationFailure failure, Map<String, Integer> availableCounts, int batchTarget) {
	}

	/**
	 * Plans one bulk-chain iteration without acting on it: material-limited
	 * plan, place-packet budget clamp, inventory-fit shrink. The session runs
	 * exactly this; GridPreview calls it to show the first iteration's final
	 * step before a queued bulk chain is released.
	 */
	static IterationPlan planIteration(
		Minecraft client,
		RecipeVariantResolver.Selection selection,
		boolean allowNearby,
		int batchTarget,
		int completedCopies,
		int requestedTotalCopies
	) {
		Map<String, Integer> availableCounts = collectAvailableCounts(client, allowNearby);
		Optional<ChainCraftPlan> plan = ChainCraftPlanner.planMax(
			client,
			client.player,
			selection,
			availableCounts,
			allowNearby,
			batchTarget,
			true
		);
		if (plan.isEmpty()) {
			return new IterationPlan(plan, IterationFailure.MATERIALS, availableCounts, batchTarget);
		}
		// Size the iteration to what the place-packet budget can afford so
		// progress stays continuous instead of exhausting the server's window
		// mid-iteration and stalling (no-op in singleplayer). Priced against
		// the PLAN's real packet cost: a T1 step (all-stackable, counted
		// extraction) spends ONE place per batch regardless of copies, so a
		// full-T1 chain like lectern costs ~steps packets per iteration and
		// must not be clamped as if every copy cost a placement — the old
		// per-copy pricing throttled post-T1 iterations to 1-2 copies each.
		double affordablePlaces = PlaceRecipeBudget.affordablePlaces(client);
		int planCost = planPlacePacketCost(plan.get());
		if (planCost > affordablePlaces) {
			int clamped = Math.max(1, (int) (batchTarget * affordablePlaces / planCost));
			if (clamped < batchTarget) {
				ReachCraftingMod.diag(
					"[bulk_chain] budget_clamp batch_target={} -> {} plan_cost={} affordable={}",
					batchTarget, clamped, planCost, String.format("%.1f", affordablePlaces));
				batchTarget = clamped;
				plan = ChainCraftPlanner.planMax(
					client,
					client.player,
					selection,
					availableCounts,
					allowNearby,
					batchTarget,
					true
				);
				if (plan.isEmpty()) {
					return new IterationPlan(plan, IterationFailure.MATERIALS, availableCounts, batchTarget);
				}
			}
		}

		// Size the batch so staged materials, in-flight intermediates, and
		// outputs all fit in the player inventory. This is what keeps a
		// non-stackable intermediate (64 bows = 64 slots) from clogging the
		// inventory. Bisect for the LARGEST fitting copy count — plain
		// halving overshoots downward and can waste a third of the usable
		// slots every iteration (observed: batches of 16 leaving a whole
		// row idle, and 2 where 3 would fit).
		if (!ChainInventoryFitEstimator.planFits(client, client.player, plan.get(), willEjectFinalOutputs(allowNearby, completedCopies, requestedTotalCopies, plan.get()))) {
			int failCopies = plan.get().finalRecipeCopies();
			ReachCraftingMod.diag("[bulk_chain] batch_shrink from_copies={} reason=inventory_fit", failCopies);
			Optional<ChainCraftPlan> best = Optional.empty();
			int lo = 0;
			int hi = failCopies;
			while (hi - lo > 1) {
				int mid = (lo + hi) / 2;
				Optional<ChainCraftPlan> candidate = ChainCraftPlanner.planMax(
					client,
					client.player,
					selection,
					availableCounts,
					allowNearby,
					mid,
					true
				);
				if (candidate.isEmpty()) {
					hi = mid;
					continue;
				}
				if (ChainInventoryFitEstimator.planFits(client, client.player, candidate.get(), willEjectFinalOutputs(allowNearby, completedCopies, requestedTotalCopies, candidate.get()))) {
					best = candidate;
					if (candidate.get().finalRecipeCopies() < mid) {
						// Materials cap below mid: this is already the max.
						break;
					}
					lo = candidate.get().finalRecipeCopies();
				} else {
					hi = Math.min(mid, candidate.get().finalRecipeCopies());
				}
			}
			plan = best;
		}
		if (plan.isEmpty()) {
			return new IterationPlan(plan, IterationFailure.INVENTORY, availableCounts, batchTarget);
		}
		return new IterationPlan(plan, null, availableCounts, batchTarget);
	}

	/** First iteration batch target for a session asked for requestedTotalCopies (BulkChainSession.start's batch cap). */
	static int firstIterationBatchTarget(int requestedTotalCopies) {
		return Math.min(Math.max(requestedTotalCopies, 1), MAX_BATCH_FINAL_COPIES);
	}

	private static void startNextIteration(Minecraft client) {
		BulkChainSession session = activeSession;
		int remaining = session.requestedTotalCopies() - session.completedCopies();
		int batchTarget = Math.min(Math.max(remaining, 1), session.batchCap());
		IterationPlan iteration = planIteration(
			client,
			session.selection(),
			session.allowNearby(),
			batchTarget,
			session.completedCopies(),
			session.requestedTotalCopies()
		);
		if (iteration.failure() == IterationFailure.MATERIALS) {
			if (trySwitchVariant(client, iteration.availableCounts(), iteration.batchTarget())) {
				return;
			}
			stop(false, "materials_exhausted");
			return;
		}
		if (iteration.failure() == IterationFailure.INVENTORY) {
			ReachCraftingModClient.sendChat("Bulk chain craft stopped: not enough inventory space to continue. Free up some slots and request again.");
			stop(true, "inventory_full");
			return;
		}
		Optional<ChainCraftPlan> plan = iteration.plan();
		int baselineOutputCount = BulkAutoCraftController.countAccessibleOutput(client, session.selection().displayStack());
		activeSession = session.withChainStarted(baselineOutputCount, plan.get().finalRecipeCopies());
		ReachCraftingMod.diag(
			"[bulk_chain] iteration_start batch_copies={} steps={} remaining={} batch_cap={}",
			plan.get().finalRecipeCopies(),
			plan.get().steps().size(),
			remaining,
			session.batchCap()
		);
		ChainCraftController.start(plan.get());
		if (!ChainCraftController.isActive()) {
			stop(true, "chain_start_failed");
		}
	}

	/**
	 * Rationed place packets a plan iteration will actually spend: one per
	 * T1-eligible step (single max place + counted extraction, copies come
	 * from ordinary clicks), one per copy for everything else (per-copy
	 * placement / rapid-eject restage).
	 */
	private static int planPlacePacketCost(ChainCraftPlan plan) {
		int cost = 0;
		for (ChainCraftPlan.Step step : plan.steps()) {
			cost += GridExtractor.isEligibleSummary(step.ingredientSummary())
				? 1
				: Math.max(step.recipeCopies(), 1);
		}
		return cost;
	}

	private static boolean willEjectFinalOutputs(boolean allowNearby, int completedCopies, int requestedTotalCopies, ChainCraftPlan plan) {
		return allowNearby
			&& ReachCraftingConfig.get().ejectItemsWhenFull()
			&& completedCopies + plan.finalRecipeCopies() < requestedTotalCopies;
	}

	// Must stay in lockstep with the chainAvailableCounts construction in
	// RecipeClickExecutor.executeRecipeButtonClick so per-iteration replans
	// see the same availability the original offer was planned against.
	static Map<String, Integer> collectAvailableCounts(Minecraft client, boolean allowNearby) {
		AvailableItemSnapshot availableItems = AvailableItemSnapshot.capture(client.player, client.gui.screen());
		Map<String, Integer> counts = new LinkedHashMap<>(availableItems.totalCounts());
		if (allowNearby && ReachCraftingConfig.get().cacheContainersForFasterSearch()) {
			NearbyContainerCache.ReachableView reachableView = NearbyContainerCache.getReachableView(
				client.level,
				client.getCameraEntity(),
				client.player.blockInteractionRange()
			);
			counts = AvailableItemSnapshot.mergeCounts(counts, reachableView.chainCraftableCounts());
		}
		return ContainerUtils.subtractNonPristineLocalStacks(client, counts);
	}

	private record BulkChainSession(
		RecipeVariantResolver.Selection selection,
		boolean allowNearby,
		int requestedTotalCopies,
		int completedCopies,
		int iterationBaselineOutputCount,
		int iterationEjectedOutputCount,
		boolean chainRunning,
		int stalledIterations,
		int batchCap,
		int plannedIterationCopies,
		VariantFamily family,
		java.util.Set<net.minecraft.world.item.crafting.display.RecipeDisplayId> drainedRecipeIds,
		Map<String, Integer> completedByItem
	) {
		private static BulkChainSession start(RecipeVariantResolver.Selection selection, boolean allowNearby, int requestedTotalCopies, VariantFamily family) {
			return new BulkChainSession(selection, allowNearby, requestedTotalCopies, 0, 0, 0, false, 0, MAX_BATCH_FINAL_COPIES, 0, family, java.util.Set.of(), new java.util.LinkedHashMap<>());
		}

		BulkChainSession withChainStarted(int baselineOutputCount, int iterationCopies) {
			return new BulkChainSession(selection, allowNearby, requestedTotalCopies, completedCopies, baselineOutputCount, 0, true, stalledIterations, batchCap, iterationCopies, family, drainedRecipeIds, completedByItem);
		}

		BulkChainSession withEjected(int ejectedCount) {
			return new BulkChainSession(selection, allowNearby, requestedTotalCopies, completedCopies, iterationBaselineOutputCount, ejectedCount, chainRunning, stalledIterations, batchCap, plannedIterationCopies, family, drainedRecipeIds, completedByItem);
		}

		BulkChainSession withSelection(RecipeVariantResolver.Selection nextSelection, java.util.Set<net.minecraft.world.item.crafting.display.RecipeDisplayId> drained) {
			return new BulkChainSession(nextSelection, allowNearby, requestedTotalCopies, completedCopies, 0, 0, false, 0, batchCap, 0, family, java.util.Set.copyOf(drained), completedByItem);
		}

		BulkChainSession withIterationAccounted(int craftedCopies, int updatedStalledIterations, int updatedBatchCap) {
			// The output baseline is recaptured fresh in withChainStarted, so
			// no observed count needs to carry across iterations.
			return new BulkChainSession(
				selection,
				allowNearby,
				requestedTotalCopies,
				completedCopies + craftedCopies,
				0,
				0,
				false,
				updatedStalledIterations,
				updatedBatchCap,
				0,
				family,
				drainedRecipeIds,
				completedByItem
			);
		}
	}
}
