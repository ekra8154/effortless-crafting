package com.reachcrafting.client;

import com.reachcrafting.ReachCraftingMod;
import com.reachcrafting.client.mixin.AbstractRecipeBookScreenAccessor;
import com.reachcrafting.client.mixin.RecipeBookComponentAccessor;
import com.reachcrafting.client.mixin.RecipeBookPageAccessor;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeButton;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookPage;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.world.item.crafting.ExtendedRecipeBookCategory;

record RecipeBookSnapshot(
	boolean visible,
	boolean filtering,
	String searchText,
	boolean focused,
	ExtendedRecipeBookCategory selectedCategory,
	int currentPage,
	boolean overlayVisible,
	net.minecraft.client.gui.screens.recipebook.RecipeCollection overlayCollection
) {
	static RecipeBookSnapshot capture(AbstractRecipeBookScreen<?> screen) {
		RecipeBookComponent<?> component = ((AbstractRecipeBookScreenAccessor) screen).getRecipeBookComponent();
		RecipeBookComponentAccessor accessor = (RecipeBookComponentAccessor) component;
		ExtendedRecipeBookCategory selectedTab = RecipeBookCompat.selectedCategory(component);
		CycleButton<Boolean> filterButton = accessor.getFilterButton();
		EditBox searchBox = accessor.getSearchBox();
		RecipeBookPageAccessor pageAccessor = (RecipeBookPageAccessor) accessor.getRecipeBookPage();
		RecipeCollection overlayCollection = RecipeBookCompat.openOverlayCollection(accessor.getOverlay());
		String text = searchBox != null ? searchBox.getValue() : "";
		if (searchBox != null) {
			ReachCraftingConfig.setLastSearchText(text);
		}
		ReachCraftingMod.LOGGER.debug("[nearby_capture] Captured search text: '{}' (focused={})", text, searchBox != null && searchBox.isFocused());
		return new RecipeBookSnapshot(
			component.isVisible(),
			filterButton != null && Boolean.TRUE.equals(filterButton.getValue()),
			text,
			searchBox != null && searchBox.isFocused(),
			selectedTab,
			pageAccessor.getCurrentPage(),
			overlayCollection != null,
			overlayCollection
		);
	}

	static RecipeBookSnapshot empty() {
		return new RecipeBookSnapshot(false, false, "", false, null, 0, false, null);
	}

	void restore(AbstractRecipeBookScreen<?> screen) {
		RecipeBookComponent<?> component = ((AbstractRecipeBookScreenAccessor) screen).getRecipeBookComponent();
		RecipeBookComponentAccessor accessor = (RecipeBookComponentAccessor) component;
		if (component.isVisible() != visible) {
			component.toggleVisibility();
		}

		CycleButton<Boolean> filterButton = accessor.getFilterButton();
		if (filterButton != null && Boolean.TRUE.equals(filterButton.getValue()) != filtering) {
			filterButton.setValue(filtering);
		}

		EditBox searchBox = accessor.getSearchBox();
		if (searchBox != null) {
			if (!searchText.equals(searchBox.getValue())) {
				ReachCraftingMod.LOGGER.debug("[nearby_restore] Restoring search text: '{}' (was: '{}')", searchText, searchBox.getValue());
				searchBox.setValue(searchText);
			}
			ReachCraftingConfig.setLastSearchText(searchBox.getValue());
			if (focused) {
				RecipeBookCompat.focusSearch(component);
				searchBox.setCursorPosition(searchBox.getValue().length());
				searchBox.setHighlightPos(0);
			}
		}

		if (selectedCategory != null && !selectedCategory.equals(RecipeBookCompat.selectedCategory(component))) {
			RecipeBookCompat.selectCategory(component, selectedCategory);
		}

		component.recipesUpdated();

		RecipeBookPage page = accessor.getRecipeBookPage();
		RecipeBookPageAccessor pageAccessor = (RecipeBookPageAccessor) page;
		int totalPages = Math.max(1, pageAccessor.getTotalPages());
		pageAccessor.setCurrentPage(Math.clamp(currentPage, 0, totalPages - 1));
		if (overlayVisible && overlayCollection != null) {
			restoreOverlay(component, pageAccessor);
		}
	}

	private void restoreOverlay(RecipeBookComponent<?> component, RecipeBookPageAccessor pageAccessor) {
		for (RecipeButton button : pageAccessor.getButtons()) {
			if (button.isVisible() && (button.getCollection() == overlayCollection || button.getCollection().equals(overlayCollection))) {
				RecipeBookCompat.openOverlay(component, button, overlayCollection);
				return;
			}
		}
	}
}
