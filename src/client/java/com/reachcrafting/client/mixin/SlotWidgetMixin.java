package com.reachcrafting.client.mixin;

import com.reachcrafting.client.ReachCraftingConfig;
import com.reachcrafting.client.RecipeBookCompat;
import com.reachcrafting.client.RecipeButtonNearbyIndicator;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.inventory.SlotWidget;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * What AbstractContainerScreenMixin drew per slot in extractSlot until 26.3.
 * 26.4 draws each slot as a SlotWidget in screen coordinates; the helpers
 * still draw in the container's own coordinates, so the pose is shifted to
 * the container's corner around them.
 */
@Mixin(SlotWidget.class)
public abstract class SlotWidgetMixin {
	@Shadow
	@Final
	private Slot slot;

	private void reachcrafting$pushContainerOrigin(GuiGraphicsExtractor graphics) {
		AbstractWidget widget = (AbstractWidget) (Object) this;
		graphics.pose().pushMatrix();
		graphics.pose().translate(widget.getX() + 1 - this.slot.x, widget.getY() + 1 - this.slot.y);
	}

	@Inject(method = "extractWidgetRenderState", at = @At("HEAD"), cancellable = true)
	private void reachcrafting$beforeSlot(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		AbstractContainerScreen<?> screen = RecipeBookCompat.slotsOwner();
		if (screen == null || !this.slot.isActive() || !ReachCraftingConfig.get().enabled()) {
			return;
		}
		boolean craftingScreen = screen instanceof CraftingScreen || screen instanceof InventoryScreen;
		boolean cancel = false;
		reachcrafting$pushContainerOrigin(graphics);
		try {
			if (this.slot instanceof ResultSlot && craftingScreen) {
				if (com.reachcrafting.client.ContainerUtils.isExistingOutputRetrievalEnabled()) {
					RecipeButtonNearbyIndicator.renderRetrievalX(graphics, this.slot.x + 8, this.slot.y + 8);
				} else if (com.reachcrafting.client.ContainerUtils.isAutoCraftEnabled()) {
					if (com.reachcrafting.client.ContainerUtils.isBulkAutoCraftModeEnabled()) {
						RecipeButtonNearbyIndicator.renderOrangeArrowOutline(graphics, this.slot.x + 6, this.slot.y + 6);
					}
					RecipeButtonNearbyIndicator.renderGrayArrow(graphics, this.slot.x + 6, this.slot.y + 6);
				}
			}
			// After the arrow on purpose, so it still draws under the
			// preview's result ghost.
			if (com.reachcrafting.client.GridPreviewRenderer.renderInPlaceOfSlot(graphics, screen, this.slot)) {
				// The cancel skips the TAIL output counter too; keep it.
				com.reachcrafting.client.RecipeOutputCounter.render(graphics, screen, this.slot);
				cancel = true;
			}
		} finally {
			graphics.pose().popMatrix();
		}
		if (cancel) {
			ci.cancel();
		}
	}

	@Inject(method = "extractWidgetRenderState", at = @At("TAIL"))
	private void reachcrafting$afterSlot(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		AbstractContainerScreen<?> screen = RecipeBookCompat.slotsOwner();
		if (screen == null || !this.slot.isActive() || !ReachCraftingConfig.get().enabled()) {
			return;
		}
		reachcrafting$pushContainerOrigin(graphics);
		try {
			com.reachcrafting.client.RecipeOutputCounter.render(graphics, screen, this.slot);
		} finally {
			graphics.pose().popMatrix();
		}
	}
}
