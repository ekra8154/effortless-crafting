package com.reachcrafting.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.reachcrafting.ReachCraftingMod;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Dev-only, file-driven repro harness for the server packet-limit investigation.
 *
 * Poll loop reads one command per line from {@code <gamedir>/repro-cmd.txt},
 * then truncates the file. Commands:
 *   open                          - open the nearest crafting table
 *   bulk <item_id> [ctrl]         - open table if needed, then shift-click
 *                                   (craft-max) the recipe producing item_id;
 *                                   "ctrl" also enables nearby containers
 *   retrieve <item_id> [count=N]  - open table, switch retrieval mode on, then
 *                                   shift-click the recipe (retrieve all) or,
 *                                   with count, queue N and release the way a
 *                                   Ctrl+scroll accumulation would
 *   craft <item_id> [ctrl] [shift] [count=N]
 *                                 - a plain auto-craft click (Alt semantics, no
 *                                   bulk latch): Ctrl allows nearby containers,
 *                                   shift = craft-all, count queues N; goes
 *                                   through the retrieve-first step per the
 *                                   existingOutputHandling setting
 *   indicator <item_id>           - log the recipe-book indicator state for the
 *                                   recipe producing item_id (needs the table)
 *   set retrieval <craft_only|ask|craft|only>
 *                                 - existingOutputHandling in memory only
 *   set autoconfirm yes|no        - answer for auto-handled popups (default yes)
 *   set revolving <specific|prefer|always>
 *                                 - revolvingCraftHandling in memory only
 *   set variantswitch on|off      - outputVariantSwitching in memory only
 *   set nearby always|ctrl|off    - nearby container usage mode in memory only
 *   waitidle                      - log "[repro_harness] idle" once nothing is running
 * Every consumed command is echoed to repro-cmd.ack, so the driver can
 * wait for consumption instead of sleeping.
 *   set eject on|off              - flip ejectItemsWhenFull in memory only
 *   set budget <n>                - clickBudgetPerWindow in memory only
 *   warmcache                     - scan uncached containers (logs "warmup finish")
 *   abort                         - what Esc does: abort all sessions, close screen
 *   server <name>                 - "/server <name>": switch backend behind a proxy
 *   cachedump                     - log every cached container (cache_entry lines)
 * Progress is logged with the [repro_harness] tag so external scripts can
 * follow the run in logs/latest.log.
 */
public final class ReproHarness {
	private enum PendingKind { CRAFT, RETRIEVE, CRAFT_PLAIN, INDICATOR, BOOK }
	private static boolean pendingShift;
	/** retrieve only: click the item's entry on the retrieval-mode variant menu (overlay) instead of the page button. */
	private static boolean pendingOverlay;
	// A scripted craft has always behaved as though Alt were held, so the
	// remainder of a retrieve-then-craft was collected rather than left
	// staged in the grid. "noalt" drives the plain path a player gets
	// without auto craft.
	private static boolean pendingNoAlt;
	/** "hold": queue the craft and leave it pending (no release), for looking at the queue preview. */
	private static boolean pendingHold;
	// Retrieve by clicking the item's retrieval-only entry in the normal book.
	private static boolean pendingBook;
	// Existing Output Handling as it was before a bulk/chain run forced
	// Craft Only, so the run can hand it back. The setter itself does not
	// persist, but auto craft toggles during the run call save(), which
	// writes the forced value to disk and leaves the worktree on Craft
	// Only for whatever is launched next.
	private static ReachCraftingConfig.ExistingOutputHandling handlingBeforeRun;
	private static boolean autoConfirmYes = true;

	private static Path cmdFile;
	/**
	 * Written with the command text the moment a command is consumed, so the
	 * driver can wait for that instead of sleeping a fixed 1.5 s per command.
	 */
	private static Path ackFile;
	/** `waitidle`: log "[repro_harness] idle" once the mod has been quiet for IDLE_QUIET_TICKS. */
	private static boolean idleWatch;
	private static int idleQuietTicks;
	private static final int IDLE_QUIET_TICKS = 10;
	private static int pollCounter;
	private static String pendingBulkItem;
	private static PendingKind pendingKind = PendingKind.CRAFT;
	private static int pendingRetrieveCount = -1;
	/** `craft ... bulk`: the sticky bulk latch is on, as when the player latched Alt before queueing. */
	private static boolean pendingBulkCraft;
	private static boolean pendingCtrl;
	private static boolean pendingBulkLatch = true;
	private static int pendingTimeoutTicks;
	private static int autoConfirmTicks;
	// While a scripted run is in flight, suppress the window-focus guard so a
	// backgrounded dev client (the normal case for automated tests) does not
	// abort bulk-chain automation. Dev-only; armed per command, self-expiring.
	private static int focusBypassTicks;

	/** Dev-only: true while the harness is driving a run, so focus guards
	 * (which abort automation when the window is backgrounded) should be
	 * skipped. Always false outside a development environment. */
	public static boolean suppressFocusGuard() {
		return focusBypassTicks > 0;
	}

	// Suite-only client QoL. -Dreachcrafting.repro.quiet=true (set by the automated
	// launch scripts via -PecReproQuiet, NOT by a plain `gradlew runClient` or
	// `runClientRepro`) makes the from-source client non-intrusive: no focus steal /
	// taskbar flash on launch, and a free cursor so the dev PC stays usable. F6
	// toggles that free cursor live, but ONLY in such a suite launch: a normal dev
	// launch (or another mod's dev client loading this jar) never reacts to F6, and
	// a release never does, even if someone sets the property by hand.
	private static final boolean QUIET_LAUNCH =
		FabricLoader.getInstance().isDevelopmentEnvironment()
			&& "true".equalsIgnoreCase(System.getProperty("reachcrafting.repro.quiet", ""));
	private static boolean freeMouse = QUIET_LAUNCH;
	private static boolean freeMouseKeyWasDown;

	/** Launched by the automated scripts (the quiet flag), not by hand. */
	public static boolean isQuietLaunch() {
		return QUIET_LAUNCH;
	}

	/** Launch-time: suppress GLFW focus-on-show so the client does not steal
	 * foreground / flash the taskbar. Read by WindowMixin at window creation. */
	public static boolean suppressWindowFocus() {
		return QUIET_LAUNCH;
	}

	/** Runtime: keep the cursor ungrabbed so the developer's mouse stays usable.
	 * Read by MouseHandlerMixin; toggled live with F6. */
	public static boolean freeMouseActive() {
		return freeMouse;
	}

	private ReproHarness() {
	}

	public static void init() {
		if (!FabricLoader.getInstance().isDevelopmentEnvironment()) {
			return;
		}
		// The functional suite asserts on per-craft diagnostics (post_place
		// counts, slow-path detection, harness state). Those are gated off for
		// players now, so the dev environment force-enables them rather than
		// making all ten version worktrees carry a config override.
		ReachCraftingMod.setDiagnosticLoggingGate(() -> true);
		cmdFile = FabricLoader.getInstance().getGameDir().resolve("repro-cmd.txt");
		ackFile = FabricLoader.getInstance().getGameDir().resolve("repro-cmd.ack");
		ReachCraftingMod.diag("[repro_harness] armed cmd_file={} quiet_launch={} free_mouse={} (F6 toggles only when quiet)",
			cmdFile, QUIET_LAUNCH, freeMouse);
		ClientTickEvents.END_CLIENT_TICK.register(ReproHarness::tick);
	}

	/** F6 toggles free-mouse mode live (release the cursor for the desktop, or
	 * grab it back to play as ReproBot) — no relaunch needed. Edge-triggered. */
	private static void pollFreeMouseToggle(Minecraft client) {
		if (!QUIET_LAUNCH) {
			return; // suite launches only, see QUIET_LAUNCH
		}
		boolean down = com.mojang.blaze3d.platform.InputConstants.isKeyDown(InputConstants.KEY_F6);
		if (down && !freeMouseKeyWasDown) {
			freeMouse = !freeMouse;
			if (freeMouse) {
				client.mouseHandler.releaseMouse();
			} else {
				client.mouseHandler.grabMouse();
			}
			ReachCraftingMod.diag("[repro_harness] free-mouse {} (F6)", freeMouse ? "ON" : "OFF");
		}
		freeMouseKeyWasDown = down;
	}

	private static void tick(Minecraft client) {
		pollFreeMouseToggle(client);
		if (client.player == null || client.level == null) {
			return;
		}
		if (focusBypassTicks > 0) {
			focusBypassTicks--;
		}
		drivePending(client);
		pollIdle(client);
		if (++pollCounter < 2) {
			return;
		}
		pollCounter = 0;
		String command = readAndClearCommand();
		if (command == null || command.isBlank()) {
			return;
		}
		ReachCraftingMod.diag("[repro_harness] command={}", command);
		writeAck(command);
		String[] parts = command.trim().split("\\s+");
		switch (parts[0]) {
			case "waitidle" -> {
				idleWatch = true;
				idleQuietTicks = 0;
			}
			case "open" -> openNearestCraftingTable(client);
			case "close" -> {
				// Close the crafting screen so grid contents return to the
				// inventory where the external ledger audit can see them.
				if (client.gui.screen() != null) {
					client.player.closeContainer();
				}
				// Hand back the handling a bulk/chain run borrowed, and rewrite the
				// file so the worktree is not left on Craft Only. Every scenario
				// ends with `close`, so this is the reliable place for it.
				if (handlingBeforeRun != null) {
					ReachCraftingConfig.get().setExistingOutputHandling(handlingBeforeRun);
					ReachCraftingMod.diag("[repro_harness] restored existing_output_handling={}", handlingBeforeRun);
					handlingBeforeRun = null;
					ReachCraftingConfig.save();
				}
				ReachCraftingMod.diag("[repro_harness] closed container");
			}
			case "clearcache" -> {
				// The repro reuses the same chest positions every run with
				// different contents; setblock does not invalidate the mod's
				// nearby-container cache, so it would withdraw against stale
				// data. Clear it so the next craft rescans the real contents.
				NearbyContainerCache.clear();
				ReachCraftingMod.diag("[repro_harness] cleared nearby container cache");
			}
			case "bulk", "chain" -> {
				if (parts.length < 2) {
					ReachCraftingMod.LOGGER.warn("[repro_harness] {} requires an item id", parts[0]);
					return;
				}
				pendingBulkItem = parts[1];
				pendingKind = PendingKind.CRAFT;
				// A retrieve run leaves retrieval mode latched (it is a mode,
				// not a session); a craft run after it must not be rerouted.
				ExistingOutputRetrievalController.setEnabled(false);
				// bulk/chain are pure craft primitives; the retrieve-first
				// step is exercised through `craft` with `set retrieval`.
				if (handlingBeforeRun == null) {
					handlingBeforeRun = ReachCraftingConfig.get().existingOutputHandling();
				}
				ReachCraftingConfig.get().setExistingOutputHandling(ReachCraftingConfig.ExistingOutputHandling.CRAFT_ONLY);
				// "chain" drives the NON-bulk request path: alt held for the
				// craft, no sticky bulk latch. That combination is its own
				// execution path (bulk_mode=false) and had no coverage, which
				// is how a final step with no fast placement branch shipped.
				pendingBulkLatch = parts[0].equals("bulk");
				pendingCtrl = parts.length > 2 && parts[2].equals("ctrl");
				pendingTimeoutTicks = 100;
				// Keep automation alive while the window is backgrounded for
				// the duration of this run (dev-only focus-guard bypass).
				focusBypassTicks = 6000;
				// Always start from a fresh container session so leftover
				// screens/grids from a previous run can't contaminate the test.
				if (client.gui.screen() != null) {
					client.player.closeContainer();
				}
				openNearestCraftingTable(client);
			}
			case "retrieve", "craft", "indicator", "book" -> {
				if (parts.length < 2) {
					ReachCraftingMod.LOGGER.warn("[repro_harness] {} requires an item id", parts[0]);
					return;
				}
				pendingBulkItem = parts[1];
				pendingKind = switch (parts[0]) {
					case "retrieve" -> PendingKind.RETRIEVE;
					case "craft" -> PendingKind.CRAFT_PLAIN;
					case "book" -> PendingKind.BOOK;
					default -> PendingKind.INDICATOR;
				};
				pendingRetrieveCount = -1;
				pendingCtrl = false;
				pendingShift = false;
				pendingOverlay = false;
				pendingNoAlt = false;
				pendingHold = false;
				pendingBook = false;
				pendingBulkCraft = false;
				for (int i = 2; i < parts.length; i++) {
					if (parts[i].startsWith("count=")) {
						pendingRetrieveCount = Integer.parseInt(parts[i].substring("count=".length()));
					} else if (parts[i].equals("ctrl")) {
						pendingCtrl = true;
					} else if (parts[i].equals("shift")) {
						pendingShift = true;
					} else if (parts[i].equals("overlay")) {
						pendingOverlay = true;
					} else if (parts[i].equals("noalt")) {
						pendingNoAlt = true;
					} else if (parts[i].equals("hold")) {
						pendingHold = true;
					} else if (parts[i].equals("book")) {
						pendingBook = true;
					} else if (parts[i].equals("bulk")) {
						pendingBulkCraft = true;
					}
				}
				pendingBulkLatch = false;
				pendingTimeoutTicks = 100;
				// Keep automation alive while the window is backgrounded for
				// the duration of this run (dev-only focus-guard bypass).
				focusBypassTicks = 6000;
				// Always start from a fresh container session so leftover
				// screens/grids from a previous run can't contaminate the test.
				// A held queue keeps an open table: its grid is what the
				// preview must hide.
				if (pendingHold && client.gui.screen() instanceof CraftingScreen) {
					return;
				}
				if (client.gui.screen() != null) {
					client.player.closeContainer();
				}
				openNearestCraftingTable(client);
			}
			case "cmd" -> {
				// The /effortlesscrafting help pages, driven the way the command
				// handlers are: "cmd help bulk", "cmd tips", "cmd settings".
				String rest = parts.length > 1 ? String.join(" ", java.util.Arrays.copyOfRange(parts, 1, parts.length)) : "";
				HelpCommand.harnessRun(rest);
				ReachCraftingMod.diag("[repro_harness] cmd executed args='{}'", rest);
			}
			case "screen" -> ReachCraftingMod.diag("[repro_harness] screen={}",
				client.gui.screen() == null ? "null" : client.gui.screen().getClass().getName());
			case "server" -> {
				// Behind a proxy (Velocity): "/server <name>" moves the player
				// to another backend without a disconnect, the way a network's
				// lobby portal does.
				if (parts.length < 2 || client.getConnection() == null) {
					ReachCraftingMod.LOGGER.warn("[repro_harness] server requires a name and a connection");
					return;
				}
				client.getConnection().sendCommand("server " + parts[1]);
				ReachCraftingMod.diag("[repro_harness] server switch requested to={}", parts[1]);
			}
			case "cachedump" -> {
				// Every container the cache holds right now, one line each,
				// then a count line the driver waits for.
				java.util.List<NearbyContainerCache.ContainerSnapshot> snapshots = NearbyContainerCache.snapshotsForStore();
				for (NearbyContainerCache.ContainerSnapshot snapshot : snapshots) {
					NearbyContainerCache.ContainerKey key = snapshot.key();
					ReachCraftingMod.diag("[repro_harness] cache_entry dim={} pos={},{},{} items={}",
						key.dimension().identifier(), key.anchorPos().getX(), key.anchorPos().getY(), key.anchorPos().getZ(),
						new java.util.TreeMap<>(snapshot.itemCounts()));
				}
				ReachCraftingMod.diag("[repro_harness] cache_dump count={}", snapshots.size());
			}
			case "cachereload" -> {
				// What leaving and rejoining the world does to the container
				// cache: save it, forget it, load it back from disk. Logs
				// "merged_from_disk" once the load lands.
				NearbyContainerCache.reloadFromStore(Minecraft.getInstance());
				ReachCraftingMod.diag("[repro_harness] container cache reload started");
			}
			case "warmcache" -> {
				// Scan every uncached container in reach so a following
				// retrieve runs against a warm cache. Logs "warmup finish"
				// when done (see CacheWarmupSession).
				NearbyContainerDryRun.startCacheWarmup("harness");
				ReachCraftingMod.diag("[repro_harness] cache warmup started");
			}
			case "previewscan" -> {
				if (parts.length < 4) {
					ReachCraftingMod.LOGGER.warn("[repro_harness] previewscan requires <item> <from> <to>");
					return;
				}
				previewScan(client, parts[1], Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
			}
			case "standins" -> {
				if (parts.length > 1 && parts[1].equals("reset")) {
					StandInRecipes.forgetServerVerdicts();
				}
				StandInRecipes.logStatus(client);
			}
			case "forgetseen" -> {
				// A fresh player's world for Discovered: no items seen yet.
				ReachCraftingConfig.get().forgetExperiencedItemIds();
				ReachCraftingMod.diag("[repro_harness] forgot experienced items");
			}
			case "set" -> {
				if (parts.length == 3 && parts[1].equals("locked")) {
					ReachCraftingConfig.LockedRecipes value = ReachCraftingConfig.LockedRecipes.valueOf(parts[2].toUpperCase(java.util.Locale.ROOT));
					ReachCraftingConfig.get().setLockedRecipes(value);
					ReachCraftingMod.diag("[repro_harness] set locked_recipes={}", value);
				} else if (parts.length == 3 && parts[1].equals("eject")) {
					boolean on = parts[2].equals("on");
					ReachCraftingConfig.get().setEjectItemsWhenFull(on);
					ReachCraftingMod.diag("[repro_harness] set eject_items_when_full={}", on);
				} else if (parts.length == 3 && parts[1].equals("promptdiff")) {
					boolean on = parts[2].equals("on");
					ReachCraftingConfig.get().setOnlyPromptWhenDifferent(on);
					ReachCraftingMod.diag("[repro_harness] set only_prompt_when_different={}", on);
				} else if (parts.length == 3 && parts[1].equals("remember")) {
					boolean on = parts[2].equals("on");
					ReachCraftingConfig.get().setRememberContainers(on);
					ReachCraftingMod.diag("[repro_harness] set remember_containers={}", on);
				} else if (parts.length == 3 && parts[1].equals("retrievalonly")) {
					ReachCraftingConfig.RetrievalOnlyRecipes value = parts[2].equals("mode")
						? ReachCraftingConfig.RetrievalOnlyRecipes.RETRIEVAL_MODE
						: ReachCraftingConfig.RetrievalOnlyRecipes.RETRIEVAL_AND_CRAFTING;
					ReachCraftingConfig.get().setRetrievalOnlyRecipes(value);
					ReachCraftingMod.diag("[repro_harness] set retrieval_only_recipes={}", value);
				} else if (parts.length == 3 && parts[1].equals("dynamic")) {
					boolean on = parts[2].equals("on");
					ReachCraftingConfig.get().setDynamicAutoCraft(on);
					ReachCraftingMod.diag("[repro_harness] set dynamic_auto_craft={}", on);
				} else if (parts.length == 3 && parts[1].equals("preview")) {
					boolean on = parts[2].equals("on");
					ReachCraftingConfig.get().setShowGridPreview(on);
					ReachCraftingMod.diag("[repro_harness] set show_grid_preview={}", on);
				} else if (parts.length == 3 && parts[1].equals("furnace")) {
					ReachCraftingConfig.FurnaceSlotAccess access = switch (parts[2]) {
						case "input" -> ReachCraftingConfig.FurnaceSlotAccess.OUTPUT_AND_INPUT;
						case "all" -> ReachCraftingConfig.FurnaceSlotAccess.ALL_SLOTS;
						default -> ReachCraftingConfig.FurnaceSlotAccess.OUTPUT_ONLY;
					};
					ReachCraftingConfig.get().setFurnaceSlotAccess(access);
					ReachCraftingMod.diag("[repro_harness] set furnace_slot_access={}", access);
				} else if (parts.length == 3 && parts[1].equals("budget")) {
					int budget = Integer.parseInt(parts[2]);
					ReachCraftingConfig.get().setClickBudgetPerWindow(budget);
					ReachCraftingMod.diag("[repro_harness] set click_budget_per_window={}", budget);
				} else if (parts.length == 3 && parts[1].equals("retrieval")) {
					ReachCraftingConfig.ExistingOutputHandling handling = switch (parts[2]) {
						case "ask" -> ReachCraftingConfig.ExistingOutputHandling.RETRIEVE_THEN_ASK;
						case "craft" -> ReachCraftingConfig.ExistingOutputHandling.RETRIEVE_THEN_CRAFT;
						case "only" -> ReachCraftingConfig.ExistingOutputHandling.RETRIEVE_ONLY;
						default -> ReachCraftingConfig.ExistingOutputHandling.CRAFT_ONLY;
					};
					ReachCraftingConfig.get().setExistingOutputHandling(handling);
					ReachCraftingMod.diag("[repro_harness] set existing_output_handling={}", handling);
				} else if (parts.length == 3 && parts[1].equals("revolving")) {
					ReachCraftingConfig.RevolvingCraftHandling handling = switch (parts[2]) {
						case "always" -> ReachCraftingConfig.RevolvingCraftHandling.ALWAYS_PREFER_BASED_ON_COUNT;
						case "prefer" -> ReachCraftingConfig.RevolvingCraftHandling.PREFER_CLICKED_TYPE_WITH_COUNT_FALLBACK;
						default -> ReachCraftingConfig.RevolvingCraftHandling.SPECIFIC_VARIANT_ONLY;
					};
					ReachCraftingConfig.get().setRevolvingCraftHandling(handling);
					ReachCraftingMod.diag("[repro_harness] set revolving_craft_handling={}", handling);
				} else if (parts.length == 3 && parts[1].equals("variantswitch")) {
					boolean on = parts[2].equals("on");
					ReachCraftingConfig.get().setOutputVariantSwitching(on);
					ReachCraftingMod.diag("[repro_harness] set output_variant_switching={}", on);
				} else if (parts.length == 3 && parts[1].equals("striplogs")) {
					boolean on = parts[2].equals("on");
					ReachCraftingConfig.get().setPreferNonStrippedLogs(on);
					ReachCraftingMod.diag("[repro_harness] set prefer_non_stripped_logs={}", on);
				} else if (parts.length == 3 && parts[1].equals("nearby")) {
					// Revolving-variant resolution on a plain craft only runs when
					// nearby chests are allowed, so scenarios that assert on it pin
					// the mode instead of inheriting a worktree's run config.
					ReachCraftingConfig.NearbyContainerUsageMode mode = switch (parts[2]) {
						case "always" -> ReachCraftingConfig.NearbyContainerUsageMode.ALWAYS;
						case "off", "disabled" -> ReachCraftingConfig.NearbyContainerUsageMode.DISABLED;
						default -> ReachCraftingConfig.NearbyContainerUsageMode.CTRL_HELD;
					};
					ReachCraftingConfig.get().setNearbyContainerUsageMode(mode);
					ReachCraftingMod.diag("[repro_harness] set nearby_container_usage={}", mode);
				} else if (parts.length == 3 && parts[1].equals("autoconfirm")) {
					autoConfirmYes = parts[2].equals("yes");
					ReachCraftingMod.diag("[repro_harness] set autoconfirm_yes={}", autoConfirmYes);
				} else {
					ReachCraftingMod.LOGGER.warn("[repro_harness] unknown set target {}", command);
				}
			}
			case "shot" -> {
				// Vanilla's F2 capture into run/screenshots/<name>.png, so the
				// rig can look at the GUI without the window in front.
				String name = (parts.length > 1 ? parts[1] : "shot") + ".png";
				net.minecraft.client.Screenshot.grab(client.gameDirectory, name, client.gameRenderer.mainRenderTarget(), 1,
					message -> ReachCraftingMod.diag("[repro_harness] shot {} {}", name, message.getString()));
			}
			case "hoverdots" -> {
				// Park the cursor on a recipe button's craftability dots so a
				// following `shot` shows their hover label. "hoverdots <n>"
				// picks the n-th visible button that has dots (default 0).
				int wanted = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
				if (!(client.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen<?> screen)) {
					ReachCraftingMod.LOGGER.warn("[repro_harness] hoverdots needs a recipe book screen");
					return;
				}
				net.minecraft.client.gui.screens.recipebook.RecipeBookPage page =
					((com.reachcrafting.client.mixin.RecipeBookComponentAccessor) ((com.reachcrafting.client.mixin.AbstractRecipeBookScreenAccessor) screen)
						.getRecipeBookComponent()).getRecipeBookPage();
				int seen = 0;
				for (net.minecraft.client.gui.screens.recipebook.RecipeButton button
					: ((com.reachcrafting.client.mixin.RecipeBookPageAccessor) page).getButtons()) {
					net.minecraft.client.gui.components.AbstractWidget widget = (net.minecraft.client.gui.components.AbstractWidget) (Object) button;
					if (!widget.isVisible()) {
						continue;
					}
					int guiX = widget.getX() + 5;
					int guiY = widget.getY() + 5;
					net.minecraft.network.chat.Component text = RecipeButtonNearbyIndicator.hoverText(button, guiX, guiY);
					if (text == null || seen++ < wanted) {
						continue;
					}
					double factor = (double) client.getWindow().getScreenWidth() / client.getWindow().getGuiScaledWidth();
					com.reachcrafting.client.mixin.MouseHandlerAccessor mouse = (com.reachcrafting.client.mixin.MouseHandlerAccessor) client.mouseHandler;
					mouse.reachcrafting$setXpos((guiX + 0.5) * factor);
					mouse.reachcrafting$setYpos((guiY + 0.5) * factor);
					ReachCraftingMod.diag("[repro_harness] hoverdots n={} text='{}'", wanted, text.getString());
					return;
				}
				ReachCraftingMod.LOGGER.warn("[repro_harness] hoverdots found no button with dots");
			}
			case "abort" -> {
				// What Esc does mid-session (AbstractContainerScreenMixin):
				// abort every session, then close whatever screen is up.
				ContainerUtils.abortAllSessions();
				if (client.gui.screen() != null) {
					client.player.closeContainer();
				}
				ReachCraftingMod.diag("[repro_harness] aborted sessions");
			}
			default -> ReachCraftingMod.LOGGER.warn("[repro_harness] unknown command {}", parts[0]);
		}
	}

	private static void drivePending(Minecraft client) {
		// Auto-accept the chain-craft CONFIRM popup for a short window after a
		// scripted bulk request, so chain repro runs need no manual click.
		if (autoConfirmTicks > 0) {
			autoConfirmTicks--;
			// Every mod popup in the window gets the scripted answer: a
			// retrieve-then-craft prompt may be followed by a chain prompt.
			if (client.gui.screen() instanceof net.minecraft.client.gui.components.PopupScreen popup
				&& ChainCraftPopupController.isChainCraftPopup(popup)) {
				ReachCraftingMod.diag("[repro_harness] auto-{} popup title={}", autoConfirmYes ? "confirming" : "declining", popup.getTitle().getString());
				if (autoConfirmYes) {
					ChainCraftPopupController.confirm(popup);
				} else {
					ChainCraftPopupController.cancel(popup);
				}
			}
		}
		if (pendingBulkItem == null) {
			return;
		}
		if (--pendingTimeoutTicks <= 0) {
			ReachCraftingMod.LOGGER.warn("[repro_harness] {} timed out waiting for crafting screen item={}",
				pendingKind == PendingKind.RETRIEVE ? "retrieve" : "bulk", pendingBulkItem);
			pendingBulkItem = null;
			return;
		}
		if (!(client.gui.screen() instanceof CraftingScreen)) {
			return;
		}
		String itemId = pendingBulkItem;
		boolean ctrl = pendingCtrl;
		boolean bulkLatch = pendingBulkLatch;
		boolean noAlt = pendingNoAlt;
		pendingBulkItem = null;
		if (pendingKind == PendingKind.BOOK) {
			// count=N: also log the queue preview for N queued on the entry.
			bookEntryForItemId(client, itemId, false, pendingRetrieveCount);
			return;
		}
		if (pendingKind == PendingKind.RETRIEVE) {
			if (pendingBook) {
				bookEntryForItemId(client, itemId, true, pendingRetrieveCount);
				return;
			}
			if (pendingOverlay) {
				retrieveFromVariantOverlay(client, itemId, pendingRetrieveCount);
			} else {
				retrieveRecipeByItemId(client, itemId, pendingRetrieveCount);
			}
			return;
		}
		if (pendingKind == PendingKind.CRAFT_PLAIN) {
			craftRecipeByItemId(client, itemId, ctrl, pendingShift, pendingRetrieveCount, noAlt);
			return;
		}
		if (pendingKind == PendingKind.INDICATOR) {
			indicatorForItemId(client, itemId);
			return;
		}
		clickRecipeByItemId(client, itemId, ctrl, bulkLatch);
	}

	/** A plain Alt-style auto-craft click, no bulk latch, honoring existingOutputHandling. */
	private static void craftRecipeByItemId(Minecraft client, String itemId, boolean ctrl, boolean shift, int count, boolean noAlt) {
		ContextMap context = SlotDisplayContext.fromLevel(client.level);
		for (RecipeCollection collection : client.player.getRecipeBook().getCollections()) {
			for (RecipeDisplayEntry entry : collection.getRecipes()) {
				ItemStack stack = RecipeVariantResolver.resolveDisplayStack(entry.display(), context);
				if (stack.isEmpty() || !itemId.equals(stack.getItem().builtInRegistryHolder().key().identifier().toString())) {
					continue;
				}
				if (!pristineDisplay(stack) && hasPristineEntryFor(client, itemId)) {
					continue; // a renamed stand-in (ViaBackwards); the plain item's own recipe exists
				}
				ExistingOutputRetrievalController.setEnabled(false);
				// Bulk: latched, so the queue counts past what is craftable now
				// and the release runs a bulk session (alt is not held then).
				boolean bulkCraft = pendingBulkCraft;
				AutoCraftController.setEnabledMode(bulkCraft
					? ReachCraftingConfig.AutoCraftMode.BULK
					: ReachCraftingConfig.AutoCraftMode.NORMAL);
				if (bulkCraft) {
					noAlt = true;
				}
				autoConfirmTicks = 400;
				ReachCraftingMod.diag(
					"[repro_harness] craft armed recipe id={} item={} ctrl={} shift={} alt={} bulk={} count={} handling={}",
					entry.id(), itemId, ctrl, shift, !noAlt, bulkCraft, count < 0 ? "1" : String.valueOf(count),
					ReachCraftingConfig.get().existingOutputHandling());
				if (pendingHold) {
					RecipeBookInputController.getInstance().harnessQueueHold(entry.id(), collection, stack, Math.max(count, 1));
				} else if (count < 0) {
					RecipeBookClickCapture.onRecipeButtonClicked(entry.id(), collection, stack, InputConstants.MOUSE_BUTTON_LEFT, shift, ctrl, !noAlt, false);
				} else {
					RecipeBookInputController.getInstance().harnessQueueAndRelease(entry.id(), collection, stack, count, ctrl, !noAlt);
				}
				return;
			}
		}
		ReachCraftingMod.LOGGER.warn("[repro_harness] no recipe collection found for {}", itemId);
	}

	private static void indicatorForItemId(Minecraft client, String itemId) {
		ContextMap context = SlotDisplayContext.fromLevel(client.level);
		for (RecipeCollection collection : client.player.getRecipeBook().getCollections()) {
			for (RecipeDisplayEntry entry : collection.getRecipes()) {
				ItemStack stack = RecipeVariantResolver.resolveDisplayStack(entry.display(), context);
				if (stack.isEmpty() || !itemId.equals(stack.getItem().builtInRegistryHolder().key().identifier().toString())) {
					continue;
				}
				if (!pristineDisplay(stack) && hasPristineEntryFor(client, itemId)) {
					continue; // a renamed stand-in (ViaBackwards); the plain item's own recipe exists
				}
				ExistingOutputRetrievalController.setEnabled(false);
				RecipeButtonNearbyIndicator.clearCaches();
				// The probe reads the cache the way a click does: settled, not
				// whatever an in-flight tick recompute last published.
				ChainCraftabilityCache.refreshNow(client);
				ReachCraftingMod.diag("[repro_harness] indicator_state item={} recipe={} {}",
					itemId, entry.id(), RecipeButtonNearbyIndicator.describe(entry.id(), collection));
				return;
			}
		}
		ReachCraftingMod.LOGGER.warn("[repro_harness] no recipe collection found for {}", itemId);
	}

	/**
	 * Replays a queue scroll over from..to: for each count, the computes one
	 * scroll step runs for a queued Alt craft (Dynamic Auto Craft weighing
	 * its ways, the queue preview, the indicator's inventory way for a chain
	 * that may use containers). Runs the range with GridPreview's and the
	 * chain planner's remembering off, then on, twice each, alternating so
	 * neither side gets all the JIT warm-up. Logs one preview_scan line per
	 * run; digest must match across runs, or remembering changed an answer.
	 */
	private static void previewScan(Minecraft client, String itemId, int from, int to) {
		if (!(client.gui.screen() instanceof CraftingScreen)) {
			ReachCraftingMod.LOGGER.warn("[repro_harness] previewscan needs an open crafting table");
			return;
		}
		ContextMap context = SlotDisplayContext.fromLevel(client.level);
		for (RecipeCollection collection : client.player.getRecipeBook().getCollections()) {
			for (RecipeDisplayEntry entry : collection.getRecipes()) {
				ItemStack stack = RecipeVariantResolver.resolveDisplayStack(entry.display(), context);
				if (stack.isEmpty() || !itemId.equals(stack.getItem().builtInRegistryHolder().key().identifier().toString())) {
					continue;
				}
				ExistingOutputRetrievalController.setEnabled(false);
				RecipeBookClickCapture.HeldRecipeAction action = new RecipeBookClickCapture.HeldRecipeAction(
					entry.id(), collection, stack, InputConstants.MOUSE_BUTTON_LEFT, false);
				for (int run = 0; run < 4; run++) {
					scanOnce(client, action, from, to, run % 2 == 1);
				}
				ReachCraftingMod.diag("[repro_harness] preview_scan done item={}", itemId);
				return;
			}
		}
		ReachCraftingMod.LOGGER.warn("[repro_harness] no recipe collection found for {}", itemId);
	}

	private static void scanOnce(Minecraft client, RecipeBookClickCapture.HeldRecipeAction action, int from, int to, boolean remembering) {
		ChainCraftPlanner.remembering = remembering;
		GridPreview.remembering = remembering;
		ChainCraftPlanner.forgetRemembered();
		GridPreview.forgetRemembered();
		int probesBefore = ChainCraftPlanner.probesRun;
		long worstNanos = 0;
		long digest = 17;
		int lastResult = -1;
		boolean lastShort = false;
		long startNanos = System.nanoTime();
		try {
			for (int count = from; count <= to; count++) {
				long stepNanos = System.nanoTime();
				boolean allowNearby = DynamicAutoCraft.allowNearby(client, action, count, false);
				GridPreview.Plan plan = GridPreview.planFor(client, action, count, allowNearby, true);
				if (plan != null && plan.chain() && allowNearby) {
					GridPreview.planFor(client, action, count, false, true);
				}
				worstNanos = Math.max(worstNanos, System.nanoTime() - stepNanos);
				lastResult = plan == null ? -1 : plan.result().getCount();
				lastShort = plan != null && plan.shortOfRequest();
				digest = digest * 31 + java.util.Objects.hash(count, allowNearby, lastResult, lastShort,
					plan == null ? null : plan.slotItemIds(), plan == null ? 0 : plan.copies(), plan != null && plan.chain());
			}
		} finally {
			ChainCraftPlanner.remembering = true;
			GridPreview.remembering = true;
		}
		int steps = to - from + 1;
		double totalMs = (System.nanoTime() - startNanos) / 1_000_000.0;
		ReachCraftingMod.diag(
			"[repro_harness] preview_scan remembering={} steps={} probes={} total_ms={} avg_ms={} worst_ms={} last_result={} last_short={} digest={}",
			remembering, steps, ChainCraftPlanner.probesRun - probesBefore,
			String.format("%.1f", totalMs), String.format("%.2f", totalMs / steps),
			String.format("%.1f", worstNanos / 1_000_000.0), lastResult, lastShort, Long.toHexString(digest));
	}

	/**
	 * The retrieval-mode variant menu: one synthetic entry per colour. A
	 * click there arrives with NO display stack (the overlay button hover
	 * lookup only knows the entry id), so the drive passes EMPTY exactly as
	 * the real path does and the input controller must resolve the clicked
	 * entry's own output from the collection.
	 */
	private static void retrieveFromVariantOverlay(Minecraft client, String itemId, int count) {
		RecipeCollection grouped = RetrievalOutputVariantOverlay.harnessGroupedCollection(itemId);
		if (grouped == null || grouped.getRecipes().size() <= 1) {
			ReachCraftingMod.LOGGER.warn("[repro_harness] no retrieval variant menu for {} (entries={})",
				itemId, grouped == null ? "none" : grouped.getRecipes().size());
			return;
		}
		ContextMap context = SlotDisplayContext.fromLevel(client.level);
		for (RecipeDisplayEntry entry : grouped.getRecipes()) {
			ItemStack stack = RecipeVariantResolver.resolveDisplayStack(entry.display(), context);
			if (stack.isEmpty() || !itemId.equals(stack.getItem().builtInRegistryHolder().key().identifier().toString())) {
				continue;
			}
			ExistingOutputRetrievalController.setEnabled(true);
			ReachCraftingMod.diag(
				"[repro_harness] retrieve armed OVERLAY id={} item={} count={} menu_entries={} synthetic={}",
				entry.id(), itemId, count < 0 ? "all" : String.valueOf(count), grouped.getRecipes().size(),
				VirtualRetrievalRecipeBookEntries.isSyntheticRecipeId(entry.id()));
			driveRetrieveClick(entry.id(), grouped, ItemStack.EMPTY, count);
			return;
		}
		ReachCraftingMod.LOGGER.warn("[repro_harness] variant menu for {} has no entry for it", itemId);
	}

	private static void retrieveRecipeByItemId(Minecraft client, String itemId, int count) {
		ContextMap context = SlotDisplayContext.fromLevel(client.level);
		for (RecipeCollection collection : client.player.getRecipeBook().getCollections()) {
			for (RecipeDisplayEntry entry : collection.getRecipes()) {
				ItemStack stack = RecipeVariantResolver.resolveDisplayStack(entry.display(), context);
				if (stack.isEmpty() || !itemId.equals(stack.getItem().builtInRegistryHolder().key().identifier().toString())) {
					continue;
				}
				if (!pristineDisplay(stack) && hasPristineEntryFor(client, itemId)) {
					continue; // a renamed stand-in (ViaBackwards); the plain item's own recipe exists
				}
				// Retrieval is a mode the player toggles with Ctrl double-tap;
				// arm it directly, then drive the same click paths a user would.
				ExistingOutputRetrievalController.setEnabled(true);
				ReachCraftingMod.diag(
					"[repro_harness] retrieve armed recipe id={} item={} count={} retrieval_enabled={}",
					entry.id(), itemId, count < 0 ? "all" : String.valueOf(count),
					ExistingOutputRetrievalController.isEnabled());
				driveRetrieveClick(entry.id(), collection, stack, count);
				return;
			}
		}
		// No recipe makes this item (eggs, ender pearls...). Retrieval mode
		// injects a synthetic entry for such items; click that instead, the
		// way the player would from the retrieval-mode book.
		RecipeCollection synthetic = VirtualRetrievalRecipeBookEntries.harnessSyntheticCollection(itemId);
		if (synthetic != null && !synthetic.getRecipes().isEmpty()) {
			ExistingOutputRetrievalController.setEnabled(true);
			RecipeDisplayEntry entry = synthetic.getRecipes().getFirst();
			ItemStack stack = RecipeVariantResolver.resolveDisplayStack(entry.display(), context);
			ReachCraftingMod.diag(
				"[repro_harness] retrieve armed SYNTHETIC id={} item={} count={} display={}",
				entry.id(), itemId, count < 0 ? "all" : String.valueOf(count), ContainerUtils.formatStack(stack));
			driveRetrieveClick(entry.id(), synthetic, stack, count);
			return;
		}
		ReachCraftingMod.LOGGER.warn("[repro_harness] no recipe collection found for {}", itemId);
	}

	/**
	 * The normal crafting book (Retrieval Mode off), searched for the item the
	 * way a player types it: logs whether its retrieval-only entry is listed,
	 * whether it is backed by a nearby container, its sort tier and whether
	 * the whole list is in tier order. With click, retrieves through that
	 * entry like a player clicking it (count = how many, -1 = all); without,
	 * a count logs the result-slot ghost the queue preview shows for that
	 * many queued on it (GridPreview.planFor, the queue's own compute).
	 */
	private static void bookEntryForItemId(Minecraft client, String itemId, boolean click, int count) {
		if (!(client.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen<?> screen)) {
			ReachCraftingMod.LOGGER.warn("[repro_harness] book needs a recipe book screen");
			return;
		}
		ExistingOutputRetrievalController.setEnabled(false);
		net.minecraft.client.gui.screens.recipebook.RecipeBookComponent<?> component =
			((com.reachcrafting.client.mixin.AbstractRecipeBookScreenAccessor) screen).getRecipeBookComponent();
		if (!component.isVisible()) {
			component.toggleVisibility();
		}
		com.reachcrafting.client.mixin.RecipeBookComponentAccessor accessor = (com.reachcrafting.client.mixin.RecipeBookComponentAccessor) component;
		String search = itemId.substring(itemId.indexOf(':') + 1).replace('_', ' ');
		accessor.getSearchBox().setValue(search);
		accessor.invokeUpdateCollections(true, Boolean.TRUE.equals(accessor.getFilterButton().getValue()));
		java.util.List<RecipeCollection> listed = ((com.reachcrafting.client.mixin.RecipeBookPageAccessor) accessor.getRecipeBookPage()).getRecipeCollections();
		ContextMap context = SlotDisplayContext.fromLevel(client.level);
		int index = -1;
		int firstRetrievalOnly = -1;
		int realAfter = 0;
		int previousTier = -1;
		boolean tierOrdered = true;
		RecipeDisplayEntry found = null;
		RecipeCollection foundCollection = null;
		for (int i = 0; i < listed.size(); i++) {
			RecipeCollection collection = listed.get(i);
			int tier = RecipeBookSmartSorter.tierFor(collection);
			tierOrdered &= tier >= previousTier;
			previousTier = tier;
			RecipeDisplayEntry entry = collection.getRecipes().isEmpty() ? null : collection.getRecipes().getFirst();
			boolean retrievalOnly = entry != null && VirtualRetrievalRecipeBookEntries.isSyntheticRecipeId(entry.id());
			if (!retrievalOnly) {
				if (firstRetrievalOnly >= 0) {
					realAfter++;
				}
				continue;
			}
			if (firstRetrievalOnly < 0) {
				firstRetrievalOnly = i;
			}
			ItemStack stack = RecipeVariantResolver.resolveDisplayStack(entry.display(), context);
			if (found == null && !stack.isEmpty() && itemId.equals(stack.getItem().builtInRegistryHolder().key().identifier().toString())) {
				found = entry;
				foundCollection = collection;
				index = i;
			}
		}
		int previewResult = -1;
		boolean previewShort = false;
		if (!click && found != null && count > 0) {
			GridPreview.Plan plan = GridPreview.planFor(client,
				new RecipeBookClickCapture.HeldRecipeAction(found.id(), foundCollection,
					RecipeVariantResolver.resolveDisplayStack(found.display(), context), InputConstants.MOUSE_BUTTON_LEFT, false),
				count, false, false);
			previewResult = plan == null ? -1 : plan.result().getCount();
			previewShort = plan != null && plan.shortOfRequest();
		}
		ReachCraftingMod.diag("[repro_harness] book_entry item={} present={} live={} index={} total={} tier={} tier_ordered={} real_after_retrieval_only={} preview_result={} preview_short={} search='{}'",
			itemId, found != null, found != null && VirtualRetrievalRecipeBookEntries.hasLiveNearbyBacking(found.id()),
			index, listed.size(), found != null ? RecipeBookSmartSorter.tierFor(foundCollection) : -1, tierOrdered, realAfter,
			previewResult, previewShort, search);
		if (click && found != null) {
			driveRetrieveClick(found.id(), foundCollection, RecipeVariantResolver.resolveDisplayStack(found.display(), context), count);
		}
	}

	private static void driveRetrieveClick(
		net.minecraft.world.item.crafting.display.RecipeDisplayId recipeId,
		RecipeCollection collection,
		ItemStack stack,
		int count
	) {
		if (count < 0) {
			RecipeBookClickCapture.onRecipeButtonClicked(recipeId, collection, stack, InputConstants.MOUSE_BUTTON_LEFT, true, false, false, false);
		} else {
			RecipeBookInputController.getInstance().harnessQueueAndRelease(recipeId, collection, stack, count);
		}
	}

	/**
	 * Through ViaBackwards an item this client does not know arrives as a
	 * stand-in item wearing the original's name (1.21.9's copper chest shows
	 * a 1.21.8 client a renamed plain chest), so once that recipe unlocks a
	 * by-item search can land on it first. Prefer the plain item's display.
	 */
	private static boolean pristineDisplay(ItemStack stack) {
		return ItemStack.isSameItemSameComponents(stack, stack.getItem().getDefaultInstance());
	}

	private static boolean hasPristineEntryFor(Minecraft client, String itemId) {
		ContextMap context = SlotDisplayContext.fromLevel(client.level);
		for (RecipeCollection collection : client.player.getRecipeBook().getCollections()) {
			for (RecipeDisplayEntry entry : collection.getRecipes()) {
				ItemStack stack = RecipeVariantResolver.resolveDisplayStack(entry.display(), context);
				if (!stack.isEmpty() && itemId.equals(stack.getItem().builtInRegistryHolder().key().identifier().toString()) && pristineDisplay(stack)) {
					return true;
				}
			}
		}
		return false;
	}

	private static void clickRecipeByItemId(Minecraft client, String itemId, boolean ctrl, boolean bulkLatch) {
		ContextMap context = SlotDisplayContext.fromLevel(client.level);
		for (RecipeCollection collection : client.player.getRecipeBook().getCollections()) {
			for (RecipeDisplayEntry entry : collection.getRecipes()) {
				ItemStack stack = RecipeVariantResolver.resolveDisplayStack(entry.display(), context);
				if (stack.isEmpty() || !itemId.equals(stack.getItem().builtInRegistryHolder().key().identifier().toString())) {
					continue;
				}
				if (!pristineDisplay(stack) && hasPristineEntryFor(client, itemId)) {
					continue; // a renamed stand-in (ViaBackwards); the plain item's own recipe exists
				}
				ReachCraftingMod.diag(
					"[repro_harness] clicking recipe id={} item={} shift=true ctrl={} bulk_latch={}",
					entry.id(), itemId, ctrl, bulkLatch);
				// Arm the sticky bulk latch the same way a user's physical
				// alt-hold does, so the click runs a refillable bulk session.
				// Without it the request stays on the NORMAL path and alt has
				// to be pressed for the click to count as a craft request.
				AutoCraftController.setEnabledMode(bulkLatch
					? ReachCraftingConfig.AutoCraftMode.BULK
					: ReachCraftingConfig.AutoCraftMode.NORMAL);
				autoConfirmTicks = 200;
				RecipeBookClickCapture.onRecipeButtonClicked(
					entry.id(), collection, stack, InputConstants.MOUSE_BUTTON_LEFT, true, ctrl, !bulkLatch, false);
				return;
			}
		}
		ReachCraftingMod.LOGGER.warn("[repro_harness] no recipe collection found for {}", itemId);
	}

	private static void openNearestCraftingTable(Minecraft client) {
		Vec3 eyePos = client.player.getEyePosition(0);
		double reach = client.player.blockInteractionRange();
		BlockPos tablePos = ContainerUtils.findNearestCraftingTable(client.level, eyePos, reach);
		if (tablePos == null) {
			ReachCraftingMod.LOGGER.warn("[repro_harness] no crafting table in reach");
			return;
		}
		Vec3 hitPos = ContainerUtils.closestPointOnUnitBlock(eyePos, tablePos);
		Direction face = Direction.getApproximateNearest(hitPos.subtract(eyePos)).getOpposite();
		client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, new BlockHitResult(hitPos, face, tablePos, false));
	}

	private static void writeAck(String command) {
		try {
			if (ackFile != null) {
				Files.writeString(ackFile, command);
			}
		} catch (IOException e) {
			ReachCraftingMod.LOGGER.warn("[repro_harness] ack file error", e);
		}
	}

	/**
	 * Everything the mod can still be doing after a scenario's "done" line:
	 * container sessions (withdrawal, retrieval, return), the click queue,
	 * a pending auto-move, the extractor, every controller that schedules
	 * further work, a prompt waiting for an answer, and the harness's own
	 * pending trigger.
	 */
	private static boolean modBusy(Minecraft client) {
		return pendingBulkItem != null
			|| NearbyContainerDryRun.isActiveSessionRunning()
			|| ContainerUtils.isInputQueueActive()
			|| ContainerUtils.isAutoMovePending()
			|| ChainCraftController.isActive()
			|| BulkAutoCraftController.isActive()
			|| BulkChainCraftController.isActive()
			|| GridExtractor.isActive()
			|| OutputVariantContinuationController.isActive()
			|| RetrieveThenCraftController.isActive()
			|| (client.gui.screen() instanceof net.minecraft.client.gui.components.PopupScreen popup
				&& ChainCraftPopupController.isChainCraftPopup(popup));
	}

	private static void pollIdle(Minecraft client) {
		if (!idleWatch) {
			return;
		}
		if (modBusy(client)) {
			idleQuietTicks = 0;
			return;
		}
		if (++idleQuietTicks >= IDLE_QUIET_TICKS) {
			idleWatch = false;
			ReachCraftingMod.diag("[repro_harness] idle");
		}
	}

	private static String readAndClearCommand() {
		try {
			if (cmdFile == null || !Files.exists(cmdFile)) {
				return null;
			}
			String content = Files.readString(cmdFile).trim();
			if (!content.isEmpty()) {
				Files.writeString(cmdFile, "");
			}
			return content;
		} catch (IOException e) {
			ReachCraftingMod.LOGGER.warn("[repro_harness] command file error", e);
			return null;
		}
	}
}
