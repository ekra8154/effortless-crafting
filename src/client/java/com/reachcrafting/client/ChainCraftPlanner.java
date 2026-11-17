package com.reachcrafting.client;

import com.reachcrafting.ReachCraftingMod;
import com.reachcrafting.client.mixin.ClientRecipeBookAccessor;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import net.fabricmc.fabric.api.recipe.v1.FabricRecipeManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

final class ChainCraftPlanner {
	private static final int UNCRAFTABLE_COST = 1_000_000;
	// Hard cap on nodes explored per heuristic scoring pass. The recursive
	// score/cost estimators walk the recipe graph with only a path cycle
	// guard; on densely connected families (any-wool-color dyeing, the dye
	// recipes themselves) the walk is exponential without memoization and a
	// budget — a purple harness request in a well-stocked storage system
	// froze the render thread indefinitely. Scores only order choices, so
	// truncated values are harmless.
	private static final int SCORING_NODE_BUDGET = 4096;
	// Hard cap on ensure attempts per plan() probe. The planning search
	// backtracks over flexible ingredient slots; on self-referential variant
	// families (a dyed bundle's slot accepts all 17 bundles, each of whose
	// recipes accepts all 17 bundles again) the FAILURE space is factorial —
	// a cyan bundle request wrote 924 MB of backtracking logs while the
	// render thread was frozen. The failure memo below makes each item fail
	// once instead of once per path; the budget is the backstop that turns
	// any remaining pathology into an honest plan failure.
	private static final int PLAN_ATTEMPT_BUDGET = 10_000;
	private final Minecraft minecraft;
	private final LocalPlayer player;
	private final boolean allowNearby;
	private final int gridSlotCount;
	private final boolean allowSingleStepPlan;
	private final ContextMap context;
	private final Map<String, List<Candidate>> recipesByOutput;
	// Per-plan() search state (the planner instance is reused across the
	// planMax binary search; these reset at the start of each probe).
	private int planAttemptsRemaining;
	private boolean planBudgetExhaustedLogged;
	private final Map<String, FailedEnsure> failedEnsureMemo = new HashMap<>();
	// What ran short on this probe: item -> (required, available).
	//
	// Picking the "deepest leaf nothing produces" is wrong. Leather IS
	// craftable (4 rabbit hide), so a player holding 9 leather and no rabbit
	// hide got told "not enough Rabbit Hide" - true of the search, useless to
	// them. What they want named is the thing they have and ran out of.
	private final Map<String, int[]> shortfalls = new HashMap<>();
	/** The memo for the counts of the probe in progress (set by memoFor). */
	private StateMemo stateMemo;
	/** limitingItemId() of the last failed probe, remembered or run. */
	private String lastLimiter;
	/** The probe just run failed because materials ran out (not refused, not out of budget). */
	private boolean lastProbeShortOfMaterials;

	// An ensure that failed for requiredCount copies while availableAtFailure
	// were on hand also fails for any sibling path asking for at least as
	// many with no more on hand. (A later path could in principle succeed if
	// an intermediate step produced one of the item's INGREDIENTS in the
	// meantime — accepted imprecision: the plan then fails honestly instead
	// of the search re-proving the same dead ends factorially many times.)
	private record FailedEnsure(int requiredCount, int availableAtFailure) {
	}

	// Probe outcomes, remembered across plan() calls and planner instances.
	// One queue-scroll step on dispensers ran ~15 probes (Dynamic Auto
	// Craft's two previews, the queue's own and the indicator's, several with
	// planMax's binary search) re-proving the same answers from the same
	// counts: ~50ms of render thread per step. A probe's outcome depends on
	// the starting counts, the recipe index, the config (planning
	// preferences) and the request, and that is the key. Render thread only,
	// like every caller of the planner.
	/** ReproHarness previewscan's baseline: false runs every probe as if nothing were remembered. */
	static boolean remembering = true;
	/** Probes actually run (not answered from memory), for previewscan. */
	static int probesRun;
	private static final int STATE_MEMO_CAPACITY = 4;
	private static final Map<StateKey, StateMemo> STATE_MEMOS = new LinkedHashMap<>(8, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<StateKey, StateMemo> eldest) {
			return size() > STATE_MEMO_CAPACITY;
		}
	};

	/**
	 * Index and config compare by identity: both are replaced, never edited,
	 * when they change. The inventory is there besides the counts because
	 * resolveIngredientChoiceWithExistingPlanner reads the live inventory: a
	 * withdrawal moves items without changing the totals.
	 */
	private record StateKey(Map<String, Integer> counts, long inventory, Object index, Object config) {
		@Override
		public boolean equals(Object other) {
			return other instanceof StateKey key && index == key.index && config == key.config
				&& inventory == key.inventory && counts.equals(key.counts);
		}

		@Override
		public int hashCode() {
			return ((counts.hashCode() * 31 + Long.hashCode(inventory)) * 31 + System.identityHashCode(index)) * 31
				+ System.identityHashCode(config);
		}
	}

	private static final class StateMemo {
		private final Map<String, Integer> startCounts;
		/** isUnobtainable's answers, which hold for every probe from startCounts. */
		private final Map<String, Boolean> unobtainable = new HashMap<>();
		private final Map<RequestKey, RequestMemo> requests = new HashMap<>();
		/**
		 * resolveIngredientChoiceWithExistingPlanner's answers, by the choices
		 * and the counts of every item their recipe collections accept. The
		 * live snapshot it also reads is fixed for these start counts (the
		 * StateKey holds the inventory fingerprint).
		 */
		private final Map<List<Object>, Optional<String>> resolverChoices = new HashMap<>();
		/**
		 * Items accepted by the recipes of every collection holding a recipe,
		 * for those keys. Every collection, because the resolver switches to
		 * the largest one that holds the clicked recipe.
		 */
		private final Map<RecipeDisplayId, Set<String>> collectionInputs = new HashMap<>();

		private StateMemo(Map<String, Integer> startCounts) {
			this.startCounts = startCounts;
		}
	}

	private record RequestKey(RecipeDisplayId recipeId, String outputItemId, boolean allowNearby, boolean allowSingleStepPlan) {
	}

	/**
	 * Running out of materials is monotonic: a count that came up short also
	 * comes up short for every larger count (planMax's binary search already
	 * relies on it). A plan refused for being a single step is not (leftovers
	 * can make small counts direct crafts), so refusals are kept per count.
	 * A probe that hit PLAN_ATTEMPT_BUDGET is not remembered at all.
	 */
	private static final class RequestMemo {
		private final java.util.TreeMap<Integer, ChainCraftPlan> planned = new java.util.TreeMap<>();
		private final Map<Integer, String> refused = new HashMap<>();
		private int firstShortCount = Integer.MAX_VALUE;
		private String firstShortLimiter;
	}

	// The recipe index (output -> candidate recipes) is a pure function of
	// the recipe book + synced recipes + grid size — NOT of inventory or
	// chest contents (availability is consulted at plan() time). Rebuilding
	// it costs 40-75ms, and an iteration seam rebuilt it up to TEN times
	// back-to-back (chain_offer, iteration replan, budget clamp, fit
	// shrinking), stacking ~400ms into one tick — the field-reported
	// "game freeze at the end of every batch" (tick_stall gap_ms=813).
	// It is rebuilt only when one of its inputs is replaced: the recipe
	// book's entries (an unlock adds one; a datapack reload resends the whole
	// book as new entry objects), the synced recipe set (Fabric's sync event
	// bumps recipeGeneration), the singleplayer server's RecipeManager (a
	// /reload makes a new one), the level and the grid size. It used to
	// expire on a 120s TTL as well, as a guard against unnoticed staleness,
	// which rebuilt it every two minutes of chain use: a 45-90ms hitch each
	// time, seen 2026-11-17 while scrolling a queue.
	private static Map<String, List<Candidate>> cachedIndex = null;
	private static long cachedIndexBookSignature = 0;
	private static int cachedIndexRecipeGeneration = -1;
	private static int cachedIndexGridSlots = -1;
	private static java.lang.ref.WeakReference<Object> cachedIndexLevel = new java.lang.ref.WeakReference<>(null);
	private static java.lang.ref.WeakReference<Object> cachedIndexServerRecipes = new java.lang.ref.WeakReference<>(null);
	private static int recipeGeneration = 0;

	/** Fabric's ClientRecipeSynchronizedEvent: the server sent a new recipe set. */
	static void onRecipesSynchronized() {
		recipeGeneration++;
	}

	/** Changes when an entry is added, removed or replaced (entries compare by identity). */
	private static long recipeBookSignature(Map<RecipeDisplayId, RecipeDisplayEntry> known) {
		long signature = known.size();
		for (RecipeDisplayEntry entry : known.values()) {
			signature += System.identityHashCode(entry) * 0x9E3779B97F4A7C15L;
		}
		return signature;
	}

	private ChainCraftPlanner(Minecraft minecraft, LocalPlayer player, boolean allowNearby, int gridSlotCount, boolean allowSingleStepPlan) {
		long startNanos = PerformanceProfiler.start();
		this.minecraft = minecraft;
		this.player = player;
		this.allowNearby = allowNearby;
		this.gridSlotCount = gridSlotCount;
		this.allowSingleStepPlan = allowSingleStepPlan;
		this.context = SlotDisplayContext.fromLevel(minecraft.level);
		long bookSignature = recipeBookSignature(((ClientRecipeBookAccessor) player.getRecipeBook()).getKnown());
		Object serverRecipes = minecraft.getSingleplayerServer() != null ? minecraft.getSingleplayerServer().getRecipeManager() : null;
		boolean reused = cachedIndex != null
			&& cachedIndexBookSignature == bookSignature
			&& cachedIndexRecipeGeneration == recipeGeneration
			&& cachedIndexGridSlots == gridSlotCount
			&& cachedIndexLevel.get() == minecraft.level
			&& cachedIndexServerRecipes.get() == serverRecipes;
		this.recipesByOutput = reused ? cachedIndex : buildRecipeIndex();
		if (!reused) {
			cachedIndex = this.recipesByOutput;
			cachedIndexBookSignature = bookSignature;
			cachedIndexRecipeGeneration = recipeGeneration;
			cachedIndexGridSlots = gridSlotCount;
			cachedIndexLevel = new java.lang.ref.WeakReference<>(minecraft.level);
			cachedIndexServerRecipes = new java.lang.ref.WeakReference<>(serverRecipes);
			int candidateCount = this.recipesByOutput.values().stream().mapToInt(List::size).sum();
			ReachCraftingMod.diag(
				"[chain_debug] index outputs={} candidates={} grid_slots={} allow_nearby={}",
				this.recipesByOutput.size(),
				candidateCount,
				gridSlotCount,
				allowNearby
			);
			PerformanceProfiler.record(
				"chain.planner_construct",
				startNanos,
				"outputs=" + this.recipesByOutput.size() + " candidates=" + candidateCount + " allow_nearby=" + allowNearby
			);
		}
	}

	static Optional<ChainCraftPlan> plan(
		Minecraft minecraft,
		LocalPlayer player,
		RecipeVariantResolver.Selection finalSelection,
		Map<String, Integer> availableCounts,
		boolean allowNearby,
		int requestedRecipeCopies
		) {
		if (minecraft == null
			|| minecraft.level == null
			|| player == null
			|| finalSelection == null
			|| requestedRecipeCopies <= 0) {
			ReachCraftingMod.diag(
				"[chain_debug] abort reason=invalid_inputs minecraft={} level={} player={} selection={} requested={}",
				minecraft != null,
				minecraft != null && minecraft.level != null,
				player != null,
				finalSelection != null,
				requestedRecipeCopies
			);
			return Optional.empty();
		}
		int gridSlotCount = minecraft.gui.screen() instanceof InventoryScreen ? 4 : minecraft.gui.screen() instanceof CraftingScreen ? 9 : 0;
		if (gridSlotCount <= 0) {
			ReachCraftingMod.diag(
				"[chain_debug] abort reason=unsupported_screen screen={}",
				minecraft.gui.screen() != null ? minecraft.gui.screen().getClass().getName() : "<none>"
			);
			return Optional.empty();
		}
		return new ChainCraftPlanner(minecraft, player, allowNearby, gridSlotCount, false)
			.plan(finalSelection, availableCounts, requestedRecipeCopies);
	}

	static Optional<ChainCraftPlan> planMax(
		Minecraft minecraft,
		LocalPlayer player,
		RecipeVariantResolver.Selection finalSelection,
		Map<String, Integer> availableCounts,
		boolean allowNearby,
		int upperBound
	) {
		return planMax(minecraft, player, finalSelection, availableCounts, allowNearby, upperBound, false);
	}

	/**
	 * allowSingleStepPlan lets the bulk chain loop accept degenerate plans
	 * whose final recipe is directly craftable (e.g. leftover intermediates
	 * from a failed iteration already cover the requirement). The offer path
	 * keeps rejecting them so plain requests stay on the normal craft path.
	 * Without it the binary search loses monotonicity: small counts fail as
	 * "not a chain" while larger counts plan fine.
	 */
	static Optional<ChainCraftPlan> planMax(
		Minecraft minecraft,
		LocalPlayer player,
		RecipeVariantResolver.Selection finalSelection,
		Map<String, Integer> availableCounts,
		boolean allowNearby,
		int upperBound,
		boolean allowSingleStepPlan
	) {
		int high = Math.max(upperBound, 0);
		if (high <= 0) {
			ReachCraftingMod.diag("[chain_debug] plan_max abort reason=non_positive_upper_bound upper_bound={}", upperBound);
			return Optional.empty();
		}
		if (minecraft == null || minecraft.level == null || player == null || finalSelection == null) {
			ReachCraftingMod.diag(
				"[chain_debug] plan_max abort reason=invalid_inputs minecraft={} level={} player={} selection={}",
				minecraft != null,
				minecraft != null && minecraft.level != null,
				player != null,
				finalSelection != null
			);
			return Optional.empty();
		}
		int gridSlotCount = minecraft.gui.screen() instanceof InventoryScreen ? 4 : minecraft.gui.screen() instanceof CraftingScreen ? 9 : 0;
		if (gridSlotCount <= 0) {
			ReachCraftingMod.diag(
				"[chain_debug] plan_max abort reason=unsupported_screen screen={}",
				minecraft.gui.screen() != null ? minecraft.gui.screen().getClass().getName() : "<none>"
			);
			return Optional.empty();
		}

		// One planner (and one recipe-index build) serves the whole binary
		// search; each probe only needs fresh planning state.
		ChainCraftPlanner planner = new ChainCraftPlanner(minecraft, player, allowNearby, gridSlotCount, allowSingleStepPlan);
		ChainCraftPlan bestPlan = null;
		String limitingItemId = null;
		int limitingProbe = Integer.MAX_VALUE;
		int low = 0;
		// What earlier searches from these counts already proved narrows the
		// range, usually to nothing: scrolling a queue past what the
		// materials make asks for the same maximum on every step.
		RequestMemo memo = planner.memoFor(finalSelection, availableCounts);
		if (memo.firstShortCount <= high) {
			high = memo.firstShortCount - 1;
			limitingItemId = memo.firstShortLimiter;
			limitingProbe = memo.firstShortCount;
		}
		Map.Entry<Integer, ChainCraftPlan> provenBelow = memo.planned.floorEntry(high);
		if (provenBelow != null) {
			low = provenBelow.getKey();
			bestPlan = provenBelow.getValue();
		}
		while (low < high) {
			int mid = (low + high + 1) / 2;
			Optional<ChainCraftPlan> candidate = planner.plan(finalSelection, availableCounts, mid);
			if (candidate.isPresent()) {
				bestPlan = candidate.get();
				low = mid;
			} else {
				high = mid - 1;
				// Keep the limiter from the SMALLEST failing probe: that is the
				// one nearest the count actually offered, so it names what is
				// blocking the next copy rather than what blocks 5000 of them.
				String limiter = planner.limitingItemId();
				if (limiter != null && mid < limitingProbe) {
					limitingItemId = limiter;
					limitingProbe = mid;
				}
			}
		}
		if (bestPlan != null && limitingItemId != null) {
			bestPlan = bestPlan.withLimitingItem(limitingItemId);
			ReachCraftingMod.diag(
				"[chain_debug] plan_max limited_by={} at_probe={} offering={}",
				limitingItemId, limitingProbe, bestPlan.finalRecipeCopies()
			);
		}
		return Optional.ofNullable(bestPlan);
	}

	static void forgetRemembered() {
		STATE_MEMOS.clear();
	}

	/** The memo for this request from these counts; also points isUnobtainable at them. */
	private RequestMemo memoFor(RecipeVariantResolver.Selection finalSelection, Map<String, Integer> availableCounts) {
		if (!remembering) {
			stateMemo = new StateMemo(availableCounts);
			return new RequestMemo();
		}
		StateKey probeKey = new StateKey(availableCounts, InventoryFingerprint.totals(player), recipesByOutput, ReachCraftingConfig.get());
		StateMemo memo = STATE_MEMOS.get(probeKey);
		if (memo == null) {
			// Copied: the caller's map may change after this call.
			Map<String, Integer> counts = java.util.Collections.unmodifiableMap(new HashMap<>(availableCounts));
			memo = new StateMemo(counts);
			STATE_MEMOS.put(new StateKey(counts, probeKey.inventory(), probeKey.index(), probeKey.config()), memo);
		}
		stateMemo = memo;
		return memo.requests.computeIfAbsent(
			new RequestKey(finalSelection.recipeId(), finalSelection.outputItemId(), allowNearby, allowSingleStepPlan),
			key -> new RequestMemo()
		);
	}

	private Optional<ChainCraftPlan> plan(
		RecipeVariantResolver.Selection finalSelection,
		Map<String, Integer> availableCounts,
		int requestedRecipeCopies
	) {
		RequestMemo memo = memoFor(finalSelection, availableCounts);
		ChainCraftPlan proven = memo.planned.get(requestedRecipeCopies);
		if (proven != null) {
			return Optional.of(proven);
		}
		if (requestedRecipeCopies >= memo.firstShortCount) {
			lastLimiter = memo.firstShortLimiter;
			return Optional.empty();
		}
		if (memo.refused.containsKey(requestedRecipeCopies)) {
			lastLimiter = memo.refused.get(requestedRecipeCopies);
			return Optional.empty();
		}
		Optional<ChainCraftPlan> result = probe(finalSelection, availableCounts, requestedRecipeCopies);
		if (result.isPresent()) {
			memo.planned.put(requestedRecipeCopies, result.get());
			return result;
		}
		lastLimiter = computeLimitingItemId();
		if (lastProbeShortOfMaterials) {
			memo.firstShortCount = requestedRecipeCopies;
			memo.firstShortLimiter = lastLimiter;
		} else if (!planBudgetExhaustedLogged) {
			memo.refused.put(requestedRecipeCopies, lastLimiter);
		}
		return result;
	}

	private Optional<ChainCraftPlan> probe(
		RecipeVariantResolver.Selection finalSelection,
		Map<String, Integer> availableCounts,
		int requestedRecipeCopies
	) {
		long startNanos = PerformanceProfiler.start();
		probesRun++;
		lastProbeShortOfMaterials = false;
		planAttemptsRemaining = PLAN_ATTEMPT_BUDGET;
		planBudgetExhaustedLogged = false;
		failedEnsureMemo.clear();
		shortfalls.clear();
		PlanningState state = new PlanningState(new LinkedHashMap<>(availableCounts), new LinkedHashMap<>());
		Candidate finalCandidate = new Candidate(
			finalSelection.recipeId(),
			resolveCollection(finalSelection.recipeId()),
			finalSelection.ingredientSummary(),
			finalSelection.displayStack().copy(),
			true
		);

		if (ReachCraftingMod.LOGGER.isDebugEnabled()) {
			ReachCraftingMod.LOGGER.debug(
				"[chain_debug] start final_recipe={} output={} requested_copies={} initial_counts={}",
				finalCandidate.recipeId(),
				ContainerUtils.formatStack(finalCandidate.displayStack()),
				requestedRecipeCopies,
				AvailableItemSnapshot.formatCounts(state.counts)
			);
		}
		long probeStart = System.nanoTime();
		boolean planned = planRecipe(finalCandidate, requestedRecipeCopies, state, new HashSet<>(), true);
		List<ChainCraftPlan.Step> steps = state.toSteps(allowNearby);
		noteSlowProbe(probeStart, planned, steps, finalCandidate, requestedRecipeCopies, availableCounts);
		if (!planned || steps.isEmpty() || (steps.size() <= 1 && !allowSingleStepPlan)) {
			lastProbeShortOfMaterials = !planned && !planBudgetExhaustedLogged;
			if (ReachCraftingMod.diagEnabled()) {
				ReachCraftingMod.diag(
					"[chain_debug] unavailable final_recipe={} planned={} steps={} final_counts={}",
					finalCandidate.recipeId(),
					planned,
					steps.size(),
					AvailableItemSnapshot.formatCounts(state.counts)
				);
			}
			PerformanceProfiler.record(
				"chain.plan",
				startNanos,
				"planned=false steps=" + steps.size() + " requested=" + requestedRecipeCopies
			);
			return Optional.empty();
		}
		if (ReachCraftingMod.LOGGER.isDebugEnabled()) {
			ReachCraftingMod.LOGGER.debug(
				"[chain_debug] planned final_recipe={} steps={} final_counts={}",
				finalCandidate.recipeId(),
				formatSteps(steps),
				AvailableItemSnapshot.formatCounts(state.counts)
			);
		}
		PerformanceProfiler.record(
			"chain.plan",
			startNanos,
			"planned=true steps=" + steps.size() + " requested=" + requestedRecipeCopies
		);
		return Optional.of(new ChainCraftPlan(steps, finalSelection.displayStack(), requestedRecipeCopies));
	}

	private static long lastSlowProbeLogNanos;

	/**
	 * One diag line (at most every 5 s) for a probe over 50 ms: how much of
	 * the attempt budget it spent, the plan it found and what it planned
	 * from, so a slow chain can be replayed on the test server.
	 */
	private void noteSlowProbe(long probeStart, boolean planned, List<ChainCraftPlan.Step> steps,
			Candidate finalCandidate, int requestedRecipeCopies, Map<String, Integer> availableCounts) {
		long now = System.nanoTime();
		if (!ReachCraftingMod.diagEnabled() || now - probeStart < 50_000_000L || now - lastSlowProbeLogNanos < 5_000_000_000L) {
			return;
		}
		lastSlowProbeLogNanos = now;
		ReachCraftingMod.diag(
			"[chain_debug] slow_probe ms={} attempts={} budget_exhausted={} planned={} output={} requested={} allow_nearby={} candidates_for_output={} steps={} counts={}",
			String.format("%.1f", (now - probeStart) / 1e6),
			PLAN_ATTEMPT_BUDGET - planAttemptsRemaining,
			planBudgetExhaustedLogged,
			planned,
			ContainerUtils.formatStack(finalCandidate.displayStack()),
			requestedRecipeCopies,
			allowNearby,
			recipesByOutput.size(),
			formatSteps(steps),
			AvailableItemSnapshot.formatCounts(availableCounts)
		);
	}

	private boolean planRecipe(
		Candidate candidate,
		int recipeCopies,
		PlanningState state,
		Set<String> resolvingItemIds,
		boolean finalStep
	) {
		if (ReachCraftingMod.LOGGER.isDebugEnabled()) {
			ReachCraftingMod.LOGGER.debug(
				"[chain_debug] recipe_enter recipe={} output={} copies={} final_step={} resolving={}",
				candidate.recipeId(),
				ContainerUtils.formatStack(candidate.displayStack()),
				recipeCopies,
				finalStep,
				resolvingItemIds
			);
		}
		Map<String, Integer> required = new LinkedHashMap<>();
		List<RecipeIngredientSummary.IngredientSlot> flexibleSlots = new ArrayList<>();
		for (RecipeIngredientSummary.IngredientSlot slot : candidate.ingredientSummary().slots()) {
			if (slot.isEmpty()) {
				continue;
			}
			if (slot.isExact()) {
				required.merge(slot.itemIds().getFirst(), recipeCopies, Integer::sum);
			} else {
				flexibleSlots.add(slot);
			}
		}

		for (Map.Entry<String, Integer> entry : required.entrySet()) {
			if (!ensureItem(entry.getKey(), entry.getValue(), state, resolvingItemIds)) {
				// Failure-path logs deliberately omit the counts map: formatting
				// a storage system's full inventory per backtracking step wrote
				// hundreds of MB during a single pathological search.
				if (ReachCraftingMod.diagEnabled()) {
					ReachCraftingMod.diag(
						"[chain_debug] recipe_fail reason=ensure_exact_failed recipe={} output={} ingredient={} required={}",
						candidate.recipeId(),
						ContainerUtils.formatStack(candidate.displayStack()),
						entry.getKey(),
						entry.getValue()
					);
				}
				return false;
			}
		}

		if (!planIngredientSlots(candidate, recipeCopies, flexibleSlots, 0, state, resolvingItemIds, required)) {
			if (ReachCraftingMod.diagEnabled()) {
				ReachCraftingMod.diag(
					"[chain_debug] recipe_fail reason=ingredient_slots_failed recipe={} output={} resolving={}",
					candidate.recipeId(),
					ContainerUtils.formatStack(candidate.displayStack()),
					resolvingItemIds
				);
			}
			return false;
		}
		if (ReachCraftingMod.LOGGER.isDebugEnabled()) {
			ReachCraftingMod.LOGGER.debug(
				"[chain_debug] recipe_required recipe={} output={} required={}",
				candidate.recipeId(),
				ContainerUtils.formatStack(candidate.displayStack()),
				AvailableItemSnapshot.formatCounts(required)
			);
		}

		for (Map.Entry<String, Integer> entry : required.entrySet()) {
			subtract(state.counts, entry.getKey(), entry.getValue());
		}
		String outputId = itemId(candidate.displayStack());
		state.counts.merge(outputId, Math.max(candidate.displayStack().getCount(), 1) * recipeCopies, Integer::sum);
		state.schedule(candidate, recipeCopies, finalStep, required);
		if (ReachCraftingMod.LOGGER.isDebugEnabled()) {
			ReachCraftingMod.LOGGER.debug(
				"[chain_debug] recipe_planned recipe={} output={} copies={} counts={}",
				candidate.recipeId(),
				ContainerUtils.formatStack(candidate.displayStack()),
				recipeCopies,
				AvailableItemSnapshot.formatCounts(state.counts)
			);
		}
		return true;
	}

	private boolean planIngredientSlots(
		Candidate candidate,
		int recipeCopies,
		List<RecipeIngredientSummary.IngredientSlot> slots,
		int slotIndex,
		PlanningState state,
		Set<String> resolvingItemIds,
		Map<String, Integer> required
	) {
		if (slotIndex >= slots.size()) {
			return true;
		}

		RecipeIngredientSummary.IngredientSlot slot = slots.get(slotIndex);
		String outputItemId = itemId(candidate.displayStack());
		// A re-dye slot (dye + any wool slab): whatever fills it must not
		// itself be re-dyed from the same family on the way. Re-dyeing a
		// slab only to re-dye it again is never better than dyeing the first
		// one, and it was planned: white slab -> light gray -> gray -> ...
		// -> magenta, a dye crafted at every hop (17-23 step cushions).
		Set<String> redyeFamily = isRedyeSlot(slot, outputItemId) ? Set.copyOf(slot.itemIds()) : null;
		for (String itemId : orderedIngredientItems(slot, state.counts, resolvingItemIds, outputItemId)) {
			PlanningState trialState = state.copy();
			Map<String, Integer> trialRequired = new LinkedHashMap<>(required);
			int totalRequired = trialRequired.getOrDefault(itemId, 0) + recipeCopies;
			trialRequired.put(itemId, totalRequired);
			boolean ensured;
			if (redyeFamily != null) {
				redyeFamilies.push(redyeFamily);
				try {
					ensured = ensureItem(itemId, totalRequired, trialState, resolvingItemIds);
				} finally {
					redyeFamilies.pop();
				}
			} else {
				ensured = ensureItem(itemId, totalRequired, trialState, resolvingItemIds);
			}
			if (!ensured) {
				if (ReachCraftingMod.diagEnabled()) {
					ReachCraftingMod.diag(
						"[chain_debug] ingredient_choice_failed recipe={} output={} slot={} item={} required={}",
						candidate.recipeId(),
						ContainerUtils.formatStack(candidate.displayStack()),
						slotIndex,
						itemId,
						totalRequired
					);
				}
				continue;
			}
			if (planIngredientSlots(candidate, recipeCopies, slots, slotIndex + 1, trialState, resolvingItemIds, trialRequired)) {
				state.replaceWith(trialState);
				required.clear();
				required.putAll(trialRequired);
				return true;
			}
		}

		if (ReachCraftingMod.diagEnabled()) {
			ReachCraftingMod.diag(
				"[chain_debug] recipe_fail reason=no_ingredient_choice recipe={} output={} slot={} slot_items={} resolving={}",
				candidate.recipeId(),
				ContainerUtils.formatStack(candidate.displayStack()),
				slotIndex,
				slot.itemIds(),
				resolvingItemIds
			);
		}
		return false;
	}

	private boolean ensureItem(
		String itemId,
		int requiredCount,
		PlanningState state,
		Set<String> resolvingItemIds
	) {
		int available = state.counts.getOrDefault(itemId, 0);
		List<Candidate> candidates = recipesByOutput.getOrDefault(itemId, List.of());
		if (ReachCraftingMod.LOGGER.isDebugEnabled()) {
			ReachCraftingMod.LOGGER.debug(
				"[chain_debug] ensure item={} required={} available={} candidates={} resolving={}",
				itemId,
				requiredCount,
				available,
				formatCandidates(candidates),
				resolvingItemIds
			);
		}
		if (available >= requiredCount) {
			return true;
		}
		if (isUnobtainable(itemId)) {
			// Every wood family a stick slot accepts used to be walked down
			// to its logs on every probe; now each dead family is proven once
			// per set of starting counts.
			recordShortfall(itemId, requiredCount, available);
			return false;
		}
		FailedEnsure knownFailure = failedEnsureMemo.get(itemId);
		if (knownFailure != null && requiredCount >= knownFailure.requiredCount() && available <= knownFailure.availableAtFailure()) {
			return false;
		}
		if (!resolvingItemIds.add(itemId)) {
			ReachCraftingMod.diag("[chain_debug] ensure_fail reason=cycle item={} resolving={}", itemId, resolvingItemIds);
			return false;
		}
		if (--planAttemptsRemaining < 0) {
			if (!planBudgetExhaustedLogged) {
				planBudgetExhaustedLogged = true;
				ReachCraftingMod.LOGGER.warn("[chain_debug] plan_budget_exhausted item={} budget={}", itemId, PLAN_ATTEMPT_BUDGET);
			}
			resolvingItemIds.remove(itemId);
			return false;
		}
		boolean skippedRedye = false;
		try {
			for (Candidate candidate : orderedCandidates(candidates, state.counts)) {
				if (redyesActiveFamily(candidate)) {
					skippedRedye = true;
					continue;
				}
				int outputPerCraft = Math.max(candidate.displayStack().getCount(), 1);
				int missing = requiredCount - state.counts.getOrDefault(itemId, 0);
				int copies = (missing + outputPerCraft - 1) / outputPerCraft;
				if (copies <= 0) {
					return true;
				}
				PlanningState trialState = state.copy();
				if (ReachCraftingMod.LOGGER.isDebugEnabled()) {
					ReachCraftingMod.LOGGER.debug(
						"[chain_debug] ensure_try item={} recipe={} output={} missing={} copies={}",
						itemId,
						candidate.recipeId(),
						ContainerUtils.formatStack(candidate.displayStack()),
						missing,
						copies
					);
				}
				if (planRecipe(candidate, copies, trialState, resolvingItemIds, false)
					&& trialState.counts.getOrDefault(itemId, 0) >= requiredCount) {
					state.replaceWith(trialState);
					ReachCraftingMod.LOGGER.debug(
						"[chain_debug] ensure_success item={} recipe={} available_after={}",
						itemId,
						candidate.recipeId(),
						state.counts.getOrDefault(itemId, 0)
					);
					return true;
				}
				ReachCraftingMod.LOGGER.debug(
					"[chain_debug] ensure_try_failed item={} recipe={} available_after_trial={}",
					itemId,
					candidate.recipeId(),
					trialState.counts.getOrDefault(itemId, 0)
				);
			}
			if (ReachCraftingMod.diagEnabled()) {
				ReachCraftingMod.diag("[chain_debug] ensure_fail reason=no_candidate_succeeded item={} candidates={}", itemId, formatCandidates(candidates));
			}
			recordShortfall(itemId, requiredCount, available);
			// A failure with re-dye recipes held back only holds inside that
			// slot; elsewhere they are allowed again.
			FailedEnsure existing = failedEnsureMemo.get(itemId);
			if (!skippedRedye && (existing == null || requiredCount < existing.requiredCount())) {
				failedEnsureMemo.put(itemId, new FailedEnsure(requiredCount, available));
			}
			return false;
		} finally {
			resolvingItemIds.remove(itemId);
		}
	}

	/** Re-dye families being filled further up this path (planIngredientSlots). */
	private final java.util.ArrayDeque<Set<String>> redyeFamilies = new java.util.ArrayDeque<>();

	/** A recipe that consumes a member of a re-dye family being filled above. */
	private boolean redyesActiveFamily(Candidate candidate) {
		if (redyeFamilies.isEmpty()) {
			return false;
		}
		Set<String> accepted = candidate.ingredientSummary().acceptedItemIds();
		for (Set<String> family : redyeFamilies) {
			for (String itemId : family) {
				if (accepted.contains(itemId)) {
					return true;
				}
			}
		}
		return false;
	}

	private void recordShortfall(String itemId, int requiredCount, int available) {
		int[] prev = shortfalls.get(itemId);
		if (prev == null || requiredCount - available > prev[0] - prev[1]) {
			shortfalls.put(itemId, new int[] {requiredCount, available});
		}
	}

	/**
	 * True when the starting counts hold none of the item and no recipe can
	 * make it from them, at any depth. Every planning state is the starting
	 * counts minus what earlier steps used plus what they made, and anything
	 * an earlier step made came from the starting counts, so an item that is
	 * unobtainable from the start stays unobtainable on every path of every
	 * probe from those counts. That is what makes it safe to remember across
	 * probes, unlike failedEnsureMemo, whose failures depend on the path. It
	 * ignores the search's own restrictions (cycle guard, dye-family bases),
	 * which only ever block more, and a cycle back into an item being checked
	 * counts as obtainable, so any error is toward searching.
	 */
	private boolean isUnobtainable(String itemId) {
		return remembering && isUnobtainable(itemId, new HashSet<>());
	}

	private boolean isUnobtainable(String itemId, Set<String> visiting) {
		Boolean known = stateMemo.unobtainable.get(itemId);
		if (known != null) {
			return known;
		}
		if (stateMemo.startCounts.getOrDefault(itemId, 0) > 0) {
			stateMemo.unobtainable.put(itemId, false);
			return false;
		}
		if (!visiting.add(itemId)) {
			return false;
		}
		boolean unobtainable = true;
		for (Candidate candidate : recipesByOutput.getOrDefault(itemId, List.of())) {
			if (isObtainable(candidate, visiting)) {
				unobtainable = false;
				break;
			}
		}
		visiting.remove(itemId);
		// A false found while an ancestor was assumed obtainable may be too
		// optimistic; caching it only costs a search that would have failed.
		stateMemo.unobtainable.put(itemId, unobtainable);
		return unobtainable;
	}

	private boolean isObtainable(Candidate candidate, Set<String> visiting) {
		for (RecipeIngredientSummary.IngredientSlot slot : candidate.ingredientSummary().slots()) {
			if (slot.isEmpty()) {
				continue;
			}
			boolean slotFillable = false;
			for (String itemId : slot.itemIds()) {
				if (!isUnobtainable(itemId, visiting)) {
					slotFillable = true;
					break;
				}
			}
			if (!slotFillable) {
				return false;
			}
		}
		return true;
	}

	/** The material to blame for the most recent probe failing (see computeLimitingItemId). */
	private String limitingItemId() {
		return lastLimiter;
	}

	/**
	 * The material to blame for the probe that just failed.
	 *
	 * Two tiers, and the tiering is the whole point: something the player
	 * HOLDS and ran out of beats something they have none of. Holding none of
	 * an item usually means it is a route they were never using -- rabbit hide
	 * for leather, say -- while the thing they had nine of is what actually
	 * stopped them. Within a tier, most short relative to what was there.
	 */
	private String computeLimitingItemId() {
		String best = null;
		double bestRatio = -1;
		boolean bestHeld = false;
		for (Map.Entry<String, int[]> e : shortfalls.entrySet()) {
			int required = e.getValue()[0];
			int available = e.getValue()[1];
			boolean held = available > 0;
			double ratio = required / (double) Math.max(available, 1);
			if (held != bestHeld ? held : ratio > bestRatio) {
				best = e.getKey();
				bestRatio = ratio;
				bestHeld = held;
			}
		}
		return best;
	}

	private List<String> orderedIngredientItems(
		RecipeIngredientSummary.IngredientSlot slot,
		Map<String, Integer> virtualCounts,
		Set<String> resolvingItemIds,
		String recipeOutputItemId
	) {
		// A slot that accepts the recipe's own output is a re-dye family
		// (dye + any bundle/wool/bed/shulker). Only the family's BASE members
		// may be consumed — the ones with at least one recipe using nothing
		// from the family (plain bundle from leather+string, white wool from
		// string) or no recipes at all. Colored variants are intentionally
		// dyed player property; automation must never eat them, and asking
		// players to quarantine them is not acceptable.
		boolean selfReferentialSlot = isRedyeSlot(slot, recipeOutputItemId);
		List<String> eligible = slot.itemIds().stream()
			.filter(itemId -> !resolvingItemIds.contains(itemId))
			.filter(itemId -> virtualCounts.getOrDefault(itemId, 0) > 0 || recipesByOutput.containsKey(itemId))
			.filter(itemId -> !selfReferentialSlot || isUndyed(itemId))
			.toList();
		// Unobtainable choices can only fail, so they skip the scoring and
		// the resolver and go last; ensureItem turns each away at once (still
		// noting its shortfall for the limiter).
		List<String> unobtainable = eligible.stream().filter(this::isUnobtainable).toList();
		if (!unobtainable.isEmpty()) {
			eligible = eligible.stream().filter(itemId -> !unobtainable.contains(itemId)).toList();
		}
		// Score each choice once up front (shared memo + budget) instead of
		// inside the sort comparator, which would recompute the recursive
		// score per comparison.
		Map<String, Integer> scores = new HashMap<>();
		Map<String, Integer> scoreMemo = new HashMap<>();
		int[] scoringBudget = {SCORING_NODE_BUDGET};
		for (String itemId : eligible) {
			scores.put(itemId, bestCandidateScore(itemId, virtualCounts, new HashSet<>(), scoreMemo, scoringBudget));
		}
		List<String> ordered = eligible.stream()
			.sorted(compareIngredientChoices(virtualCounts, scores))
			.toList();
		Optional<String> resolverChoice = resolveIngredientChoiceWithExistingPlanner(ordered, virtualCounts);
		List<String> reordered = new ArrayList<>();
		resolverChoice.ifPresent(reordered::add);
		ordered.stream()
			.filter(itemId -> resolverChoice.isEmpty() || !itemId.equals(resolverChoice.get()))
			.forEach(reordered::add);
		reordered.addAll(unobtainable);
		return List.copyOf(reordered);
	}

	/**
	 * The variant resolver's pick among a slot's choices when none is held.
	 * It runs the full resolver over every recipe in each choice's
	 * collection, copying the whole count map per variant, and the search
	 * asks the same question at every depth and on every probe: it was 96%
	 * of planning time on long dye chains (cushions, ~300 ms a probe). The
	 * answer only depends on the counts of items those collections accept,
	 * so it is remembered per start counts by exactly those.
	 */
	private Optional<String> resolveIngredientChoiceWithExistingPlanner(List<String> itemIds, Map<String, Integer> virtualCounts) {
		if (itemIds.size() <= 1 || minecraft.gui.screen() == null) {
			return Optional.empty();
		}
		if (itemIds.stream().anyMatch(itemId -> virtualCounts.getOrDefault(itemId, 0) > 0)) {
			return Optional.empty();
		}
		if (!remembering || stateMemo == null) {
			return computeIngredientChoice(itemIds, virtualCounts);
		}
		Map<String, Integer> relevant = new java.util.TreeMap<>();
		for (String itemId : itemIds) {
			for (Candidate candidate : recipesByOutput.getOrDefault(itemId, List.of())) {
				if (candidate.collection() == null) {
					continue;
				}
				for (String input : stateMemo.collectionInputs.computeIfAbsent(candidate.recipeId(), this::acceptedInputs)) {
					int count = virtualCounts.getOrDefault(input, 0);
					if (count > 0) {
						relevant.put(input, count);
					}
				}
			}
		}
		List<Object> key = List.of(itemIds, relevant);
		Optional<String> known = stateMemo.resolverChoices.get(key);
		if (known != null) {
			return known;
		}
		Optional<String> choice = computeIngredientChoice(itemIds, virtualCounts);
		stateMemo.resolverChoices.put(key, choice);
		return choice;
	}

	private Set<String> acceptedInputs(RecipeDisplayId recipeId) {
		Set<String> inputs = new HashSet<>();
		for (RecipeCollection collection : player.getRecipeBook().getCollections()) {
			if (collection.getRecipes().stream().noneMatch(entry -> entry.id().equals(recipeId))) {
				continue;
			}
			for (RecipeDisplayEntry entry : collection.getRecipes()) {
				inputs.addAll(RecipeIngredientSummary.fromDisplay(entry.display(), context).acceptedItemIds());
			}
		}
		return inputs;
	}

	private Optional<String> computeIngredientChoice(List<String> itemIds, Map<String, Integer> virtualCounts) {
		AvailableItemSnapshot availableItems = AvailableItemSnapshot.capture(player, minecraft.gui.screen());
		for (String itemId : itemIds) {
			for (Candidate candidate : recipesByOutput.getOrDefault(itemId, List.of())) {
				if (candidate.collection() == null) {
					continue;
				}
				RecipeVariantResolver.Selection selection = RecipeVariantResolver.resolve(
					minecraft,
					player,
					candidate.recipeId(),
					candidate.collection(),
					candidate.displayStack(),
					false,
					true,
					availableItems,
					virtualCounts,
					virtualCounts,
					false,
					true,
					1
				);
				if (selection != null && itemIds.contains(selection.outputItemId()) && selection.copiesAvailable() > 0) {
					if (ReachCraftingMod.LOGGER.isDebugEnabled()) {
						ReachCraftingMod.LOGGER.debug(
							"[chain_debug] resolver_choice requested_items={} clicked_recipe={} selected_recipe={} selected_output={} counts={}",
							itemIds,
							candidate.recipeId(),
							selection.recipeId(),
							selection.outputItemId(),
							AvailableItemSnapshot.formatCounts(virtualCounts)
						);
					}
					return Optional.of(selection.outputItemId());
				}
			}
		}
		return Optional.empty();
	}

	/** Dye color prefixes, longest first so light_blue_ wins over blue_. */
	private static final List<String> COLOR_PREFIXES = java.util.Arrays.stream(net.minecraft.world.item.DyeColor.values())
		.map(color -> color.getSerializedName() + "_")
		.sorted(Comparator.comparingInt(String::length).reversed())
		.toList();

	/** "minecraft:red_wool_slab" -> "minecraft:wool_slab"; null for an item with no color. */
	static String colorFamily(String itemId) {
		if (itemId == null) {
			return null;
		}
		int colon = itemId.indexOf(':');
		String path = itemId.substring(colon + 1);
		for (String prefix : COLOR_PREFIXES) {
			if (path.startsWith(prefix) && path.length() > prefix.length()) {
				return itemId.substring(0, colon + 1) + path.substring(prefix.length());
			}
		}
		return null;
	}

	/**
	 * A re-dye slot: one that takes the output's own family in other colors
	 * (dye + any wool, bed, wool slab, cushion...). Vanilla's newer re-dye
	 * recipes list every color but the output's, so "the slot accepts the
	 * output" alone missed them, and the planner re-dyed slab into slab.
	 */
	/** A recipe with a re-dye slot (see isRedyeSlot): chain steps place it by hand. */
	static boolean isRedyeRecipe(RecipeIngredientSummary summary, String outputItemId) {
		for (RecipeIngredientSummary.IngredientSlot slot : summary.slots()) {
			if (!slot.isEmpty() && isRedyeSlot(slot, outputItemId)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isRedyeSlot(RecipeIngredientSummary.IngredientSlot slot, String outputItemId) {
		if (outputItemId == null) {
			return false;
		}
		if (slot.itemIds().contains(outputItemId)) {
			return true;
		}
		String family = colorFamily(outputItemId);
		if (family == null) {
			return false;
		}
		int members = 0;
		for (String itemId : slot.itemIds()) {
			if (family.equals(colorFamily(itemId)) && ++members >= 2) {
				return true;
			}
		}
		return false;
	}

	private final Map<String, Boolean> undyedMemo = new HashMap<>();

	/**
	 * Whether automation may consume this item to fill a re-dye slot: it is
	 * not a colored variant someone dyed. Colored variants are the player's
	 * intentionally dyed property; automation must never eat them, and asking
	 * players to quarantine them is not acceptable. An item with no color, or
	 * no recipe, is undyed. A colored item is undyed when some recipe makes it
	 * from undyed items outside its own color family: white wool (string) and
	 * so white wool slabs, a plain bundle or shulker box; not red wool (only
	 * dyeing makes it) and so not red wool slabs, beds or cushions either.
	 */
	private boolean isUndyed(String itemId) {
		return isUndyed(itemId, new HashSet<>());
	}

	private boolean isUndyed(String itemId, Set<String> visiting) {
		Boolean known = undyedMemo.get(itemId);
		if (known != null) {
			return known;
		}
		String family = colorFamily(itemId);
		List<Candidate> recipes = recipesByOutput.getOrDefault(itemId, List.of());
		if (family == null || recipes.isEmpty()) {
			undyedMemo.put(itemId, true);
			return true;
		}
		if (!visiting.add(itemId)) {
			return false;
		}
		boolean undyed = false;
		for (Candidate recipe : recipes) {
			boolean allSlots = true;
			for (RecipeIngredientSummary.IngredientSlot slot : recipe.ingredientSummary().slots()) {
				if (slot.isEmpty()) {
					continue;
				}
				boolean slotOk = false;
				for (String input : slot.itemIds()) {
					if (!family.equals(colorFamily(input)) && isUndyed(input, visiting)) {
						slotOk = true;
						break;
					}
				}
				if (!slotOk) {
					allSlots = false;
					break;
				}
			}
			if (allSlots) {
				undyed = true;
				break;
			}
		}
		visiting.remove(itemId);
		undyedMemo.put(itemId, undyed);
		return undyed;
	}

	private Comparator<String> compareIngredientChoices(Map<String, Integer> virtualCounts, Map<String, Integer> scores) {
		Comparator<String> byAvailableNow = Comparator.comparingInt((String itemId) -> virtualCounts.getOrDefault(itemId, 0) > 0 ? 0 : 1);
		Comparator<String> byRecipeInputAvailability = Comparator.comparingInt((String itemId) -> scores.getOrDefault(itemId, 0)).reversed();
		Comparator<String> byCount = Comparator.comparingInt(itemId -> virtualCounts.getOrDefault(itemId, 0));
		if (ReachCraftingConfig.get().countPreference() == IngredientPlanning.CountPreference.HIGHEST_TOTAL) {
			byCount = byCount.reversed();
		}
		// The same last-resort tier the direct planner applies in
		// IngredientPlanning.compareByPreference: a chain step needing "any oak
		// log" must not spend the stripped ones just because there are more of
		// them. Sits BELOW byAvailableNow on purpose -- dodging a deprioritised
		// item is worth losing the count preference over, but not worth
		// inventing a deeper chain to replace something already in hand.
		java.util.Set<String> lastResortCategories =
			LastResortIngredients.activeCategories(ReachCraftingConfig.get());
		Comparator<String> byLastResort = Comparator.comparingInt((String itemId) ->
			LastResortIngredients.isLastResort(itemId, lastResortCategories) ? 1 : 0);
		return byAvailableNow
			.thenComparing(byLastResort)
			.thenComparing(byRecipeInputAvailability)
			.thenComparing(byCount)
			.thenComparing(Comparator.naturalOrder());
	}

	private int bestCandidateScore(
		String itemId,
		Map<String, Integer> virtualCounts,
		Set<String> scoringItemIds,
		Map<String, Integer> memo,
		int[] budget
	) {
		int available = virtualCounts.getOrDefault(itemId, 0);
		if (available > 0) {
			return 1_000_000 + available;
		}
		// Memoized values may have been computed on a path where an ancestor
		// truncated a cycle branch to 0; the score is only an ordering
		// heuristic, so that imprecision is an acceptable price for turning
		// an exponential graph walk into a linear one.
		Integer cached = memo.get(itemId);
		if (cached != null) {
			return cached;
		}
		if (!scoringItemIds.add(itemId)) {
			return 0;
		}
		if (--budget[0] < 0) {
			scoringItemIds.remove(itemId);
			return 0;
		}
		try {
			int score = recipesByOutput.getOrDefault(itemId, List.of()).stream()
				.mapToInt(candidate -> candidateScore(candidate, virtualCounts, scoringItemIds, memo, budget))
				.max()
				.orElse(0);
			memo.put(itemId, score);
			return score;
		} finally {
			scoringItemIds.remove(itemId);
		}
	}

	private int candidateScore(
		Candidate candidate,
		Map<String, Integer> virtualCounts,
		Set<String> scoringItemIds,
		Map<String, Integer> memo,
		int[] budget
	) {
		int score = 0;
		for (RecipeIngredientSummary.IngredientSlot slot : candidate.ingredientSummary().slots()) {
			if (slot.isEmpty()) {
				continue;
			}
			int bestSlotScore = slot.itemIds().stream()
				.mapToInt(itemId -> bestCandidateScore(itemId, virtualCounts, scoringItemIds, memo, budget))
				.max()
				.orElse(0);
			if (bestSlotScore <= 0) {
				return 0;
			}
			score += bestSlotScore;
		}
		return score;
	}

	private int bestCandidateInputAvailability(String itemId, Map<String, Integer> virtualCounts) {
		return recipesByOutput.getOrDefault(itemId, List.of()).stream()
			.mapToInt(candidate -> candidate.ingredientSummary().acceptedItemIds().stream()
				.mapToInt(candidateIngredient -> virtualCounts.getOrDefault(candidateIngredient, 0))
				.sum())
			.max()
			.orElse(0);
	}

	private List<Candidate> orderedCandidates(List<Candidate> candidates, Map<String, Integer> virtualCounts) {
		// Estimate each candidate once up front (shared memo + budget); see
		// SCORING_NODE_BUDGET for why the recursion must be bounded.
		Map<Candidate, Integer> costs = new HashMap<>();
		Map<String, Integer> costMemo = new HashMap<>();
		int[] costingBudget = {SCORING_NODE_BUDGET};
		for (Candidate candidate : candidates) {
			costs.put(candidate, estimateCandidateCost(candidate, virtualCounts, new HashSet<>(), costMemo, costingBudget));
		}
		return candidates.stream()
			.sorted(Comparator
				.comparingInt((Candidate candidate) -> costs.getOrDefault(candidate, UNCRAFTABLE_COST))
				.thenComparing(candidate -> itemId(candidate.displayStack())))
			.toList();
	}

	private int estimateCandidateCost(
		Candidate candidate,
		Map<String, Integer> virtualCounts,
		Set<String> costingItemIds,
		Map<String, Integer> memo,
		int[] budget
	) {
		int cost = 1;
		for (RecipeIngredientSummary.IngredientSlot slot : candidate.ingredientSummary().slots()) {
			if (slot.isEmpty()) {
				continue;
			}
			int bestSlotCost = slot.itemIds().stream()
				.mapToInt(itemId -> estimateItemCost(itemId, virtualCounts, costingItemIds, memo, budget))
				.min()
				.orElse(UNCRAFTABLE_COST);
			if (bestSlotCost >= UNCRAFTABLE_COST) {
				return UNCRAFTABLE_COST;
			}
			cost += bestSlotCost;
		}
		return cost;
	}

	private int estimateItemCost(
		String itemId,
		Map<String, Integer> virtualCounts,
		Set<String> costingItemIds,
		Map<String, Integer> memo,
		int[] budget
	) {
		if (virtualCounts.getOrDefault(itemId, 0) > 0) {
			return 0;
		}
		Integer cached = memo.get(itemId);
		if (cached != null) {
			return cached;
		}
		if (!costingItemIds.add(itemId)) {
			return UNCRAFTABLE_COST;
		}
		if (--budget[0] < 0) {
			costingItemIds.remove(itemId);
			return UNCRAFTABLE_COST;
		}
		try {
			int cost = recipesByOutput.getOrDefault(itemId, List.of()).stream()
				.mapToInt(candidate -> estimateCandidateCost(candidate, virtualCounts, costingItemIds, memo, budget))
				.min()
				.orElse(UNCRAFTABLE_COST);
			memo.put(itemId, cost);
			return cost;
		} finally {
			costingItemIds.remove(itemId);
		}
	}

	private Map<String, List<Candidate>> buildRecipeIndex() {
		Map<String, List<Candidate>> index = new LinkedHashMap<>();
		Map<RecipeDisplayId, RecipeDisplayEntry> knownRecipes = ((ClientRecipeBookAccessor) player.getRecipeBook()).getKnown();
		for (RecipeDisplayEntry entry : knownRecipes.values()) {
			addCandidate(index, entry, true);
		}
		// Displays the book already knows, stand-ins included. A stand-in's id
		// is not the server's, so skipping by id alone indexed every stand-in
		// a second time from the server's recipes: twice the candidates per
		// step, and a 22-step chain (magenta cushion) planned in ~300 ms.
		Set<Object> knownDisplays = new java.util.HashSet<>();
		for (RecipeDisplayEntry entry : knownRecipes.values()) {
			knownDisplays.add(entry.display());
		}
		addSynchronizedRecipeCandidates(index, knownRecipes.keySet(), knownDisplays);
		return Map.copyOf(index);
	}

	private void addSynchronizedRecipeCandidates(Map<String, List<Candidate>> index, Set<RecipeDisplayId> knownRecipeIds, Set<Object> knownDisplays) {
		if (minecraft.hasSingleplayerServer() && minecraft.getSingleplayerServer() != null) {
			int added = addRecipeHolderCandidates(
				index,
				knownRecipeIds,
				knownDisplays,
				minecraft.getSingleplayerServer().getRecipeManager().getRecipes()
			);
			ReachCraftingMod.diag("[chain_debug] integrated_recipe_index added={}", added);
			return;
		}

		if (minecraft.getConnection() == null || !(minecraft.getConnection().recipes() instanceof FabricRecipeManager recipeManager)) {
			ReachCraftingMod.diag("[chain_debug] synced_recipe_index unavailable connection={} fabric_recipe_manager={}", minecraft.getConnection() != null, false);
			return;
		}

		int added = addRecipeHolderCandidates(
			index,
			knownRecipeIds,
			knownDisplays,
			recipeManager.getSynchronizedRecipes().recipes()
		);
		ReachCraftingMod.diag("[chain_debug] synced_recipe_index added={}", added);
	}

	private int addRecipeHolderCandidates(
		Map<String, List<Candidate>> index,
		Set<RecipeDisplayId> knownRecipeIds,
		Set<Object> knownDisplays,
		Iterable<RecipeHolder<?>> recipes
	) {
		int displayIndex = 0;
		int added = 0;
		for (RecipeHolder<?> holder : recipes) {
			Recipe<?> recipe = holder.value();
			for (Object display : recipe.display()) {
				RecipeDisplayId displayId = new RecipeDisplayId(displayIndex++);
				if (!(recipe instanceof CraftingRecipe) || knownRecipeIds.contains(displayId) || knownDisplays.contains(display)) {
					continue;
				}
				if (!(display instanceof ShapedCraftingRecipeDisplay) && !(display instanceof ShapelessCraftingRecipeDisplay)) {
					continue;
				}
				RecipeDisplayEntry entry = new RecipeDisplayEntry(
					displayId,
					(net.minecraft.world.item.crafting.display.RecipeDisplay) display,
					java.util.OptionalInt.empty(),
					recipe.recipeBookCategory(),
					java.util.Optional.empty()
				);
				if (addCandidate(index, entry, false)) {
					added++;
				}
			}
		}
		ReachCraftingMod.diag("[chain_debug] recipe_holder_index scanned_displays={} added={}", displayIndex, added);
		return added;
	}

	private boolean addCandidate(Map<String, List<Candidate>> index, RecipeDisplayEntry entry, boolean executable) {
		if (!fitsCurrentGrid(entry)) {
			return false;
		}
		ItemStack output = RecipeVariantResolver.resolveDisplayStack(entry.display(), context);
		if (output.isEmpty()) {
			return false;
		}
		RecipeIngredientSummary summary = RecipeIngredientSummary.fromDisplay(entry.display(), context);
		if (summary.slots().isEmpty() || summary.slots().stream().allMatch(RecipeIngredientSummary.IngredientSlot::isEmpty)) {
			return false;
		}
		index.computeIfAbsent(itemId(output), ignored -> new ArrayList<>())
			.add(new Candidate(entry.id(), executable ? resolveCollection(entry.id()) : null, summary, output, executable));
		return true;
	}

	private boolean fitsCurrentGrid(RecipeDisplayEntry entry) {
		if (entry.display() instanceof ShapedCraftingRecipeDisplay shaped) {
			if (gridSlotCount == 4) {
				return shaped.width() <= 2 && shaped.height() <= 2;
			}
			return gridSlotCount == 9 && shaped.width() <= 3 && shaped.height() <= 3;
		}
		if (entry.display() instanceof ShapelessCraftingRecipeDisplay shapeless) {
			return shapeless.ingredients().size() <= gridSlotCount;
		}
		return false;
	}

	private RecipeCollection resolveCollection(RecipeDisplayId recipeId) {
		for (RecipeCollection collection : player.getRecipeBook().getCollections()) {
			if (collection.getRecipes().stream().anyMatch(entry -> entry.id().equals(recipeId))) {
				return collection;
			}
		}
		return null;
	}

	private static String itemId(ItemStack stack) {
		return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
	}

	private static void subtract(Map<String, Integer> counts, String itemId, int count) {
		int current = counts.getOrDefault(itemId, 0);
		if (current <= count) {
			counts.remove(itemId);
		} else {
			counts.put(itemId, current - count);
		}
	}

	private static String formatCandidates(List<Candidate> candidates) {
		if (candidates.isEmpty()) {
			return "<none>";
		}
		StringJoiner joiner = new StringJoiner(", ");
		for (Candidate candidate : candidates) {
			joiner.add(candidate.recipeId() + "->" + ContainerUtils.formatStack(candidate.displayStack()) + (candidate.executable() ? "" : "(synced)"));
		}
		return joiner.toString();
	}

	private static String formatSteps(List<ChainCraftPlan.Step> steps) {
		if (steps.isEmpty()) {
			return "<none>";
		}
		StringJoiner joiner = new StringJoiner(" | ");
		for (ChainCraftPlan.Step step : steps) {
			joiner.add(step.recipeId() + "x" + step.recipeCopies() + "->" + ContainerUtils.formatStack(step.displayStack()));
		}
		return joiner.toString();
	}

	private static final class PlanningState {
		private final Map<String, Integer> counts;
		private final LinkedHashMap<StepKey, ScheduledCraft> scheduledCrafts;

		private PlanningState(Map<String, Integer> counts, LinkedHashMap<StepKey, ScheduledCraft> scheduledCrafts) {
			this.counts = counts;
			this.scheduledCrafts = scheduledCrafts;
		}

		private PlanningState copy() {
			return new PlanningState(new LinkedHashMap<>(counts), copyScheduledCrafts(scheduledCrafts));
		}

		private void replaceWith(PlanningState other) {
			counts.clear();
			counts.putAll(other.counts);
			scheduledCrafts.clear();
			scheduledCrafts.putAll(copyScheduledCrafts(other.scheduledCrafts));
		}

		private void schedule(Candidate candidate, int recipeCopies, boolean finalStep, Map<String, Integer> requiredInputs) {
			StepKey key = StepKey.from(candidate, finalStep);
			ScheduledCraft existing = scheduledCrafts.get(key);
			if (existing == null) {
				scheduledCrafts.put(key, new ScheduledCraft(candidate, recipeCopies, finalStep, requiredInputs));
				return;
			}
			existing.addCopies(recipeCopies, requiredInputs);
		}

		private List<ChainCraftPlan.Step> toSteps(boolean allowNearby) {
			List<ChainCraftPlan.Step> steps = new ArrayList<>();
			for (ScheduledCraft scheduledCraft : orderedScheduledCrafts()) {
				steps.add(scheduledCraft.toStep(allowNearby));
			}
			return List.copyOf(steps);
		}

		private List<ScheduledCraft> orderedScheduledCrafts() {
			List<ScheduledCraft> crafts = new ArrayList<>(scheduledCrafts.values());
			Map<String, Integer> outputOrder = new LinkedHashMap<>();
			for (int i = 0; i < crafts.size(); i++) {
				outputOrder.putIfAbsent(itemId(crafts.get(i).candidate.displayStack()), i);
			}

			List<ScheduledCraft> ordered = new ArrayList<>();
			Set<ScheduledCraft> emitted = new HashSet<>();
			while (ordered.size() < crafts.size()) {
				ScheduledCraft next = crafts.stream()
					.filter(craft -> !emitted.contains(craft))
					.filter(craft -> dependenciesSatisfied(craft, outputOrder, emitted, crafts))
					.min(Comparator
						.comparingInt((ScheduledCraft craft) -> craft.finalStep ? 1 : 0)
						.thenComparingInt(craft -> flexibleIngredientSlotCount(craft.candidate.ingredientSummary()))
						.thenComparingInt(crafts::indexOf))
					.orElse(null);
				if (next == null) {
					crafts.stream()
						.filter(craft -> !emitted.contains(craft))
						.forEach(ordered::add);
					break;
				}
				emitted.add(next);
				ordered.add(next);
			}
			return List.copyOf(ordered);
		}

		private static boolean dependenciesSatisfied(
			ScheduledCraft craft,
			Map<String, Integer> outputOrder,
			Set<ScheduledCraft> emitted,
			List<ScheduledCraft> crafts
		) {
			Set<String> dependencyOutputs = dependencyOutputIds(craft.candidate.ingredientSummary(), outputOrder);
			for (ScheduledCraft other : crafts) {
				if (other == craft || emitted.contains(other)) {
					continue;
				}
				if (dependencyOutputs.contains(itemId(other.candidate.displayStack()))) {
					return false;
				}
			}
			return true;
		}

		private static Set<String> dependencyOutputIds(RecipeIngredientSummary summary, Map<String, Integer> outputOrder) {
			Set<String> dependencies = new HashSet<>();
			for (RecipeIngredientSummary.IngredientSlot slot : summary.slots()) {
				if (slot.isEmpty()) {
					continue;
				}
				for (String itemId : slot.itemIds()) {
					if (outputOrder.containsKey(itemId)) {
						dependencies.add(itemId);
					}
				}
			}
			return dependencies;
		}

		private static int flexibleIngredientSlotCount(RecipeIngredientSummary summary) {
			int count = 0;
			for (RecipeIngredientSummary.IngredientSlot slot : summary.slots()) {
				if (!slot.isEmpty() && !slot.isExact()) {
					count++;
				}
			}
			return count;
		}

		private static LinkedHashMap<StepKey, ScheduledCraft> copyScheduledCrafts(LinkedHashMap<StepKey, ScheduledCraft> source) {
			LinkedHashMap<StepKey, ScheduledCraft> copy = new LinkedHashMap<>();
			for (Map.Entry<StepKey, ScheduledCraft> entry : source.entrySet()) {
				copy.put(entry.getKey(), entry.getValue().copy());
			}
			return copy;
		}
	}

	private static final class ScheduledCraft {
		private final Candidate candidate;
		private final boolean finalStep;
		private final Map<String, Integer> requiredInputs;
		private int recipeCopies;

		private ScheduledCraft(Candidate candidate, int recipeCopies, boolean finalStep, Map<String, Integer> requiredInputs) {
			this.candidate = candidate;
			this.recipeCopies = Math.max(recipeCopies, 1);
			this.finalStep = finalStep;
			this.requiredInputs = new LinkedHashMap<>(requiredInputs);
		}

		private void addCopies(int copies, Map<String, Integer> additionalRequiredInputs) {
			recipeCopies += Math.max(copies, 1);
			for (Map.Entry<String, Integer> entry : additionalRequiredInputs.entrySet()) {
				requiredInputs.merge(entry.getKey(), entry.getValue(), Integer::sum);
			}
		}

		private ScheduledCraft copy() {
			return new ScheduledCraft(candidate, recipeCopies, finalStep, requiredInputs);
		}

		private ChainCraftPlan.Step toStep(boolean allowNearby) {
			return new ChainCraftPlan.Step(
				candidate.recipeId(),
				candidate.collection(),
				candidate.displayStack(),
				candidate.ingredientSummary(),
				requiredInputs,
				recipeCopies,
				allowNearby,
				finalStep
			);
		}
	}

	private record StepKey(
		RecipeDisplayId recipeId,
		String outputItemId,
		int outputCount,
		String ingredientSummary,
		boolean finalStep
	) {
		private static StepKey from(Candidate candidate, boolean finalStep) {
			return new StepKey(
				candidate.recipeId(),
				itemId(candidate.displayStack()),
				Math.max(candidate.displayStack().getCount(), 1),
				candidate.ingredientSummary().compactSummary(),
				finalStep
			);
		}
	}

	private record Candidate(
		RecipeDisplayId recipeId,
		RecipeCollection collection,
		RecipeIngredientSummary ingredientSummary,
		ItemStack displayStack,
		boolean executable
	) {
		private Candidate {
			displayStack = displayStack.copy();
		}
	}
}
