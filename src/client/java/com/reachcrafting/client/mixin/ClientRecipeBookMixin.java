package com.reachcrafting.client.mixin;

import com.reachcrafting.client.StandInRecipes;
import net.minecraft.client.ClientRecipeBook;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientRecipeBook.class)
public abstract class ClientRecipeBookMixin {
	// Every book change (server unlock or removal, our own refresh) rebuilds
	// the collections from the known map: stand-ins go in just before.
	@Inject(method = "rebuildCollections", at = @At("HEAD"))
	private void reachcrafting$syncStandIns(CallbackInfo ci) {
		StandInRecipes.beforeRebuild((ClientRecipeBook) (Object) this);
	}
}
