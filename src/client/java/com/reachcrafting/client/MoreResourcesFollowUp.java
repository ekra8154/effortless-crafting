package com.reachcrafting.client;

import com.reachcrafting.ReachCraftingMod;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;

/**
 * A chain offered fewer copies than requested ("Not enough String for 25
 * Dispenser. Bulk chain crafting 3 instead."), and while it ran, the chests
 * it opened turned out to hold more (a hopper had been filling one): the
 * cache only knows what a container held the last time it was opened. Once
 * the run finishes, this plans the rest of the request again against the
 * refreshed counts and, when more is now craftable, offers it: "More
 * resources found. Craft 22 more Dispenser? (25 of 25)".
 *
 * <p>Asked after the run, not during it: mid-run the batch is already pulled
 * and laid out step by step, and growing that plan in place is fragile. A
 * second chain through the normal start path ends the same way. Only what
 * the run's own container visits revealed can show up here; a fed chest the
 * run never opened stays unknown.</p>
 */
final class MoreResourcesFollowUp {
	/** A run must finish within this long of its offer to count. */
	private static final long ARM_TIMEOUT_TICKS = 20L * 60 * 5;
	/** Ticks to wait after the run so moved and ejected items settle first. */
	private static final int SETTLE_TICKS = 5;

	private record Armed(
		RecipeVariantResolver.Selection selection,
		boolean allowNearby,
		boolean bulk,
		int requestedCopies,
		int craftedBefore,
		long armedTick
	) {
	}

	private record Finished(Armed armed, int craftedCopies) {
	}

	private record PendingStart(Armed armed, ChainCraftPlan plan, int copies) {
	}

	private static Armed armed;
	private static Finished finished;
	private static int settleTicks;
	/** Ticks without a crafting screen while a finished run waits to be evaluated. */
	private static int screenGoneTicks;
	/**
	 * How long the table may be gone before the offer is dropped. A bulk
	 * chain's last iteration closes and reopens it, which looked like the
	 * player leaving and dropped every offer.
	 */
	private static final int SCREEN_GRACE_TICKS = 200;
	/** Screen class last logged while a finished run waits (diagnostics). */
	private static String lastScreenName = "";
	private static PendingStart pendingStart;
	private static long ticks;

	private MoreResourcesFollowUp() {
	}

	static void init() {
		ClientTickEvents.END_CLIENT_TICK.register(MoreResourcesFollowUp::tick);
	}

	/**
	 * A partial chain offer is about to start (or be prompted). Nothing
	 * happens unless that run then finishes; a declined prompt or a new
	 * request simply replaces or outlives it.
	 */
	static void arm(RecipeVariantResolver.Selection selection, boolean allowNearby, boolean bulk, int requestedCopies, int plannedCopies) {
		if (selection == null || requestedCopies <= plannedCopies) {
			return;
		}
		armed = new Armed(selection, allowNearby, bulk, requestedCopies, 0, ticks);
		finished = null;
		ReachCraftingMod.diag("[more_found] armed item={} requested={} planned={} bulk={} nearby={}",
			ContainerUtils.formatStack(selection.displayStack()), requestedCopies, plannedCopies, bulk, allowNearby);
	}

	/** A new request from the player: whatever was armed belongs to the old one. */
	static void disarm(String reason) {
		if (armed != null || finished != null) {
			ReachCraftingMod.diag("[more_found] disarmed reason={}", reason);
		}
		armed = null;
		finished = null;
	}

	/** A plain (non-bulk) chain run finished all its steps. */
	static void onChainRunComplete(ChainCraftPlan plan) {
		Armed current = armed;
		if (current == null || current.bulk() || plan == null || !sameOutput(current, plan)) {
			return;
		}
		noteFinished(current, plan.finalRecipeCopies());
	}

	/** A bulk chain session stopped. */
	static void onBulkChainStop(boolean aborted, RecipeVariantResolver.Selection selection, int completedCopies) {
		Armed current = armed;
		if (current == null || !current.bulk() || selection == null
			|| !current.selection().recipeId().equals(selection.recipeId())) {
			return;
		}
		if (aborted) {
			disarm("bulk_aborted");
			return;
		}
		noteFinished(current, completedCopies);
	}

	private static void noteFinished(Armed current, int craftedCopies) {
		armed = null;
		if (ticks - current.armedTick() > ARM_TIMEOUT_TICKS || craftedCopies <= 0) {
			return;
		}
		finished = new Finished(current, current.craftedBefore() + craftedCopies);
		settleTicks = SETTLE_TICKS;
		screenGoneTicks = 0;
		lastScreenName = "";
		ReachCraftingMod.diag("[more_found] finished crafted={} requested={}", finished.craftedCopies(), current.requestedCopies());
	}

	private static boolean sameOutput(Armed current, ChainCraftPlan plan) {
		return net.minecraft.world.item.ItemStack.isSameItemSameComponents(
			current.selection().displayStack(), plan.finalOutput());
	}

	private static boolean isIdle() {
		return !ChainCraftController.isActive()
			&& !BulkChainCraftController.isActive()
			&& !BulkAutoCraftController.isActive()
			&& !AutoMoveController.isAutomatedInteractionRunning()
			&& !NearbyContainerDryRun.isActiveSessionRunning()
			&& !ContainerUtils.isAutoMovePending();
	}

	private static void tick(Minecraft client) {
		ticks++;
		if (client.player == null) {
			armed = null;
			finished = null;
			pendingStart = null;
			return;
		}
		boolean craftingScreen = client.gui.screen() instanceof CraftingScreen || client.gui.screen() instanceof InventoryScreen;
		if (pendingStart != null && craftingScreen && isIdle()) {
			PendingStart start = pendingStart;
			pendingStart = null;
			startFollowUp(start);
			return;
		}
		if (finished == null) {
			return;
		}
		String screenName = client.gui.screen() == null ? "null" : client.gui.screen().getClass().getSimpleName();
		if (!screenName.equals(lastScreenName)) {
			ReachCraftingMod.diag("[more_found] waiting screen={} idle={} gone_ticks={}", screenName, isIdle(), screenGoneTicks);
			lastScreenName = screenName;
		}
		if (!craftingScreen) {
			// The table was closed (or a popup or chest is up): the offer
			// would have nowhere to run. Gone for good ends the request.
			// Only idle ticks count: the mod's own container visits and
			// leftover returns close the table on purpose and reopen it.
			if (isIdle() && ++screenGoneTicks > SCREEN_GRACE_TICKS) {
				screenGoneTicks = 0;
				disarm("screen_closed");
			}
			return;
		}
		screenGoneTicks = 0;
		if (!isIdle() || --settleTicks > 0) {
			return;
		}
		Finished done = finished;
		finished = null;
		evaluate(client, done);
	}

	private static void evaluate(Minecraft client, Finished done) {
		Armed request = done.armed();
		int remaining = request.requestedCopies() - done.craftedCopies();
		if (remaining <= 0) {
			return;
		}
		Map<String, Integer> counts = BulkChainCraftController.collectAvailableCounts(client, request.allowNearby());
		Optional<ChainCraftPlan> plan = ChainCraftPlanner.planMax(
			// Single-step plans only for bulk, as on the offer path: a plain
			// request whose remainder is now directly craftable is a normal
			// craft, not a chain.
			client, client.player, request.selection(), counts, request.allowNearby(), remaining, request.bulk());
		int more = plan.map(ChainCraftPlan::finalRecipeCopies).orElse(0);
		ReachCraftingMod.diag("[more_found] evaluate item={} requested={} crafted={} remaining={} now_craftable={}",
			ContainerUtils.formatStack(request.selection().displayStack()), request.requestedCopies(), done.craftedCopies(), remaining, more);
		if (more <= 0) {
			return;
		}
		Armed next = new Armed(request.selection(), request.allowNearby(), request.bulk(), request.requestedCopies(), done.craftedCopies(), ticks);
		PendingStart start = new PendingStart(next, plan.get(), more);
		int perCraft = Math.max(request.selection().displayStack().getCount(), 1);
		String itemName = request.selection().displayStack().getHoverName().getString();
		int moreItems = more * perCraft;
		int totalItems = (done.craftedCopies() + more) * perCraft;
		int requestedItems = request.requestedCopies() * perCraft;
		if (ReachCraftingConfig.get().chainCraftingMode() == ReachCraftingConfig.ChainCraftingMode.ALWAYS) {
			ReachCraftingModClient.sendChainCraftChat(Component.translatable(
				"message.reachcrafting.chain_crafting.more_found_always", moreItems, itemName, totalItems, requestedItems).getString());
			pendingStart = start;
			return;
		}
		ChainCraftPopupController.showConfirm(
			Component.translatable("popup.reachcrafting.chain_crafting.more_found_title"),
			Component.translatable("popup.reachcrafting.chain_crafting.more_found_message", moreItems, itemName, totalItems, requestedItems),
			() -> pendingStart = start,
			() -> ReachCraftingMod.diag("[more_found] declined item={}", itemName)
		);
	}

	private static void startFollowUp(PendingStart start) {
		Armed next = start.armed();
		ReachCraftingMod.diag("[more_found] start item={} copies={} bulk={}",
			ContainerUtils.formatStack(next.selection().displayStack()), start.copies(), next.bulk());
		// Armed again: this run can come up short and find more in turn.
		armed = next;
		if (next.bulk()) {
			BulkChainCraftController.start(next.selection(), next.allowNearby(), start.copies());
		} else {
			ChainCraftController.start(start.plan());
		}
	}
}
