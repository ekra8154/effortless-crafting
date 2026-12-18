package com.reachcrafting.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.reachcrafting.client.mixin.AbstractRecipeBookScreenAccessor;
import com.reachcrafting.client.mixin.RecipeBookComponentAccessor;
import com.reachcrafting.client.mixin.RecipeBookPageAccessor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeBookPage;

/**
 * The wheel turns recipe book pages. Until 26.3 this hooked the container
 * screen's mouseScrolled, which 26.4 no longer overrides; it now runs from
 * the screen's allowMouseScroll event, where the scroll-to-pull handler is.
 */
final class RecipeBookScrollPaging {
	private RecipeBookScrollPaging() {
	}

	static boolean handle(Screen screen, double mouseX, double mouseY, double scrollY) {
		if (!ReachCraftingConfig.get().recipeBookPageNavigation()) return false;
		if (scrollY == 0.0D) return false;
		if (!(screen instanceof CraftingScreen || screen instanceof InventoryScreen)) return false;
		if (!(screen instanceof AbstractRecipeBookScreen<?> recipeBookScreen)) return false;
		if (InputConstants.isKeyDown(InputConstants.KEY_LCONTROL)
			|| InputConstants.isKeyDown(InputConstants.KEY_RCONTROL)
			|| InputConstants.isKeyDown(InputConstants.KEY_LSHIFT)
			|| InputConstants.isKeyDown(InputConstants.KEY_RSHIFT)
			|| InputConstants.isKeyDown(InputConstants.KEY_LALT)
			|| InputConstants.isKeyDown(InputConstants.KEY_RALT)) {
			return false;
		}

		RecipeBookComponent<?> recipeBookComponent = ((AbstractRecipeBookScreenAccessor) recipeBookScreen).getRecipeBookComponent();
		if (recipeBookComponent == null || !recipeBookComponent.isVisible()) return false;
		RecipeBookPage page = ((RecipeBookComponentAccessor) recipeBookComponent).getRecipeBookPage();
		if (page == null) return false;

		RecipeBookPageAccessor pageAccessor = (RecipeBookPageAccessor) page;
		int bookX = recipeBookComponent.getX();
		int bookY = recipeBookComponent.getY();
		int bookMinX = bookX - 30;
		int bookMaxX = bookX + 147;
		int bookMinY = bookY;
		int bookMaxY = bookY + 166;
		boolean hoveringRecipeBookUi = mouseX >= bookMinX && mouseX <= bookMaxX && mouseY >= bookMinY && mouseY <= bookMaxY;
		if (!hoveringRecipeBookUi) return false;

		int currentPage = pageAccessor.getCurrentPage();
		int totalPages = Math.max(1, pageAccessor.getTotalPages());
		int targetPage = currentPage;
		if (scrollY < 0.0D) {
			targetPage = Math.min(currentPage + 1, totalPages - 1);
		} else if (scrollY > 0.0D) {
			targetPage = Math.max(currentPage - 1, 0);
		}

		if (targetPage == currentPage) {
			return false;
		}

		pageAccessor.setCurrentPage(targetPage);
		pageAccessor.invokeUpdateButtonsForPage();
		RecipeBookChunkedScheduler.noteVisiblePageIndex(targetPage);
		return true;
	}
}
