package com.reachcrafting.client.mixin;

import net.minecraft.client.gui.components.inventory.SlotWidget;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(AbstractContainerScreen.class)
public interface AbstractContainerScreenAccessor {
    /** 26.4 slots are widgets; the hovered one is looked up from the mouse each call. */
    @Invoker("getHoveredSlot")
    SlotWidget reachcrafting$getHoveredSlotWidget();

    @Invoker("checkHotbarKeyPressed")
    boolean reachcrafting$invokeCheckHotbarKeyPressed(net.minecraft.client.input.KeyEvent event);
}
