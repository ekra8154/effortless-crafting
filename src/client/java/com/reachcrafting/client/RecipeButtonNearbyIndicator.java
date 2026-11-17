package com.reachcrafting.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeButton;
import net.minecraft.client.player.LocalPlayer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;

public final class RecipeButtonNearbyIndicator {

	// This lineage evaluates every visible button live each frame, and an
	// automation session changes the inventory every craft. Re-evaluating the
	// whole page per craft cost the render thread ~200 ms each on the cached
	// lineages (a key-cycle dispenser batch ran at 4 ticks a craft with
	// indicators on, 1 tick with them off), so while an automated interaction
	// is running, page buttons show the state they last computed live; the
	// first frame after the session ends computes live again.
	private static final Map<net.minecraft.resources.ResourceLocation, IndicatorState> lastKnownState = new HashMap<>();
	private static final Map<net.minecraft.resources.ResourceLocation, Boolean> lastKnownRetrievable = new HashMap<>();
	private static final String RETRIEVAL_X_PATTERN = "#OOO#\nO#O#O\nOO#OO\nO#O#O\n#OOO#";
	private static final float RETRIEVAL_X_SCALE = 1.2f;
	private RecipeButtonNearbyIndicator() {
	}

	public enum Craftability {
		NOT_CRAFTABLE,
		LOCALLY_CRAFTABLE,
		NEARBY_CRAFTABLE
	}

	/**
	 * How this click would craft, independent of retrieval. Shape tells the
	 * player whether a chest gets opened: filled dot = from the inventory,
	 * plus = nearby containers required (hold Ctrl). Colour tells direct
	 * (yellow) from chain (orange). Ordered best-first for collections.
	 */
	enum IndicatorState {
		LOCAL,
		NEARBY,
		CHAIN_LOCAL,
		CHAIN_NEARBY,
		NONE
	}

	/** Dev harness: the state and retrievable flag for one recipe, as the book would show it. */
	static String describe(Recipe<?> recipe, RecipeCollection collection) {
		// Same rules as the page button: a rotating (multi-variant) button
		// reports the best member's state and "any member retrievable".
		boolean multi = collection != null && collection.getRecipes().size() > 1;
		IndicatorState state = multi
			? resolveCollectionIndicatorState(collection)
			: indicatorStateForRecipe(recipe, collection, ItemStack.EMPTY, false);
		boolean retrievable = false;
		if (multi) {
			for (Recipe<?> entry : collection.getRecipes()) {
				if (hasRetrievableOutput(entry, collection, ItemStack.EMPTY, true)) {
					retrievable = true;
					break;
				}
			}
		} else {
			retrievable = hasRetrievableOutput(recipe, collection, ItemStack.EMPTY, false);
		}
		// Report what the button actually draws. Both dots are gated by their
		// display settings, and the green one also follows Existing Output
		// Handling, so a probe that skipped those gates would measure a state
		// the player never sees.
		if (!ReachCraftingConfig.get().showCraftabilityIndicators()) {
			state = IndicatorState.NONE;
		}
		if (!retrievableIndicatorEnabled()) {
			retrievable = false;
		}
		return "state=" + state + " retrievable=" + retrievable + " collection_size=" + (collection != null ? collection.getRecipes().size() : 0);
	}

	private static IndicatorState resolveCollectionIndicatorState(RecipeCollection collection) {
		IndicatorState best = IndicatorState.NONE;
		for (Recipe<?> entry : collection.getRecipes()) {
			IndicatorState state = indicatorStateForRecipe(entry, collection, ItemStack.EMPTY, true);
			if (state.ordinal() < best.ordinal()) {
				best = state;
			}
			if (best == IndicatorState.LOCAL) {
				break;
			}
		}
		return best;
	}

	private static IndicatorState indicatorStateForRecipe(Recipe<?> recipe, RecipeCollection collection, ItemStack displayStack, boolean explicitVariantSelection) {
		if (recipe == null) {
			return IndicatorState.NONE;
		}
		ItemStack stack = displayStack == null || displayStack.isEmpty()
			? RecipeVariantResolver.resolveDisplayStack(recipe, Minecraft.getInstance())
			: displayStack;
		Craftability craftability = computeCraftability(recipe, collection, stack, explicitVariantSelection);
		if (craftability == Craftability.LOCALLY_CRAFTABLE) {
			return IndicatorState.LOCAL;
		}
		if (craftability == Craftability.NEARBY_CRAFTABLE) {
			return IndicatorState.NEARBY;
		}
		if (ChainCraftabilityCache.isChainCraftableLocally(recipe.getId())) {
			return IndicatorState.CHAIN_LOCAL;
		}
		return ChainCraftabilityCache.isChainCraftable(recipe.getId()) ? IndicatorState.CHAIN_NEARBY : IndicatorState.NONE;
	}

	/**
	 * The indicator state a button for this recipe shows, without the display
	 * setting: Dynamic Auto Craft acts on it whether or not the dots are drawn.
	 * A rotating (multi-variant) collection reports its best member, as the
	 * button does.
	 */
	static IndicatorState stateFor(Recipe<?> recipe, RecipeCollection collection, ItemStack displayStack) {
		if (collection == null) {
			return IndicatorState.NONE;
		}
		if (collection.getRecipes().size() > 1) {
			return resolveCollectionIndicatorState(collection);
		}
		return indicatorStateForRecipe(recipe, collection, displayStack != null ? displayStack.copy() : ItemStack.EMPTY, false);
	}

	private static boolean retrievableIndicatorEnabled() {
		// Retrieval Mode turns every click into a pull, so the dot is the whole
		// signal there and the handling setting does not apply.
		if (ExistingOutputRetrievalController.isEnabled()) {
			return true;
		}
		// The green dot promises that a Ctrl-assisted click pulls the copies
		// already in storage. Under Craft only nothing would pull, so showing
		// it would advertise a gesture the mod refuses to perform.
		if (ReachCraftingConfig.get().existingOutputHandling() == ReachCraftingConfig.ExistingOutputHandling.CRAFT_ONLY) {
			return false;
		}
		return ReachCraftingConfig.get().showCraftabilityIndicators();
	}

	/** True when the cached nearby containers hold copies of this recipe's output (the variant a retrieval would pick). */
	public static boolean hasRetrievableOutput(Recipe<?> recipe, RecipeCollection collection, ItemStack displayStack, boolean explicitVariantSelection) {
		if (!ReachCraftingConfig.get().enableNearbyContainerUsage()
			|| !ReachCraftingConfig.get().cacheContainersForFasterSearch()) {
			return false;
		}
		Minecraft minecraft = Minecraft.getInstance();
		Screen screen = minecraft.screen;
		if (!(screen instanceof InventoryScreen) && !(screen instanceof CraftingScreen)) {
			return false;
		}
		LocalPlayer player = minecraft.player;
		if (player == null || minecraft.level == null || minecraft.getCameraEntity() == null || recipe == null || collection == null) {
			return false;
		}
		Map<String, Integer> nearbyTotals = NearbyContainerCache.getReachableView(
			minecraft.level,
			minecraft.getCameraEntity(),
			(net.minecraft.client.Minecraft.getInstance().gameMode != null ? net.minecraft.client.Minecraft.getInstance().gameMode.getPickRange() : 4.5D)
		).aggregateCounts();
		if (nearbyTotals.isEmpty()) {
			return false;
		}
		RecipeVariantResolver.Selection selection = RecipeVariantResolver.resolveRetrievalVariant(
			minecraft,
			player,
			recipe,
			collection,
			displayStack,
			explicitVariantSelection,
			true,
			AvailableItemSnapshot.empty(),
			nearbyTotals,
			nearbyTotals,
			false,
			ReachCraftingConfig.get().redistributeToCraftWhenNeeded(),
			1
		);
		if (selection == null || selection.displayStack().isEmpty()) {
			return false;
		}
		String outputItemId = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(selection.displayStack().getItem()).toString();
		return nearbyTotals.getOrDefault(outputItemId, 0) > 0;
	}

	private static boolean resolveRetrievable(RecipeButton button) {
		if (!retrievableIndicatorEnabled()) {
			return false;
		}
		RecipeCollection collection = button.getCollection();
		if (collection == null) {
			return false;
		}
		if (collection.getRecipes().size() > 1) {
			for (Recipe<?> entry : collection.getRecipes()) {
				if (hasRetrievableOutput(entry, collection, ItemStack.EMPTY, true)) {
					return true;
				}
			}
			return false;
		}
		Recipe<?> recipe = button.getRecipe();
		return recipe != null && hasRetrievableOutput(recipe, collection, ItemStack.EMPTY, false);
	}


	public static boolean shouldShow(RecipeButton button) {
		return shouldShow(button.getRecipe(), button.getCollection(), RecipeVariantResolver.resolveDisplayStack(button.getRecipe(), Minecraft.getInstance()), false);
	}

	/**
	 * Classifies whether the recipe (identified by id within {@code collection}) is craftable using
	 * nearby container contents. 1.20.1 computes this live (no persistent cache), so this simply
	 * resolves the recipe and reuses {@link #shouldShow}.
	 */
	public static Craftability getCraftability(net.minecraft.resources.ResourceLocation recipeId, RecipeCollection collection, ItemStack displayStack, boolean explicitVariantSelection) {
		if (recipeId == null || collection == null) {
			return Craftability.NOT_CRAFTABLE;
		}
		Recipe<?> recipe = null;
		for (Recipe<?> candidate : collection.getRecipes()) {
			if (candidate.getId().equals(recipeId)) {
				recipe = candidate;
				break;
			}
		}
		if (recipe == null) {
			return Craftability.NOT_CRAFTABLE;
		}
		ItemStack stack = (displayStack == null || displayStack.isEmpty())
			? RecipeVariantResolver.resolveDisplayStack(recipe, Minecraft.getInstance())
			: displayStack;
		return computeCraftability(recipe, collection, stack, explicitVariantSelection);
	}

	/**
	 * The craftability of a whole collection, asked the same way the ICON asks
	 * it: over every recipe in {@link RecipeCollection#getRecipes()}.
	 *
	 * <p>The smart sort must use THIS rather than walking
	 * {@code getSelectedRecipes(...)}, which vanilla filters by the open
	 * menu's grid size - that made a recipe show a craftable icon while
	 * sorting into the uncraftable tier, and made the 2x2 inventory book
	 * disagree with the 3x3 table for the same recipe.</p>
	 */
	public static Craftability collectionCraftability(RecipeCollection collection) {
		if (collection == null) {
			return Craftability.NOT_CRAFTABLE;
		}
		List<Recipe<?>> recipes = collection.getRecipes();
		boolean explicitVariantSelection = recipes.size() > 1;
		Craftability best = Craftability.NOT_CRAFTABLE;
		for (Recipe<?> recipe : recipes) {
			Craftability craftability =
				computeCraftability(recipe, collection, ItemStack.EMPTY, explicitVariantSelection);
			if (craftability == Craftability.LOCALLY_CRAFTABLE) {
				return craftability;
			}
			if (craftability == Craftability.NEARBY_CRAFTABLE) {
				best = craftability;
			}
		}
		return best;
	}

	/**
	 * 1.20.1 computes nearby-craftability live; the only thing held is the
	 * last-known state per page button that an automation session shows.
	 */
	public static void clearCaches() {
		lastKnownState.clear();
		lastKnownRetrievable.clear();
	}

	/**
	 * Renders the recipe-book button indicator: a yellow dot when the recipe is craftable using
	 * nearby containers, otherwise an orange dot when it is chain-craftable. Directly-craftable
	 * recipes get no dot (vanilla already highlights them).
	 */
	public static void renderButton(GuiGraphics guiGraphics, RecipeButton button) {
		if (!ReachCraftingConfig.get().enabled()) return;
		Recipe<?> recipe = button.getRecipe();
		RecipeCollection collection = button.getCollection();
		if (recipe == null || collection == null) return;

		net.minecraft.resources.ResourceLocation stateKey = recipe.getId();
		IndicatorState indicatorState;
		boolean retrievable;
		if (AutoMoveController.isAutomatedInteractionRunning() && lastKnownState.containsKey(stateKey)) {
			indicatorState = lastKnownState.get(stateKey);
			retrievable = lastKnownRetrievable.getOrDefault(stateKey, false);
		} else {
			// A queued recipe shows how the queued count is made, not one craft.
			IndicatorState queued = GridPreview.queuedIndicatorState(Minecraft.getInstance(), collection);
			indicatorState = !ReachCraftingConfig.get().showCraftabilityIndicators()
				? IndicatorState.NONE
				: queued != null
					? queued
					: (collection.getRecipes().size() > 1
						? resolveCollectionIndicatorState(collection)
						: indicatorStateForRecipe(recipe, collection, ItemStack.EMPTY, false));
			retrievable = resolveRetrievable(button);
			lastKnownState.put(stateKey, indicatorState);
			lastKnownRetrievable.put(stateKey, retrievable);
		}
		if (indicatorState == IndicatorState.NONE && !retrievable) {
			return;
		}
		AbstractWidget widget = (AbstractWidget) (Object) button;
		// The recipe button has already drawn its item 150 deep by the time
		// this runs, and a flat fill lands at the widget's own depth, so any
		// indicator overlapping the item would be hidden behind it (the green
		// dot sits far enough in to overlap, the craft dot barely does). Lift
		// the whole group above the item; within it, draw order still decides,
		// so green stays under the craft dot.
		guiGraphics.pose().pushPose();
		guiGraphics.pose().translate(0.0F, 0.0F, 200.0F);
		renderIndicators(guiGraphics, widget.getX() + 3, widget.getY() + 3, indicatorState, retrievable);
		guiGraphics.pose().popPose();
	}

	/** The dots sit 3 px into the button's corner; this square covers both with some slack. */
	private static final int HOVER_ZONE = 12;

	/**
	 * What the dots under the mouse mean, or null when the mouse is not on
	 * them (or there are none). Says exactly what {@link #renderIndicators}
	 * draws: in Retrieval Mode only the green dot shows.
	 */
	public static net.minecraft.network.chat.Component hoverText(RecipeButton button, int mouseX, int mouseY) {
		if (!ReachCraftingConfig.get().enabled()) {
			return null;
		}
		AbstractWidget widget = (AbstractWidget) (Object) button;
		if (mouseX < widget.getX() || mouseX >= widget.getX() + HOVER_ZONE
			|| mouseY < widget.getY() || mouseY >= widget.getY() + HOVER_ZONE) {
			return null;
		}
		// What renderButton drew for this button this frame.
		if (button.getRecipe() == null) {
			return null;
		}
		net.minecraft.resources.ResourceLocation drawnKey = button.getRecipe().getId();
		IndicatorState state = ExistingOutputRetrievalController.isEnabled()
			? IndicatorState.NONE
			: lastKnownState.getOrDefault(drawnKey, IndicatorState.NONE);
		boolean retrievable = lastKnownRetrievable.getOrDefault(drawnKey, false);
		String craftKey = switch (state) {
			case LOCAL -> "indicator.reachcrafting.local";
			case NEARBY -> "indicator.reachcrafting.nearby";
			case CHAIN_LOCAL -> "indicator.reachcrafting.chain_local";
			case CHAIN_NEARBY -> "indicator.reachcrafting.chain_nearby";
			case NONE -> null;
		};
		if (craftKey == null) {
			return retrievable ? net.minecraft.network.chat.Component.translatable("indicator.reachcrafting.existing") : null;
		}
		net.minecraft.network.chat.Component craft = net.minecraft.network.chat.Component.translatable(craftKey);
		return retrievable
			? net.minecraft.network.chat.Component.translatable("indicator.reachcrafting.existing_and", craft)
			: craft;
	}

	/**
	 * How long the mouse rests on the dots before their tooltip replaces the
	 * recipe's, so sweeping across the book never flickers it.
	 */
	private static final long HOVER_TOOLTIP_DELAY_MS = 200L;
	private static RecipeButton dotHoverButton;
	private static long dotHoverSinceMs;

	/**
	 * The dots' tooltip text once the mouse has rested on them for
	 * {@link #HOVER_TOOLTIP_DELAY_MS}; null before that and off the dots, when
	 * the recipe's own tooltip shows.
	 */
	public static net.minecraft.network.chat.Component hoverTextAfterDelay(RecipeButton button, int mouseX, int mouseY) {
		net.minecraft.network.chat.Component text = hoverText(button, mouseX, mouseY);
		if (text == null) {
			dotHoverButton = null;
			return null;
		}
		long now = net.minecraft.Util.getMillis();
		if (dotHoverButton != button) {
			dotHoverButton = button;
			dotHoverSinceMs = now;
		}
		return now - dotHoverSinceMs >= HOVER_TOOLTIP_DELAY_MS ? text : null;
	}

	/**
	 * Green (retrievable) sits two pixels down-right of the craft dot and is
	 * drawn first, so the yellow/orange dot covers most of it and the green
	 * shows as a crescent along its lower-right edge.
	 */
	private static void renderIndicators(GuiGraphics guiGraphics, int x, int y, IndicatorState state, boolean retrievable) {
		if (retrievable) {
			renderGreenDot(guiGraphics, x + 2, y + 2);
		}
		if (ExistingOutputRetrievalController.isEnabled()) {
			return;
		}
		switch (state) {
			case LOCAL -> renderDot(guiGraphics, x, y);
			case NEARBY -> renderPlusDot(guiGraphics, x, y, 0xCC8B7B00, 0xFFFFDD00);
			case CHAIN_LOCAL -> renderChainDot(guiGraphics, x, y);
			case CHAIN_NEARBY -> renderPlusDot(guiGraphics, x, y, 0xCC8B4400, 0xFFFF8800);
			case NONE -> {
			}
		}
	}


	public static boolean shouldShow(Recipe<?> recipe, RecipeCollection collection, ItemStack displayStack, boolean explicitVariantSelection) {
		// The blue dot is what this predicate is for: it is drawn only for a
		// craft the inventory alone cannot do. LOCALLY_CRAFTABLE deliberately
		// does not light it.
		return ReachCraftingConfig.get().showCraftabilityIndicators()
			&& computeCraftability(recipe, collection, displayStack, explicitVariantSelection)
				== Craftability.NEARBY_CRAFTABLE;
	}

	/**
	 * Full craftability of one recipe: craftable from the inventory alone,
	 * craftable only by pulling from nearby containers, or neither.
	 *
	 * <p>Note this does NOT check showCraftabilityIndicators - that setting
	 * governs whether the dot is DRAWN, not whether the recipe is craftable,
	 * and the smart sort needs the answer either way.</p>
	 */
	public static Craftability computeCraftability(Recipe<?> recipe, RecipeCollection collection, ItemStack displayStack, boolean explicitVariantSelection) {
		if (!ReachCraftingConfig.get().enabled()
			|| !ReachCraftingConfig.get().enableNearbyContainerUsage()
			|| !ReachCraftingConfig.get().cacheContainersForFasterSearch()) {
			return Craftability.NOT_CRAFTABLE;
		}

		Minecraft minecraft = Minecraft.getInstance();
		Screen screen = minecraft.screen;
		if (!(screen instanceof InventoryScreen) && !(screen instanceof CraftingScreen)) {
			return Craftability.NOT_CRAFTABLE;
		}

		LocalPlayer player = minecraft.player;
		if (player == null || minecraft.level == null || minecraft.getCameraEntity() == null) {
			return Craftability.NOT_CRAFTABLE;
		}
		if (recipe == null || collection == null) {
			return Craftability.NOT_CRAFTABLE;
		}

		NearbyContainerCache.ReachableView reachableView = NearbyContainerCache.getReachableView(
			minecraft.level,
			minecraft.getCameraEntity(),
			minecraft.gameMode != null ? minecraft.gameMode.getPickRange() : 4.5D
		);

		AvailableItemSnapshot availableItems = AvailableItemSnapshot.capture(player, screen);
		Map<String, Integer> cachedNearbyCounts = reachableView.craftableCounts();
		Map<String, Integer> totalAvailable = AvailableItemSnapshot.mergeCounts(availableItems.inventoryCounts(), cachedNearbyCounts);
		
		// If the variant matches the grid, we check for a 'top-up' (current + 1).
		// If it's a DIFFERENT variant, we just check if we can craft 1.
		boolean variantMatchesGrid = false;
		if (availableItems.hasReservedGrid()) {
			RecipeVariantResolver.Selection currentGridSelection = RecipeVariantResolver.resolveMatchForGrid(
				minecraft, player, collection, availableItems.gridStacks(), availableItems.gridStacks().stream().anyMatch(s -> !s.isEmpty()) ? availableItems : AvailableItemSnapshot.capture(player, screen), totalAvailable, totalAvailable, false, 1
			);
			if (currentGridSelection != null && currentGridSelection.recipeId().equals(recipe)) {
				variantMatchesGrid = true;
			}
		}

		int desiredVariantCopies = variantMatchesGrid
			? currentReservedCraftCopies(availableItems) + 1
			: 1;

		RecipeVariantResolver.Selection selection = RecipeVariantResolver.resolve(
			minecraft,
			player,
			recipe,
			collection,
			displayStack,
			explicitVariantSelection,
			true,
			availableItems,
			totalAvailable,
			totalAvailable,
			false,
			ReachCraftingConfig.get().redistributeToCraftWhenNeeded(),
			desiredVariantCopies
		);
		if (selection == null) {
			return Craftability.NOT_CRAFTABLE;
		}

		IngredientPlanning.Policy policy = ReachCraftingConfig.get().toPlanningPolicy();
		IngredientPlanning.PlanResult localPlan = IngredientPlanning.plan(
			selection.ingredientSummary(),
			availableItems.inventoryCounts(),
			availableItems.gridStacks(),
			availableItems.inventoryCounts(),
			availableItems.inventoryCounts(),
			desiredVariantCopies,
			policy
		);
		if (!localPlan.hasMissingIngredients()) {
			return Craftability.LOCALLY_CRAFTABLE;
		}
		// Nothing in reach to make up the difference.
		if (reachableView.isEmpty()) {
			return Craftability.NOT_CRAFTABLE;
		}

		IngredientPlanning.PlanResult cachedPlan = IngredientPlanning.plan(
			selection.ingredientSummary(),
			availableItems.inventoryCounts(),
			availableItems.gridStacks(),
			totalAvailable,
			totalAvailable,
			desiredVariantCopies,
			policy
		);
		return cachedPlan.hasMissingIngredients()
			? Craftability.NOT_CRAFTABLE
			: Craftability.NEARBY_CRAFTABLE;
	}

	private static int currentReservedCraftCopies(AvailableItemSnapshot availableItems) {
		return ContainerUtils.currentReservedCraftCopies(availableItems.gridStacks());
	}

	public static void renderOverlayButton(GuiGraphics guiGraphics, int x, int y, int width, Recipe<?> recipe, RecipeCollection collection) {
		IndicatorState indicatorState = ReachCraftingConfig.get().showCraftabilityIndicators()
			? indicatorStateForRecipe(recipe, collection, ItemStack.EMPTY, true)
			: IndicatorState.NONE;
		boolean retrievable = retrievableIndicatorEnabled() && hasRetrievableOutput(recipe, collection, ItemStack.EMPTY, true);
		if (indicatorState == IndicatorState.NONE && !retrievable) {
			return;
		}
		// Same depth problem as the page buttons, but deeper here. The overlay
		// button translates its own content 150 before drawing, and the item
		// renderer adds another 150 on top, so the ingredients sit around 300
		// rather than the 150 a page button uses. Clear that, or the dots hide
		// under the icon in the top-left grid cell.
		guiGraphics.pose().pushPose();
		guiGraphics.pose().translate(0.0F, 0.0F, 400.0F);
		// Nudged up and left: an overlay button is a 3x3 recipe preview, so the
		// dots would otherwise cover most of its first ingredient slot. The page
		// buttons have room and keep their own placement.
		renderIndicators(guiGraphics, x - 3, y - 3, indicatorState, retrievable);
		guiGraphics.pose().popPose();
	}

	/** Same 5x5 outline as {@link #renderDot}; the inner 3x3 becomes a plus (center + four neighbours). */
	public static void renderPlusDot(GuiGraphics guiGraphics, int x, int y, int outer, int inner) {
		guiGraphics.fill(x + 1, y, x + 4, y + 1, outer);
		guiGraphics.fill(x, y + 1, x + 5, y + 4, outer);
		guiGraphics.fill(x + 1, y + 4, x + 4, y + 5, outer);

		guiGraphics.fill(x + 2, y + 1, x + 3, y + 4, inner);
		guiGraphics.fill(x + 1, y + 2, x + 4, y + 3, inner);
	}

	public static void renderGreenDot(GuiGraphics guiGraphics, int x, int y) {
		int outer = 0xCC0F6B2E;
		int inner = 0xFF43C567;

		guiGraphics.fill(x + 1, y, x + 4, y + 1, outer);
		guiGraphics.fill(x, y + 1, x + 5, y + 4, outer);
		guiGraphics.fill(x + 1, y + 4, x + 4, y + 5, outer);

		guiGraphics.fill(x + 1, y + 1, x + 4, y + 4, inner);
	}

	/**
	 * The Label Stand-In Recipes debug mark: a small magenta square in the
	 * button's top-right corner, away from the dots in the top-left.
	 */
	public static void renderStandInMark(net.minecraft.client.gui.GuiGraphics guiGraphics, int x, int y) {
		guiGraphics.fill(x, y, x + 4, y + 4, 0xFF2A0A2A);
		guiGraphics.fill(x + 1, y + 1, x + 3, y + 3, 0xFFE040E0);
	}

	public static void renderDot(GuiGraphics guiGraphics, int x, int y) {
		int outer = 0xCC8B7B00;
		int inner = 0xFFFFDD00;

		guiGraphics.fill(x + 1, y, x + 4, y + 1, outer);
		guiGraphics.fill(x, y + 1, x + 5, y + 4, outer);
		guiGraphics.fill(x + 1, y + 4, x + 4, y + 5, outer);

		guiGraphics.fill(x + 1, y + 1, x + 4, y + 4, inner);
	}

	public static void renderChainDot(GuiGraphics guiGraphics, int x, int y) {
		int outer = 0xCC8B4400;
		int inner = 0xFFFF8800;

		guiGraphics.fill(x + 1, y, x + 4, y + 1, outer);
		guiGraphics.fill(x, y + 1, x + 5, y + 4, outer);
		guiGraphics.fill(x + 1, y + 4, x + 4, y + 5, outer);

		guiGraphics.fill(x + 1, y + 1, x + 4, y + 4, inner);
	}

	public static void renderBlackDot(GuiGraphics guiGraphics, int x, int y) {
		int outer = 0xCC000000;
		int inner = 0xFF000000;

		guiGraphics.fill(x + 1, y, x + 4, y + 1, outer);
		guiGraphics.fill(x, y + 1, x + 5, y + 4, outer);
		guiGraphics.fill(x + 1, y + 4, x + 4, y + 5, outer);

		guiGraphics.fill(x + 1, y + 1, x + 4, y + 4, inner);
	}

	public static void renderWhiteDot(GuiGraphics guiGraphics, int x, int y) {
		int outer = 0xCCFFFFFF;
		int inner = 0xFFFFFFFF;

		guiGraphics.fill(x + 1, y, x + 4, y + 1, outer);
		guiGraphics.fill(x, y + 1, x + 5, y + 4, outer);
		guiGraphics.fill(x + 1, y + 4, x + 4, y + 5, outer);

		guiGraphics.fill(x + 1, y + 1, x + 4, y + 4, inner);
	}

	public static void renderGrayDot(GuiGraphics guiGraphics, int x, int y) {
		int outer = 0xCC888888;
		int inner = 0xFF888888;

		guiGraphics.fill(x + 1, y, x + 4, y + 1, outer);
		guiGraphics.fill(x, y + 1, x + 5, y + 4, outer);
		guiGraphics.fill(x + 1, y + 4, x + 4, y + 5, outer);

		guiGraphics.fill(x + 1, y + 1, x + 4, y + 4, inner);
	}

	public static void renderGrayArrow(GuiGraphics guiGraphics, int x, int y) {
		int color = 0x80000000;
		// Stylized arrow with tail:
		//   ###
		//   ###
		//   ###
		//  #####
		//   ###
		//    #
		guiGraphics.fill(x + 0, y,     x + 3, y + 3, color); // Tail (3x3)
		guiGraphics.fill(x - 1, y + 3, x + 4, y + 4, color); // (5x1)
		guiGraphics.fill(x + 0, y + 4, x + 3, y + 5, color); // (3x1)
		guiGraphics.fill(x + 1, y + 5, x + 2, y + 6, color); // (1x1)
	}

	// Stylized arrow with tail:
	//   #####
	//   #####
	//   #####
	//   #####
	//  #######
	//   #####
	//    ###
	//     #
	public static void renderOrangeArrowOutline(GuiGraphics guiGraphics, int x, int y) {
		int color = 0xFFFF9A1F;
		guiGraphics.fill(x - 1, y - 1, x + 4, y + 2, color); // Stem (5x3)
		guiGraphics.fill(x - 2, y + 2, x + 5, y + 5, color); // Wide base (7x3)
		guiGraphics.fill(x - 1, y + 5, x + 4, y + 6, color); // Taper 1 (5x1)
		guiGraphics.fill(x + 0, y + 6, x + 3, y + 7, color); // Taper 2 (3x1)
	}

	public static void renderRetrievalX(net.minecraft.client.gui.GuiGraphics guiGraphics, int x, int y) {
		int color = 0x80000000;
		renderPattern(guiGraphics, x, y, RETRIEVAL_X_PATTERN, color, RETRIEVAL_X_SCALE);
	}

	private static void renderPattern(net.minecraft.client.gui.GuiGraphics guiGraphics, int centerX, int centerY, String pattern, int color, float scale) {
		if (pattern == null || pattern.isBlank()) {
			return;
		}

		String[] rows = pattern.split("\\n");
		int height = rows.length;
		int width = 0;
		for (String row : rows) {
			width = Math.max(width, row.length());
		}

		float scaledWidth = width * scale;
		float scaledHeight = height * scale;
		float startX = centerX - (scaledWidth / 2.0f);
		float startY = centerY - (scaledHeight / 2.0f);

		guiGraphics.pose().pushPose();
		guiGraphics.pose().translate(startX, startY, 0);
		guiGraphics.pose().scale(scale, scale, 1.0f);
		try {
			for (int rowIndex = 0; rowIndex < rows.length; rowIndex++) {
				String row = rows[rowIndex];
				for (int columnIndex = 0; columnIndex < row.length(); columnIndex++) {
					if (row.charAt(columnIndex) != '#') {
						continue;
					}
					guiGraphics.fill(columnIndex, rowIndex, columnIndex + 1, rowIndex + 1, color);
				}
			}
		} finally {
			guiGraphics.pose().popPose();
		}
	}
}
