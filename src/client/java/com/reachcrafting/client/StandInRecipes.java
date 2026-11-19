package com.reachcrafting.client;

import com.reachcrafting.ReachCraftingMod;
import com.reachcrafting.client.mixin.ClientRecipeBookAccessor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.ClientRecipeBook;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.client.gui.screens.recipebook.RecipeUpdateListener;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.stats.RecipeBook;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;

/**
 * Stand-in Recipes on the RecipeHolder lineage (1.21.1 and older). Here the
 * server sends every recipe to the client on join, and the recipe book only
 * hides the ones the player has not unlocked: RecipeBook.contains filters
 * each collection's known list. So a "stand-in" is simply a locked recipe
 * the book is told it contains (ClientRecipeBookMixin), with the same id as
 * the real one. The chain planner already plans through every synced recipe
 * on this lineage.
 *
 * <p>The server ignores a place-recipe packet for a recipe the player does
 * not know, so a stand-in is placed by ordinary clicks instead (place, at
 * the handlePlaceRecipe choke point). Taking the result unlocks the recipe
 * server-side; from then on contains() is true for real and the recipe is
 * no stand-in any more. A server that refuses crafting locked recipes
 * (doLimitedCrafting) leaves the result slot empty: watchGrid notices and
 * bans the recipe, or every stand-in when none has worked on this server
 * yet.</p>
 */
public final class StandInRecipes {
	/** Ticks a laid-out stand-in may wait for its server result before counting as refused. */
	private static final int VERIFY_TICKS = 40;

	private record StandIn(int index, RecipeHolder<?> holder, String outputId, List<Set<String>> slots) {
	}

	private static List<StandIn> standIns = List.of();
	private static final Map<ResourceLocation, StandIn> BY_ID = new HashMap<>();
	/** Ids the book is told it contains right now (stand-ins in effect). */
	private static Set<ResourceLocation> active = Set.of();
	/** Locked recipes placed by clicks this session, so a refusal is noticed for them too. */
	private static final Set<ResourceLocation> PLACED = new HashSet<>();
	private static Object loadedFor;
	private static boolean[] discovered = new boolean[0];
	private static int discoveredGeneration = Integer.MIN_VALUE;
	private static String discoveredContext;
	private static boolean refreshRequested;
	private static boolean disabledHere;
	private static boolean workedHere;
	private static final Set<ResourceLocation> BANNED = new HashSet<>();
	/** Per recipe and grid size (a shaped recipe lays out differently in 2x2 and 3x3). */
	private static final Map<String, RecipeIngredientSummary> SUMMARIES = new HashMap<>();
	private static List<ItemStack> watchedGrid = List.of();
	private static int watchedContainer = -1;
	private static long gridChangedAt;
	private static boolean gridChecked;
	private static long ticks;
	private static int lastGeneration = Integer.MIN_VALUE;
	private static int lastKnownSize = -1;

	private StandInRecipes() {
	}

	public static void init() {
		ClientTickEvents.END_CLIENT_TICK.register(StandInRecipes::tick);
	}

	/** A recipe the book shows although the player has not unlocked it. */
	public static boolean isStandIn(RecipeHolder<?> recipe) {
		return recipe != null && active.contains(recipe.id());
	}

	/**
	 * Whether a place for this recipe must go by clicks: Stand-in Recipes is
	 * on here and the player has not unlocked it. Independent of the book's
	 * Discovered view, because on this lineage the chain planner already
	 * plans through every synced recipe, and a chain may reach a locked step
	 * before the book's next sync (which also waits for work to finish).
	 */
	public static boolean placesByClicks(RecipeHolder<?> recipe) {
		Minecraft client = Minecraft.getInstance();
		ReachCraftingConfig config = ReachCraftingConfig.get();
		if (recipe == null || client.player == null || !config.enabled()
			|| config.lockedRecipes() == ReachCraftingConfig.LockedRecipes.OFF || disabledHere
			|| BANNED.contains(recipe.id()) || !ensureLoaded(client) || !BY_ID.containsKey(recipe.id())) {
			return false;
		}
		return !realKnown(client).contains(recipe.id());
	}

	/** RecipeBook.contains for the client player's book: true for stand-ins in effect. */
	public static boolean bookContains(RecipeBook book, ResourceLocation id) {
		if (active.isEmpty() || id == null || !active.contains(id)) {
			return false;
		}
		Minecraft client = Minecraft.getInstance();
		return client.player != null && book == client.player.getRecipeBook();
	}

	/** Asks for a book refresh on a later tick (setting changed, new discoveries). */
	public static void requestRefresh() {
		refreshRequested = true;
	}

	/** Harness: as on joining a new server, nothing banned or verified yet. */
	static void forgetServerVerdicts() {
		BANNED.clear();
		disabledHere = false;
		workedHere = false;
		refreshRequested = true;
	}

	/** Harness: one line saying what the stand-ins look like right now. */
	static void logStatus(Minecraft client) {
		if (client.player == null) {
			return;
		}
		int discoveredCount = 0;
		for (boolean d : discovered) {
			if (d) {
				discoveredCount++;
			}
		}
		StringBuilder sample = new StringBuilder();
		for (ResourceLocation id : active) {
			if (sample.length() < 600) {
				sample.append(id.getPath()).append(' ');
			}
		}
		ReachCraftingMod.diag("[stand_in] status mode={} loaded={} in_book={} discovered={} known={} banned={} disabled_here={} worked_here={} experienced={} sample={}",
			ReachCraftingConfig.get().lockedRecipes(), standIns.size(), active.size(), discoveredCount,
			realKnown(client).size(), BANNED, disabledHere, workedHere,
			ReachCraftingConfig.get().experiencedItemIds().size(), sample.toString().trim());
	}

	private static Set<ResourceLocation> realKnown(Minecraft client) {
		return ((ClientRecipeBookAccessor) client.player.getRecipeBook()).getKnown();
	}

	// ---------------------------------------------------------------- loading

	/** The crafting recipes the server sent, read once per recipe set. */
	private static boolean ensureLoaded(Minecraft client) {
		if (client.level == null || client.getConnection() == null) {
			return false;
		}
		var manager = client.getConnection().getRecipeManager();
		Object key = List.of(manager, manager.getRecipes().size(), client.level.registryAccess());
		if (key.equals(loadedFor)) {
			return true;
		}
		long start = System.nanoTime();
		List<StandIn> loaded = new ArrayList<>();
		BY_ID.clear();
		SUMMARIES.clear();
		for (RecipeHolder<?> holder : manager.getRecipes()) {
			Recipe<?> recipe = holder.value();
			if (!(recipe instanceof CraftingRecipe) || recipe.isSpecial() || recipe.isIncomplete()) {
				continue;
			}
			List<Set<String>> slots = new ArrayList<>();
			for (Ingredient ingredient : recipe.getIngredients()) {
				if (ingredient.isEmpty()) {
					continue;
				}
				Set<String> ids = new LinkedHashSet<>();
				for (ItemStack stack : ingredient.getItems()) {
					ids.add(itemId(stack));
				}
				if (!ids.isEmpty()) {
					slots.add(Set.copyOf(ids));
				}
			}
			ItemStack output = recipe.getResultItem(client.level.registryAccess());
			StandIn standIn = new StandIn(loaded.size(), holder, output.isEmpty() ? null : itemId(output), List.copyOf(slots));
			loaded.add(standIn);
			BY_ID.put(holder.id(), standIn);
		}
		ReachCraftingMod.diag("[stand_in] loaded recipes={} failed=0 ms={}", loaded.size(),
			String.format("%.1f", (System.nanoTime() - start) / 1e6));
		standIns = List.copyOf(loaded);
		discovered = new boolean[standIns.size()];
		discoveredGeneration = Integer.MIN_VALUE;
		loadedFor = key;
		return true;
	}

	private static String itemId(ItemStack stack) {
		return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
	}

	// -------------------------------------------------------------- discovery

	/**
	 * Recomputes which recipes are discovered: craftable from items this
	 * world has seen, directly or through other crafts. Returns true when
	 * the set changed. Discoveries only grow with the experienced items.
	 */
	private static boolean updateDiscovered() {
		ReachCraftingConfig config = ReachCraftingConfig.get();
		String context = config.storageContext();
		if (config.experiencedGeneration() == discoveredGeneration && java.util.Objects.equals(context, discoveredContext)) {
			return false;
		}
		discoveredGeneration = config.experiencedGeneration();
		discoveredContext = context;
		Set<String> reachable = new HashSet<>(config.experiencedItemIds());
		boolean[] next = new boolean[standIns.size()];
		boolean progress = true;
		while (progress) {
			progress = false;
			for (StandIn standIn : standIns) {
				if (next[standIn.index()]) {
					continue;
				}
				boolean craftable = true;
				for (Set<String> slot : standIn.slots()) {
					boolean any = false;
					for (String itemId : slot) {
						if (reachable.contains(itemId)) {
							any = true;
							break;
						}
					}
					if (!any) {
						craftable = false;
						break;
					}
				}
				if (craftable) {
					next[standIn.index()] = true;
					if (standIn.outputId() != null && reachable.add(standIn.outputId())) {
						progress = true;
					}
				}
			}
		}
		boolean changed = !java.util.Arrays.equals(next, discovered);
		discovered = next;
		return changed;
	}

	// ------------------------------------------------------------------- sync

	/** Recomputes the stand-ins in effect; true when the set changed. */
	private static boolean sync(Minecraft client) {
		ReachCraftingConfig config = ReachCraftingConfig.get();
		ReachCraftingConfig.LockedRecipes mode = config.enabled() ? config.lockedRecipes() : ReachCraftingConfig.LockedRecipes.OFF;
		boolean on = mode != ReachCraftingConfig.LockedRecipes.OFF && !disabledHere && ensureLoaded(client);
		if (on && mode == ReachCraftingConfig.LockedRecipes.DISCOVERED) {
			updateDiscovered();
		}
		Set<ResourceLocation> next = new HashSet<>();
		if (on) {
			Set<ResourceLocation> known = realKnown(client);
			for (StandIn standIn : standIns) {
				ResourceLocation id = standIn.holder().id();
				if (known.contains(id) || BANNED.contains(id)) {
					continue;
				}
				if (mode == ReachCraftingConfig.LockedRecipes.ALL || discovered[standIn.index()]) {
					next.add(id);
				}
			}
		}
		if (next.equals(active)) {
			return false;
		}
		ReachCraftingMod.diag("[stand_in] sync mode={} stand_ins={} added={} removed={} known={}", mode, next.size(),
			next.stream().filter(id -> !active.contains(id)).count(), active.stream().filter(id -> !next.contains(id)).count(),
			realKnown(client).size());
		active = Set.copyOf(next);
		return true;
	}

	private static boolean isWorkRunning() {
		return RecipeBookClickCapture.getReplayBatch() != null
			|| AutoMoveController.isAutomatedInteractionRunning()
			|| NearbyContainerDryRun.isActiveSessionRunning()
			|| InventoryGridRestoreTracker.isRestoring()
			|| BulkAutoCraftController.isActive()
			|| ChainCraftController.isActive()
			|| BulkChainCraftController.isActive();
	}

	/** What the client does after a recipe book packet: each collection re-filters its known list. */
	private static void refreshBook(Minecraft client) {
		ClientRecipeBook book = client.player.getRecipeBook();
		for (RecipeCollection collection : book.getCollections()) {
			collection.updateKnownRecipes(book);
		}
		RecipeButtonNearbyIndicator.clearCaches();
		if (client.screen instanceof RecipeUpdateListener listener) {
			listener.recipesUpdated();
		}
	}

	private static void tick(Minecraft client) {
		ticks++;
		if (client.player == null || client.level == null) {
			if (loadedFor != null) {
				// Left the world: the next one is a new server with its own rules.
				loadedFor = null;
				standIns = List.of();
				BY_ID.clear();
				active = Set.of();
				PLACED.clear();
				BANNED.clear();
				disabledHere = false;
				workedHere = false;
				watchedContainer = -1;
				discoveredContext = null;
			}
			return;
		}
		watchGrid(client);
		// A server unlock removes a stand-in (it is known for real now), a
		// new experienced item may add some: resync as soon as either moves,
		// and once a second regardless.
		int generation = ReachCraftingConfig.get().experiencedGeneration();
		int knownSize = realKnown(client).size();
		if (generation != lastGeneration || knownSize != lastKnownSize || ticks % 20 == 0) {
			lastGeneration = generation;
			lastKnownSize = knownSize;
			refreshRequested = true;
		}
		if (refreshRequested && !isWorkRunning()) {
			refreshRequested = false;
			if (sync(client)) {
				refreshBook(client);
			}
		}
	}

	// -------------------------------------------------------------- placement

	/**
	 * Places a stand-in the way the server would place a recipe it knows:
	 * one copy, one more copy when the grid already holds this recipe, or as
	 * many as fit with useMaxItems. Called from the handlePlaceRecipe choke
	 * point in place of the packet.
	 */
	public static void place(Minecraft client, int containerId, RecipeHolder<?> recipe, boolean useMaxItems) {
		StandIn standIn = recipe == null ? null : BY_ID.get(recipe.id());
		if (standIn == null || client.player == null || client.level == null) {
			return;
		}
		AbstractContainerMenu menu = client.player.containerMenu;
		if (menu.containerId != containerId || !(menu instanceof CraftingMenu || menu instanceof InventoryMenu)
			|| !menu.getCarried().isEmpty()) {
			ReachCraftingMod.diag("[stand_in] place skipped recipe={} reason=menu", recipe.id());
			return;
		}
		int gridSlots = menu instanceof CraftingMenu ? 9 : 4;
		RecipeIngredientSummary summary = summaryOf(standIn, gridSlots);
		List<Integer> gridIndices = summary.gridSlotIndices(gridSlots);
		int placedCopies = placedCopies(menu, summary, gridIndices, gridSlots);
		List<String> choices;
		int target;
		if (placedCopies > 0) {
			choices = new ArrayList<>();
			for (int i = 0; i < summary.slots().size(); i++) {
				ItemStack inGrid = menu.getSlot(gridIndices.get(i)).getItem();
				choices.add(inGrid.isEmpty() ? null : itemId(inGrid));
			}
			target = useMaxItems ? 64 : placedCopies + 1;
		} else {
			// Like the server: whatever else is in the grid goes back first.
			for (int slot = 1; slot <= gridSlots; slot++) {
				if (!menu.getSlot(slot).getItem().isEmpty()) {
					client.gameMode.handleInventoryMouseClick(containerId, slot, 0, ClickType.QUICK_MOVE, client.player);
				}
			}
			choices = ManualRecipePlacer.resolveSlotChoicesFromInventory(menu, summary, false);
			target = useMaxItems ? 64 : 1;
		}
		if (choices.isEmpty()) {
			ReachCraftingMod.diag("[stand_in] place recipe={} copies=0 reason=no_inputs", recipe.id());
			return;
		}
		PLACED.add(recipe.id());
		int copies = ManualRecipePlacer.placeCrafts(client, summary, choices, target, false,
			recipe.id().toString(), placedCopies > 0);
		ReachCraftingMod.diag("[stand_in] place recipe={} max={} had={} copies={}", recipe.id(), useMaxItems, placedCopies, copies);
	}

	private static RecipeIngredientSummary summaryOf(StandIn standIn, int gridSlots) {
		return SUMMARIES.computeIfAbsent(standIn.holder().id() + "#" + gridSlots,
			key -> RecipeIngredientSummary.fromRecipe(standIn.holder(), gridSlots));
	}

	/**
	 * Copies of this recipe the grid already holds, laid out where the
	 * recipe needs them and nothing else in the grid; 0 when it does not.
	 */
	private static int placedCopies(AbstractContainerMenu menu, RecipeIngredientSummary summary, List<Integer> gridIndices, int gridSlots) {
		if (gridIndices.size() != summary.slots().size()) {
			return 0;
		}
		int copies = Integer.MAX_VALUE;
		for (int slot = 1; slot <= gridSlots; slot++) {
			ItemStack inGrid = menu.getSlot(slot).getItem();
			int mapped = gridIndices.indexOf(slot);
			RecipeIngredientSummary.IngredientSlot wanted = mapped >= 0 ? summary.slots().get(mapped) : null;
			if (wanted == null || wanted.isEmpty()) {
				if (!inGrid.isEmpty()) {
					return 0;
				}
				continue;
			}
			if (inGrid.isEmpty() || !wanted.itemIds().contains(itemId(inGrid))) {
				return 0;
			}
			copies = Math.min(copies, inGrid.getCount());
		}
		return copies == Integer.MAX_VALUE ? 0 : copies;
	}

	/**
	 * Watches the crafting grid, however it was filled. A grid laid out as a
	 * stand-in with an empty result for VERIFY_TICKS means the server refused
	 * the craft: that recipe is banned, or every stand-in when none has
	 * crafted on this server yet (doLimitedCrafting).
	 */
	private static void watchGrid(Minecraft client) {
		if ((active.isEmpty() && PLACED.isEmpty()) || disabledHere) {
			return;
		}
		AbstractContainerMenu menu = client.player.containerMenu;
		if (!(menu instanceof CraftingMenu) && !(menu instanceof InventoryMenu)) {
			watchedContainer = -1;
			return;
		}
		int gridSlots = menu instanceof CraftingMenu ? 9 : 4;
		boolean changed = menu.containerId != watchedContainer || watchedGrid.size() != gridSlots;
		for (int slot = 1; !changed && slot <= gridSlots; slot++) {
			changed = !ItemStack.matches(menu.getSlot(slot).getItem(), watchedGrid.get(slot - 1));
		}
		if (changed) {
			List<ItemStack> grid = new ArrayList<>(gridSlots);
			for (int slot = 1; slot <= gridSlots; slot++) {
				grid.add(menu.getSlot(slot).getItem().copy());
			}
			watchedGrid = grid;
			watchedContainer = menu.containerId;
			gridChangedAt = ticks;
			gridChecked = false;
		}
		boolean resultEmpty = menu.getSlot(0).getItem().isEmpty();
		if (gridChecked || !resultEmpty || ticks - gridChangedAt < VERIFY_TICKS) {
			return;
		}
		gridChecked = true;
		StandIn standIn = standInLaidOut(menu, gridSlots);
		if (standIn != null) {
			refused(standIn.holder().id());
		}
	}

	/**
	 * Called for every container click. Taking a result off a grid laid out
	 * as a stand-in proves this server crafts locked recipes, so a later
	 * refusal only bans that one recipe.
	 */
	public static void onContainerInput(int slotId) {
		if (slotId != 0 || workedHere || (active.isEmpty() && PLACED.isEmpty())) {
			return;
		}
		Minecraft client = Minecraft.getInstance();
		if (client.player == null) {
			return;
		}
		AbstractContainerMenu menu = client.player.containerMenu;
		if ((!(menu instanceof CraftingMenu) && !(menu instanceof InventoryMenu)) || menu.getSlot(0).getItem().isEmpty()) {
			return;
		}
		StandIn standIn = standInLaidOut(menu, menu instanceof CraftingMenu ? 9 : 4);
		if (standIn != null) {
			workedHere = true;
			ReachCraftingMod.diag("[stand_in] verified recipe={}", standIn.holder().id());
		}
	}

	/** The stand-in in effect whose layout the grid holds, or null. */
	private static StandIn standInLaidOut(AbstractContainerMenu menu, int gridSlots) {
		List<String> gridItems = new ArrayList<>();
		for (int slot = 1; slot <= gridSlots; slot++) {
			ItemStack stack = menu.getSlot(slot).getItem();
			if (!stack.isEmpty()) {
				gridItems.add(itemId(stack));
			}
		}
		if (gridItems.isEmpty()) {
			return null;
		}
		Set<ResourceLocation> candidates = new HashSet<>(active);
		candidates.addAll(PLACED);
		for (ResourceLocation id : candidates) {
			StandIn standIn = BY_ID.get(id);
			if (standIn != null && realKnown(Minecraft.getInstance()).contains(id)) {
				continue;
			}
			if (standIn == null || standIn.slots().size() != gridItems.size()) {
				continue;
			}
			boolean plausible = true;
			for (String itemId : gridItems) {
				boolean accepted = false;
				for (Set<String> slot : standIn.slots()) {
					if (slot.contains(itemId)) {
						accepted = true;
						break;
					}
				}
				if (!accepted) {
					plausible = false;
					break;
				}
			}
			if (!plausible) {
				continue;
			}
			RecipeIngredientSummary summary = summaryOf(standIn, gridSlots);
			if (placedCopies(menu, summary, summary.gridSlotIndices(gridSlots), gridSlots) > 0) {
				return standIn;
			}
		}
		return null;
	}

	private static void refused(ResourceLocation id) {
		BANNED.add(id);
		if (!workedHere) {
			disabledHere = true;
			ReachCraftingMod.LOGGER.info("[stand_in] server refused locked recipe {}: stand-ins off for this server", id);
			ReachCraftingModClient.sendChat("This server does not allow crafting recipes you have not unlocked, so Stand-in Recipes are off here.");
		} else {
			ReachCraftingMod.LOGGER.info("[stand_in] server refused locked recipe {}: that stand-in is off", id);
		}
		refreshRequested = true;
	}
}
