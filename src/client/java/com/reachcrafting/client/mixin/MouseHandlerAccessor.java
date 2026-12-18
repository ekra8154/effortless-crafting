package com.reachcrafting.client.mixin;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Raw window-space cursor position. 26.4 dropped the public xpos()/ypos()
 * getters; screen snapshots read it to warp the cursor back later, and the
 * harness writes it to park the cursor over a widget for screenshots.
 */
@Mixin(MouseHandler.class)
public interface MouseHandlerAccessor {
    @Accessor("xpos")
    double reachcrafting$getXpos();

    @Accessor("ypos")
    double reachcrafting$getYpos();

    @Accessor("xpos")
    void reachcrafting$setXpos(double xpos);

    @Accessor("ypos")
    void reachcrafting$setYpos(double ypos);
}
