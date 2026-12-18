package com.reachcrafting.client.mixin;

import com.reachcrafting.client.ContainerUtils;
import com.reachcrafting.client.RecipeBookKeyForwarding;
import net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 26.3's recipe book screen handed every key to the component before anything
 * else; 26.4 only routes keys to the focused element. Type-to-search, the
 * craftability toggle, arrow paging and Alt all need every key, so the screen
 * hands them over here, as it used to.
 */
@Mixin(AbstractRecipeBookScreen.class)
public abstract class AbstractRecipeBookScreenMixin {
	@Shadow
	@Final
	private RecipeBookComponent<?> recipeBookComponent;

	@Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
	private void reachcrafting$forwardKeyToRecipeBook(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
		Boolean result = ((RecipeBookKeyForwarding) this.recipeBookComponent).reachcrafting$keyPressedFromScreen(event);
		if (result == null) {
			return;
		}
		if (!result) {
			// Digits while searching: 26.3 fell through to the hotbar swap,
			// but 26.4's container screen stops at a focused text box.
			if (ContainerUtils.isAutoCraftTogglePending()) {
				ContainerUtils.cancelAutoCraftToggle();
			}
			((AbstractContainerScreenAccessor) this).reachcrafting$invokeCheckHotbarKeyPressed(event);
		}
		cir.setReturnValue(true);
	}
}
