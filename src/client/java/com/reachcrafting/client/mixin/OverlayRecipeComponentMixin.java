package com.reachcrafting.client.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import com.reachcrafting.client.ReachCraftingConfig;
import com.reachcrafting.client.RecipeBookClickCapture;
import com.reachcrafting.client.RecipeBookCompat;
import net.minecraft.client.gui.screens.recipebook.OverlayRecipeComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(OverlayRecipeComponent.class)
public abstract class OverlayRecipeComponentMixin {
	private RecipeDisplayId reachcrafting$pressedRecipe;
	private RecipeCollection reachcrafting$pressedCollection;

	@Inject(
		method = "mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z",
		at = @At("HEAD"),
		cancellable = true
	)
	private void reachcrafting$interceptOverlayRecipeClicked(MouseButtonEvent click, boolean filtering, CallbackInfoReturnable<Boolean> cir) {
		reachcrafting$pressedRecipe = null;
		if (!ReachCraftingConfig.get().enabled() || click.button() != InputConstants.MOUSE_BUTTON_LEFT) {
			return;
		}

		OverlayRecipeComponent overlay = (OverlayRecipeComponent) (Object) this;
		RecipeCollection collection = RecipeBookCompat.openOverlayCollection(overlay);
		RecipeDisplayId recipeId = reachcrafting$findHoveredRecipeId(overlay, click.x(), click.y());
		if (recipeId == null || collection == null) {
			return;
		}
		reachcrafting$pressedRecipe = recipeId;
		reachcrafting$pressedCollection = collection;

		boolean ctrlDown = (click.modifiers() & InputConstants.MOD_CONTROL) != 0;
		boolean shiftDown = (click.modifiers() & InputConstants.MOD_SHIFT) != 0;
		boolean altDown = (click.modifiers() & InputConstants.MOD_ALT) != 0;
		boolean interceptWithMod = ctrlDown
			|| com.reachcrafting.client.ContainerUtils.isExistingOutputRetrievalEnabled()
			|| (shiftDown && RecipeBookClickCapture.isBulkModeEnabled())
			|| (altDown && ReachCraftingConfig.get().altAsRequestKey());
		com.reachcrafting.ReachCraftingMod.diag(
			"[overlay_click] head recipe={} ctrl={} shift={} alt={} intercept={} collection_size={}",
			recipeId,
			ctrlDown,
			shiftDown,
			altDown,
			interceptWithMod,
			collection.getRecipes().size()
		);
		if (!interceptWithMod) {
			return;
		}

		RecipeBookClickCapture.suppressNextVanillaRecipeClick();
		RecipeBookClickCapture.onRecipeButtonClicked(
			recipeId,
			collection,
			null,
			click.button(),
			shiftDown,
			ctrlDown,
			altDown,
			true
		);
		cir.setReturnValue(true);
	}

	@Inject(
		method = "mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z",
		at = @At("RETURN")
	)
	private void reachcrafting$onOverlayRecipeClicked(MouseButtonEvent click, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
		// 26.4 has no lastRecipeClicked: the HEAD hook notes the button under
		// the click. The overlay only takes left clicks (as 26.3 did), so the
		// old right-click branch had nothing to do.
		RecipeDisplayId recipeId = reachcrafting$pressedRecipe;
		RecipeCollection collection = reachcrafting$pressedCollection;
		reachcrafting$pressedRecipe = null;
		reachcrafting$pressedCollection = null;
		if (!ReachCraftingConfig.get().enabled() || recipeId == null || collection == null) {
			return;
		}
		if (!cir.getReturnValueZ() || click.button() != InputConstants.MOUSE_BUTTON_LEFT) {
			return;
		}

		boolean ctrlDown = (click.modifiers() & InputConstants.MOD_CONTROL) != 0;
		boolean shiftDown = (click.modifiers() & InputConstants.MOD_SHIFT) != 0;
		boolean altDown = (click.modifiers() & InputConstants.MOD_ALT) != 0;
		com.reachcrafting.ReachCraftingMod.diag(
			"[overlay_click] return recipe={} ctrl={} shift={} alt={} vanillaAccepted={}",
			recipeId,
			ctrlDown,
			shiftDown,
			altDown,
			cir.getReturnValueZ()
		);
		if (ctrlDown
			|| com.reachcrafting.client.ContainerUtils.isExistingOutputRetrievalEnabled()
			|| (shiftDown && RecipeBookClickCapture.isBulkModeEnabled())
			|| (altDown && ReachCraftingConfig.get().altAsRequestKey())) {
			return;
		}

		RecipeBookClickCapture.onVanillaRecipeButtonClicked(
			recipeId,
			collection,
			null,
			true,
			altDown
		);
	}

	@Inject(method = "extractWidgetRenderState", at = @At("TAIL"))
	private void reachcrafting$onRender(net.minecraft.client.gui.GuiGraphicsExtractor guiGraphics, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
		if (!ReachCraftingConfig.get().enabled()) return;
		OverlayRecipeComponent overlay = (OverlayRecipeComponent) (Object) this;
		RecipeCollection collection = RecipeBookCompat.openOverlayCollection(overlay);
		if (collection == null) return;

		java.util.List<Object> buttons = ((OverlayRecipeComponentAccessor) overlay).getRecipeButtons();
		for (Object buttonObj : buttons) {
			if (buttonObj instanceof net.minecraft.client.gui.components.AbstractWidget widget) {
				if (widget.isVisible()) {
					net.minecraft.world.item.crafting.display.RecipeDisplayId recipeId = ((OverlayRecipeButtonAccessor) widget).getRecipe();
					com.reachcrafting.client.RecipeButtonQueuedCountIndicator.renderOverlayButton(
						guiGraphics,
						widget.getX(),
						widget.getY(),
						widget.getWidth(),
						recipeId,
						collection
					);
				}
			}
		}
	}

	private RecipeDisplayId reachcrafting$findHoveredRecipeId(OverlayRecipeComponent overlay, double mouseX, double mouseY) {
		for (Object buttonObj : ((OverlayRecipeComponentAccessor) overlay).getRecipeButtons()) {
			if (buttonObj instanceof AbstractWidget widget && widget.isVisible() && widget.isMouseOver(mouseX, mouseY)) {
				return ((OverlayRecipeButtonAccessor) widget).getRecipe();
			}
		}
		return null;
	}
}
