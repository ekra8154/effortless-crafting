package com.reachcrafting.client.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import com.reachcrafting.client.ReachCraftingConfig;
import com.reachcrafting.client.RecipeBookClickCapture;
import com.reachcrafting.client.RecipeBookCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeButton;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Recipe button clicks on the main page. Until 26.3 the page dispatched
 * them in its own mouseClicked; 26.4 made the page a container widget whose
 * buttons place recipes themselves, so the component's mouseClicked is the
 * last place that sees the click before a button acts on it.
 */
@Mixin(RecipeBookComponent.class)
public abstract class RecipeBookClickMixin {
	/** The button a plain left click landed on, for the after-vanilla hook. */
	private RecipeDisplayId reachcrafting$pressedRecipe;
	private RecipeCollection reachcrafting$pressedCollection;
	private ItemStack reachcrafting$pressedStack;

	private RecipeButton reachcrafting$buttonAt(double x, double y) {
		RecipeBookComponentAccessor accessor = (RecipeBookComponentAccessor) this;
		if (accessor.getRecipeBookPage() == null) {
			return null;
		}
		for (RecipeButton button : ((RecipeBookPageAccessor) accessor.getRecipeBookPage()).getButtons()) {
			if (button.isVisible() && button.isMouseOver(x, y)) {
				return button;
			}
		}
		return null;
	}

	/** Vanilla ignores clicks while hidden, for spectators, and routes them to an open overlay. */
	private boolean reachcrafting$pageTakesClicks() {
		RecipeBookComponent<?> self = (RecipeBookComponent<?>) (Object) this;
		Minecraft minecraft = ((RecipeBookComponentAccessor) this).getMinecraft();
		if (!self.isVisible() || minecraft == null || minecraft.player == null || minecraft.player.isSpectator()) {
			return false;
		}
		return RecipeBookCompat.openOverlayCollection(RecipeBookCompat.overlay(self)) == null;
	}

	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
	private void reachcrafting$interceptRecipeButtonClick(MouseButtonEvent click, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
		reachcrafting$pressedRecipe = null;
		if (!ReachCraftingConfig.get().enabled() || !reachcrafting$pageTakesClicks()) {
			return;
		}
		if (click.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
			RecipeButton button = reachcrafting$buttonAt(click.x(), click.y());
			if (button == null) {
				return;
			}
			// Vanilla right-click on a revolving recipe button opens the
			// explicit variant chooser. Let vanilla keep full ownership of
			// that gesture on the main recipe page and only use our
			// right-click clear behavior for single-variant buttons or the
			// explicit overlay buttons.
			if (button.getCollection() != null && button.getCollection().getRecipes().size() > 1
				&& com.reachcrafting.client.ContainerUtils.isExistingOutputRetrievalEnabled()
				&& com.reachcrafting.client.RetrievalOutputVariantOverlay.openForButton(button)) {
				cir.setReturnValue(true);
				return;
			}
			if (RecipeBookClickCapture.onRecipeButtonRightClicked(
				button.getCurrentRecipe(),
				button.getCollection(),
				button.getDisplayStack(),
				false
			)) {
				cir.setReturnValue(true);
			}
			return;
		}

		if (click.button() != InputConstants.MOUSE_BUTTON_LEFT) {
			return;
		}

		boolean ctrlDown = (click.modifiers() & InputConstants.MOD_CONTROL) != 0;
		boolean shiftDown = (click.modifiers() & InputConstants.MOD_SHIFT) != 0;
		boolean altDown = (click.modifiers() & InputConstants.MOD_ALT) != 0;
		if (shiftDown) {
			RecipeBookClickCapture.defocusRecipeBookSearch(Minecraft.getInstance());
		}
		RecipeButton button = reachcrafting$buttonAt(click.x(), click.y());
		if (button == null) {
			return;
		}

		boolean interceptWithMod = ctrlDown
			|| com.reachcrafting.client.ContainerUtils.isExistingOutputRetrievalEnabled()
			|| (shiftDown && RecipeBookClickCapture.isBulkModeEnabled())
			|| (altDown && ReachCraftingConfig.get().altAsRequestKey());

		// A plain click in a latched auto craft mode is placed by vanilla,
		// which only reaches the inventory. Under Dynamic Auto Craft it
		// takes the mod's path when the inventory alone does not make it.
		if (!interceptWithMod
			&& (shiftDown || altDown || !RecipeBookClickCapture.dynamicPlainClickNeedsModPath(
				button.getCurrentRecipe(), button.getCollection(), button.getDisplayStack()))) {
			if (!ctrlDown) {
				reachcrafting$pressedRecipe = button.getCurrentRecipe();
				reachcrafting$pressedCollection = button.getCollection();
				reachcrafting$pressedStack = button.getDisplayStack();
			}
			return;
		}

		RecipeBookClickCapture.onRecipeButtonClicked(
			button.getCurrentRecipe(),
			button.getCollection(),
			button.getDisplayStack(),
			click.button(),
			shiftDown,
			ctrlDown,
			altDown,
			false
		);
		cir.setReturnValue(true);
	}

	@Inject(method = "mouseClicked", at = @At("RETURN"))
	private void reachcrafting$afterVanillaRecipeButtonClick(MouseButtonEvent click, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
		RecipeDisplayId recipe = reachcrafting$pressedRecipe;
		reachcrafting$pressedRecipe = null;
		if (recipe == null || !ReachCraftingConfig.get().enabled() || !cir.getReturnValueZ()) {
			return;
		}
		if (com.reachcrafting.client.ContainerUtils.isExistingOutputRetrievalEnabled()) {
			return;
		}
		boolean altDown = (click.modifiers() & InputConstants.MOD_ALT) != 0;
		RecipeBookClickCapture.onVanillaRecipeButtonClicked(
			recipe,
			reachcrafting$pressedCollection,
			reachcrafting$pressedStack,
			false,
			altDown
		);
	}
}
