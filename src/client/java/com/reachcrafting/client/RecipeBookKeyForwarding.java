package com.reachcrafting.client;

import net.minecraft.client.input.KeyEvent;

/** Implemented on RecipeBookComponent by RecipeBookComponentMixin (outside the mixin package, which may hold only mixins). */
public interface RecipeBookKeyForwarding {
	Boolean reachcrafting$keyPressedFromScreen(KeyEvent event);
}
