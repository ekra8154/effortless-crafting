package com.reachcrafting.client.mixin;

import com.reachcrafting.client.StandInRecipes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.stats.RecipeBook;
import net.minecraft.world.item.crafting.RecipeHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Stand-in Recipes on this lineage: every recipe is on the client already and
 * the book's collections keep only those it contains, so a stand-in is a
 * locked recipe the client player's book is told it contains. Targets
 * RecipeBook because contains lives on the superclass here (see
 * ClientRecipeBookAccessor); StandInRecipes.bookContains checks it is the
 * client player's book, not the integrated server's.
 */
@Mixin(RecipeBook.class)
public abstract class ClientRecipeBookMixin {
	@Inject(method = "contains(Lnet/minecraft/world/item/crafting/RecipeHolder;)Z", at = @At("HEAD"), cancellable = true)
	private void reachcrafting$standInHolder(RecipeHolder<?> recipe, CallbackInfoReturnable<Boolean> cir) {
		if (recipe != null && StandInRecipes.bookContains((RecipeBook) (Object) this, recipe.id())) {
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "contains(Lnet/minecraft/resources/ResourceLocation;)Z", at = @At("HEAD"), cancellable = true)
	private void reachcrafting$standInId(ResourceLocation id, CallbackInfoReturnable<Boolean> cir) {
		if (StandInRecipes.bookContains((RecipeBook) (Object) this, id)) {
			cir.setReturnValue(true);
		}
	}
}
