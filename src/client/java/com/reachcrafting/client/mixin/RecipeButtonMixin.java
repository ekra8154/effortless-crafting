package com.reachcrafting.client.mixin;

import com.reachcrafting.client.ReachCraftingConfig;
import com.reachcrafting.client.RecipeButtonNearbyIndicator;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.recipebook.RecipeButton;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RecipeButton.class)
public abstract class RecipeButtonMixin {
	@Inject(method = "extractWidgetRenderState", at = @At("TAIL"))
	private void reachcrafting$renderNearbyIndicator(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		if (!ReachCraftingConfig.get().enabled()) return;
		RecipeButton button = (RecipeButton) (Object) this;
		RecipeButtonNearbyIndicator.renderButton(guiGraphics, button);
		if (ReachCraftingConfig.get().labelStandInRecipes()
				&& com.reachcrafting.client.StandInRecipes.isStandIn(button.getCurrentRecipe())) {
			RecipeButtonNearbyIndicator.renderStandInMark(guiGraphics, button.getX() + button.getWidth() - 7, button.getY() + 3);
		}
	}

	@Inject(method = "getTooltipText", at = @At("RETURN"))
	private void reachcrafting$labelStandInTooltip(net.minecraft.world.item.ItemStack displayStack,
			org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<java.util.List<net.minecraft.network.chat.Component>> cir) {
		if (!ReachCraftingConfig.get().enabled() || !ReachCraftingConfig.get().labelStandInRecipes()) return;
		RecipeButton button = (RecipeButton) (Object) this;
		if (com.reachcrafting.client.StandInRecipes.isStandIn(button.getCurrentRecipe())) {
			cir.getReturnValue().add(net.minecraft.network.chat.Component.translatable("text.reachcrafting.stand_in_recipe")
				.withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE));
		}
	}
}
