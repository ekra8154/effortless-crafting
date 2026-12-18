package com.reachcrafting.client.mixin;

import net.minecraft.client.gui.screens.recipebook.RecipeButton;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RecipeButton.class)
public interface RecipeButtonAccessor {
	/** 26.4's overlay takes its collection from the opening button; lent briefly to open a synthetic one. */
	@Accessor("collection")
	void reachcrafting$setCollection(RecipeCollection collection);
}
