package com.reachcrafting.client.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.tabs.TabManager;
import net.minecraft.client.gui.components.tabs.TabNavigationBar;
import net.minecraft.client.gui.screens.recipebook.OverlayRecipeComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookPage;
import net.minecraft.world.inventory.RecipeBookMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(RecipeBookComponent.class)
public interface RecipeBookComponentAccessor {
	@Accessor("tabManager")
	TabManager getTabManager();

	@Accessor("tabBar")
	TabNavigationBar getTabBar();

	@Accessor("filterButton")
	CycleButton<Boolean> getFilterButton();

	@Accessor("searchBox")
	EditBox getSearchBox();

	@Accessor("recipeBookPage")
	RecipeBookPage getRecipeBookPage();

	/** 26.4 moved the variant overlay from the page to the component. */
	@Accessor("overlay")
	OverlayRecipeComponent getOverlay();

	@Accessor("minecraft")
	Minecraft getMinecraft();

	@Accessor("menu")
	RecipeBookMenu getMenu();

	@Invoker("updateCollections")
	void invokeUpdateCollections(boolean resetPage, boolean filtering);

	@Invoker("sendUpdateSettings")
	void invokeSendUpdateSettings();

	@Invoker("hideOverlay")
	void invokeHideOverlay();

	@Invoker("focusOverlay")
	void invokeFocusOverlay();
}
