package com.reachcrafting.client.mixin;

import com.reachcrafting.client.ReachCraftingConfig;
import com.reachcrafting.client.RecipeBookCompat;
import com.reachcrafting.client.RecipeButtonNearbyIndicator;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeButton;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RecipeButton.class)
public abstract class RecipeButtonMixin {
	@Inject(method = "extractContents", at = @At("TAIL"))
	private void reachcrafting$renderNearbyIndicator(GuiGraphicsExtractor guiGraphics, CallbackInfo ci) {
		if (!ReachCraftingConfig.get().enabled()) return;
		RecipeButton button = (RecipeButton) (Object) this;
		RecipeButtonNearbyIndicator.renderButton(guiGraphics, button);
		if (ReachCraftingConfig.get().labelStandInRecipes()
				&& com.reachcrafting.client.StandInRecipes.isStandIn(button.getCurrentRecipe())) {
			RecipeButtonNearbyIndicator.renderStandInMark(guiGraphics, button.getX() + button.getWidth() - 7, button.getY() + 3);
		}
	}

	/** Resting on the craftability dots, a tooltip saying what they mean replaces the item tooltip. */
	@Inject(method = "extractTooltipForNextRenderPass", at = @At("HEAD"), cancellable = true)
	private void reachcrafting$indicatorHoverLabel(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		RecipeButton button = (RecipeButton) (Object) this;
		// Only the hovered button may ask: the hover delay tracks one button
		// and any other button's miss would restart it.
		if (!button.isHovered() || reachcrafting$overlayOpen()) {
			return;
		}
		Component text = RecipeButtonNearbyIndicator.hoverTextAfterDelay(button, graphics.mouseX(), graphics.mouseY());
		if (text == null) {
			return;
		}
		graphics.setTooltipForNextFrame(Minecraft.getInstance().font, text, graphics.mouseX(), graphics.mouseY());
		ci.cancel();
	}

	private static boolean reachcrafting$overlayOpen() {
		return Minecraft.getInstance().gui.screen() instanceof AbstractRecipeBookScreen<?> screen
			&& RecipeBookCompat.openOverlayCollection(
				RecipeBookCompat.overlay(((AbstractRecipeBookScreenAccessor) screen).getRecipeBookComponent())) != null;
	}

	@ModifyArg(
		method = "createTooltip",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/gui/components/Tooltip;createForItem(Ljava/util/List;Lnet/minecraft/network/chat/Component;Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/client/gui/components/Tooltip;"
		),
		index = 0
	)
	private List<Component> reachcrafting$labelStandInTooltip(List<Component> lines) {
		if (!ReachCraftingConfig.get().enabled() || !ReachCraftingConfig.get().labelStandInRecipes()) return lines;
		RecipeButton button = (RecipeButton) (Object) this;
		if (!com.reachcrafting.client.StandInRecipes.isStandIn(button.getCurrentRecipe())) return lines;
		List<Component> labelled = new ArrayList<>(lines);
		labelled.add(Component.translatable("text.reachcrafting.stand_in_recipe")
			.withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE));
		return labelled;
	}
}
