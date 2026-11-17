package com.reachcrafting.client.mixin;
import com.reachcrafting.client.ReachCraftingConfig;
import com.reachcrafting.client.InventoryGridRestoreTracker;
import com.reachcrafting.client.NearbyContainerCache;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {
	@Inject(
		method = "useItemOn(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;",
		at = @At("HEAD")
	)
	private void reachcrafting$trackPotentialContainerOpen(
		LocalPlayer player,
		InteractionHand hand,
		BlockHitResult hitResult,
		CallbackInfoReturnable<InteractionResult> cir
	) {
		if (!ReachCraftingConfig.get().enabled()) return;
		if (player == null || player.level() == null || hitResult == null) {
			return;
		}
		NearbyContainerCache.notePotentialContainerInteraction(player.level(), hitResult.getBlockPos());
	}

	// Single choke point for every ServerboundPlaceRecipePacket the mod (or
	// vanilla recipe book) sends. Dedicated servers ration this packet and
	// silently drop the excess; PlaceRecipeBudget defers over-budget sends
	// and flushes them as the budget refills.
	@Inject(
		method = "handlePlaceRecipe(ILnet/minecraft/world/item/crafting/display/RecipeDisplayId;Z)V",
		at = @At("HEAD"),
		cancellable = true
	)
	private void reachcrafting$budgetPlaceRecipe(
		int containerId,
		net.minecraft.world.item.crafting.display.RecipeDisplayId recipeId,
		boolean useMaxItems,
		CallbackInfo ci
	) {
		// A stand-in for a recipe the player has not unlocked: the server
		// ignores a place for it, so it is placed by clicks instead (or sent
		// as the real recipe once that is known). Checked before the enabled
		// gate: a stand-in id must never reach the server.
		if (com.reachcrafting.client.StandInRecipes.isStandIn(recipeId)) {
			ci.cancel();
			com.reachcrafting.client.StandInRecipes.place(Minecraft.getInstance(), containerId, recipeId, useMaxItems);
			return;
		}
		if (!ReachCraftingConfig.get().enabled()) return;
		if (!com.reachcrafting.client.PlaceRecipeBudget.permitOrDefer(Minecraft.getInstance(), containerId, recipeId, useMaxItems)) {
			ci.cancel();
		}
	}

	@Inject(method = "handleContainerInput", at = @At("HEAD"))
	private void reachcrafting$onHandleInventoryMouseClick(int containerId, int slotId, int button, ContainerInput clickType, net.minecraft.world.entity.player.Player player, CallbackInfo ci) {
		if (!ReachCraftingConfig.get().enabled()) return;
		Minecraft client = Minecraft.getInstance();
		if (client.player == null || client.player.containerMenu == null) return;
		
		AbstractContainerMenu menu = client.player.containerMenu;
		if (menu.containerId != containerId) return;
		com.reachcrafting.client.StandInRecipes.onContainerInput(slotId);

		// DIAGNOSTIC: Log every click on the result slot (slot 0) — crafting only triggers here
		if (slotId == 0 && com.reachcrafting.client.BulkAutoCraftController.isActive()) {
			com.reachcrafting.ReachCraftingMod.diag(
				"[RESULT_SLOT_CLICK] slot=0 button={} clickType={} caller={}",
				button, clickType,
				new Throwable().getStackTrace()[2].getMethodName()
			);
		}
		
		// Update the inventory snapshot high-water mark after every click to capture movements
		// BUT only if we aren't in an automated session, otherwise we'll "capture" the withdrawn items as initial state!
		if (!com.reachcrafting.client.ContainerUtils.isAutomatedInteractionRunning()) {
			com.reachcrafting.client.PulledResourcesTracker.updateSnapshot(client.player);

			if (clickType == ContainerInput.PICKUP) {
				if (menu.getCarried().isEmpty()) {
					InventoryGridRestoreTracker.recordPotentialSource(slotId, clickType, menu);
				} else {
					InventoryGridRestoreTracker.recordPotentialDestination(slotId, button, clickType, menu);
				}
			} else if (clickType == ContainerInput.QUICK_CRAFT) {
				InventoryGridRestoreTracker.recordPotentialDestination(slotId, button, clickType, menu);
			}
		}
	}
}
