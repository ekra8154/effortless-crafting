package com.reachcrafting.client.compat;

import com.reachcrafting.client.IngredientPlanning;
import com.reachcrafting.client.ReachCraftingConfig;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import java.util.ArrayList;
import java.util.HashSet;
// import java.util.List;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class ReachCraftingConfigScreen {
	private ReachCraftingConfigScreen() {
	}

	public static Screen create(Screen parent) {
		ReachCraftingConfig config = ReachCraftingConfig.get();
		ConfigBuilder builder = ConfigBuilder.create()
			.setParentScreen(parent)
			.setTitle(Component.translatable("title.reachcrafting.config"));

		ConfigEntryBuilder entries = builder.entryBuilder();

		// TAB 1: Crafting
		ConfigCategory crafting = builder.getOrCreateCategory(Component.translatable("category.reachcrafting.crafting"));

		crafting.addEntry(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.enabled"),
				config.enabled()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.enabled"))
			.setSaveConsumer(config::setEnabled)
			.build());

		// Crafting Tweaks
		var tweaksGroup = entries.startSubCategory(Component.translatable("category.reachcrafting.sub.crafting_tweaks"));
		tweaksGroup.setExpanded(true);

		tweaksGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.type_to_focus_search"),
				config.typeToFocusSearch()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.type_to_focus_search"))
			.setSaveConsumer(config::setTypeToFocusSearch)
			.build());

		tweaksGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.auto_focus_search"),
				ReachCraftingConfig.AutoFocusSearchMode.class,
				config.autoFocusSearchMode()
			)
			.setDefaultValue(ReachCraftingConfig.AutoFocusSearchMode.DISABLED)
			.setTooltip(Component.translatable("tooltip.reachcrafting.auto_focus_search"))
			.setSaveConsumer(config::setAutoFocusSearchMode)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.auto_focus_search." + value.name().toLowerCase()))
			.build());

		tweaksGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.search_history_mode"),
				ReachCraftingConfig.SearchHistoryMode.class,
				config.searchHistoryMode()
			)
			.setDefaultValue(ReachCraftingConfig.SearchHistoryMode.ON)
			.setTooltip(Component.translatable("tooltip.reachcrafting.search_history_mode"))
			.setSaveConsumer(config::setSearchHistoryMode)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.search_history_mode." + value.name().toLowerCase()))
			.build());

		tweaksGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.recipe_book_sorting_mode"),
				ReachCraftingConfig.RecipeBookSortingMode.class,
				config.recipeBookSortingMode()
			)
			.setDefaultValue(ReachCraftingConfig.RecipeBookSortingMode.SMART)
			.setTooltip(Component.translatable("tooltip.reachcrafting.recipe_book_sorting_mode"))
			.setSaveConsumer(config::setRecipeBookSortingMode)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.recipe_book_sorting_mode." + value.name().toLowerCase()))
			.build());

		tweaksGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.restore_inventory_item_positions"),
				config.restoreInventoryItemPositions()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.restore_inventory_item_positions"))
			.setSaveConsumer(config::setRestoreInventoryItemPositions)
			.build());

		tweaksGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.reach_craft_close_overlay_after_release"),
				config.reachCraftCloseOverlayAfterRelease()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.reach_craft_close_overlay_after_release"))
			.setSaveConsumer(config::setReachCraftCloseOverlayAfterRelease)
			.build());

		tweaksGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.show_total_output_counts"),
				config.showTotalOutputCounts()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.show_total_output_counts"))
			.setSaveConsumer(config::setShowTotalOutputCounts)
			.build());

		tweaksGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.show_craftability_indicators"),
				config.showCraftabilityIndicators()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.show_craftability_indicators"))
			.setSaveConsumer(config::setShowCraftabilityIndicators)
			.build());

		tweaksGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.recipe_book_page_navigation"),
				config.recipeBookPageNavigation()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.recipe_book_page_navigation"))
			.setSaveConsumer(config::setRecipeBookPageNavigation)
			.build());

		tweaksGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.expanded_variant_menu_tooltips"),
				config.expandedVariantMenuTooltips()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.expanded_variant_menu_tooltips"))
			.setSaveConsumer(config::setExpandedVariantMenuTooltips)
			.build());

		tweaksGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.locked_recipes"),
				ReachCraftingConfig.LockedRecipes.class,
				config.lockedRecipes()
			)
			.setDefaultValue(ReachCraftingConfig.LockedRecipes.DISCOVERED)
			.setTooltip(Component.translatable("tooltip.reachcrafting.locked_recipes"))
			.setSaveConsumer(config::setLockedRecipes)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.locked_recipes." + value.name().toLowerCase()))
			.build());

		crafting.addEntry(tweaksGroup.build());

		// Craft Queuing
		var queuingGroup = entries.startSubCategory(Component.translatable("category.reachcrafting.sub.craft_queuing"));
		queuingGroup.setExpanded(true);

		queuingGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.show_grid_preview"),
				config.showGridPreview()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.show_grid_preview"))
			.setSaveConsumer(config::setShowGridPreview)
			.build());

		queuingGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.revolving_craft_handling"),
				ReachCraftingConfig.RevolvingCraftHandling.class,
				config.revolvingCraftHandling()
			)
			.setDefaultValue(ReachCraftingConfig.RevolvingCraftHandling.SPECIFIC_VARIANT_ONLY)
			.setTooltip(Component.translatable("tooltip.reachcrafting.revolving_craft_handling"))
			.setSaveConsumer(config::setRevolvingCraftHandling)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.revolving_craft_handling." + value.name().toLowerCase()))
			.build());

		queuingGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.freeze_revolving_while_queuing"),
				config.freezeRevolvingWhileQueuing()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.freeze_revolving_while_queuing"))
			.setSaveConsumer(config::setFreezeRevolvingWhileQueuing)
			.build());

		queuingGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.count_preference"),
				IngredientPlanning.CountPreference.class,
				config.countPreference()
			)
			.setDefaultValue(IngredientPlanning.CountPreference.HIGHEST_TOTAL)
			.setTooltip(Component.translatable("tooltip.reachcrafting.count_preference"))
			.setSaveConsumer(config::setCountPreference)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.count_preference." + value.name().toLowerCase()))
			.build());

		queuingGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.prefer_non_stripped_logs"),
				config.preferNonStrippedLogs()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.prefer_non_stripped_logs"))
			.setSaveConsumer(config::setPreferNonStrippedLogs)
			.build());

		queuingGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.redistribute_to_craft_when_needed"),
				config.redistributeToCraftWhenNeeded()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.redistribute_to_craft_when_needed"))
			.setSaveConsumer(config::setRedistributeToCraftWhenNeeded)
			.build());

		queuingGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.input_counter_visibility"),
				ReachCraftingConfig.InputCounterVisibility.class,
				config.inputCounterVisibility()
			)
			.setDefaultValue(ReachCraftingConfig.InputCounterVisibility.SHOW_WHILE_QUEUEING)
			.setTooltip(Component.translatable("tooltip.reachcrafting.input_counter_visibility"))
			.setSaveConsumer(config::setInputCounterVisibility)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.input_counter_visibility." + value.name().toLowerCase()))
			.build());


		crafting.addEntry(queuingGroup.build());

		// Auto Crafting
		var autoGroup = entries.startSubCategory(Component.translatable("category.reachcrafting.sub.auto_crafting"));
		autoGroup.setExpanded(true);

		autoGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.auto_craft_capability"),
				ReachCraftingConfig.AutoCraftCapability.class,
				config.autoCraftCapability()
			)
			.setDefaultValue(ReachCraftingConfig.AutoCraftCapability.BULK)
			.setTooltip(Component.translatable("tooltip.reachcrafting.auto_craft_capability"))
			.setSaveConsumer(config::setAutoCraftCapability)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.auto_craft_capability." + value.name().toLowerCase()))
			.build());

		autoGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.auto_craft_handling"),
				ReachCraftingConfig.AutoCraftHandling.class,
				config.autoCraftHandling()
			)
			.setDefaultValue(ReachCraftingConfig.AutoCraftHandling.HOLD)
			.setTooltip(Component.translatable("tooltip.reachcrafting.auto_craft_handling"))
			.setSaveConsumer(config::setAutoCraftHandling)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.auto_craft_handling." + value.name().toLowerCase()))
			.build());

		autoGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.dynamic_auto_craft"),
				config.dynamicAutoCraft()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.dynamic_auto_craft"))
			.setSaveConsumer(config::setDynamicAutoCraft)
			.build());

		autoGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.chain_crafting_mode"),
				ReachCraftingConfig.ChainCraftingMode.class,
				config.chainCraftingMode()
			)
			.setDefaultValue(ReachCraftingConfig.ChainCraftingMode.CONFIRM)
			.setTooltip(Component.translatable("tooltip.reachcrafting.chain_crafting_mode"))
			.setSaveConsumer(config::setChainCraftingMode)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.chain_crafting_mode." + value.name().toLowerCase()))
			.build());

		autoGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.only_prompt_when_different"),
				config.onlyPromptWhenDifferent()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.only_prompt_when_different"))
			.setSaveConsumer(config::setOnlyPromptWhenDifferent)
			.build());

		autoGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.enable_bulk_chain_crafting"),
				config.enableBulkChainCrafting()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.enable_bulk_chain_crafting"))
			.setSaveConsumer(config::setEnableBulkChainCrafting)
			.build());

		autoGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.alt_as_request_key"),
				config.altAsRequestKey()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.alt_as_request_key"))
			.setSaveConsumer(config::setAltAsRequestKey)
			.build());

		autoGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.alt_click_instant_craft"),
				config.altClickInstantCraft()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.alt_click_instant_craft"))
			.setSaveConsumer(config::setAltClickInstantCraft)
			.build());

		autoGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.auto_craft_off_after_bulk"),
				config.autoCraftOffAfterBulk()
			)
			.setDefaultValue(false)
			.setTooltip(Component.translatable("tooltip.reachcrafting.auto_craft_off_after_bulk"))
			.setSaveConsumer(config::setAutoCraftOffAfterBulk)
			.build());

		autoGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.output_variant_switching"),
				config.outputVariantSwitching()
			)
			.setDefaultValue(false)
			.setTooltip(Component.translatable("tooltip.reachcrafting.output_variant_switching"))
			.setSaveConsumer(config::setOutputVariantSwitching)
			.build());

		autoGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.scroll_to_pull"),
				ReachCraftingConfig.ScrollToPullMode.class,
				config.scrollToPullMode()
			)
			.setDefaultValue(ReachCraftingConfig.ScrollToPullMode.WHILE_RESULT_OR_INVENTORY_SLOT_HOVERED)
			.setTooltip(Component.translatable("tooltip.reachcrafting.scroll_to_pull"))
			.setSaveConsumer(config::setScrollToPullMode)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.scroll_to_pull." + value.name().toLowerCase()))
			.build());

		autoGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.eject_items_when_full"),
				config.ejectItemsWhenFull()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.eject_items_when_full"))
			.setSaveConsumer(config::setEjectItemsWhenFull)
			.build());

		autoGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.inventory_2x2_offhand_consolidation"),
				config.inventory2x2OffhandConsolidation()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.inventory_2x2_offhand_consolidation"))
			.setSaveConsumer(config::setInventory2x2OffhandConsolidation)
			.build());

		crafting.addEntry(autoGroup.build());


		// TAB 2: Nearby Chests & Advanced
		ConfigCategory containers = builder.getOrCreateCategory(Component.translatable("category.reachcrafting.nearby_chests_advanced"));

		// Nearby Containers
		var nearbyGroup = entries.startSubCategory(Component.translatable("category.reachcrafting.sub.nearby_containers"));
		nearbyGroup.setExpanded(true);

		nearbyGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.enable_nearby_container_usage"),
				ReachCraftingConfig.NearbyContainerUsageMode.class,
				config.nearbyContainerUsageMode()
			)
			.setDefaultValue(ReachCraftingConfig.NearbyContainerUsageMode.CTRL_HELD)
			.setTooltip(Component.translatable("tooltip.reachcrafting.enable_nearby_container_usage"))
			.setSaveConsumer(config::setNearbyContainerUsageMode)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.enable_nearby_container_usage." + value.name().toLowerCase()))
			.build());

		nearbyGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.put_pulled_resources_back"),
				config.putPulledResourcesBack()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.put_pulled_resources_back"))
			.setSaveConsumer(config::setPutPulledResourcesBack)
			.build());

		nearbyGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.reach_craft_prefer_inventory"),
				config.reachCraftPreferInventory()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.reach_craft_prefer_inventory"))
			.setSaveConsumer(config::setReachCraftPreferInventory)
			.build());

		nearbyGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.enable_existing_output_retrieval"),
				config.enableExistingOutputRetrieval()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.enable_existing_output_retrieval"))
			.setSaveConsumer(config::setEnableExistingOutputRetrieval)
			.build());

		nearbyGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.existing_output_handling"),
				ReachCraftingConfig.ExistingOutputHandling.class,
				config.existingOutputHandling()
			)
			.setDefaultValue(ReachCraftingConfig.ExistingOutputHandling.RETRIEVE_THEN_ASK)
			.setTooltip(Component.translatable("tooltip.reachcrafting.existing_output_handling"))
			.setSaveConsumer(config::setExistingOutputHandling)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.existing_output_handling." + value.name().toLowerCase()))
			.build());

		nearbyGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.retrieval_only_recipes"),
				ReachCraftingConfig.RetrievalOnlyRecipes.class,
				config.retrievalOnlyRecipes()
			)
			.setDefaultValue(ReachCraftingConfig.RetrievalOnlyRecipes.RETRIEVAL_AND_CRAFTING)
			.setTooltip(Component.translatable("tooltip.reachcrafting.retrieval_only_recipes"))
			.setSaveConsumer(config::setRetrievalOnlyRecipes)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.retrieval_only_recipes." + value.name().toLowerCase()))
			.build());

		nearbyGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.cache_containers_for_faster_search"),
				config.cacheContainersForFasterSearch()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.cache_containers_for_faster_search"))
			.setSaveConsumer(config::setCacheContainersForFasterSearch)
			.build());

		nearbyGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.remember_containers"),
				config.rememberContainers()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.remember_containers"))
			.setSaveConsumer(config::setRememberContainers)
			.build());

		nearbyGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.container_drain_order"),
				ReachCraftingConfig.ContainerDrainOrder.class,
				config.containerDrainOrder()
			)
			.setDefaultValue(ReachCraftingConfig.ContainerDrainOrder.SMALLEST_FIRST)
			.setTooltip(Component.translatable("tooltip.reachcrafting.container_drain_order"))
			.setSaveConsumer(config::setContainerDrainOrder)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.container_drain_order." + value.name().toLowerCase()))
			.build());

		nearbyGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.furnace_slot_access"),
				ReachCraftingConfig.FurnaceSlotAccess.class,
				config.furnaceSlotAccess()
			)
			.setDefaultValue(ReachCraftingConfig.FurnaceSlotAccess.OUTPUT_ONLY)
			.setTooltip(Component.translatable("tooltip.reachcrafting.furnace_slot_access"))
			.setSaveConsumer(config::setFurnaceSlotAccess)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.furnace_slot_access." + value.name().toLowerCase()))
			.build());

		containers.addEntry(nearbyGroup.build());

		// Blacklists and Filtering
		var filterGroup = entries.startSubCategory(Component.translatable("category.reachcrafting.sub.blacklists_filtering"));
		filterGroup.setExpanded(true);

		filterGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.in_world_filter_mode"),
				ReachCraftingConfig.InWorldFilterMode.class,
				config.inWorldFilterMode()
			)
			.setDefaultValue(ReachCraftingConfig.InWorldFilterMode.NONE)
			.setTooltip(Component.translatable("tooltip.reachcrafting.in_world_filter_mode"))
			.setSaveConsumer(config::setInWorldFilterMode)
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.in_world_filter_mode." + value.name().toLowerCase()))
			.build());

		filterGroup.add(entries.startEnumSelector(
				Component.translatable("option.reachcrafting.show_filter_outlines"),
				ReachCraftingConfig.OutlineDisplayMode.class,
				config.showFilterOutlines()
			)
			.setDefaultValue(ReachCraftingConfig.OutlineDisplayMode.KEYBIND)
			.setTooltip(Component.translatable("tooltip.reachcrafting.show_filter_outlines"))
			.setEnumNameProvider(value -> Component.translatable("enum.reachcrafting.outline_display_mode." + value.name().toLowerCase()))
			.setSaveConsumer(config::setShowFilterOutlines)
			.build());

		filterGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.sneak_click_while_highlighted"),
				config.sneakClickWhileHighlighted()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.sneak_click_while_highlighted"))
			.setSaveConsumer(config::setSneakClickWhileHighlighted)
			.build());

		filterGroup.add(entries.startStrList(
				Component.translatable("option.reachcrafting.blacklisted_container_ids"),
				new ArrayList<>(config.blacklistedContainerIds())
			)
			.setExpanded(false)
			.setDefaultValue(new ArrayList<>(ReachCraftingConfig.DEFAULT_BLACKLIST))
			.setTooltip(Component.translatable("tooltip.reachcrafting.blacklisted_container_ids"))
			.setSaveConsumer(list -> config.setBlacklistedContainerIds(new HashSet<>(list)))
			.build());

		containers.addEntry(filterGroup.build());

		// Messages
		var messagesGroup = entries.startSubCategory(Component.translatable("category.reachcrafting.sub.messages"));
		messagesGroup.setExpanded(true);

		messagesGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.show_craft_aborted_message"),
				config.showCraftAbortedMessage()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.show_craft_aborted_message"))
			.setSaveConsumer(config::setShowCraftAbortedMessage)
			.build());

		messagesGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.show_bulk_craft_summary_message"),
				config.showBulkCraftSummaryMessage()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.show_bulk_craft_summary_message"))
			.setSaveConsumer(config::setShowBulkCraftSummaryMessage)
			.build());

		messagesGroup.add(entries.startIntField(
				Component.translatable("option.reachcrafting.bulk_despawn_warning_seconds"),
				config.bulkDespawnWarningSeconds()
			)
			.setDefaultValue(240)
			.setMin(-1)
			.setTooltip(Component.translatable("tooltip.reachcrafting.bulk_despawn_warning_seconds"))
			.setSaveConsumer(config::setBulkDespawnWarningSeconds)
			.build());

		messagesGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.show_missing_ingredients_message"),
				config.showMissingIngredientsMessage()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.show_missing_ingredients_message"))
			.setSaveConsumer(config::setShowMissingIngredientsMessage)
			.build());

		messagesGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.show_chain_craft_messages"),
				config.showChainCraftMessages()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.show_chain_craft_messages"))
			.setSaveConsumer(config::setShowChainCraftMessages)
			.build());

		messagesGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.debug_messages_enabled"),
				config.debugMessagesEnabled()
			)
			.setDefaultValue(false)
			.setTooltip(Component.translatable("tooltip.reachcrafting.debug_messages_enabled"))
			.setSaveConsumer(config::setDebugMessagesEnabled)
			.build());

		messagesGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.diagnostic_logging_enabled"),
				config.diagnosticLoggingEnabled()
			)
			.setDefaultValue(false)
			.setTooltip(Component.translatable("tooltip.reachcrafting.diagnostic_logging_enabled"))
			.setSaveConsumer(config::setDiagnosticLoggingEnabled)
			.build());

		messagesGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.performance_logging_enabled"),
				config.performanceLoggingEnabled()
			)
			.setDefaultValue(false)
			.setTooltip(Component.translatable("tooltip.reachcrafting.performance_logging_enabled"))
			.setSaveConsumer(config::setPerformanceLoggingEnabled)
			.build());

		messagesGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.label_stand_in_recipes"),
				config.labelStandInRecipes()
			)
			.setDefaultValue(false)
			.setTooltip(Component.translatable("tooltip.reachcrafting.label_stand_in_recipes"))
			.setSaveConsumer(config::setLabelStandInRecipes)
			.build());

		containers.addEntry(messagesGroup.build());

		// Server rate limits, at the bottom of the advanced tab.
		var serverLimitsGroup = entries.startSubCategory(Component.translatable("category.reachcrafting.sub.server_limits"));
		serverLimitsGroup.setExpanded(false);

		// Current server's learned budget, captured when the screen opens.
		String budgetSummary = com.reachcrafting.client.PlaceRecipeBudget.currentServerBudgetSummary();
		serverLimitsGroup.add(entries.startTextDescription(
			budgetSummary != null
				? Component.literal(budgetSummary)
				: Component.translatable("text.reachcrafting.packet_budget_no_server")
		).build());

		boolean adaptiveWasOn = config.packetBudgetAdaptive();
		serverLimitsGroup.add(entries.startBooleanToggle(
				Component.translatable("option.reachcrafting.packet_budget_adaptive"),
				config.packetBudgetAdaptive()
			)
			.setDefaultValue(true)
			.setTooltip(Component.translatable("tooltip.reachcrafting.packet_budget_adaptive"))
			.setSaveConsumer(adaptiveNow -> {
				config.setPacketBudgetAdaptive(adaptiveNow);
				// Turning learning off forgets what was learned for the
				// current server, so a later re-enable probes fresh rather
				// than resuming a possibly-stale learned rate.
				if (adaptiveWasOn && !Boolean.TRUE.equals(adaptiveNow)) {
					com.reachcrafting.client.PlaceRecipeBudget.forgetCurrentServerBudget();
				}
			})
			.build());

		serverLimitsGroup.add(entries.startDoubleField(
				Component.translatable("option.reachcrafting.packet_budget_initial_rate"),
				config.packetBudgetInitialRate()
			)
			.setDefaultValue(4.0)
			.setMin(0.5)
			.setMax(50.0)
			.setTooltip(Component.translatable("tooltip.reachcrafting.packet_budget_initial_rate"))
			.setSaveConsumer(config::setPacketBudgetInitialRate)
			.build());

		serverLimitsGroup.add(entries.startDoubleField(
				Component.translatable("option.reachcrafting.packet_budget_max_rate"),
				config.packetBudgetMaxRate()
			)
			.setDefaultValue(30.0)
			.setMin(0.5)
			.setMax(100.0)
			.setTooltip(Component.translatable("tooltip.reachcrafting.packet_budget_max_rate"))
			.setSaveConsumer(config::setPacketBudgetMaxRate)
			.build());

		serverLimitsGroup.add(entries.startIntField(
				Component.translatable("option.reachcrafting.click_budget_per_window"),
				config.clickBudgetPerWindow()
			)
			.setDefaultValue(450)
			.setMin(40)
			.setMax(3000)
			.setTooltip(Component.translatable("tooltip.reachcrafting.click_budget_per_window"))
			.setSaveConsumer(config::setClickBudgetPerWindow)
			.build());

		containers.addEntry(serverLimitsGroup.build());

		builder.setSavingRunnable(ReachCraftingConfig::save);
		return builder.build();
	}
}
