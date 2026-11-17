package com.reachcrafting.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.reachcrafting.ReachCraftingMod;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;

public final class ReachCraftingConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	// An automated (suite) launch keeps its own copy: see AutomatedLaunchProfile.
	private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve(
		AutomatedLaunchProfile.fileName(FabricLoader.getInstance().getConfigDir(), "effortless-crafting.json"));
	private static final boolean DEFAULT_ENABLED = true;
	private static final NearbyContainerUsageMode DEFAULT_ENABLE_NEARBY_CONTAINER_USAGE = NearbyContainerUsageMode.CTRL_HELD;
	private static final boolean DEFAULT_REDISTRIBUTE_TO_CRAFT_WHEN_NEEDED = true;
	private static final InWorldFilterMode DEFAULT_IN_WORLD_FILTER_MODE = InWorldFilterMode.NONE;
	private static final RevolvingCraftHandling DEFAULT_REVOLVING_CRAFT_HANDLING = RevolvingCraftHandling.SPECIFIC_VARIANT_ONLY;
	private static final IngredientPlanning.CountPreference DEFAULT_COUNT_PREFERENCE = IngredientPlanning.CountPreference.HIGHEST_TOTAL;
	private static final boolean DEFAULT_PREFER_NON_STRIPPED_LOGS = true;
	private static final boolean DEFAULT_DIAGNOSTIC_LOGGING_ENABLED = false;
	private static final boolean DEFAULT_SHOW_CRAFTABILITY_INDICATORS = true;
	private static final boolean DEFAULT_ENABLE_EXISTING_OUTPUT_RETRIEVAL = true;
	private static final ExistingOutputHandling DEFAULT_EXISTING_OUTPUT_HANDLING = ExistingOutputHandling.RETRIEVE_THEN_ASK;
	private static final RetrievalOnlyRecipes DEFAULT_RETRIEVAL_ONLY_RECIPES = RetrievalOnlyRecipes.RETRIEVAL_AND_CRAFTING;
	private static final LockedRecipes DEFAULT_LOCKED_RECIPES = LockedRecipes.DISCOVERED;
	private static final boolean DEFAULT_LABEL_STAND_IN_RECIPES = false;
	private static final boolean DEFAULT_CACHE_CONTAINERS_FOR_FASTER_SEARCH = true;
	private static final boolean DEFAULT_REMEMBER_CONTAINERS = true;
	private static final boolean DEFAULT_FREEZE_REVOLVING_WHILE_QUEUING = true;
	private static final ContainerDrainOrder DEFAULT_CONTAINER_DRAIN_ORDER = ContainerDrainOrder.SMALLEST_FIRST;
	private static final FurnaceSlotAccess DEFAULT_FURNACE_SLOT_ACCESS = FurnaceSlotAccess.OUTPUT_ONLY;
	private static final boolean DEFAULT_REACH_CRAFT_HOLD_AND_RELEASE = true;
	private static final boolean DEFAULT_REACH_CRAFT_CLOSE_OVERLAY_AFTER_RELEASE = true;
	private static final boolean DEFAULT_REACH_CRAFT_PREFER_INVENTORY = true;
	private static final boolean DEFAULT_PUT_PULLED_RESOURCES_BACK = true;
	private static final boolean DEFAULT_RESTORE_INVENTORY_ITEM_POSITIONS = true;
	private static final SearchHistoryMode DEFAULT_SEARCH_HISTORY_MODE = SearchHistoryMode.ON;
	private static final RecipeBookSortingMode DEFAULT_RECIPE_BOOK_SORTING_MODE = RecipeBookSortingMode.SMART;
	private static final AutoFocusSearchMode DEFAULT_AUTO_FOCUS_SEARCH_MODE = AutoFocusSearchMode.DISABLED;
	private static final OutlineDisplayMode DEFAULT_SHOW_FILTER_OUTLINES = OutlineDisplayMode.KEYBIND;
	private static final boolean DEFAULT_SNEAK_CLICK_WHILE_HIGHLIGHTED = true;
	private static final boolean DEFAULT_AUTO_CRAFT_ENABLED = false;
	private static final AutoCraftMode DEFAULT_AUTO_CRAFT_ENABLED_MODE = AutoCraftMode.NORMAL;
	private static final boolean DEFAULT_SHOW_TOTAL_OUTPUT_COUNTS = true;
	private static final boolean DEFAULT_SHOW_GRID_PREVIEW = true;
	private static final boolean DEFAULT_DYNAMIC_AUTO_CRAFT = true;
	private static final boolean DEFAULT_ONLY_PROMPT_WHEN_DIFFERENT = true;
	private static final InputCounterVisibility DEFAULT_INPUT_COUNTER_VISIBILITY = InputCounterVisibility.SHOW_WHILE_QUEUEING;
	private static final boolean DEFAULT_INVENTORY_2X2_OFFHAND_CONSOLIDATION = true;
	private static final ScrollToPullMode DEFAULT_SCROLL_TO_PULL_MODE = ScrollToPullMode.WHILE_RESULT_OR_INVENTORY_SLOT_HOVERED;
	private static final boolean DEFAULT_TYPE_TO_FOCUS_SEARCH = true;
	private static final boolean DEFAULT_RECIPE_BOOK_PAGE_NAVIGATION = true;
	private static final boolean DEFAULT_EJECT_ITEMS_WHEN_FULL = true;
	private static final AutoCraftCapability DEFAULT_AUTO_CRAFT_CAPABILITY = AutoCraftCapability.BULK;
	private static final boolean DEFAULT_AUTO_CRAFT_OFF_AFTER_BULK = false;
	private static final boolean DEFAULT_OUTPUT_VARIANT_SWITCHING = false;
	private static final AutoCraftHandling DEFAULT_AUTO_CRAFT_HANDLING = AutoCraftHandling.HOLD;
	private static final ChainCraftingMode DEFAULT_CHAIN_CRAFTING_MODE = ChainCraftingMode.CONFIRM;
	private static final boolean DEFAULT_ENABLE_BULK_CHAIN_CRAFTING = true;
	private static final boolean DEFAULT_SHOW_CRAFT_ABORTED_MESSAGE = true;
	private static final boolean DEFAULT_SHOW_BULK_CRAFT_SUMMARY_MESSAGE = true;
	private static final int DEFAULT_BULK_DESPAWN_WARNING_SECONDS = 240;
	// Place-packet budget (server rate limiters): the starting assumed rate
	// fits under stock Paper's limiter; the max rate bounds upward probing on
	// servers that turn out not to limit at all.
	private static final double DEFAULT_PACKET_BUDGET_INITIAL_RATE = 4.0;
	private static final double DEFAULT_PACKET_BUDGET_MAX_RATE = 30.0;
	// Paper's stock all-packets limiter KICKS above 500 per 7s and the
	// budget is shared with every other packet, so 450 keeps a small
	// margin. Servers without a limiter (vanilla, Fabric) can raise this;
	// anti-cheat plugins may require lowering it.
	private static final int DEFAULT_CLICK_BUDGET_PER_WINDOW = 450;
	private static final boolean DEFAULT_PACKET_BUDGET_ADAPTIVE = true;
	private static final boolean DEFAULT_SHOW_MISSING_INGREDIENTS_MESSAGE = true;
	private static final boolean DEFAULT_SHOW_CHAIN_CRAFT_MESSAGES = true;
	private static final boolean DEFAULT_ALT_AS_REQUEST_KEY = true;
	private static final boolean DEFAULT_ALT_CLICK_INSTANT_CRAFT = true;
	private static final boolean DEFAULT_DEBUG_MESSAGES_ENABLED = false;
	private static final boolean DEFAULT_PERFORMANCE_LOGGING_ENABLED = false;
	private static final boolean DEFAULT_EXPANDED_VARIANT_MENU_TOOLTIPS = true;
	public static final List<String> DEFAULT_BLACKLIST = List.of(
		"minecraft:ender_chest",
		"minecraft:hopper",
		"minecraft:copper_chest",
		"minecraft:exposed_copper_chest",
		"minecraft:weathered_copper_chest",
		"minecraft:oxidized_copper_chest",
		"minecraft:waxed_copper_chest",
		"minecraft:waxed_exposed_copper_chest",
		"minecraft:waxed_weathered_copper_chest",
		"minecraft:waxed_oxidized_copper_chest"
	);
	private static ReachCraftingConfig instance = defaults();
	private static final int MAX_SEARCH_HISTORY = 20;

	private boolean enabled;
	private NearbyContainerUsageMode enableNearbyContainerUsage;
	private boolean redistributeToCraftWhenNeeded;
	private InWorldFilterMode inWorldFilterMode;
	private RevolvingCraftHandling revolvingCraftHandling;
	private IngredientPlanning.CountPreference countPreference;
	private boolean showCraftabilityIndicators;
	private boolean enableExistingOutputRetrieval;
	private ExistingOutputHandling existingOutputHandling;
	private RetrievalOnlyRecipes retrievalOnlyRecipes;
	private LockedRecipes lockedRecipes;
	private boolean labelStandInRecipes;
	/** Bumped whenever this world's experienced items grow (not stored). */
	private static int experiencedGeneration;
	private boolean cacheContainersForFasterSearch;
	private boolean rememberContainers;
	private boolean freezeRevolvingWhileQueuing;
	private ContainerDrainOrder containerDrainOrder;
	private FurnaceSlotAccess furnaceSlotAccess;
	private boolean reachCraftHoldAndRelease;
	private boolean reachCraftCloseOverlayAfterRelease;
	private boolean reachCraftPreferInventory;
	private boolean preferNonStrippedLogs;
	private boolean putPulledResourcesBack;
	private boolean restoreInventoryItemPositions;
	private SearchHistoryMode searchHistoryMode;
	private RecipeBookSortingMode recipeBookSortingMode;
	private AutoFocusSearchMode autoFocusSearchMode;
	private OutlineDisplayMode showFilterOutlines;
	private boolean sneakClickWhileHighlighted;
	private boolean autoCraftEnabled;
	private AutoCraftMode autoCraftEnabledMode;
	private boolean showTotalOutputCounts;
	private boolean showGridPreview;
	private boolean dynamicAutoCraft;
	private boolean onlyPromptWhenDifferent;
	private InputCounterVisibility inputCounterVisibility;
	private boolean inventory2x2OffhandConsolidation;
	private ScrollToPullMode scrollToPullMode;
	private boolean typeToFocusSearch;
	private boolean recipeBookPageNavigation;
	private boolean ejectItemsWhenFull;
	private AutoCraftCapability autoCraftCapability;
	private boolean autoCraftOffAfterBulk;
	private boolean outputVariantSwitching;
	private AutoCraftHandling autoCraftHandling;
	private ChainCraftingMode chainCraftingMode;
	private boolean enableBulkChainCrafting;
	private boolean showCraftAbortedMessage;
	private boolean showBulkCraftSummaryMessage;
	private int bulkDespawnWarningSeconds;
	private double packetBudgetInitialRate;
	private double packetBudgetMaxRate;
	private int clickBudgetPerWindow;
	private boolean packetBudgetAdaptive;
	private boolean showMissingIngredientsMessage;
	private boolean showChainCraftMessages;
	private boolean altAsRequestKey;
	private boolean altClickInstantCraft;
	private boolean debugMessagesEnabled;
	private boolean performanceLoggingEnabled;
	private boolean diagnosticLoggingEnabled;
	private boolean expandedVariantMenuTooltips;
	private Set<String> blacklistedContainerIds;
	private List<Integer> recentRecipeDisplayIds;
	private Map<String, List<Integer>> recentRecipeDisplayIdsByContext;
	private Map<String, Set<String>> experiencedItemIdsByContext;

	private static String lastSearchText = "";
	private static final List<String> searchHistory = new ArrayList<>();

	private ReachCraftingConfig() {
	}

	public static void load() {
		instance = defaults();
		if (Files.notExists(CONFIG_PATH)) {
			save();
			return;
		}

		try (Reader reader = Files.newBufferedReader(CONFIG_PATH)) {
			StoredConfig stored = GSON.fromJson(reader, StoredConfig.class);
			if (stored == null) {
				save();
				return;
			}
			instance.enabled = stored.enabled != null ? stored.enabled : DEFAULT_ENABLED;
			instance.enableNearbyContainerUsage = parseNearbyContainerUsage(stored.enableNearbyContainerUsage);
			instance.redistributeToCraftWhenNeeded = stored.redistributeToCraftWhenNeeded != null ? stored.redistributeToCraftWhenNeeded : DEFAULT_REDISTRIBUTE_TO_CRAFT_WHEN_NEEDED;
			instance.inWorldFilterMode = stored.inWorldFilterMode != null ? stored.inWorldFilterMode : DEFAULT_IN_WORLD_FILTER_MODE;
			instance.revolvingCraftHandling = stored.revolvingCraftHandling != null
				? stored.revolvingCraftHandling
				: DEFAULT_REVOLVING_CRAFT_HANDLING;
			instance.countPreference = stored.countPreference != null
				? stored.countPreference
				: DEFAULT_COUNT_PREFERENCE;
			instance.showCraftabilityIndicators = stored.showCraftabilityIndicators != null ? stored.showCraftabilityIndicators : DEFAULT_SHOW_CRAFTABILITY_INDICATORS;
			instance.enableExistingOutputRetrieval = stored.enableExistingOutputRetrieval != null ? stored.enableExistingOutputRetrieval : DEFAULT_ENABLE_EXISTING_OUTPUT_RETRIEVAL;
			instance.existingOutputHandling = stored.existingOutputHandling != null ? stored.existingOutputHandling : DEFAULT_EXISTING_OUTPUT_HANDLING;
			instance.retrievalOnlyRecipes = stored.retrievalOnlyRecipes != null ? stored.retrievalOnlyRecipes : DEFAULT_RETRIEVAL_ONLY_RECIPES;
			instance.lockedRecipes = stored.lockedRecipes != null ? stored.lockedRecipes : DEFAULT_LOCKED_RECIPES;
			instance.labelStandInRecipes = stored.labelStandInRecipes != null ? stored.labelStandInRecipes : DEFAULT_LABEL_STAND_IN_RECIPES;
			instance.cacheContainersForFasterSearch = stored.cacheContainersForFasterSearch != null
				? stored.cacheContainersForFasterSearch
				: DEFAULT_CACHE_CONTAINERS_FOR_FASTER_SEARCH;
			instance.rememberContainers = stored.rememberContainers != null
				? stored.rememberContainers
				: DEFAULT_REMEMBER_CONTAINERS;
			instance.freezeRevolvingWhileQueuing = stored.freezeRevolvingWhileQueuing != null
				? stored.freezeRevolvingWhileQueuing
				: DEFAULT_FREEZE_REVOLVING_WHILE_QUEUING;
			instance.containerDrainOrder = stored.containerDrainOrder != null ? stored.containerDrainOrder : DEFAULT_CONTAINER_DRAIN_ORDER;
			instance.furnaceSlotAccess = stored.furnaceSlotAccess != null ? stored.furnaceSlotAccess : DEFAULT_FURNACE_SLOT_ACCESS;
			instance.reachCraftHoldAndRelease = stored.reachCraftHoldAndRelease != null ? stored.reachCraftHoldAndRelease : DEFAULT_REACH_CRAFT_HOLD_AND_RELEASE;
			instance.reachCraftCloseOverlayAfterRelease = stored.reachCraftCloseOverlayAfterRelease != null ? stored.reachCraftCloseOverlayAfterRelease : DEFAULT_REACH_CRAFT_CLOSE_OVERLAY_AFTER_RELEASE;
			instance.reachCraftPreferInventory = stored.reachCraftPreferInventory != null ? stored.reachCraftPreferInventory : DEFAULT_REACH_CRAFT_PREFER_INVENTORY;
			instance.preferNonStrippedLogs = stored.preferNonStrippedLogs != null ? stored.preferNonStrippedLogs : DEFAULT_PREFER_NON_STRIPPED_LOGS;
			instance.putPulledResourcesBack = stored.putPulledResourcesBack != null ? stored.putPulledResourcesBack : DEFAULT_PUT_PULLED_RESOURCES_BACK;
			instance.restoreInventoryItemPositions = stored.restoreInventoryItemPositions != null ? stored.restoreInventoryItemPositions : DEFAULT_RESTORE_INVENTORY_ITEM_POSITIONS;
			instance.searchHistoryMode = stored.searchHistoryMode != null
				? stored.searchHistoryMode
				: (stored.rememberPreviousSearch != null
					? (stored.rememberPreviousSearch ? SearchHistoryMode.ON_AND_RESTORE_LAST_SEARCH : SearchHistoryMode.OFF)
					: DEFAULT_SEARCH_HISTORY_MODE);
			instance.recipeBookSortingMode = stored.recipeBookSortingMode != null ? stored.recipeBookSortingMode : DEFAULT_RECIPE_BOOK_SORTING_MODE;
			instance.autoFocusSearchMode = stored.autoFocusSearchMode != null ? stored.autoFocusSearchMode : DEFAULT_AUTO_FOCUS_SEARCH_MODE;
			instance.showFilterOutlines = stored.showFilterOutlines != null ? stored.showFilterOutlines : DEFAULT_SHOW_FILTER_OUTLINES;
			instance.sneakClickWhileHighlighted = stored.sneakClickWhileHighlighted != null ? stored.sneakClickWhileHighlighted : DEFAULT_SNEAK_CLICK_WHILE_HIGHLIGHTED;
			instance.showTotalOutputCounts = stored.showTotalOutputCounts != null ? stored.showTotalOutputCounts : DEFAULT_SHOW_TOTAL_OUTPUT_COUNTS;
			instance.showGridPreview = stored.showGridPreview != null ? stored.showGridPreview : DEFAULT_SHOW_GRID_PREVIEW;
			instance.dynamicAutoCraft = stored.dynamicAutoCraft != null ? stored.dynamicAutoCraft : DEFAULT_DYNAMIC_AUTO_CRAFT;
			instance.onlyPromptWhenDifferent = stored.onlyPromptWhenDifferent != null ? stored.onlyPromptWhenDifferent : DEFAULT_ONLY_PROMPT_WHEN_DIFFERENT;
			instance.inputCounterVisibility = stored.inputCounterVisibility != null ? stored.inputCounterVisibility : DEFAULT_INPUT_COUNTER_VISIBILITY;
			instance.inventory2x2OffhandConsolidation = stored.inventory2x2OffhandConsolidation != null ? stored.inventory2x2OffhandConsolidation : DEFAULT_INVENTORY_2X2_OFFHAND_CONSOLIDATION;
			instance.scrollToPullMode = parseScrollToPullMode(stored.scrollToPullMode);
			instance.typeToFocusSearch = stored.typeToFocusSearch != null ? stored.typeToFocusSearch : DEFAULT_TYPE_TO_FOCUS_SEARCH;
			instance.recipeBookPageNavigation = stored.recipeBookPageNavigation != null ? stored.recipeBookPageNavigation : DEFAULT_RECIPE_BOOK_PAGE_NAVIGATION;
			instance.ejectItemsWhenFull = stored.ejectItemsWhenFull != null ? stored.ejectItemsWhenFull : DEFAULT_EJECT_ITEMS_WHEN_FULL;
			instance.autoCraftEnabled = stored.autoCraftEnabled != null ? stored.autoCraftEnabled : (stored.autoCraftMode != null ? stored.autoCraftMode : DEFAULT_AUTO_CRAFT_ENABLED);
			instance.autoCraftEnabledMode = stored.autoCraftEnabledMode != null ? stored.autoCraftEnabledMode : DEFAULT_AUTO_CRAFT_ENABLED_MODE;
			instance.autoCraftCapability = stored.autoCraftCapability != null ? stored.autoCraftCapability : (stored.enableEnablingBulkMode != null ? (stored.enableEnablingBulkMode ? AutoCraftCapability.BULK : AutoCraftCapability.NORMAL) : DEFAULT_AUTO_CRAFT_CAPABILITY);
			instance.autoCraftOffAfterBulk = stored.autoCraftOffAfterBulk != null ? stored.autoCraftOffAfterBulk : DEFAULT_AUTO_CRAFT_OFF_AFTER_BULK;
			// Renamed from bulkVariantSwitching (it now governs retrieval too); read the old key once.
			instance.outputVariantSwitching = stored.outputVariantSwitching != null ? stored.outputVariantSwitching
				: stored.bulkVariantSwitching != null ? stored.bulkVariantSwitching : DEFAULT_OUTPUT_VARIANT_SWITCHING;
			instance.autoCraftHandling = stored.autoCraftHandling != null ? stored.autoCraftHandling : DEFAULT_AUTO_CRAFT_HANDLING;
			instance.chainCraftingMode = stored.chainCraftingMode != null ? stored.chainCraftingMode : DEFAULT_CHAIN_CRAFTING_MODE;
			instance.enableBulkChainCrafting = stored.enableBulkChainCrafting != null ? stored.enableBulkChainCrafting : DEFAULT_ENABLE_BULK_CHAIN_CRAFTING;
			instance.showCraftAbortedMessage = stored.showCraftAbortedMessage != null ? stored.showCraftAbortedMessage : DEFAULT_SHOW_CRAFT_ABORTED_MESSAGE;
			instance.showBulkCraftSummaryMessage = stored.showBulkCraftSummaryMessage != null ? stored.showBulkCraftSummaryMessage : DEFAULT_SHOW_BULK_CRAFT_SUMMARY_MESSAGE;
			instance.bulkDespawnWarningSeconds = stored.bulkDespawnWarningSeconds != null ? stored.bulkDespawnWarningSeconds : DEFAULT_BULK_DESPAWN_WARNING_SECONDS;
			instance.packetBudgetInitialRate = stored.packetBudgetInitialRate != null ? stored.packetBudgetInitialRate : DEFAULT_PACKET_BUDGET_INITIAL_RATE;
			instance.packetBudgetMaxRate = stored.packetBudgetMaxRate != null ? stored.packetBudgetMaxRate : DEFAULT_PACKET_BUDGET_MAX_RATE;
			instance.clickBudgetPerWindow = stored.clickBudgetPerWindow != null ? stored.clickBudgetPerWindow : DEFAULT_CLICK_BUDGET_PER_WINDOW;
			instance.packetBudgetAdaptive = stored.packetBudgetAdaptive != null ? stored.packetBudgetAdaptive : DEFAULT_PACKET_BUDGET_ADAPTIVE;
			instance.showMissingIngredientsMessage = stored.showMissingIngredientsMessage != null ? stored.showMissingIngredientsMessage : DEFAULT_SHOW_MISSING_INGREDIENTS_MESSAGE;
			instance.showChainCraftMessages = stored.showChainCraftMessages != null ? stored.showChainCraftMessages : DEFAULT_SHOW_CHAIN_CRAFT_MESSAGES;
			instance.altAsRequestKey = stored.altAsRequestKey != null ? stored.altAsRequestKey : DEFAULT_ALT_AS_REQUEST_KEY;
			instance.altClickInstantCraft = stored.altClickInstantCraft != null ? stored.altClickInstantCraft : DEFAULT_ALT_CLICK_INSTANT_CRAFT;
			instance.debugMessagesEnabled = stored.debugMessagesEnabled != null ? stored.debugMessagesEnabled : DEFAULT_DEBUG_MESSAGES_ENABLED;
			instance.performanceLoggingEnabled = stored.performanceLoggingEnabled != null ? stored.performanceLoggingEnabled : DEFAULT_PERFORMANCE_LOGGING_ENABLED;
			instance.diagnosticLoggingEnabled = stored.diagnosticLoggingEnabled != null ? stored.diagnosticLoggingEnabled : DEFAULT_DIAGNOSTIC_LOGGING_ENABLED;
			instance.expandedVariantMenuTooltips = stored.expandedVariantMenuTooltips != null ? stored.expandedVariantMenuTooltips : DEFAULT_EXPANDED_VARIANT_MENU_TOOLTIPS;
			
			// Enforce capability gate on load
			if (instance.autoCraftCapability == AutoCraftCapability.NONE) {
				instance.autoCraftEnabled = false;
			}
			if (instance.autoCraftCapability != AutoCraftCapability.BULK && instance.autoCraftEnabledMode == AutoCraftMode.BULK) {
				instance.autoCraftEnabledMode = AutoCraftMode.NORMAL;
			}

			instance.blacklistedContainerIds = stored.blacklistedContainerIds != null 
				? new LinkedHashSet<>(stored.blacklistedContainerIds) 
				: new LinkedHashSet<>(DEFAULT_BLACKLIST);
			instance.recentRecipeDisplayIds = stored.recentRecipeDisplayIds != null
				? new ArrayList<>(stored.recentRecipeDisplayIds)
				: new ArrayList<>();
			trimRecentRecipeDisplayIds(instance.recentRecipeDisplayIds);
			instance.recentRecipeDisplayIdsByContext = normalizeRecentRecipeContexts(stored.recentRecipeDisplayIdsByContext);
			instance.experiencedItemIdsByContext = normalizeExperiencedItemContexts(stored.experiencedItemIdsByContext);
			if (instance.searchHistoryMode == SearchHistoryMode.OFF) {
				clearSearchHistory();
			}
		} catch (Exception exception) {
			ReachCraftingMod.LOGGER.warn("Failed to load reachcrafting config from {}", CONFIG_PATH, exception);
			instance = defaults();
			save();
		}
	}

	public static void save() {
		try {
			Files.createDirectories(CONFIG_PATH.getParent());
			try (Writer writer = Files.newBufferedWriter(CONFIG_PATH)) {
				GSON.toJson(new StoredConfig(instance), writer);
			}
		} catch (Exception exception) {
			ReachCraftingMod.LOGGER.warn("Failed to save reachcrafting config to {}", CONFIG_PATH, exception);
		}
	}

	public static ReachCraftingConfig get() {
		return instance;
	}

	public boolean enabled() {
		return enabled;
	}

	public void setEnabled(boolean enabled) {
		boolean changed = enabled != this.enabled;
		this.enabled = enabled;
		if (changed) {
			StandInRecipes.requestRefresh();
		}
	}

	public boolean enableNearbyContainerUsage() {
		return enableNearbyContainerUsage != NearbyContainerUsageMode.DISABLED;
	}

	public NearbyContainerUsageMode nearbyContainerUsageMode() {
		return enableNearbyContainerUsage;
	}

	/** ALWAYS mode grants every craft nearby-chest access without Ctrl. */
	public boolean nearbyAlwaysAllowed() {
		return enableNearbyContainerUsage == NearbyContainerUsageMode.ALWAYS;
	}

	public void setNearbyContainerUsageMode(NearbyContainerUsageMode mode) {
		this.enableNearbyContainerUsage = mode != null ? mode : DEFAULT_ENABLE_NEARBY_CONTAINER_USAGE;
		if (this.enableNearbyContainerUsage == NearbyContainerUsageMode.DISABLED) {
			NearbyContainerCache.forgetKeepingSaved();
		}
		RecipeButtonNearbyIndicator.clearCaches();
		ChainCraftabilityCache.clearCache();
		ContainerCacheStore.refresh(net.minecraft.client.Minecraft.getInstance());
	}

	public IngredientPlanning.Policy toPlanningPolicy() {
		return new IngredientPlanning.Policy(
			countPreference,
			redistributeToCraftWhenNeeded,
			reachCraftPreferInventory,
			java.util.Set.of(),
			LastResortIngredients.activeCategories(this)
		);
	}

	public boolean redistributeToCraftWhenNeeded() {
		return redistributeToCraftWhenNeeded;
	}

	public void setRedistributeToCraftWhenNeeded(boolean redistributeToCraftWhenNeeded) {
		this.redistributeToCraftWhenNeeded = redistributeToCraftWhenNeeded;
	}

	public InWorldFilterMode inWorldFilterMode() {
		return inWorldFilterMode;
	}

	public void setInWorldFilterMode(InWorldFilterMode inWorldFilterMode) {
		this.inWorldFilterMode = inWorldFilterMode;
	}

	/** Recipe buttons stop cycling variants while a request is queued (vanilla only stops for Ctrl). */
	public boolean freezeRevolvingWhileQueuing() {
		return freezeRevolvingWhileQueuing;
	}

	public void setFreezeRevolvingWhileQueuing(boolean freezeRevolvingWhileQueuing) {
		this.freezeRevolvingWhileQueuing = freezeRevolvingWhileQueuing;
	}

	public RevolvingCraftHandling revolvingCraftHandling() {
		return revolvingCraftHandling;
	}

	public void setRevolvingCraftHandling(RevolvingCraftHandling revolvingCraftHandling) {
		this.revolvingCraftHandling = revolvingCraftHandling;
	}

	public IngredientPlanning.CountPreference countPreference() {
		return countPreference;
	}

	public void setCountPreference(IngredientPlanning.CountPreference countPreference) {
		this.countPreference = countPreference;
	}

	public boolean showCraftabilityIndicators() {
		return showCraftabilityIndicators;
	}

	public void setShowCraftabilityIndicators(boolean showCraftabilityIndicators) {
		this.showCraftabilityIndicators = showCraftabilityIndicators;
		RecipeButtonNearbyIndicator.clearCaches();
	}

	public ExistingOutputHandling existingOutputHandling() {
		return existingOutputHandling != null ? existingOutputHandling : DEFAULT_EXISTING_OUTPUT_HANDLING;
	}

	public void setExistingOutputHandling(ExistingOutputHandling existingOutputHandling) {
		this.existingOutputHandling = existingOutputHandling != null ? existingOutputHandling : DEFAULT_EXISTING_OUTPUT_HANDLING;
	}

	public RetrievalOnlyRecipes retrievalOnlyRecipes() {
		return retrievalOnlyRecipes != null ? retrievalOnlyRecipes : DEFAULT_RETRIEVAL_ONLY_RECIPES;
	}

	public void setRetrievalOnlyRecipes(RetrievalOnlyRecipes retrievalOnlyRecipes) {
		this.retrievalOnlyRecipes = retrievalOnlyRecipes != null ? retrievalOnlyRecipes : DEFAULT_RETRIEVAL_ONLY_RECIPES;
		RecipeButtonNearbyIndicator.clearCaches();
	}

	public LockedRecipes lockedRecipes() {
		return lockedRecipes != null ? lockedRecipes : DEFAULT_LOCKED_RECIPES;
	}

	public void setLockedRecipes(LockedRecipes lockedRecipes) {
		LockedRecipes next = lockedRecipes != null ? lockedRecipes : DEFAULT_LOCKED_RECIPES;
		boolean changed = next != lockedRecipes();
		this.lockedRecipes = next;
		if (changed) {
			StandInRecipes.requestRefresh();
		}
	}

	public boolean labelStandInRecipes() {
		return labelStandInRecipes;
	}

	public void setLabelStandInRecipes(boolean labelStandInRecipes) {
		this.labelStandInRecipes = labelStandInRecipes;
	}

	/** The world or server the per-world lists are stored under, or null. */
	public String storageContext() {
		return storageContextId();
	}

	/** Changes whenever this world's experienced items grow. */
	public int experiencedGeneration() {
		return experiencedGeneration;
	}

	public boolean enableExistingOutputRetrieval() {
		return enableExistingOutputRetrieval;
	}

	public void setEnableExistingOutputRetrieval(boolean enableExistingOutputRetrieval) {
		this.enableExistingOutputRetrieval = enableExistingOutputRetrieval;
		if (!enableExistingOutputRetrieval) {
			ExistingOutputRetrievalController.setEnabled(false);
		}
		RecipeButtonNearbyIndicator.clearCaches();
	}

	public boolean cacheContainersForFasterSearch() {
		return cacheContainersForFasterSearch;
	}

	public void setCacheContainersForFasterSearch(boolean cacheContainersForFasterSearch) {
		this.cacheContainersForFasterSearch = cacheContainersForFasterSearch;
		if (!cacheContainersForFasterSearch) {
			NearbyContainerCache.forgetKeepingSaved();
		}
		RecipeButtonNearbyIndicator.clearCaches();
		ChainCraftabilityCache.clearCache();
		ContainerCacheStore.refresh(net.minecraft.client.Minecraft.getInstance());
	}

	/** Keep observed container contents on disk per world (needs Nearby Container Caching). */
	public boolean rememberContainers() {
		return rememberContainers;
	}

	public void setRememberContainers(boolean rememberContainers) {
		this.rememberContainers = rememberContainers;
		ContainerCacheStore.refresh(net.minecraft.client.Minecraft.getInstance());
	}

	public ContainerDrainOrder containerDrainOrder() {
		return containerDrainOrder;
	}

	public void setContainerDrainOrder(ContainerDrainOrder containerDrainOrder) {
		this.containerDrainOrder = containerDrainOrder != null ? containerDrainOrder : DEFAULT_CONTAINER_DRAIN_ORDER;
	}

	public FurnaceSlotAccess furnaceSlotAccess() {
		return furnaceSlotAccess;
	}

	public void setFurnaceSlotAccess(FurnaceSlotAccess furnaceSlotAccess) {
		this.furnaceSlotAccess = furnaceSlotAccess != null ? furnaceSlotAccess : DEFAULT_FURNACE_SLOT_ACCESS;
	}

	public boolean reachCraftHoldAndRelease() {
		return reachCraftHoldAndRelease;
	}

	public void setReachCraftHoldAndRelease(boolean reachCraftHoldAndRelease) {
		this.reachCraftHoldAndRelease = reachCraftHoldAndRelease;
	}

	public boolean reachCraftCloseOverlayAfterRelease() {
		return reachCraftCloseOverlayAfterRelease;
	}

	public void setReachCraftCloseOverlayAfterRelease(boolean reachCraftCloseOverlayAfterRelease) {
		this.reachCraftCloseOverlayAfterRelease = reachCraftCloseOverlayAfterRelease;
	}

	public boolean reachCraftPreferInventory() {
		return reachCraftPreferInventory;
	}

	public boolean preferNonStrippedLogs() {
		return preferNonStrippedLogs;
	}

	public void setPreferNonStrippedLogs(boolean preferNonStrippedLogs) {
		this.preferNonStrippedLogs = preferNonStrippedLogs;
	}

	public void setReachCraftPreferInventory(boolean reachCraftPreferInventory) {
		this.reachCraftPreferInventory = reachCraftPreferInventory;
	}

	public SearchHistoryMode searchHistoryMode() {
		return searchHistoryMode;
	}

	public void setSearchHistoryMode(SearchHistoryMode searchHistoryMode) {
		this.searchHistoryMode = searchHistoryMode != null ? searchHistoryMode : DEFAULT_SEARCH_HISTORY_MODE;
		if (this.searchHistoryMode == SearchHistoryMode.OFF) {
			clearSearchHistory();
		}
	}

	public boolean putPulledResourcesBack() {
		return putPulledResourcesBack;
	}

	public void setPutPulledResourcesBack(boolean putPulledResourcesBack) {
		this.putPulledResourcesBack = putPulledResourcesBack;
	}

	public boolean restoreInventoryItemPositions() {
		return restoreInventoryItemPositions;
	}

	public void setRestoreInventoryItemPositions(boolean restoreInventoryItemPositions) {
		this.restoreInventoryItemPositions = restoreInventoryItemPositions;
	}

	public OutlineDisplayMode showFilterOutlines() {
		return showFilterOutlines;
	}

	public void setShowFilterOutlines(OutlineDisplayMode showFilterOutlines) {
		this.showFilterOutlines = showFilterOutlines;
	}

	public boolean sneakClickWhileHighlighted() {
		return sneakClickWhileHighlighted;
	}

	public void setSneakClickWhileHighlighted(boolean sneakClickWhileHighlighted) {
		this.sneakClickWhileHighlighted = sneakClickWhileHighlighted;
	}

	public boolean autoCraftEnabled() {
		if (autoCraftHandling == AutoCraftHandling.HOLD) {
			return AutoCraftController.isHoldRuntimeEnabled() && autoCraftCapability != AutoCraftCapability.NONE;
		}
		return autoCraftEnabled && autoCraftCapability != AutoCraftCapability.NONE;
	}

	public void setAutoCraftEnabled(boolean autoCraftEnabled) {
		if (autoCraftCapability == AutoCraftCapability.NONE) {
			autoCraftEnabled = false;
		}
		this.autoCraftEnabled = autoCraftEnabled;
		if (!autoCraftEnabled) {
			this.autoCraftEnabledMode = AutoCraftMode.NORMAL;
			BulkAutoCraftController.clear();
		}
	}

	public AutoCraftMode autoCraftEnabledMode() {
		return autoCraftEnabledMode;
	}

	public void setAutoCraftEnabledMode(AutoCraftMode autoCraftEnabledMode) {
		if (autoCraftCapability != AutoCraftCapability.BULK && autoCraftEnabledMode == AutoCraftMode.BULK) {
			autoCraftEnabledMode = AutoCraftMode.NORMAL;
		}
		this.autoCraftEnabledMode = autoCraftEnabledMode != null ? autoCraftEnabledMode : DEFAULT_AUTO_CRAFT_ENABLED_MODE;
	}

	public AutoCraftCapability autoCraftCapability() {
		return autoCraftCapability;
	}

	public void setAutoCraftCapability(AutoCraftCapability capability) {
		this.autoCraftCapability = capability != null ? capability : DEFAULT_AUTO_CRAFT_CAPABILITY;
		if (this.autoCraftCapability == AutoCraftCapability.NONE) {
			this.autoCraftEnabled = false;
			this.autoCraftEnabledMode = AutoCraftMode.NORMAL;
			BulkAutoCraftController.clear();
		} else if (this.autoCraftCapability != AutoCraftCapability.BULK && this.autoCraftEnabledMode == AutoCraftMode.BULK) {
			this.autoCraftEnabledMode = AutoCraftMode.NORMAL;
			BulkAutoCraftController.clear();
		}
	}

	public boolean isBulkAutoCraftMode() {
		return autoCraftEnabled() && autoCraftEnabledMode == AutoCraftMode.BULK && autoCraftCapability == AutoCraftCapability.BULK;
	}

	public boolean showTotalOutputCounts() {
		return showTotalOutputCounts;
	}

	public void setShowTotalOutputCounts(boolean showTotalOutputCounts) {
		this.showTotalOutputCounts = showTotalOutputCounts;
	}

	public boolean showGridPreview() {
		return showGridPreview;
	}

	public void setShowGridPreview(boolean showGridPreview) {
		this.showGridPreview = showGridPreview;
	}

	/** An auto craft chooses its own sources (DynamicAutoCraft) instead of needing Ctrl. */
	public boolean dynamicAutoCraft() {
		return dynamicAutoCraft;
	}

	public void setDynamicAutoCraft(boolean dynamicAutoCraft) {
		this.dynamicAutoCraft = dynamicAutoCraft;
	}

	/** Chain and retrieve-then-ask prompts skip what the preview already showed (PromptExpectation). */
	public boolean onlyPromptWhenDifferent() {
		return onlyPromptWhenDifferent;
	}

	public void setOnlyPromptWhenDifferent(boolean onlyPromptWhenDifferent) {
		this.onlyPromptWhenDifferent = onlyPromptWhenDifferent;
	}

	public InputCounterVisibility inputCounterVisibility() {
		return inputCounterVisibility;
	}

	public void setInputCounterVisibility(InputCounterVisibility inputCounterVisibility) {
		this.inputCounterVisibility = inputCounterVisibility;
	}

	public boolean inventory2x2OffhandConsolidation() {
		return inventory2x2OffhandConsolidation;
	}

	public void setInventory2x2OffhandConsolidation(boolean inventory2x2OffhandConsolidation) {
		this.inventory2x2OffhandConsolidation = inventory2x2OffhandConsolidation;
	}

	public ScrollToPullMode scrollToPullMode() {
		return scrollToPullMode;
	}

	public void setScrollToPullMode(ScrollToPullMode scrollToPullMode) {
		this.scrollToPullMode = scrollToPullMode;
	}

	public boolean typeToFocusSearch() {
		return typeToFocusSearch;
	}

	public void setTypeToFocusSearch(boolean typeToFocusSearch) {
		this.typeToFocusSearch = typeToFocusSearch;
	}

	public boolean recipeBookPageNavigation() {
		return recipeBookPageNavigation;
	}

	public void setRecipeBookPageNavigation(boolean recipeBookPageNavigation) {
		this.recipeBookPageNavigation = recipeBookPageNavigation;
	}

	public boolean ejectItemsWhenFull() {
		return ejectItemsWhenFull;
	}

	public void setEjectItemsWhenFull(boolean ejectItemsWhenFull) {
		this.ejectItemsWhenFull = ejectItemsWhenFull;
	}

	public boolean autoCraftOffAfterBulk() {
		return autoCraftOffAfterBulk;
	}

	public void setAutoCraftOffAfterBulk(boolean autoCraftOffAfterBulk) {
		this.autoCraftOffAfterBulk = autoCraftOffAfterBulk;
	}

	public boolean outputVariantSwitching() {
		return outputVariantSwitching;
	}

	public void setOutputVariantSwitching(boolean outputVariantSwitching) {
		this.outputVariantSwitching = outputVariantSwitching;
	}

	public AutoCraftHandling autoCraftHandling() {
		return autoCraftHandling;
	}

	public void setAutoCraftHandling(AutoCraftHandling autoCraftHandling) {
		this.autoCraftHandling = autoCraftHandling != null ? autoCraftHandling : DEFAULT_AUTO_CRAFT_HANDLING;
	}

	public ChainCraftingMode chainCraftingMode() {
		return chainCraftingMode;
	}

	public boolean enableBulkChainCrafting() {
		return enableBulkChainCrafting;
	}

	public void setEnableBulkChainCrafting(boolean enableBulkChainCrafting) {
		this.enableBulkChainCrafting = enableBulkChainCrafting;
	}

	public void setChainCraftingMode(ChainCraftingMode chainCraftingMode) {
		this.chainCraftingMode = chainCraftingMode != null ? chainCraftingMode : DEFAULT_CHAIN_CRAFTING_MODE;
	}

	public boolean showCraftAbortedMessage() {
		return showCraftAbortedMessage;
	}

	public void setShowCraftAbortedMessage(boolean showCraftAbortedMessage) {
		this.showCraftAbortedMessage = showCraftAbortedMessage;
	}

	public boolean showBulkCraftSummaryMessage() {
		return showBulkCraftSummaryMessage;
	}

	public void setShowBulkCraftSummaryMessage(boolean showBulkCraftSummaryMessage) {
		this.showBulkCraftSummaryMessage = showBulkCraftSummaryMessage;
	}

	public int bulkDespawnWarningSeconds() {
		return bulkDespawnWarningSeconds;
	}

	/** Assumed place-packet rate on a server we know nothing about yet. */
	public double packetBudgetInitialRate() {
		return Math.max(0.5, packetBudgetInitialRate);
	}

	public void setPacketBudgetInitialRate(double packetBudgetInitialRate) {
		this.packetBudgetInitialRate = packetBudgetInitialRate;
	}

	/** Upper bound for probing the place-packet rate on permissive servers. */
	public double packetBudgetMaxRate() {
		return Math.max(packetBudgetInitialRate(), packetBudgetMaxRate);
	}

	/** Automation clicks allowed per 7-second window. See GridTopUp. */
	public int clickBudgetPerWindow() {
		return Math.max(40, clickBudgetPerWindow);
	}

	public void setClickBudgetPerWindow(int clickBudgetPerWindow) {
		this.clickBudgetPerWindow = clickBudgetPerWindow;
	}

	public void setPacketBudgetMaxRate(double packetBudgetMaxRate) {
		this.packetBudgetMaxRate = packetBudgetMaxRate;
	}

	/** When off, the place-packet rate is pinned to the initial rate: no
	 * upward probing, no per-server learning or persistence. */
	public boolean packetBudgetAdaptive() {
		return packetBudgetAdaptive;
	}

	public void setPacketBudgetAdaptive(boolean packetBudgetAdaptive) {
		this.packetBudgetAdaptive = packetBudgetAdaptive;
	}

	public void setBulkDespawnWarningSeconds(int bulkDespawnWarningSeconds) {
		this.bulkDespawnWarningSeconds = bulkDespawnWarningSeconds;
	}

	public boolean showMissingIngredientsMessage() {
		return showMissingIngredientsMessage;
	}

	public void setShowMissingIngredientsMessage(boolean showMissingIngredientsMessage) {
		this.showMissingIngredientsMessage = showMissingIngredientsMessage;
	}

	public boolean showChainCraftMessages() {
		return showChainCraftMessages;
	}

	public void setShowChainCraftMessages(boolean showChainCraftMessages) {
		this.showChainCraftMessages = showChainCraftMessages;
	}

	public boolean altAsRequestKey() {
		return altAsRequestKey;
	}

	public void setAltAsRequestKey(boolean altAsRequestKey) {
		this.altAsRequestKey = altAsRequestKey;
	}

	public boolean altClickInstantCraft() {
		return altClickInstantCraft;
	}

	public void setAltClickInstantCraft(boolean altClickInstantCraft) {
		this.altClickInstantCraft = altClickInstantCraft;
	}

	public boolean debugMessagesEnabled() {
		return debugMessagesEnabled;
	}

	public void setDebugMessagesEnabled(boolean debugMessagesEnabled) {
		this.debugMessagesEnabled = debugMessagesEnabled;
	}

	public boolean performanceLoggingEnabled() {
		return performanceLoggingEnabled;
	}

	public boolean diagnosticLoggingEnabled() {
		return diagnosticLoggingEnabled;
	}

	public void setDiagnosticLoggingEnabled(boolean diagnosticLoggingEnabled) {
		this.diagnosticLoggingEnabled = diagnosticLoggingEnabled;
	}

	public void setPerformanceLoggingEnabled(boolean performanceLoggingEnabled) {
		this.performanceLoggingEnabled = performanceLoggingEnabled;
	}

	public boolean expandedVariantMenuTooltips() {
		return expandedVariantMenuTooltips;
	}

	public void setExpandedVariantMenuTooltips(boolean expandedVariantMenuTooltips) {
		this.expandedVariantMenuTooltips = expandedVariantMenuTooltips;
	}

	public static String getLastSearchText() {
		return lastSearchText;
	}

	public static void setLastSearchText(String text) {
		if (get().searchHistoryMode() == SearchHistoryMode.OFF) {
			lastSearchText = "";
			return;
		}
		lastSearchText = text != null ? text : "";
	}

	public static void pushSearchHistory(String text) {
		if (!get().isSearchHistoryEnabled()) {
			return;
		}
		String normalized = text != null ? text.trim() : "";
		if (normalized.isEmpty()) {
			return;
		}
		searchHistory.remove(normalized);
		searchHistory.add(0, normalized);
		while (searchHistory.size() > MAX_SEARCH_HISTORY) {
			searchHistory.remove(searchHistory.size() - 1);
		}
	}

	public static int getSearchHistorySize() {
		return searchHistory.size();
	}

	public static String getSearchHistoryEntry(int index) {
		if (index < 0 || index >= searchHistory.size()) {
			return "";
		}
		return searchHistory.get(index);
	}

	public static void clearSearchHistory() {
		lastSearchText = "";
		searchHistory.clear();
	}

	public boolean isSearchHistoryEnabled() {
		return searchHistoryMode != SearchHistoryMode.OFF;
	}

	public boolean shouldRestoreLastSearch() {
		return searchHistoryMode == SearchHistoryMode.ON_AND_RESTORE_LAST_SEARCH;
	}

	public RecipeBookSortingMode recipeBookSortingMode() {
		return recipeBookSortingMode;
	}

	public void setRecipeBookSortingMode(RecipeBookSortingMode recipeBookSortingMode) {
		this.recipeBookSortingMode = recipeBookSortingMode != null ? recipeBookSortingMode : DEFAULT_RECIPE_BOOK_SORTING_MODE;
		if (this.recipeBookSortingMode == RecipeBookSortingMode.VANILLA) {
			if (this.recentRecipeDisplayIds != null) {
				this.recentRecipeDisplayIds.clear();
			}
			if (this.recentRecipeDisplayIdsByContext != null) {
				this.recentRecipeDisplayIdsByContext.clear();
			}
			RecipeBookChunkedScheduler.clear();
			ExistingOutputRetrievalController.setEnabled(false);
			ChainCraftabilityCache.clearCache();
			RecipeButtonNearbyIndicator.clearCaches();
		}
	}

	public AutoFocusSearchMode autoFocusSearchMode() {
		return autoFocusSearchMode;
	}

	public void setAutoFocusSearchMode(AutoFocusSearchMode autoFocusSearchMode) {
		this.autoFocusSearchMode = autoFocusSearchMode != null ? autoFocusSearchMode : DEFAULT_AUTO_FOCUS_SEARCH_MODE;
	}

	public List<Integer> recentRecipeDisplayIds() {
		String contextId = recipeHistoryContextId();
		if (contextId == null) {
			return List.of();
		}
		return List.copyOf(recentRecipeDisplayIdsByContext.getOrDefault(contextId, List.of()));
	}

	public void noteRecentRecipe(net.minecraft.world.item.crafting.display.RecipeDisplayId recipeId) {
		if (recipeId == null) {
			return;
		}
		String contextId = recipeHistoryContextId();
		if (contextId == null) {
			return;
		}
		List<Integer> contextRecent = new ArrayList<>(recentRecipeDisplayIdsByContext.getOrDefault(contextId, List.of()));
		contextRecent.remove(Integer.valueOf(recipeId.index()));
		contextRecent.add(0, recipeId.index());
		trimRecentRecipeDisplayIds(contextRecent);
		recentRecipeDisplayIdsByContext.put(contextId, contextRecent);
		save();
	}

	public Set<String> experiencedItemIds() {
		String contextId = storageContextId();
		if (contextId == null) {
			return Set.of();
		}
		return Set.copyOf(experiencedItemIdsByContext.getOrDefault(contextId, Set.of()));
	}

	/** Test harness: this world's experienced items, forgotten. */
	public void forgetExperiencedItemIds() {
		String contextId = storageContextId();
		if (contextId != null && experiencedItemIdsByContext.remove(contextId) != null) {
			experiencedGeneration++;
			save();
		}
	}

	public void noteExperiencedItemIds(Set<String> itemIds) {
		if (itemIds == null || itemIds.isEmpty()) {
			return;
		}
		String contextId = storageContextId();
		if (contextId == null) {
			return;
		}
		Set<String> normalized = new LinkedHashSet<>();
		for (String itemId : itemIds) {
			if (itemId != null && !itemId.isBlank()) {
				normalized.add(itemId);
			}
		}
		if (normalized.isEmpty()) {
			return;
		}
		Set<String> experienced = new LinkedHashSet<>(experiencedItemIdsByContext.getOrDefault(contextId, Set.of()));
		if (!experienced.addAll(normalized)) {
			return;
		}
		experiencedItemIdsByContext.put(contextId, experienced);
		experiencedGeneration++;
		save();
	}
	
	public Set<String> blacklistedContainerIds() {
		return Collections.unmodifiableSet(blacklistedContainerIds);
	}

	public void setBlacklistedContainerIds(Set<String> blacklistedContainerIds) {
		Set<String> updated = new LinkedHashSet<>(blacklistedContainerIds);
		boolean changed = !updated.equals(this.blacklistedContainerIds);
		this.blacklistedContainerIds = updated;
		if (changed) {
			// The blacklist is applied whenever the cache is read, so the
			// saved contents stay: un-blacklisting a type brings them back.
			NearbyContainerCache.bumpRevision();
			RecipeButtonNearbyIndicator.clearCaches();
			ChainCraftabilityCache.clearCache();
		}
	}

	private static ReachCraftingConfig defaults() {
		ReachCraftingConfig defaults = new ReachCraftingConfig();
		defaults.enabled = DEFAULT_ENABLED;
		defaults.enableNearbyContainerUsage = DEFAULT_ENABLE_NEARBY_CONTAINER_USAGE;
		defaults.redistributeToCraftWhenNeeded = DEFAULT_REDISTRIBUTE_TO_CRAFT_WHEN_NEEDED;
		defaults.inWorldFilterMode = DEFAULT_IN_WORLD_FILTER_MODE;
		defaults.revolvingCraftHandling = DEFAULT_REVOLVING_CRAFT_HANDLING;
		defaults.countPreference = DEFAULT_COUNT_PREFERENCE;
		defaults.showCraftabilityIndicators = DEFAULT_SHOW_CRAFTABILITY_INDICATORS;
		defaults.enableExistingOutputRetrieval = DEFAULT_ENABLE_EXISTING_OUTPUT_RETRIEVAL;
		defaults.existingOutputHandling = DEFAULT_EXISTING_OUTPUT_HANDLING;
		defaults.retrievalOnlyRecipes = DEFAULT_RETRIEVAL_ONLY_RECIPES;
		defaults.lockedRecipes = DEFAULT_LOCKED_RECIPES;
		defaults.labelStandInRecipes = DEFAULT_LABEL_STAND_IN_RECIPES;
		defaults.cacheContainersForFasterSearch = DEFAULT_CACHE_CONTAINERS_FOR_FASTER_SEARCH;
		defaults.rememberContainers = DEFAULT_REMEMBER_CONTAINERS;
		defaults.freezeRevolvingWhileQueuing = DEFAULT_FREEZE_REVOLVING_WHILE_QUEUING;
		defaults.containerDrainOrder = DEFAULT_CONTAINER_DRAIN_ORDER;
		defaults.furnaceSlotAccess = DEFAULT_FURNACE_SLOT_ACCESS;
		defaults.reachCraftHoldAndRelease = DEFAULT_REACH_CRAFT_HOLD_AND_RELEASE;
		defaults.reachCraftCloseOverlayAfterRelease = DEFAULT_REACH_CRAFT_CLOSE_OVERLAY_AFTER_RELEASE;
		defaults.reachCraftPreferInventory = DEFAULT_REACH_CRAFT_PREFER_INVENTORY;
		defaults.preferNonStrippedLogs = DEFAULT_PREFER_NON_STRIPPED_LOGS;
		defaults.putPulledResourcesBack = DEFAULT_PUT_PULLED_RESOURCES_BACK;
		defaults.restoreInventoryItemPositions = DEFAULT_RESTORE_INVENTORY_ITEM_POSITIONS;
		defaults.searchHistoryMode = DEFAULT_SEARCH_HISTORY_MODE;
		defaults.recipeBookSortingMode = DEFAULT_RECIPE_BOOK_SORTING_MODE;
		defaults.autoFocusSearchMode = DEFAULT_AUTO_FOCUS_SEARCH_MODE;
		defaults.showFilterOutlines = DEFAULT_SHOW_FILTER_OUTLINES;
		defaults.sneakClickWhileHighlighted = DEFAULT_SNEAK_CLICK_WHILE_HIGHLIGHTED;
		defaults.autoCraftEnabled = DEFAULT_AUTO_CRAFT_ENABLED;
		defaults.autoCraftEnabledMode = DEFAULT_AUTO_CRAFT_ENABLED_MODE;
		defaults.showTotalOutputCounts = DEFAULT_SHOW_TOTAL_OUTPUT_COUNTS;
		defaults.showGridPreview = DEFAULT_SHOW_GRID_PREVIEW;
		defaults.dynamicAutoCraft = DEFAULT_DYNAMIC_AUTO_CRAFT;
		defaults.onlyPromptWhenDifferent = DEFAULT_ONLY_PROMPT_WHEN_DIFFERENT;
		defaults.inputCounterVisibility = DEFAULT_INPUT_COUNTER_VISIBILITY;
		defaults.inventory2x2OffhandConsolidation = DEFAULT_INVENTORY_2X2_OFFHAND_CONSOLIDATION;
		defaults.scrollToPullMode = DEFAULT_SCROLL_TO_PULL_MODE;
		defaults.typeToFocusSearch = DEFAULT_TYPE_TO_FOCUS_SEARCH;
		defaults.recipeBookPageNavigation = DEFAULT_RECIPE_BOOK_PAGE_NAVIGATION;
		defaults.ejectItemsWhenFull = DEFAULT_EJECT_ITEMS_WHEN_FULL;
		defaults.autoCraftCapability = DEFAULT_AUTO_CRAFT_CAPABILITY;
		defaults.autoCraftOffAfterBulk = DEFAULT_AUTO_CRAFT_OFF_AFTER_BULK;
		defaults.outputVariantSwitching = DEFAULT_OUTPUT_VARIANT_SWITCHING;
		defaults.autoCraftHandling = DEFAULT_AUTO_CRAFT_HANDLING;
		defaults.chainCraftingMode = DEFAULT_CHAIN_CRAFTING_MODE;
		defaults.enableBulkChainCrafting = DEFAULT_ENABLE_BULK_CHAIN_CRAFTING;
		defaults.showCraftAbortedMessage = DEFAULT_SHOW_CRAFT_ABORTED_MESSAGE;
		defaults.showBulkCraftSummaryMessage = DEFAULT_SHOW_BULK_CRAFT_SUMMARY_MESSAGE;
		defaults.bulkDespawnWarningSeconds = DEFAULT_BULK_DESPAWN_WARNING_SECONDS;
		defaults.packetBudgetInitialRate = DEFAULT_PACKET_BUDGET_INITIAL_RATE;
		defaults.packetBudgetMaxRate = DEFAULT_PACKET_BUDGET_MAX_RATE;
		defaults.clickBudgetPerWindow = DEFAULT_CLICK_BUDGET_PER_WINDOW;
		defaults.packetBudgetAdaptive = DEFAULT_PACKET_BUDGET_ADAPTIVE;
		defaults.showMissingIngredientsMessage = DEFAULT_SHOW_MISSING_INGREDIENTS_MESSAGE;
		defaults.showChainCraftMessages = DEFAULT_SHOW_CHAIN_CRAFT_MESSAGES;
		defaults.altAsRequestKey = DEFAULT_ALT_AS_REQUEST_KEY;
		defaults.altClickInstantCraft = DEFAULT_ALT_CLICK_INSTANT_CRAFT;
		defaults.debugMessagesEnabled = DEFAULT_DEBUG_MESSAGES_ENABLED;
		defaults.performanceLoggingEnabled = DEFAULT_PERFORMANCE_LOGGING_ENABLED;
		defaults.diagnosticLoggingEnabled = DEFAULT_DIAGNOSTIC_LOGGING_ENABLED;
		defaults.expandedVariantMenuTooltips = DEFAULT_EXPANDED_VARIANT_MENU_TOOLTIPS;
		defaults.blacklistedContainerIds = new LinkedHashSet<>(DEFAULT_BLACKLIST);
		defaults.recentRecipeDisplayIds = new ArrayList<>();
		defaults.recentRecipeDisplayIdsByContext = new HashMap<>();
		defaults.experiencedItemIdsByContext = new HashMap<>();
		return defaults;
	}

	private static void trimRecentRecipeDisplayIds(List<Integer> ids) {
		ids.removeIf(java.util.Objects::isNull);
		while (ids.size() > 20) {
			ids.remove(ids.size() - 1);
		}
	}

	private static Map<String, List<Integer>> normalizeRecentRecipeContexts(Map<String, List<Integer>> stored) {
		Map<String, List<Integer>> normalized = new HashMap<>();
		if (stored == null) {
			return normalized;
		}
		for (Map.Entry<String, List<Integer>> entry : stored.entrySet()) {
			if (entry.getKey() == null || entry.getKey().isBlank() || entry.getValue() == null) {
				continue;
			}
			List<Integer> ids = new ArrayList<>(entry.getValue());
			trimRecentRecipeDisplayIds(ids);
			if (!ids.isEmpty()) {
				normalized.put(entry.getKey(), ids);
			}
		}
		return normalized;
	}

	private static Map<String, Set<String>> normalizeExperiencedItemContexts(Map<String, Set<String>> stored) {
		Map<String, Set<String>> normalized = new HashMap<>();
		if (stored == null) {
			return normalized;
		}
		for (Map.Entry<String, Set<String>> entry : stored.entrySet()) {
			if (entry.getKey() == null || entry.getKey().isBlank() || entry.getValue() == null) {
				continue;
			}
			Set<String> itemIds = new LinkedHashSet<>();
			for (String itemId : entry.getValue()) {
				if (itemId != null && !itemId.isBlank()) {
					itemIds.add(itemId);
				}
			}
			if (!itemIds.isEmpty()) {
				normalized.put(entry.getKey(), itemIds);
			}
		}
		return normalized;
	}

	private static String recipeHistoryContextId() {
		String contextId = storageContextId();
		if (contextId == null) {
			return null;
		}
		String prefix = ContainerUtils.isExistingOutputRetrievalEnabled() ? "retrieval_" : "";
		return prefix + contextId;
	}

	private static String storageContextId() {
		net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
		if (client == null || client.player == null || client.level == null) {
			return null;
		}
		if (client.hasSingleplayerServer() && client.getSingleplayerServer() != null) {
			return "local_" + sanitizeStorageId(client.getSingleplayerServer().getWorldData().getLevelName());
		}
		if (client.getConnection() != null && client.getConnection().getServerData() != null) {
			return "server_" + sanitizeStorageId(client.getConnection().getServerData().ip);
		}
		return null;
	}

	private static String sanitizeStorageId(String raw) {
		return raw == null ? "unknown" : raw.replaceAll("[^a-zA-Z0-9_-]", "_");
	}

	private static NearbyContainerUsageMode parseNearbyContainerUsage(JsonElement rawValue) {
		if (rawValue == null || rawValue.isJsonNull()) {
			return DEFAULT_ENABLE_NEARBY_CONTAINER_USAGE;
		}
		if (rawValue.isJsonPrimitive()) {
			JsonPrimitive primitive = rawValue.getAsJsonPrimitive();
			if (primitive.isBoolean()) {
				// Migrated from the old boolean toggle.
				return primitive.getAsBoolean() ? NearbyContainerUsageMode.CTRL_HELD : NearbyContainerUsageMode.DISABLED;
			}
			if (primitive.isString()) {
				try {
					return NearbyContainerUsageMode.valueOf(primitive.getAsString());
				} catch (IllegalArgumentException exception) {
					ReachCraftingMod.LOGGER.warn("Unknown nearby container usage value in config: {}", primitive.getAsString());
				}
			}
		}
		return DEFAULT_ENABLE_NEARBY_CONTAINER_USAGE;
	}

	private static ScrollToPullMode parseScrollToPullMode(JsonElement rawValue) {
		if (rawValue == null || rawValue.isJsonNull()) {
			return DEFAULT_SCROLL_TO_PULL_MODE;
		}
		if (rawValue.isJsonPrimitive()) {
			JsonPrimitive primitive = rawValue.getAsJsonPrimitive();
			if (primitive.isBoolean()) {
				return primitive.getAsBoolean()
					? ScrollToPullMode.WHILE_RESULT_SLOT_HOVERED
					: ScrollToPullMode.NONE;
			}
			if (primitive.isString()) {
				try {
					return ScrollToPullMode.valueOf(primitive.getAsString());
				} catch (IllegalArgumentException exception) {
					ReachCraftingMod.LOGGER.warn("Unknown scrollToPullMode value in config: {}", primitive.getAsString());
				}
			}
		}
		return DEFAULT_SCROLL_TO_PULL_MODE;
	}


	public enum NearbyContainerUsageMode {
		DISABLED,
		CTRL_HELD,
		ALWAYS
	}

	public enum InWorldFilterMode {
		NONE,
		BLACKLIST,
		WHITELIST
	}

	public enum RevolvingCraftHandling {
		ALWAYS_PREFER_BASED_ON_COUNT,
		PREFER_CLICKED_TYPE_WITH_COUNT_FALLBACK,
		SPECIFIC_VARIANT_ONLY
	}

	public enum InputCounterVisibility {
		SHOW_WHILE_QUEUEING,
		ALWAYS_SHOW,
		DISABLED
	}

	public enum ScrollToPullMode {
		NONE,
		WHILE_RESULT_SLOT_HOVERED,
		WHILE_RESULT_OR_INVENTORY_SLOT_HOVERED
	}

	/**
	 * Which slots of a furnace, blast furnace or smoker may be pulled from.
	 * Whether a furnace is used at all is the container filters' call
	 * (type blacklist, in-world black/whitelist), never this setting's.
	 */
	public enum FurnaceSlotAccess {
		OUTPUT_ONLY,
		OUTPUT_AND_INPUT,
		ALL_SLOTS
	}

	public enum ContainerDrainOrder {
		SMALLEST_FIRST,
		LARGEST_FIRST
	}

	public enum SearchHistoryMode {
		OFF,
		ON,
		ON_AND_RESTORE_LAST_SEARCH
	}

	public enum RecipeBookSortingMode {
		VANILLA,
		SMART
	}

	public enum AutoFocusSearchMode {
		DISABLED,
		CRAFTING_3X3,
		INVENTORY_2X2_AND_3X3
	}

	public enum AutoCraftHandling {
		TOGGLE,
		HOLD
	}

	public enum ChainCraftingMode {
		DISABLED,
		CONFIRM,
		ALWAYS
	}

	/** What a Ctrl-assisted recipe click does about copies of the output that already sit in nearby containers. */
	public enum ExistingOutputHandling {
		CRAFT_ONLY,
		RETRIEVE_THEN_ASK,
		RETRIEVE_THEN_CRAFT,
		RETRIEVE_ONLY
	}

	/**
	 * Where the book lists items no known recipe makes, as entries that
	 * retrieve them from nearby containers: only in Retrieval Mode, or in
	 * the normal crafting book too (RecipeBookSmartSorter's tiers 4 and 6).
	 */
	public enum RetrievalOnlyRecipes {
		RETRIEVAL_MODE,
		RETRIEVAL_AND_CRAFTING
	}

	/**
	 * Vanilla crafting recipes the player has not unlocked yet, offered as
	 * stand-ins (StandInRecipes): none, the ones craftable from items this
	 * world has seen (directly or through a chain), or all of them.
	 */
	public enum LockedRecipes {
		OFF,
		DISCOVERED,
		ALL
	}

	public enum AutoCraftMode {
		NORMAL,
		BULK
	}

	public enum AutoCraftCapability {
		NONE,
		NORMAL,
		BULK
	}

	private static final class StoredConfig {
		private Boolean enabled;
		private JsonElement enableNearbyContainerUsage;
		private Boolean redistributeToCraftWhenNeeded;
		private InWorldFilterMode inWorldFilterMode;
		private RevolvingCraftHandling revolvingCraftHandling;
		private IngredientPlanning.CountPreference countPreference;
		// This was two toggles, one of them named for nearby chests although it
		// also governed the inventory-only dot. The old key is still read, so
		// anyone who turned the dots off in 1.3.0 keeps that.
		@com.google.gson.annotations.SerializedName(value = "showCraftabilityIndicators", alternate = {"showNearbyCraftableIndicator"})
		private Boolean showCraftabilityIndicators;
		private Boolean enableExistingOutputRetrieval;
		private ExistingOutputHandling existingOutputHandling;
	private RetrievalOnlyRecipes retrievalOnlyRecipes;
		private LockedRecipes lockedRecipes;
		private Boolean labelStandInRecipes;
		private Boolean cacheContainersForFasterSearch;
		private Boolean rememberContainers;
		private Boolean freezeRevolvingWhileQueuing;
		private ContainerDrainOrder containerDrainOrder;
	private FurnaceSlotAccess furnaceSlotAccess;
		private Boolean reachCraftHoldAndRelease;
		private Boolean reachCraftCloseOverlayAfterRelease;
		private Boolean reachCraftPreferInventory;
		private Boolean preferNonStrippedLogs;
		private Boolean putPulledResourcesBack;
		private Boolean restoreInventoryItemPositions;
		private Boolean rememberPreviousSearch;
		private SearchHistoryMode searchHistoryMode;
		private RecipeBookSortingMode recipeBookSortingMode;
		private AutoFocusSearchMode autoFocusSearchMode;
		private OutlineDisplayMode showFilterOutlines;
		private Boolean sneakClickWhileHighlighted;
		private Boolean showTotalOutputCounts;
		private Boolean showGridPreview;
		private Boolean dynamicAutoCraft;
		private Boolean onlyPromptWhenDifferent;
		private InputCounterVisibility inputCounterVisibility;
		private Boolean inventory2x2OffhandConsolidation;
		private JsonElement scrollToPullMode;
		private Boolean typeToFocusSearch;
		private Boolean recipeBookPageNavigation;
		private Boolean ejectItemsWhenFull;
		private Boolean autoCraftMode;
		private Boolean autoCraftEnabled;
		private AutoCraftMode autoCraftEnabledMode;
		private AutoCraftCapability autoCraftCapability;
		private Boolean autoCraftOffAfterBulk;
		private Boolean outputVariantSwitching;
		/** Legacy key, read only; never written back. */
		private Boolean bulkVariantSwitching;
		private AutoCraftHandling autoCraftHandling;
		private ChainCraftingMode chainCraftingMode;
		private Boolean enableBulkChainCrafting;
		private Boolean showCraftAbortedMessage;
		private Boolean showBulkCraftSummaryMessage;
		private Integer bulkDespawnWarningSeconds;
		private Double packetBudgetInitialRate;
		private Double packetBudgetMaxRate;
		private Integer clickBudgetPerWindow;
		private Boolean packetBudgetAdaptive;
		private Boolean showMissingIngredientsMessage;
		private Boolean showChainCraftMessages;
		private Boolean altAsRequestKey;
		private Boolean altClickInstantCraft;
		private Boolean debugMessagesEnabled;
		private Boolean performanceLoggingEnabled;
		private Boolean diagnosticLoggingEnabled;
		private Boolean expandedVariantMenuTooltips;
		private Boolean enableEnablingBulkMode;
		private Set<String> blacklistedContainerIds;
		private List<Integer> recentRecipeDisplayIds;
		private Map<String, List<Integer>> recentRecipeDisplayIdsByContext;
		private Map<String, Set<String>> experiencedItemIdsByContext;

		private StoredConfig(ReachCraftingConfig config) {
			this.enabled = config.enabled;
			this.enableNearbyContainerUsage = new JsonPrimitive(config.enableNearbyContainerUsage.name());
			this.redistributeToCraftWhenNeeded = config.redistributeToCraftWhenNeeded;
			this.inWorldFilterMode = config.inWorldFilterMode;
			this.revolvingCraftHandling = config.revolvingCraftHandling;
			this.countPreference = config.countPreference;
			this.showCraftabilityIndicators = config.showCraftabilityIndicators;
			this.enableExistingOutputRetrieval = config.enableExistingOutputRetrieval;
			this.existingOutputHandling = config.existingOutputHandling;
			this.retrievalOnlyRecipes = config.retrievalOnlyRecipes;
			this.lockedRecipes = config.lockedRecipes;
			this.labelStandInRecipes = config.labelStandInRecipes;
			this.cacheContainersForFasterSearch = config.cacheContainersForFasterSearch;
			this.rememberContainers = config.rememberContainers;
			this.freezeRevolvingWhileQueuing = config.freezeRevolvingWhileQueuing;
			this.containerDrainOrder = config.containerDrainOrder;
			this.furnaceSlotAccess = config.furnaceSlotAccess;
			this.reachCraftHoldAndRelease = config.reachCraftHoldAndRelease;
			this.reachCraftCloseOverlayAfterRelease = config.reachCraftCloseOverlayAfterRelease;
			this.reachCraftPreferInventory = config.reachCraftPreferInventory;
			this.preferNonStrippedLogs = config.preferNonStrippedLogs;
			this.putPulledResourcesBack = config.putPulledResourcesBack;
			this.restoreInventoryItemPositions = config.restoreInventoryItemPositions;
			this.searchHistoryMode = config.searchHistoryMode;
			this.recipeBookSortingMode = config.recipeBookSortingMode;
			this.autoFocusSearchMode = config.autoFocusSearchMode;
			this.showFilterOutlines = config.showFilterOutlines;
			this.sneakClickWhileHighlighted = config.sneakClickWhileHighlighted;
			this.showTotalOutputCounts = config.showTotalOutputCounts;
			this.showGridPreview = config.showGridPreview;
			this.dynamicAutoCraft = config.dynamicAutoCraft;
			this.onlyPromptWhenDifferent = config.onlyPromptWhenDifferent;
			this.inputCounterVisibility = config.inputCounterVisibility;
			this.inventory2x2OffhandConsolidation = config.inventory2x2OffhandConsolidation;
			this.scrollToPullMode = new JsonPrimitive(config.scrollToPullMode.name());
			this.typeToFocusSearch = config.typeToFocusSearch;
			this.recipeBookPageNavigation = config.recipeBookPageNavigation;
			this.ejectItemsWhenFull = config.ejectItemsWhenFull;
			this.autoCraftEnabled = config.autoCraftEnabled;
			this.autoCraftEnabledMode = config.autoCraftEnabledMode;
			this.autoCraftCapability = config.autoCraftCapability;
			this.autoCraftOffAfterBulk = config.autoCraftOffAfterBulk;
			this.outputVariantSwitching = config.outputVariantSwitching;
			this.autoCraftHandling = config.autoCraftHandling;
			this.chainCraftingMode = config.chainCraftingMode;
			this.enableBulkChainCrafting = config.enableBulkChainCrafting;
			this.showCraftAbortedMessage = config.showCraftAbortedMessage;
			this.showBulkCraftSummaryMessage = config.showBulkCraftSummaryMessage;
			this.bulkDespawnWarningSeconds = config.bulkDespawnWarningSeconds;
			this.packetBudgetInitialRate = config.packetBudgetInitialRate;
			this.packetBudgetMaxRate = config.packetBudgetMaxRate;
			this.clickBudgetPerWindow = config.clickBudgetPerWindow;
			this.packetBudgetAdaptive = config.packetBudgetAdaptive;
			this.showMissingIngredientsMessage = config.showMissingIngredientsMessage;
			this.showChainCraftMessages = config.showChainCraftMessages;
			this.altAsRequestKey = config.altAsRequestKey;
			this.altClickInstantCraft = config.altClickInstantCraft;
			this.debugMessagesEnabled = config.debugMessagesEnabled;
			this.performanceLoggingEnabled = config.performanceLoggingEnabled;
			this.diagnosticLoggingEnabled = config.diagnosticLoggingEnabled;
			this.expandedVariantMenuTooltips = config.expandedVariantMenuTooltips;
			this.blacklistedContainerIds = config.blacklistedContainerIds;
			this.recentRecipeDisplayIds = config.recentRecipeDisplayIds;
			this.recentRecipeDisplayIdsByContext = config.recentRecipeDisplayIdsByContext;
			this.experiencedItemIdsByContext = config.experiencedItemIdsByContext;
		}
	}

	public enum OutlineDisplayMode {
		OFF,
		ON,
		KEYBIND
	}
}
