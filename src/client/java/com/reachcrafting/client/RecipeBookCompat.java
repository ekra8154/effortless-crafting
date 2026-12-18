package com.reachcrafting.client;

import com.reachcrafting.client.mixin.AbstractContainerScreenAccessor;
import com.reachcrafting.client.mixin.AbstractRecipeBookScreenAccessor;
import com.reachcrafting.client.mixin.OverlayRecipeComponentAccessor;
import com.reachcrafting.client.mixin.RecipeBookComponentAccessor;
import com.reachcrafting.client.mixin.RecipeButtonAccessor;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.inventory.SlotWidget;
import net.minecraft.client.gui.components.tabs.Tab;
import net.minecraft.client.gui.components.tabs.TabNavigationBar;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen;
import net.minecraft.client.gui.screens.recipebook.OverlayRecipeComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookPage;
import net.minecraft.client.gui.screens.recipebook.RecipeButton;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.crafting.ExtendedRecipeBookCategory;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

/**
 * The recipe book and container screen lookups that 26.4 rebuilt as widgets:
 * the overlay lives on the component, tabs are a TabManager, slots are
 * SlotWidgets, and keys only reach the focus path, so the search box needs
 * the whole path focused rather than just the EditBox.
 */
public final class RecipeBookCompat {
	private RecipeBookCompat() {
	}

	private static AbstractContainerScreen<?> slotsOwner;

	/**
	 * The container screen whose slots are being drawn right now, or null.
	 * A SlotWidget does not know its screen, and the current screen is the
	 * wrong answer under a popup that draws the container behind it.
	 */
	public static AbstractContainerScreen<?> slotsOwner() {
		return slotsOwner;
	}

	public static void setSlotsOwner(AbstractContainerScreen<?> screen) {
		slotsOwner = screen;
	}

	/** The slot under the mouse, or null. */
	public static Slot hoveredSlot(AbstractContainerScreen<?> screen) {
		SlotWidget widget = ((AbstractContainerScreenAccessor) screen).reachcrafting$getHoveredSlotWidget();
		return widget != null ? widget.slot() : null;
	}

	public static OverlayRecipeComponent overlay(RecipeBookComponent<?> component) {
		return component != null ? ((RecipeBookComponentAccessor) component).getOverlay() : null;
	}

	/** The overlay's collection while it is open, else null. */
	public static RecipeCollection openOverlayCollection(OverlayRecipeComponent overlay) {
		if (overlay == null || !overlay.isVisible()) {
			return null;
		}
		RecipeCollection collection = ((OverlayRecipeComponentAccessor) overlay).getCollection();
		return collection == RecipeCollection.EMPTY ? null : collection;
	}

	/**
	 * Opens the variant overlay over {@code opener} showing {@code collection},
	 * which may be a synthetic one: 26.4 reads the collection from the opener,
	 * so the button lends it for the duration of init.
	 */
	public static boolean openOverlay(RecipeBookComponent<?> component, RecipeButton opener, RecipeCollection collection) {
		RecipeBookComponentAccessor accessor = (RecipeBookComponentAccessor) component;
		OverlayRecipeComponent overlay = accessor.getOverlay();
		Minecraft minecraft = accessor.getMinecraft();
		RecipeBookPage page = accessor.getRecipeBookPage();
		if (overlay == null || page == null || minecraft == null || minecraft.level == null || minecraft.player == null) {
			return false;
		}
		RecipeCollection own = opener.getCollection();
		((RecipeButtonAccessor) opener).reachcrafting$setCollection(collection);
		try {
			boolean filtering = minecraft.player.getRecipeBook().isFiltering(accessor.getMenu().getRecipeBookType());
			overlay.init(
				opener,
				SlotDisplayContext.fromLevel(minecraft.level),
				filtering,
				page.getX() + page.getWidth() / 2,
				page.getY() + page.getHeight() / 2
			);
		} finally {
			((RecipeButtonAccessor) opener).reachcrafting$setCollection(own);
		}
		page.setRecipeGridActive(false);
		accessor.invokeFocusOverlay();
		return true;
	}

	/** Hides the overlay without moving focus back to its opener. */
	public static void hideOverlay(RecipeBookComponent<?> component) {
		OverlayRecipeComponent overlay = overlay(component);
		if (overlay != null && overlay.isVisible()) {
			((RecipeBookComponentAccessor) component).invokeHideOverlay();
		}
	}

	public static ExtendedRecipeBookCategory selectedCategory(RecipeBookComponent<?> component) {
		Tab tab = ((RecipeBookComponentAccessor) component).getTabManager().getCurrentTab();
		return tab instanceof RecipeBookComponent.TabInfo info ? info.category() : null;
	}

	/** Selects the tab for {@code category}; the tab manager then refreshes the page. */
	public static boolean selectCategory(RecipeBookComponent<?> component, ExtendedRecipeBookCategory category) {
		TabNavigationBar bar = ((RecipeBookComponentAccessor) component).getTabBar();
		if (bar == null || category == null) {
			return false;
		}
		List<Tab> tabs = bar.getTabs();
		for (int i = 0; i < tabs.size(); i++) {
			if (tabs.get(i) instanceof RecipeBookComponent.TabInfo info && category.equals(info.category())) {
				bar.selectTab(i, false);
				return true;
			}
		}
		return false;
	}

	/**
	 * Focuses the search box along the whole focus path. 26.4 routes keys
	 * through the screen's focused child, so an EditBox focused on its own
	 * shows a caret but never receives a key.
	 */
	public static void focusSearch(RecipeBookComponent<?> component) {
		EditBox searchBox = ((RecipeBookComponentAccessor) component).getSearchBox();
		if (searchBox == null) {
			return;
		}
		component.setFocused(searchBox);
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.gui.screen() instanceof AbstractRecipeBookScreen<?> screen
			&& ((AbstractRecipeBookScreenAccessor) screen).getRecipeBookComponent() == component) {
			screen.setFocused(component);
		}
	}

	public static void unfocusSearch(RecipeBookComponent<?> component) {
		EditBox searchBox = ((RecipeBookComponentAccessor) component).getSearchBox();
		if (searchBox != null && component.getFocused() == searchBox) {
			component.setFocused(null);
		} else if (searchBox != null && searchBox.isFocused()) {
			searchBox.setFocused(false);
		}
	}
}
