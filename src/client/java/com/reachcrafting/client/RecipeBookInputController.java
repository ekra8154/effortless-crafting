package com.reachcrafting.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.reachcrafting.client.mixin.ClientRecipeBookAccessor;
import java.util.Map;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeButton;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

final class RecipeBookInputController {
	private static final RecipeBookInputController INSTANCE = new RecipeBookInputController();
	private static final int MODIFIER_RELEASE_GRACE_TICKS = 2;
	private static final int MODIFIER_RELEASE_WINDOW_TICKS = MODIFIER_RELEASE_GRACE_TICKS + 1;

	/**
	 * Owns all held-recipe queue semantics, including visible-count fallback,
	 * queued zero state, release behavior, and per-recipe wrap limits.
	 */
	private final HeldRecipeQueueState state = new HeldRecipeQueueState();

	private RecipeBookInputController() {
	}

	static RecipeBookInputController getInstance() {
		return INSTANCE;
	}

	void init() {
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (!ReachCraftingConfig.get().enabled()) {
				state.clear();
				return;
			}
			boolean controlDown = RecipeBookFocusManager.isControlKeyDown(client);
			boolean shiftDown = RecipeBookFocusManager.isShiftKeyDown(client);
			boolean altDown = RecipeBookFocusManager.isAltKeyDown(client);
			boolean spaceDown = RecipeBookFocusManager.isSpaceKeyDown(client);
			updateModifierReleaseWindows(controlDown, shiftDown, altDown);

			if (controlDown || shiftDown || (altDown && ReachCraftingConfig.get().altAsRequestKey())) {
				RecipeBookFocusManager.defocusRecipeBookSearch(client, state);
			} else if (state.wasSearchBoxFocusedByMod()
				&& !spaceDown
				&& state.pendingHeldRecipe() == null
				&& state.replayBatch() == null
				&& !NearbyContainerDryRun.isActiveSessionRunning()) {
				RecipeBookFocusManager.refocusRecipeBookSearch(client, state);
			}

			if (state.pendingHeldRecipe() != null) {
				// The queue cap depends on the current mode (bulk allows far
				// more than the plain limit), so re-validate every tick: if
				// bulk is disabled while a count is queued, clamp it back to
				// what the active mode may fire instead of letting a stale
				// bulk-sized request execute without bulk's fit protection.
				int queueLimit = resolveQueueLimit(client, state.pendingHeldRecipe().action());
				if (state.pendingHeldRecipe().clickCount() > queueLimit) {
					com.reachcrafting.ReachCraftingMod.diag(
						"[recipe_input] queued_count_clamped from={} to={} bulk_enabled={}",
						state.pendingHeldRecipe().clickCount(),
						queueLimit,
						AutoCraftController.isBulkModeEnabled()
					);
					state.setPendingHeldRecipe(new RecipeBookClickCapture.PendingHeldRecipe(
						state.pendingHeldRecipe().action(),
						queueLimit,
						queueLimit >= 2
					));
				}
				ModifierState activeModifiers = currentModifierState(controlDown, shiftDown, altDown);
				boolean anyRelevantReleaseThisTick = (state.wasControlDown() && !controlDown)
					|| (state.wasShiftDown() && !shiftDown)
					|| (ReachCraftingConfig.get().altAsRequestKey() && state.wasAltDown() && !altDown);

				if (anyRelevantReleaseThisTick) {
					state.setWasModifierReleasedWhileSpaceHeld(true);
				}

				if (state.wasModifierReleasedWhileSpaceHeld() && !activeModifiers.anyHeld() && !spaceDown) {
					releasePendingHeldRecipe(activeModifiers);
					state.setWasModifierReleasedWhileSpaceHeld(false);
				}
			} else {
				state.setWasModifierReleasedWhileSpaceHeld(false);
			}

			state.setWasControlDown(controlDown);
			state.setWasShiftDown(shiftDown);
			state.setWasAltDown(altDown);

			if (state.replayDelayTicks() > 0) {
				state.decrementReplayDelayTicks();
			} else {
				processReplayBatch(client);
			}

			decrementModifierReleaseWindows(controlDown, shiftDown, altDown);

			if (!controlDown && !shiftDown && !altDown && !ReachCraftingConfig.get().reachCraftHoldAndRelease()) {
				state.setPendingHeldRecipe(null);
			}
		});
		ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
			ScreenMouseEvents.allowMouseClick(screen).register((currentScreen, event) -> {
				if (!ReachCraftingConfig.get().enabled()) {
					return true;
				}
				if (event.button() != InputConstants.MOUSE_BUTTON_RIGHT) {
					return true;
				}
				RecipeBookClickCapture.HeldRecipeAction action = RecipeBookFocusManager.findHoveredHeldRecipeAction(currentScreen, event.x(), event.y());
				return action == null || !clearHeldRecipe(action);
			});
			ScreenMouseEvents.allowMouseScroll(screen).register((currentScreen, mouseX, mouseY, horizontalAmount, verticalAmount) -> {
				if (!ReachCraftingConfig.get().enabled()) {
					return true;
				}
				if (handleHeldRecipeScroll(currentScreen, mouseX, mouseY, verticalAmount)) {
					return false;
				}
				if (ScrollToPullHandler.handleScroll(currentScreen, mouseX, mouseY, verticalAmount)) {
					return false;
				}
				if (RecipeBookScrollPaging.handle(currentScreen, mouseX, mouseY, verticalAmount)) {
					return false;
				}
				return true;
			});
		});
	}

	void onRecipeButtonClicked(
		RecipeDisplayId recipeId,
		net.minecraft.client.gui.screens.recipebook.RecipeCollection collection,
		ItemStack displayStack,
		int mouseButton,
		boolean shiftModifierDown,
		boolean ctrlModifierDown,
		boolean altModifierDown,
		boolean explicitVariantSelection
	) {
		// A fresh click is a new request: a queue preview's commitment from an
		// earlier release that never placed must not attach itself to it.
		GridPreview.clearCommitment();
		PromptExpectation.clear();
		if (!ReachCraftingConfig.get().enabled()) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		Screen screen = minecraft.gui.screen();
		if (!(screen instanceof InventoryScreen) && !(screen instanceof CraftingScreen)) {
			return;
		}
		if (VirtualRetrievalRecipeBookEntries.isSyntheticRecipeId(recipeId)) {
			// The button's display stack can be empty right after a book
			// refresh (a finished session forces one); the entry itself still
			// knows its item, so resolve from the collection instead of
			// refusing the click.
			ItemStack syntheticStack = displayStack != null && !displayStack.isEmpty()
				? displayStack.copy()
				: syntheticDisplayStack(minecraft, collection, recipeId);
			int requestedCount = VirtualRetrievalRecipeBookEntries.requestCountForSynthetic(syntheticStack, shiftModifierDown);
			com.reachcrafting.ReachCraftingMod.diag(
				"[recipe_input] synthetic_click recipe={} button_stack={} resolved_stack={} shift={} collection_ids={}",
				recipeId,
				ContainerUtils.formatStack(displayStack != null ? displayStack : ItemStack.EMPTY),
				ContainerUtils.formatStack(syntheticStack),
				shiftModifierDown,
				collection == null ? "null" : collection.getRecipes().stream().map(entry -> String.valueOf(entry.id().index())).toList()
			);
			VirtualRetrievalRecipeBookEntries.startRetrievalForSynthetic(recipeId, syntheticStack, requestedCount);
			return;
		}
		LocalPlayer player = minecraft.player;
		if (player == null || minecraft.level == null) {
			return;
		}
		if (state.replayBatch() != null) {
			return;
		}

		if (shiftModifierDown || ctrlModifierDown || (altModifierDown && ReachCraftingConfig.get().altAsRequestKey())) {
			RecipeBookFocusManager.defocusRecipeBookSearch(minecraft);
		}

		boolean retrievalRequested = ExistingOutputRetrievalController.isEnabled();
		boolean autoCraftRequested = !retrievalRequested && altModifierDown && ReachCraftingConfig.get().altAsRequestKey();
		boolean maxCraftRequested = shiftModifierDown;
		boolean craftAll = maxCraftRequested;
		boolean allowNearbyChests = ReachCraftingConfig.get().enableNearbyContainerUsage()
			&& (ctrlModifierDown || retrievalRequested || ReachCraftingConfig.get().nearbyAlwaysAllowed());
		boolean refillableBulkMaxMode = maxCraftRequested && AutoCraftController.isBulkModeEnabled();
		int requestedClicks = maxCraftRequested
			? resolveMaxCraftRequestCount(minecraft, player, recipeId, collection, displayStack, explicitVariantSelection, allowNearbyChests)
			: 1;
		com.reachcrafting.ReachCraftingMod.diag(
			"[recipe_input] mod_click recipe={} explicit_variant={} auto_requested={} instant_setting={} max_requested={} allow_nearby={} requested_clicks={} grid_empty={}",
			recipeId,
			explicitVariantSelection,
			autoCraftRequested,
			ReachCraftingConfig.get().altClickInstantCraft(),
			maxCraftRequested,
			allowNearbyChests,
			requestedClicks,
			ContainerUtils.isGridEmpty(player.containerMenu)
		);

		if (!retrievalRequested && shouldQueueHeldRecipe(minecraft, maxCraftRequested, autoCraftRequested) && state.replayBatch() == null) {
			if (autoCraftRequested) {
				AutoCraftController.consumeQuickCraft();
			}
			queueHeldRecipe(recipeId, collection, displayStack, mouseButton, explicitVariantSelection, requestedClicks);
			return;
		}

		if (!retrievalRequested && DynamicAutoCraft.applies(autoCraftRequested, ctrlModifierDown)) {
			allowNearbyChests = DynamicAutoCraft.allowNearby(
				minecraft,
				new RecipeBookClickCapture.HeldRecipeAction(
					recipeId,
					collection,
					displayStack != null ? displayStack.copy() : ItemStack.EMPTY,
					mouseButton,
					explicitVariantSelection
				),
				1,
				maxCraftRequested
			);
		}
		if (!retrievalRequested && !maxCraftRequested && ReachCraftingConfig.get().showCraftabilityIndicators()) {
			// An orange dot on the recipe already said "chain craft". The chain
			// cache refreshes in the background; settle it first, as the chain
			// gate does, so a click right after the inventory changed reads
			// the dot it now shows.
			ChainCraftabilityCache.refreshNow(minecraft);
			RecipeButtonNearbyIndicator.IndicatorState shownState = RecipeButtonNearbyIndicator.stateFor(recipeId, collection, displayStack);
			if (shownState == RecipeButtonNearbyIndicator.IndicatorState.CHAIN_LOCAL
				|| shownState == RecipeButtonNearbyIndicator.IndicatorState.CHAIN_NEARBY) {
				PromptExpectation.recordChainClick(displayStack);
			}
		}
		if (autoCraftRequested) {
			AutoCraftController.consumeQuickCraft();
		}
		if (!retrievalRequested) {
			AutoCraftController.armHoldSessionForCurrentRequest(autoCraftRequested);
		}
		com.reachcrafting.ReachCraftingMod.diag(
			"[recipe_input] execute_mod_click recipe={} explicit_variant={} auto_enabled={} bulk_enabled={} retrieval_enabled={}",
			recipeId,
			explicitVariantSelection,
			AutoCraftController.isEnabled(),
			AutoCraftController.isBulkModeEnabled(),
			retrievalRequested
		);

		// Same ring exemption as scheduleReplay: a fresh click over this
		// recipe's staged ring (e.g. a session restart) must reuse it, not
		// dump it to inventory and rebuild (~20 wasted clicks + grid churn).
		if (!ContainerUtils.isGridEmpty(player.containerMenu)
			&& !GridTopUp.isRingForRecipe(minecraft, player, recipeId, collection)) {
			ContainerUtils.flushCraftingGrid(minecraft, allowNearbyChests, true);
			state.setReplayDelayTicks(1);
			RecipeBookClickCapture.HeldRecipeAction action = new RecipeBookClickCapture.HeldRecipeAction(
				recipeId,
				collection,
				displayStack != null ? displayStack.copy() : ItemStack.EMPTY,
				mouseButton,
				explicitVariantSelection
			);
			state.setReplayBatch(new RecipeBookClickCapture.ReplayBatch(action, requestedClicks, allowNearbyChests, craftAll, refillableBulkMaxMode, autoCraftRequested));
			return;
		}

		RecipeClickExecutor.executeRecipeButtonClick(
			minecraft,
			player,
			screen,
			recipeId,
			collection,
			displayStack,
			mouseButton,
			craftAll,
			allowNearbyChests,
			false,
			explicitVariantSelection,
			requestedClicks,
			refillableBulkMaxMode,
			autoCraftRequested,
			false,
			state
		);
	}

	/**
	 * The clicked entry's own output. Retrieval mode's variant overlay is a
	 * collection of one synthetic entry per colour and passes no display
	 * stack, so this must be the entry whose id was clicked, never the first.
	 */
	private static ItemStack syntheticDisplayStack(Minecraft minecraft, net.minecraft.client.gui.screens.recipebook.RecipeCollection collection, RecipeDisplayId recipeId) {
		if (minecraft.level == null || collection == null || collection.getRecipes().isEmpty()) {
			return ItemStack.EMPTY;
		}
		ContextMap context = SlotDisplayContext.fromLevel(minecraft.level);
		for (RecipeDisplayEntry entry : collection.getRecipes()) {
			if (entry.id().equals(recipeId)) {
				return RecipeVariantResolver.resolveDisplayStack(entry.display(), context);
			}
		}
		return ItemStack.EMPTY;
	}

	void onVanillaRecipeButtonClicked(
		RecipeDisplayId recipeId,
		net.minecraft.client.gui.screens.recipebook.RecipeCollection collection,
		ItemStack displayStack,
		boolean explicitVariantSelection,
		boolean altModifierDown
	) {
		if (!ReachCraftingConfig.get().enabled()) {
			return;
		}
		if (RecipeBookClickCapture.consumeSuppressedVanillaRecipeClick()) {
			com.reachcrafting.ReachCraftingMod.diag(
				"[recipe_input] suppressed vanilla_click recipe={} explicit_variant={}",
				recipeId,
				explicitVariantSelection
			);
			return;
		}
		ReachCraftingConfig.get().noteRecentRecipe(recipeId);
		boolean autoCraftRequested = altModifierDown && ReachCraftingConfig.get().altAsRequestKey();
		if (autoCraftRequested) {
			AutoCraftController.consumeQuickCraft();
		}
		AutoCraftController.armHoldSessionForCurrentRequest(autoCraftRequested);
		com.reachcrafting.ReachCraftingMod.diag(
			"[recipe_input] vanilla_click recipe={} explicit_variant={} auto_requested={} auto_enabled={} bulk_enabled={}",
			recipeId,
			explicitVariantSelection,
			autoCraftRequested,
			AutoCraftController.isEnabled(),
			AutoCraftController.isBulkModeEnabled()
		);
		if (!AutoCraftController.isEnabled()) {
			if (explicitVariantSelection) {
				RecipeClickExecutor.tryCloseOverlayAfterRelease();
			}
			return;
		}

		Minecraft minecraft = Minecraft.getInstance();
		LocalPlayer player = minecraft.player;
		if (player == null || minecraft.level == null || recipeId == null || collection == null) {
			return;
		}

		ItemStack expectedStack = RecipeClickExecutor.resolveExpectedOutputStack(
			minecraft,
			player,
			recipeId,
			collection,
			displayStack,
			explicitVariantSelection
		);
		ContainerUtils.scheduleAutoMove(expectedStack);
		if (explicitVariantSelection) {
			RecipeClickExecutor.tryCloseOverlayAfterRelease();
		}
	}

	boolean onRecipeButtonRightClicked(
		RecipeDisplayId recipeId,
		net.minecraft.client.gui.screens.recipebook.RecipeCollection collection,
		ItemStack displayStack,
		boolean explicitVariantSelection
	) {
		if (!ReachCraftingConfig.get().enabled() || recipeId == null || collection == null) {
			return false;
		}
		return clearHeldRecipe(new RecipeBookClickCapture.HeldRecipeAction(
			recipeId,
			collection,
			displayStack != null ? displayStack.copy() : ItemStack.EMPTY,
			InputConstants.MOUSE_BUTTON_LEFT,
			explicitVariantSelection
		));
	}

	QueuedRecipeCountState getQueuedCountState(
		RecipeDisplayId recipeId,
		net.minecraft.client.gui.screens.recipebook.RecipeCollection collection,
		boolean explicitVariantSelection
	) {
		if (ReachCraftingConfig.get().inputCounterVisibility() == ReachCraftingConfig.InputCounterVisibility.DISABLED
			|| !ReachCraftingConfig.get().reachCraftHoldAndRelease()
			|| recipeId == null
			|| collection == null) {
			return QueuedRecipeCountState.hidden();
		}

		if (state.pendingHeldRecipe() != null && matchesAction(state.pendingHeldRecipe().action(), recipeId, collection, explicitVariantSelection)) {
			return QueuedRecipeCountState.visible(
				state.pendingHeldRecipe().clickCount(),
				true,
				resolvePendingOutputStack(Minecraft.getInstance())
			);
		}

		Minecraft minecraft = Minecraft.getInstance();
		if (!shouldShowCurrentRecipeCount(minecraft)) {
			return QueuedRecipeCountState.hidden();
		}

		int currentCount = RecipeClickExecutor.resolveGridMatchedCount(minecraft, recipeId, collection, explicitVariantSelection);
		if (currentCount <= 0) {
			return QueuedRecipeCountState.hidden();
		}

		return QueuedRecipeCountState.visible(currentCount, false, ItemStack.EMPTY);
	}

	QueuedRecipeCountState getQueuedCountState(RecipeButton button) {
		if (button == null || button.getCollection() == null || button.getCurrentRecipe() == null) {
			return QueuedRecipeCountState.hidden();
		}
		return getQueuedCountState(button.getCurrentRecipe(), button.getCollection(), false);
	}

	int getHeldQueuedCount(
		RecipeDisplayId recipeId,
		net.minecraft.client.gui.screens.recipebook.RecipeCollection collection,
		boolean explicitVariantSelection
	) {
		return getQueuedCountState(recipeId, collection, explicitVariantSelection).displayedCount();
	}

	int getHeldQueuedCount(RecipeButton button) {
		return getQueuedCountState(button).displayedCount();
	}

	void tryCloseOverlayAfterRelease() {
		RecipeClickExecutor.tryCloseOverlayAfterRelease();
	}

	void refocusRecipeBookSearch(Minecraft minecraft) {
		RecipeBookFocusManager.refocusRecipeBookSearch(minecraft, state);
	}

	void defocusRecipeBookSearch(Minecraft minecraft) {
		RecipeBookFocusManager.defocusRecipeBookSearch(minecraft);
	}

	RecipeBookClickCapture.PendingHeldRecipe getPendingHeldRecipe() {
		return state.pendingHeldRecipe();
	}

	RecipeBookClickCapture.ReplayBatch getReplayBatch() {
		return state.replayBatch();
	}

	boolean isInputQueueActive() {
		return state.pendingHeldRecipe() != null || state.replayBatch() != null;
	}

	boolean isAltRequestActive() {
		return state.pendingHeldRecipe() != null && currentModifierState().altRequested();
	}

	void clearInputQueue() {
		state.setPendingHeldRecipe(null);
		state.setReplayBatch(null);
		state.setWasModifierReleasedWhileSpaceHeld(false);
		
		Minecraft minecraft = Minecraft.getInstance();
		if (ReachCraftingConfig.get().inputCounterVisibility() == ReachCraftingConfig.InputCounterVisibility.ALWAYS_SHOW
			&& minecraft.player != null
			&& !ContainerUtils.isGridEmpty(minecraft.player.containerMenu)) {
			ContainerUtils.flushCraftingGrid(minecraft, true, true);
		}
	}

	void scheduleReplay(RecipeBookClickCapture.HeldRecipeAction action, int remainingClicks, boolean allowNearby, boolean craftAll, boolean refillableBulkMaxMode) {
		scheduleReplay(action, remainingClicks, allowNearby, craftAll, refillableBulkMaxMode, true);
	}

	void scheduleReplay(RecipeBookClickCapture.HeldRecipeAction action, int remainingClicks, boolean allowNearby, boolean craftAll, boolean refillableBulkMaxMode, boolean autoCraftRequested) {
		scheduleReplay(action, remainingClicks, allowNearby, craftAll, refillableBulkMaxMode, autoCraftRequested, false);
	}

	void scheduleReplay(RecipeBookClickCapture.HeldRecipeAction action, int remainingClicks, boolean allowNearby, boolean craftAll, boolean refillableBulkMaxMode, boolean autoCraftRequested, boolean retrievalDone) {
		if (!ReachCraftingConfig.get().enabled() || action == null || remainingClicks <= 0) {
			return;
		}

		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null) {
			return;
		}

		if (!ContainerUtils.isGridEmpty(minecraft.player.containerMenu)
			&& !GridTopUp.isRingForRecipe(minecraft, minecraft.player, action.recipeId(), action.collection())) {
			com.reachcrafting.ReachCraftingMod.diag(
				"[recipe_replay] flushing grid before replay remainingClicks={} allowNearby={} craftAll={} refillable={} bulkActive={}",
				remainingClicks,
				allowNearby,
				craftAll,
				refillableBulkMaxMode,
				BulkAutoCraftController.isActive()
			);
			ContainerUtils.flushCraftingGrid(minecraft, allowNearby, true);
			// During bulk mode, use a longer delay to let the server process
			// the THROW + flush and sync grid state back. This allows us to
			// see and eject byproducts (e.g. glass bottles) that appear in
			// the grid server-side before handlePlaceRecipe clears them.
			if (AutoCraftController.isBulkModeEnabled() && BulkAutoCraftController.isActive()) {
				state.setReplayDelayTicks(1);
			} else {
				state.setReplayDelayTicks(1);
			}
		}

		com.reachcrafting.ReachCraftingMod.diag(
			"[recipe_replay] scheduleReplay remainingClicks={} allowNearby={} craftAll={} refillable={} recipe={}",
			remainingClicks,
			allowNearby,
			craftAll,
			refillableBulkMaxMode,
			action.recipeId()
		);
		state.setReplayBatch(new RecipeBookClickCapture.ReplayBatch(action, remainingClicks, allowNearby, craftAll, refillableBulkMaxMode, autoCraftRequested, retrievalDone));
	}

	boolean hasPendingHeldRecipe(
		RecipeDisplayId recipeId,
		net.minecraft.client.gui.screens.recipebook.RecipeCollection collection,
		boolean explicitVariantSelection
	) {
		if (state.pendingHeldRecipe() == null) {
			return false;
		}
		return matchesAction(state.pendingHeldRecipe().action(), recipeId, collection, explicitVariantSelection);
	}

	ItemStack resolvePendingOutputStack(Minecraft minecraft) {
		if (state.pendingHeldRecipe() == null) {
			return ItemStack.EMPTY;
		}

		RecipeBookClickCapture.HeldRecipeAction action = state.pendingHeldRecipe().action();
		if (VirtualRetrievalRecipeBookEntries.isSyntheticRecipeId(action.recipeId())) {
			return action.displayStack().isEmpty() ? ItemStack.EMPTY : action.displayStack().copy();
		}

		if (minecraft.level == null || minecraft.player == null) {
			return ItemStack.EMPTY;
		}

		Map<RecipeDisplayId, RecipeDisplayEntry> knownRecipes = ((ClientRecipeBookAccessor) minecraft.player.getRecipeBook()).getKnown();
		RecipeDisplayEntry entry = knownRecipes.get(action.recipeId());
		if (entry == null) {
			return action.displayStack().isEmpty() ? ItemStack.EMPTY : action.displayStack().copy();
		}

		ContextMap context = SlotDisplayContext.fromLevel(minecraft.level);
		return RecipeVariantResolver.resolveDisplayStack(entry.display(), context);
	}

	private boolean shouldQueueHeldRecipe(Minecraft minecraft, boolean maxCraftRequested, boolean autoCraftRequested) {
		// The Alt quick-craft yields to an active click queue: insta-crafting
		// mid-queue crafted x+1 immediately, left the queued count dangling,
		// and the release then replayed the leftovers as a phantom max craft.
		// With any recipe queued, an Alt+click is just another +1 on the queue.
		if (autoCraftRequested
			&& ReachCraftingConfig.get().altClickInstantCraft()
			&& state.pendingHeldRecipe() == null) {
			return false;
		}
		return ReachCraftingConfig.get().reachCraftHoldAndRelease()
			&& !maxCraftRequested
			&& (RecipeBookFocusManager.isControlKeyDown(minecraft)
				|| RecipeBookFocusManager.isShiftKeyDown(minecraft)
				|| (ReachCraftingConfig.get().altAsRequestKey() && RecipeBookFocusManager.isAltKeyDown(minecraft)));
	}

	private int resolveMaxCraftRequestCount(
		Minecraft minecraft,
		LocalPlayer player,
		RecipeDisplayId recipeId,
		net.minecraft.client.gui.screens.recipebook.RecipeCollection collection,
		ItemStack displayStack,
		boolean explicitVariantSelection,
		boolean allowNearbyChests
	) {
		if (AutoCraftController.isBulkModeEnabled()) {
			return RecipeClickExecutor.bulkRecipeQueueLimit();
		}
		// Retrieval is never capped: Shift means "all of it", and the session
		// stops on its own when nearby stock runs out (or ejects when full).
		if (ExistingOutputRetrievalController.isEnabled()) {
			return RecipeClickExecutor.bulkRecipeQueueLimit();
		}

		ItemStack expectedOutput = RecipeClickExecutor.resolveExpectedOutputStack(
			minecraft,
			player,
			recipeId,
			collection,
			displayStack,
			explicitVariantSelection
		);
		if (!expectedOutput.isEmpty()) {
			return Math.max(expectedOutput.getMaxStackSize(), 1);
		}

		return Math.max(RecipeClickExecutor.resolveRecipeQueueLimit(minecraft, recipeId, collection), 1);
	}

	private void queueHeldRecipe(
		RecipeDisplayId recipeId,
		net.minecraft.client.gui.screens.recipebook.RecipeCollection collection,
		ItemStack displayStack,
		int mouseButton,
		boolean explicitVariantSelection,
		int initialCount
	) {
		RecipeBookClickCapture.HeldRecipeAction action = new RecipeBookClickCapture.HeldRecipeAction(
			recipeId,
			collection,
			displayStack != null ? displayStack.copy() : ItemStack.EMPTY,
			mouseButton,
			explicitVariantSelection
		);

		if (state.pendingHeldRecipe() == null) {
			if (initialCount <= 0) {
				state.setPendingHeldRecipe(null);
				return;
			}
			state.setPendingHeldRecipe(new RecipeBookClickCapture.PendingHeldRecipe(action, initialCount, initialCount >= 2));
			return;
		}

		if (state.pendingHeldRecipe().action().sameRecipe(action)) {
			int delta = RecipeBookFocusManager.isSpaceKeyDown(Minecraft.getInstance()) ? 16 : 1;
			int updatedCount = wrapQueuedCount(Minecraft.getInstance(), action, state.pendingHeldRecipe().clickCount(), delta);
			state.setPendingHeldRecipe(new RecipeBookClickCapture.PendingHeldRecipe(action, updatedCount, updatedCount >= 2));
			return;
		}

		if (!state.pendingHeldRecipe().locked()) {
			int newInitialCount = nextQueuedCountFromCurrentState(Minecraft.getInstance(), action, 1);
			if (newInitialCount <= 0) {
				state.setPendingHeldRecipe(null);
				return;
			}
			state.setPendingHeldRecipe(new RecipeBookClickCapture.PendingHeldRecipe(action, newInitialCount, newInitialCount >= 2));
		}
	}

	/**
	 * Dev harness only: queue {@code count} of a recipe and release it as one
	 * request, the way a Ctrl+scroll accumulation followed by the key release
	 * does. Goes through the same clamp and replay so the queue limit is
	 * exercised, not bypassed.
	 */
	void harnessQueueAndRelease(
		RecipeDisplayId recipeId,
		net.minecraft.client.gui.screens.recipebook.RecipeCollection collection,
		ItemStack displayStack,
		int count
	) {
		harnessQueueAndRelease(recipeId, collection, displayStack, count, false, false);
	}

	void harnessQueueAndRelease(
		RecipeDisplayId recipeId,
		net.minecraft.client.gui.screens.recipebook.RecipeCollection collection,
		ItemStack displayStack,
		int count,
		boolean ctrl,
		boolean alt
	) {
		Minecraft minecraft = Minecraft.getInstance();
		RecipeBookClickCapture.HeldRecipeAction action = new RecipeBookClickCapture.HeldRecipeAction(
			recipeId,
			collection,
			displayStack != null ? displayStack.copy() : ItemStack.EMPTY,
			InputConstants.MOUSE_BUTTON_LEFT,
			false
		);
		int queueLimit = resolveQueueLimit(minecraft, action);
		int queued = clampQueuedCount(0, count, queueLimit);
		com.reachcrafting.ReachCraftingMod.diag(
			"[recipe_input] harness_queue recipe={} requested={} queue_limit={} queued={}",
			recipeId, count, queueLimit, queued);
		state.setPendingHeldRecipe(new RecipeBookClickCapture.PendingHeldRecipe(action, queued, queued >= 2));
		if (alt) {
			AutoCraftController.consumeQuickCraft();
		}
		// Exactly the modifiers the harness asked for. currentModifierState
		// also counts a real key released in the last few ticks, so a Ctrl
		// tapped in another window while the suite ran once turned a plain
		// click into a nearby request (rtc-no-ctrl pulled from the chest).
		boolean altRequested = alt && ReachCraftingConfig.get().altAsRequestKey();
		releasePendingHeldRecipe(new ModifierState(ctrl, false, altRequested, ctrl || altRequested));
	}

	/** Harness: queue like held clicks but never release (no modifier went down), so the queue preview stays up. */
	void harnessQueueHold(
		RecipeDisplayId recipeId,
		net.minecraft.client.gui.screens.recipebook.RecipeCollection collection,
		ItemStack displayStack,
		int count
	) {
		RecipeBookClickCapture.HeldRecipeAction action = new RecipeBookClickCapture.HeldRecipeAction(
			recipeId,
			collection,
			displayStack != null ? displayStack.copy() : ItemStack.EMPTY,
			InputConstants.MOUSE_BUTTON_LEFT,
			false
		);
		int queued = clampQueuedCount(0, count, resolveQueueLimit(Minecraft.getInstance(), action));
		com.reachcrafting.ReachCraftingMod.diag("[recipe_input] harness_hold recipe={} queued={}", recipeId, queued);
		state.setPendingHeldRecipe(new RecipeBookClickCapture.PendingHeldRecipe(action, queued, queued >= 2));
	}

	private void releasePendingHeldRecipe(ModifierState modifierState) {
		if (!ReachCraftingConfig.get().enabled() || state.pendingHeldRecipe() == null) {
			return;
		}
		// A release landing while a session runs (queue built just before the
		// session started) must not fire: the grid flush below would return
		// the session's staged materials to chests mid-run.
		if (isCraftingSessionControllerActive()) {
			com.reachcrafting.ReachCraftingMod.diag(
				"[recipe_input] pending_queue_dropped_session_active recipe={} count={}",
				state.pendingHeldRecipe().action().recipeId(),
				state.pendingHeldRecipe().clickCount()
			);
			state.setPendingHeldRecipe(null);
			return;
		}

		Minecraft minecraft = Minecraft.getInstance();
		ResolvedRequest resolvedRequest = resolveRequest(modifierState);
		if (state.pendingHeldRecipe().clickCount() > 0
			&& DynamicAutoCraft.applies(resolvedRequest.autoCraftRequested(), modifierState.controlRequested())) {
			// Lockstep: GridPreview.queuedPlan asks the same question.
			resolvedRequest = new ResolvedRequest(
				DynamicAutoCraft.allowNearby(minecraft, state.pendingHeldRecipe().action(), state.pendingHeldRecipe().clickCount(), false),
				resolvedRequest.maxCraftRequested(),
				resolvedRequest.autoCraftRequested()
			);
		}
		if (state.pendingHeldRecipe().clickCount() <= 0) {
			if (!ContainerUtils.isGridEmpty(minecraft.player.containerMenu)) {
				ContainerUtils.flushCraftingGrid(minecraft, resolvedRequest.allowNearby(), true);
			}
			state.setPendingHeldRecipe(null);
			return;
		}

		GridPreview.commitForRelease(
			minecraft,
			state.pendingHeldRecipe().action(),
			state.pendingHeldRecipe().clickCount(),
			resolvedRequest.allowNearby(),
			resolvedRequest.autoCraftRequested()
		);
		if (!ContainerUtils.isGridEmpty(minecraft.player.containerMenu)) {
			ContainerUtils.flushCraftingGrid(minecraft, resolvedRequest.allowNearby(), true);
		}

		if (resolvedRequest.autoCraftRequested()) {
			AutoCraftController.consumeQuickCraft();
		}
		AutoCraftController.armHoldSessionForCurrentRequest(resolvedRequest.autoCraftRequested());

		state.setReplayBatch(new RecipeBookClickCapture.ReplayBatch(
			state.pendingHeldRecipe().action(),
			state.pendingHeldRecipe().clickCount(),
			resolvedRequest.allowNearby(),
			false,
			false,
			resolvedRequest.autoCraftRequested()
		));
		state.setPendingHeldRecipe(null);
	}

	private void processReplayBatch(Minecraft minecraft) {
		if (!ReachCraftingConfig.get().enabled() || state.replayBatch() == null) {
			return;
		}
		if (NearbyContainerDryRun.isActiveSessionRunning()) {
			return;
		}

		Screen screen = minecraft.gui.screen();
		LocalPlayer player = minecraft.player;
		if (!(screen instanceof InventoryScreen) && !(screen instanceof CraftingScreen)) {
			state.setReplayBatch(null);
			return;
		}
		if (player == null || minecraft.level == null) {
			state.setReplayBatch(null);
			return;
		}

		NearbyContainerDryRun.runPendingPostReturnCompaction(minecraft);

		RecipeBookClickCapture.ReplayBatch replayBatch = state.replayBatch();
		// A queued count on a synthetic (no-recipe) retrieval entry: there is
		// nothing to resolve or place, so start the retrieval directly, the
		// same way a plain click on that entry does.
		if (VirtualRetrievalRecipeBookEntries.isSyntheticRecipeId(replayBatch.action().recipeId())) {
			state.setReplayBatch(null);
			// Actions captured over the variant overlay carry no display
			// stack (the hover lookup only knows the entry id), so resolve the
			// clicked entry's own output here, exactly as a direct click does.
			ItemStack actionStack = replayBatch.action().displayStack();
			ItemStack syntheticStack = actionStack != null && !actionStack.isEmpty()
				? actionStack.copy()
				: syntheticDisplayStack(minecraft, replayBatch.action().collection(), replayBatch.action().recipeId());
			com.reachcrafting.ReachCraftingMod.diag(
				"[recipe_replay] synthetic recipe={} action_stack={} resolved_stack={} clicks={}",
				replayBatch.action().recipeId(),
				ContainerUtils.formatStack(actionStack != null ? actionStack : ItemStack.EMPTY),
				ContainerUtils.formatStack(syntheticStack),
				replayBatch.remainingClicks()
			);
			VirtualRetrievalRecipeBookEntries.startRetrievalForSynthetic(
				replayBatch.action().recipeId(),
				syntheticStack,
				Math.max(replayBatch.remainingClicks(), 1)
			);
			return;
		}
		// Batches capture mode-dependent state at request time but can sit
		// through a grid-flush delay or dry-run stall, during which the bulk
		// latch may drop (Alt tap, gesture kill orphaning a session's batch).
		// Session-owned replays are exempt: their copy counts legitimately
		// exceed the plain per-recipe queue limit.
		if (!isCraftingSessionControllerActive()) {
			if (replayBatch.refillableBulkMaxMode() && !AutoCraftController.isBulkModeEnabled()) {
				com.reachcrafting.ReachCraftingMod.diag(
					"[recipe_replay] dropped_stale_bulk_batch recipe={} remaining_clicks={}",
					replayBatch.action().recipeId(),
					replayBatch.remainingClicks()
				);
				state.setReplayBatch(null);
				return;
			}
			// Craft-all batches are exempt too: they re-derive their real count
			// from live material deficits at execute time, and a plain shift-max
			// may legitimately exceed the per-recipe scroll queue limit.
			int queueLimit = resolveQueueLimit(minecraft, replayBatch.action());
			if (!replayBatch.craftAll() && replayBatch.remainingClicks() > queueLimit) {
				com.reachcrafting.ReachCraftingMod.diag(
					"[recipe_replay] clamped_stale_batch recipe={} from={} to={}",
					replayBatch.action().recipeId(),
					replayBatch.remainingClicks(),
					queueLimit
				);
				replayBatch = new RecipeBookClickCapture.ReplayBatch(
					replayBatch.action(),
					queueLimit,
					replayBatch.allowNearby(),
					replayBatch.craftAll(),
					replayBatch.refillableBulkMaxMode(),
					replayBatch.autoCraftRequested(),
					replayBatch.retrievalDone()
				);
				state.setReplayBatch(replayBatch);
			}
		}
		com.reachcrafting.ReachCraftingMod.LOGGER.debug(
			"[recipe_replay] screen={} recipe_idx={} remaining_clicks={} allow_nearby={} craft_all={}",
			screen.getClass().getSimpleName(),
			replayBatch.action().recipeId().index(),
			replayBatch.remainingClicks(),
			replayBatch.allowNearby(),
			replayBatch.craftAll()
		);

		RecipeClickExecutor.executeRecipeButtonClick(
			minecraft,
			player,
			screen,
			replayBatch.action().recipeId(),
			replayBatch.action().collection(),
			replayBatch.action().displayStack().copy(),
			replayBatch.action().mouseButton(),
			replayBatch.craftAll(),
			replayBatch.allowNearby(),
			true,
			replayBatch.action().explicitVariantSelection(),
			replayBatch.remainingClicks(),
			replayBatch.refillableBulkMaxMode(),
			replayBatch.autoCraftRequested(),
			replayBatch.retrievalDone(),
			state
		);
		if (state.replayBatch() == replayBatch) {
			state.setReplayBatch(null);
		} else {
			com.reachcrafting.ReachCraftingMod.diag(
				"[recipe_replay] preserved_replacement old_recipe={} new_recipe={}",
				replayBatch.action().recipeId(),
				state.replayBatch() != null ? state.replayBatch().action().recipeId() : "<none>"
			);
		}
	}

	private boolean handleHeldRecipeScroll(Screen screen, double mouseX, double mouseY, double verticalAmount) {
		if (!ReachCraftingConfig.get().enabled()) {
			return false;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (!canUseHeldQueueControls(minecraft) || verticalAmount == 0.0D) {
			return false;
		}

		RecipeBookClickCapture.HeldRecipeAction action = RecipeBookFocusManager.findHoveredHeldRecipeAction(screen, mouseX, mouseY);
		if (action == null) {
			return false;
		}

		int delta = verticalAmount > 0.0D ? 1 : -1;
		return adjustHeldRecipeCount(minecraft, action, delta);
	}

	private boolean canUseHeldQueueControls(Minecraft minecraft) {
		return ReachCraftingConfig.get().reachCraftHoldAndRelease()
			&& state.replayBatch() == null
			&& !isCraftingSessionControllerActive()
			&& (RecipeBookFocusManager.isControlKeyDown(minecraft)
				|| RecipeBookFocusManager.isShiftKeyDown(minecraft)
				|| (RecipeBookFocusManager.isAltKeyDown(minecraft) && ReachCraftingConfig.get().altAsRequestKey()));
	}

	/** A crafting session owns the grid and inventory while it runs; queue
	 * accumulation and releases must not interleave with it. */
	private boolean isCraftingSessionControllerActive() {
		return BulkAutoCraftController.isActive()
			|| ChainCraftController.isActive()
			|| BulkChainCraftController.isActive()
			// A retrieval walks chests for as long as a bulk craft does; a
			// queue release landing mid-walk must not flush the grid or
			// start a competing request underneath it.
			|| NearbyContainerDryRun.isRetrievalSessionRunning();
	}

	private boolean adjustHeldRecipeCount(Minecraft minecraft, RecipeBookClickCapture.HeldRecipeAction action, int delta) {
		if (delta == 0) {
			return false;
		}

		int multiplier = RecipeBookFocusManager.isSpaceKeyDown(minecraft) ? 16 : 1;
		int effectiveDelta = delta * multiplier;

		// On every adjustment, not just the first: Alt may join an
		// accumulation that started under Ctrl/Shift, and its release must
		// then count as firing the request rather than an Alt-tap gesture.
		if (RecipeBookFocusManager.isAltKeyDown(minecraft) && ReachCraftingConfig.get().altAsRequestKey()) {
			AutoCraftController.consumeQuickCraft();
		}

		if (state.pendingHeldRecipe() == null) {
			int updatedCount = nextQueuedCountFromCurrentState(minecraft, action, effectiveDelta);
			state.setPendingHeldRecipe(new RecipeBookClickCapture.PendingHeldRecipe(action, updatedCount, updatedCount >= 2));
			return true;
		}

		if (state.pendingHeldRecipe().action().sameRecipe(action)) {
			int updatedCount = wrapQueuedCount(minecraft, action, state.pendingHeldRecipe().clickCount(), effectiveDelta);
			state.setPendingHeldRecipe(new RecipeBookClickCapture.PendingHeldRecipe(
				action,
				updatedCount,
				updatedCount >= 2
			));
			return true;
		}

		if (delta > 0) {
			int updatedCount = nextQueuedCountFromCurrentState(minecraft, action, effectiveDelta);
			state.setPendingHeldRecipe(new RecipeBookClickCapture.PendingHeldRecipe(action, updatedCount, updatedCount >= 2));
			return true;
		}

		return false;
	}

	private boolean clearHeldRecipe(RecipeBookClickCapture.HeldRecipeAction action) {
		Minecraft minecraft = Minecraft.getInstance();
		boolean hasDisplayedCount = getHeldQueuedCount(action.recipeId(), action.collection(), action.explicitVariantSelection()) > 0;
		if (!hasDisplayedCount) {
			return false;
		}

		boolean samePendingRecipe = state.pendingHeldRecipe() != null && state.pendingHeldRecipe().action().sameRecipe(action);
		state.setPendingHeldRecipe(null);
		state.setReplayBatch(null);
		state.setWasModifierReleasedWhileSpaceHeld(false);
		if (ReachCraftingConfig.get().inputCounterVisibility() == ReachCraftingConfig.InputCounterVisibility.ALWAYS_SHOW
			&& minecraft.player != null
			&& !ContainerUtils.isGridEmpty(minecraft.player.containerMenu)) {
			ContainerUtils.flushCraftingGrid(minecraft, true, true);
		}
		return samePendingRecipe || hasDisplayedCount;
	}

	private int nextQueuedCountFromCurrentState(Minecraft minecraft, RecipeBookClickCapture.HeldRecipeAction action, int delta) {
		int queueLimit = resolveQueueLimit(minecraft, action);
		int baseCount = Math.min(
			RecipeClickExecutor.resolveGridMatchedCount(minecraft, action.recipeId(), action.collection(), action.explicitVariantSelection()),
			queueLimit
		);
		if (AutoCraftController.isBulkModeEnabled()) {
			return clampQueuedCount(baseCount, delta, queueLimit);
		}
		int updatedCount = baseCount + delta;
		if (updatedCount < 0) {
			return queueLimit;
		}
		if (updatedCount == 0) {
			return 0;
		}
		return Math.min(updatedCount, queueLimit);
	}

	private boolean shouldShowCurrentRecipeCount(Minecraft minecraft) {
		ReachCraftingConfig.InputCounterVisibility visibility = ReachCraftingConfig.get().inputCounterVisibility();
		if (visibility == ReachCraftingConfig.InputCounterVisibility.DISABLED) {
			return false;
		}
		if (visibility == ReachCraftingConfig.InputCounterVisibility.ALWAYS_SHOW) {
			return true;
		}
		return RecipeBookFocusManager.isControlKeyDown(minecraft)
			|| RecipeBookFocusManager.isShiftKeyDown(minecraft)
			|| (RecipeBookFocusManager.isAltKeyDown(minecraft) && ReachCraftingConfig.get().altAsRequestKey());
	}

	private int wrapQueuedCount(Minecraft minecraft, RecipeBookClickCapture.HeldRecipeAction action, int currentCount, int delta) {
		int queueLimit = resolveQueueLimit(minecraft, action);
		if (AutoCraftController.isBulkModeEnabled()) {
			return clampQueuedCount(currentCount, delta, queueLimit);
		}
		return Math.floorMod(currentCount + delta, queueLimit + 1);
	}

	private int resolveQueueLimit(Minecraft minecraft, RecipeBookClickCapture.HeldRecipeAction action) {
		// Retrieval requests (real recipes and the synthetic no-recipe
		// entries alike) are never capped by a stack size: the queue counts
		// up to the same ceiling bulk crafting uses.
		if (VirtualRetrievalRecipeBookEntries.isSyntheticRecipeId(action.recipeId())
			|| ExistingOutputRetrievalController.isEnabled()) {
			return RecipeClickExecutor.bulkRecipeQueueLimit();
		}
		int queueLimit = Math.max(RecipeClickExecutor.resolveRecipeQueueLimit(minecraft, action.recipeId(), action.collection()), 1);
		if (AutoCraftController.isBulkModeEnabled()) {
			return Math.max(queueLimit, RecipeClickExecutor.bulkRecipeQueueLimit());
		}
		return queueLimit;
	}

	private int clampQueuedCount(int currentCount, int delta, int queueLimit) {
		long updatedCount = (long) currentCount + delta;
		if (updatedCount <= 0L) {
			return 0;
		}
		return (int) Math.min(updatedCount, queueLimit);
	}

	private boolean matchesAction(
		RecipeBookClickCapture.HeldRecipeAction action,
		RecipeDisplayId recipeId,
		net.minecraft.client.gui.screens.recipebook.RecipeCollection collection,
		boolean explicitVariantSelection
	) {
		if (action == null) {
			return false;
		}
		return action.sameRecipe(new RecipeBookClickCapture.HeldRecipeAction(
			recipeId,
			collection,
			ItemStack.EMPTY,
			InputConstants.MOUSE_BUTTON_LEFT,
			explicitVariantSelection
		));
	}

	private void updateModifierReleaseWindows(boolean controlDown, boolean shiftDown, boolean altDown) {
		if (state.wasControlDown() && !controlDown) {
			state.setControlReleaseWindowTicks(MODIFIER_RELEASE_WINDOW_TICKS);
		}
		if (state.wasShiftDown() && !shiftDown) {
			state.setShiftReleaseWindowTicks(MODIFIER_RELEASE_WINDOW_TICKS);
		}
		if (state.wasAltDown() && !altDown) {
			state.setAltReleaseWindowTicks(MODIFIER_RELEASE_WINDOW_TICKS);
		}
	}

	private void decrementModifierReleaseWindows(boolean controlDown, boolean shiftDown, boolean altDown) {
		if (!controlDown && state.controlReleaseWindowTicks() > 0) {
			state.setControlReleaseWindowTicks(state.controlReleaseWindowTicks() - 1);
		}
		if (!shiftDown && state.shiftReleaseWindowTicks() > 0) {
			state.setShiftReleaseWindowTicks(state.shiftReleaseWindowTicks() - 1);
		}
		if (!altDown && state.altReleaseWindowTicks() > 0) {
			state.setAltReleaseWindowTicks(state.altReleaseWindowTicks() - 1);
		}
	}

	private ModifierState currentModifierState() {
		Minecraft minecraft = Minecraft.getInstance();
		return currentModifierState(
			RecipeBookFocusManager.isControlKeyDown(minecraft),
			RecipeBookFocusManager.isShiftKeyDown(minecraft),
			RecipeBookFocusManager.isAltKeyDown(minecraft)
		);
	}

	private ModifierState currentModifierState(boolean controlDown, boolean shiftDown, boolean altDown) {
		boolean altRequested = ReachCraftingConfig.get().altAsRequestKey()
			&& (altDown || state.altReleaseWindowTicks() > 0);
		return new ModifierState(
			controlDown || state.controlReleaseWindowTicks() > 0,
			shiftDown || state.shiftReleaseWindowTicks() > 0,
			altRequested,
			controlDown || shiftDown || (ReachCraftingConfig.get().altAsRequestKey() && altDown)
		);
	}

	private ResolvedRequest resolveRequest(ModifierState modifierState) {
		boolean allowNearby = (modifierState.controlRequested() || ReachCraftingConfig.get().nearbyAlwaysAllowed())
			&& ReachCraftingConfig.get().enableNearbyContainerUsage();
		boolean maxCraftRequested = modifierState.shiftRequested();
		// In Retrieval Mode an Alt queue is a retrieval like any other.
		boolean autoCraftRequested = modifierState.altRequested() && !ExistingOutputRetrievalController.isEnabled();
		return new ResolvedRequest(allowNearby, maxCraftRequested, autoCraftRequested);
	}

	private record ModifierState(boolean controlRequested, boolean shiftRequested, boolean altRequested, boolean anyHeld) {
	}

	private record ResolvedRequest(boolean allowNearby, boolean maxCraftRequested, boolean autoCraftRequested) {
	}
}
