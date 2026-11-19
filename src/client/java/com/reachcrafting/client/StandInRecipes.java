package com.reachcrafting.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import com.reachcrafting.ReachCraftingMod;
import com.reachcrafting.client.mixin.ClientRecipeBookAccessor;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.ClientRecipeBook;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.recipebook.RecipeUpdateListener;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

/**
 * Stand-ins for vanilla crafting recipes the player has not unlocked (the
 * Stand-in Recipes setting). Since 1.21.2 the server only sends unlocked
 * recipes, so a fresh player on a server cannot chain a wooden pickaxe from
 * logs even though vanilla crafting itself never checks unlocks.
 *
 * <p>The recipes come from the vanilla data pack inside the game's own jar,
 * decoded with the registries and tags the server sent, so each stand-in's
 * display equals what the server sends once the recipe unlocks (measured:
 * all 1249 crafting displays). Stand-ins are put straight into the client
 * recipe book's known map, so the book, search, chain planner and every
 * craftability check see them like real recipes, under ids from a reserved
 * range.</p>
 *
 * <p>The server ignores a place-recipe packet for a recipe the player does
 * not know, so a stand-in is placed by ordinary clicks instead (place, at
 * the handlePlaceRecipe choke point). Taking the result unlocks the real
 * recipe server-side; its display equals the stand-in's, so the next book
 * rebuild drops the stand-in, and until then a place for it is sent as the
 * real recipe (aliases). A server that refuses crafting locked recipes
 * (limited_crafting, or a datapack that changed a recipe) leaves the result
 * slot empty: verify notices and bans the recipe, or every stand-in when
 * none has worked on this server yet.</p>
 */
public final class StandInRecipes {
	/**
	 * Stand-in display ids count DOWN from here. Negative, because a server
	 * hands out list indexes but no range above them is safe: a singleplayer
	 * world once handed out 1326191332 (see VirtualRetrievalRecipeBookEntries),
	 * and retrieval entries fill 1e9 to 1.9e9.
	 */
	private static final int ID_BASE = -1_000_000;
	/** Group ids for stand-ins, past any group number a server hands out. */
	private static final int GROUP_BASE = 1_000_000;
	/** Ticks a placed stand-in may wait for its server result before counting as refused. */
	private static final int VERIFY_TICKS = 40;

	private record StandIn(int index, String recipeKey, RecipeDisplayEntry entry, String outputId, List<Set<String>> slots) {
	}


	private static List<StandIn> standIns = List.of();
	private static final Map<Integer, StandIn> BY_INDEX = new HashMap<>();
	/** Stand-in index -> real display id, once the real recipe is known. */
	private static final Map<Integer, RecipeDisplayId> ALIASES = new HashMap<>();
	private static Object loadedFor;
	private static boolean[] discovered = new boolean[0];
	private static int discoveredGeneration = Integer.MIN_VALUE;
	private static String discoveredContext;
	private static boolean refreshRequested;
	private static boolean disabledHere;
	private static boolean workedHere;
	private static final Set<String> BANNED = new HashSet<>();
	private static final Map<Integer, RecipeIngredientSummary> SUMMARIES = new HashMap<>();
	/** The crafting grid as last seen, to tell how long it has sat unchanged. */
	private static List<ItemStack> watchedGrid = List.of();
	private static int watchedContainer = -1;
	private static long gridChangedAt;
	private static boolean gridChecked;
	private static long ticks;

	private StandInRecipes() {
	}

	public static void init() {
		ClientTickEvents.END_CLIENT_TICK.register(StandInRecipes::tick);
	}

	public static boolean isStandIn(RecipeDisplayId id) {
		return id != null && id.index() <= ID_BASE;
	}

	/** Asks for a book rebuild on a later tick (setting changed, new discoveries). */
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
		Map<RecipeDisplayId, RecipeDisplayEntry> known = ((ClientRecipeBookAccessor) client.player.getRecipeBook()).getKnown();
		int inBook = 0;
		for (RecipeDisplayId id : known.keySet()) {
			if (isStandIn(id)) {
				inBook++;
			}
		}
		int discoveredCount = 0;
		for (boolean d : discovered) {
			if (d) {
				discoveredCount++;
			}
		}
		StringBuilder sample = new StringBuilder();
		for (StandIn standIn : standIns) {
			if (known.containsKey(standIn.entry().id()) && sample.length() < 600) {
				sample.append(standIn.recipeKey().substring("minecraft:".length())).append(' ');
			}
		}
		ReachCraftingMod.diag("[stand_in] status mode={} loaded={} in_book={} discovered={} real_covered={} known={} banned={} disabled_here={} worked_here={} experienced={} sample={}",
			ReachCraftingConfig.get().lockedRecipes(), standIns.size(), inBook, discoveredCount, ALIASES.size(), known.size(),
			BANNED, disabledHere, workedHere, ReachCraftingConfig.get().experiencedItemIds().size(), sample.toString().trim());
	}

	// ---------------------------------------------------------------- loading

	private static boolean ensureLoaded(Minecraft client) {
		if (client.level == null) {
			return false;
		}
		// The level's registry access carries the server's tags; a new level
		// (join, dimension change keeps it) means new tags.
		Object key = client.level.registryAccess();
		if (key == loadedFor) {
			return true;
		}
		long start = System.nanoTime();
		List<StandIn> loaded = new ArrayList<>();
		BY_INDEX.clear();
		ALIASES.clear();
		SUMMARIES.clear();
		try {
			Map<Identifier, IoSupplier<InputStream>> files = new TreeMap<>();
			ServerPacksSource.createVanillaPackSource().fullResources()
				.listResources(PackType.SERVER_DATA, "minecraft", "recipe", (location, supplier) -> files.put(location, supplier));
			DynamicOps<JsonElement> ops = client.level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
			FeatureFlagSet features = client.level.enabledFeatures();
			ContextMap context = SlotDisplayContext.fromLevel(client.level);
			Map<String, Integer> groups = new HashMap<>();
			int failed = 0;
			// Sorted by file name, so a recipe keeps its id across sessions
			// (the recent-recipes list stores display ids).
			for (Map.Entry<Identifier, IoSupplier<InputStream>> file : files.entrySet()) {
				String path = file.getKey().getPath();
				String recipeKey = "minecraft:" + path.substring("recipe/".length(), path.length() - ".json".length());
				Recipe<?> recipe;
				try (InputStream in = file.getValue().get()) {
					JsonElement json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
					var result = Recipe.DIRECT_CODEC.parse(ops, json);
					if (result.error().isPresent()) {
						failed++;
						continue;
					}
					recipe = result.getOrThrow();
				} catch (Exception e) {
					failed++;
					continue;
				}
				if (!(recipe instanceof CraftingRecipe) || recipe.isSpecial() || recipe.placementInfo().isImpossibleToPlace()) {
					continue;
				}
				OptionalInt group = recipe.group().isEmpty()
					? OptionalInt.empty()
					: OptionalInt.of(GROUP_BASE + groups.computeIfAbsent(recipe.group(), g -> groups.size()));
				for (RecipeDisplay display : recipe.display()) {
					if (!display.isEnabled(features)) {
						continue;
					}
					int index = loaded.size();
					RecipeDisplayEntry entry = new RecipeDisplayEntry(new RecipeDisplayId(ID_BASE - index), display, group,
						recipe.recipeBookCategory(), java.util.Optional.of(recipe.placementInfo().ingredients()));
					ItemStack output = RecipeVariantResolver.resolveDisplayStack(display, context);
					List<Set<String>> slots = new ArrayList<>();
					for (RecipeIngredientSummary.IngredientSlot slot : RecipeIngredientSummary.fromDisplay(display, context).slots()) {
						if (!slot.isEmpty()) {
							slots.add(Set.copyOf(slot.itemIds()));
						}
					}
					StandIn standIn = new StandIn(index, recipeKey, entry, output.isEmpty() ? null : itemId(output), List.copyOf(slots));
					loaded.add(standIn);
					BY_INDEX.put(ID_BASE - index, standIn);
				}
			}
			ReachCraftingMod.diag("[stand_in] loaded recipes={} failed={} ms={}", loaded.size(), failed,
				String.format("%.1f", (System.nanoTime() - start) / 1e6));
		} catch (RuntimeException e) {
			ReachCraftingMod.LOGGER.warn("[stand_in] could not load vanilla recipes", e);
		}
		standIns = List.copyOf(loaded);
		discovered = new boolean[standIns.size()];
		discoveredGeneration = Integer.MIN_VALUE;
		loadedFor = key;
		return true;
	}

	private static String itemId(ItemStack stack) {
		return stack.getItem().builtInRegistryHolder().key().identifier().toString();
	}

	// -------------------------------------------------------------- discovery

	/**
	 * Recomputes which stand-ins are discovered: craftable from items this
	 * world has seen, directly or through other crafts. Returns true when
	 * the set changed. Discoveries only grow with the experienced items, so
	 * a recipe never disappears again.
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

	/**
	 * Brings the stand-ins in the known map up to date. Runs at the head of
	 * every ClientRecipeBook.rebuildCollections (a server unlock, a removal,
	 * our own refresh), so the collections vanilla then builds include them.
	 */
	public static void beforeRebuild(ClientRecipeBook book) {
		Minecraft client = Minecraft.getInstance();
		if (client.player == null || book != client.player.getRecipeBook()) {
			return;
		}
		Map<RecipeDisplayId, RecipeDisplayEntry> known = ((ClientRecipeBookAccessor) book).getKnown();
		ReachCraftingConfig config = ReachCraftingConfig.get();
		ReachCraftingConfig.LockedRecipes mode = config.enabled() ? config.lockedRecipes() : ReachCraftingConfig.LockedRecipes.OFF;
		boolean active = mode != ReachCraftingConfig.LockedRecipes.OFF && !disabledHere && ensureLoaded(client);
		if (active && mode == ReachCraftingConfig.LockedRecipes.DISCOVERED) {
			updateDiscovered();
		}

		Map<RecipeDisplay, RecipeDisplayId> real = new HashMap<>();
		for (RecipeDisplayEntry entry : known.values()) {
			if (!isStandIn(entry.id())) {
				real.put(entry.display(), entry.id());
			}
		}
		ALIASES.clear();
		Set<Integer> wanted = new HashSet<>();
		if (active) {
			for (StandIn standIn : standIns) {
				RecipeDisplayId realId = real.get(standIn.entry().display());
				if (realId != null) {
					ALIASES.put(standIn.entry().id().index(), realId);
					continue;
				}
				if (BANNED.contains(standIn.recipeKey())) {
					continue;
				}
				if (mode == ReachCraftingConfig.LockedRecipes.ALL || discovered[standIn.index()]) {
					wanted.add(standIn.entry().id().index());
				}
			}
		}
		// A stand-in whose real recipe just arrived mid-craft stays until the
		// work ends: a running session may still look its id up. Its places
		// already go out as the real recipe (ALIASES).
		boolean working = isWorkRunning();
		int removed = 0;
		int kept = 0;
		var iterator = known.entrySet().iterator();
		while (iterator.hasNext()) {
			RecipeDisplayId id = iterator.next().getKey();
			if (!isStandIn(id) || wanted.contains(id.index())) {
				continue;
			}
			if (working && active && ALIASES.containsKey(id.index())) {
				kept++;
				continue;
			}
			iterator.remove();
			removed++;
		}
		int added = 0;
		for (int index : wanted) {
			RecipeDisplayId id = new RecipeDisplayId(index);
			if (!known.containsKey(id)) {
				known.put(id, BY_INDEX.get(index).entry());
				added++;
			}
		}
		if (kept > 0) {
			refreshRequested = true;
		}
		if (added > 0 || removed > 0 || kept > 0) {
			ReachCraftingMod.diag("[stand_in] sync mode={} stand_ins={} added={} removed={} kept_mid_craft={} real_covered={} known={}",
				mode, wanted.size(), added, removed, kept, ALIASES.size(), known.size());
		}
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

	/** What the server's recipe book packets do after changing the book. */
	private static void refreshBook(Minecraft client) {
		ClientRecipeBook book = client.player.getRecipeBook();
		book.rebuildCollections();
		if (client.getConnection() != null) {
			client.getConnection().searchTrees().updateRecipes(book, client.level);
		}
		RecipeButtonNearbyIndicator.clearCaches();
		if (client.gui.screen() instanceof RecipeUpdateListener listener) {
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
				BY_INDEX.clear();
				ALIASES.clear();
				BANNED.clear();
				disabledHere = false;
				workedHere = false;
				watchedContainer = -1;
				discoveredContext = null;
			}
			return;
		}
		watchGrid(client);
		ReachCraftingConfig config = ReachCraftingConfig.get();
		if (config.enabled() && config.lockedRecipes() == ReachCraftingConfig.LockedRecipes.DISCOVERED
			&& !disabledHere && loadedFor != null && updateDiscovered()) {
			refreshRequested = true;
		}
		if (refreshRequested && !isWorkRunning()) {
			refreshRequested = false;
			refreshBook(client);
		}
	}

	// -------------------------------------------------------------- placement

	/**
	 * Places a stand-in the way the server would place a recipe it knows:
	 * one copy, one more copy when the grid already holds this recipe, or as
	 * many as fit with useMaxItems. Called from the handlePlaceRecipe choke
	 * point in place of the packet. Once the real recipe is known the place
	 * goes to the server as that recipe instead.
	 */
	public static void place(Minecraft client, int containerId, RecipeDisplayId id, boolean useMaxItems) {
		RecipeDisplayId realId = ALIASES.get(id.index());
		if (realId != null) {
			ReachCraftingMod.diag("[stand_in] place as_real stand_in={} real={}", id.index(), realId.index());
			client.gameMode.handlePlaceRecipe(containerId, realId, useMaxItems);
			return;
		}
		StandIn standIn = BY_INDEX.get(id.index());
		if (standIn == null || client.player == null || client.level == null) {
			return;
		}
		AbstractContainerMenu menu = client.player.containerMenu;
		if (menu.containerId != containerId || !(menu instanceof CraftingMenu || menu instanceof InventoryMenu)
			|| !menu.getCarried().isEmpty()) {
			ReachCraftingMod.diag("[stand_in] place skipped recipe={} reason=menu", standIn.recipeKey());
			return;
		}
		int gridSlots = menu instanceof CraftingMenu ? 9 : 4;
		RecipeIngredientSummary summary = summaryOf(client, standIn);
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
					client.gameMode.handleContainerInput(containerId, slot, 0, ContainerInput.QUICK_MOVE, client.player);
				}
			}
			choices = ManualRecipePlacer.resolveSlotChoicesFromInventory(menu, summary, false);
			target = useMaxItems ? 64 : 1;
		}
		if (choices.isEmpty()) {
			ReachCraftingMod.diag("[stand_in] place recipe={} copies=0 reason=no_inputs", standIn.recipeKey());
			return;
		}
		int copies = ManualRecipePlacer.placeCrafts(client, summary, choices, target, false,
			standIn.recipeKey(), placedCopies > 0);
		ReachCraftingMod.diag("[stand_in] place recipe={} max={} had={} copies={}", standIn.recipeKey(), useMaxItems, placedCopies, copies);
	}

	private static RecipeIngredientSummary summaryOf(Minecraft client, StandIn standIn) {
		return SUMMARIES.computeIfAbsent(standIn.index(),
			i -> RecipeIngredientSummary.fromDisplay(standIn.entry().display(), SlotDisplayContext.fromLevel(client.level)));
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
	 * Watches the crafting grid, however it was filled (a stand-in place, a
	 * queue's committed click placement, a chain step, the player by hand).
	 * A grid laid out as a stand-in in the book with an empty result for
	 * VERIFY_TICKS means the server refused the craft: that stand-in is
	 * banned, or every stand-in when none has crafted on this server yet
	 * (limited_crafting). onContainerInput notes the ones that worked.
	 */
	private static void watchGrid(Minecraft client) {
		if (loadedFor == null || standIns.isEmpty() || disabledHere) {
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
		StandIn standIn = standInLaidOut(client, menu, gridSlots);
		if (standIn != null) {
			refused(standIn.recipeKey());
		}
	}

	/**
	 * Called for every container click. Taking a result off a grid laid out
	 * as a stand-in proves this server crafts locked recipes, so a later
	 * refusal only bans that one recipe. Checked here rather than when the
	 * result shows: the mod often takes it in the tick it arrives.
	 */
	public static void onContainerInput(int slotId) {
		if (slotId != 0 || workedHere || loadedFor == null) {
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
		StandIn standIn = standInLaidOut(client, menu, menu instanceof CraftingMenu ? 9 : 4);
		if (standIn != null) {
			workedHere = true;
			ReachCraftingMod.diag("[stand_in] verified recipe={}", standIn.recipeKey());
		}
	}

	/** The stand-in in the book whose layout the grid holds, or null. */
	private static StandIn standInLaidOut(Minecraft client, AbstractContainerMenu menu, int gridSlots) {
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
		Map<RecipeDisplayId, RecipeDisplayEntry> known = ((ClientRecipeBookAccessor) client.player.getRecipeBook()).getKnown();
		for (RecipeDisplayId id : known.keySet()) {
			StandIn standIn = isStandIn(id) && !ALIASES.containsKey(id.index()) ? BY_INDEX.get(id.index()) : null;
			if (standIn == null || standIn.slots().size() != gridItems.size()) {
				continue;
			}
			// Cheap filter before the layout check: every grid item must be
			// accepted somewhere in the recipe.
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
			RecipeIngredientSummary summary = summaryOf(client, standIn);
			if (placedCopies(menu, summary, summary.gridSlotIndices(gridSlots), gridSlots) > 0) {
				return standIn;
			}
		}
		return null;
	}

	private static void refused(String recipeKey) {
		BANNED.add(recipeKey);
		if (!workedHere) {
			disabledHere = true;
			ReachCraftingMod.LOGGER.info("[stand_in] server refused locked recipe {}: stand-ins off for this server", recipeKey);
			ReachCraftingModClient.sendChat("This server does not allow crafting recipes you have not unlocked, so Stand-in Recipes are off here.");
		} else {
			ReachCraftingMod.LOGGER.info("[stand_in] server refused locked recipe {}: that stand-in is off", recipeKey);
		}
		refreshRequested = true;
	}
}
