package com.reachcrafting.client.mixin;

import com.reachcrafting.client.ReachCraftingConfig;
import com.reachcrafting.client.RecipeBookSmartSorter;
import com.reachcrafting.client.VirtualRetrievalRecipeBookEntries;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.util.StringUtil;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.RecipeBookMenu;
import com.reachcrafting.client.ContainerUtils;
import com.reachcrafting.client.RecipeBookCompat;
import com.reachcrafting.client.RecipeBookKeyForwarding;
import org.lwjgl.sdl.SDLKeyboard;
import org.lwjgl.sdl.SDLKeycode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(RecipeBookComponent.class)
public abstract class RecipeBookComponentMixin implements RecipeBookKeyForwarding {
	@Shadow
	protected EditBox searchBox;

	private long lastScreenOpenTime = 0;
	private int reachcrafting$searchHistoryIndex = -1;
	private String reachcrafting$searchHistoryDraft = "";
	private boolean reachcrafting$lastKeyPressedWasToggle = false;
	// The craftability toggle needs a DOUBLE tap, so a single press of its key
	// falls through to whatever that key normally does. This exists because
	// the default binding is SPACE, which vanilla already uses to re-place the
	// last recipe - a binding the mod silently shadowed. Requiring two taps
	// for EVERY binding rather than special-casing space keeps one rule to
	// learn instead of a space-shaped exception.
	private static final long TOGGLE_DOUBLE_TAP_WINDOW_MS = 400L;
	private long reachcrafting$lastToggleTapMillis = 0L;
	// Taps are counted on the press AFTER a release, never on held-key repeat:
	// Key repeats deliver presses with no intervening release, and a naive
	// counter reads a held key as a double tap. (Holding the toggle key is a
	// real gesture here - space held is the x16 multiplier.)
	//
	// The release is detected by POLLING, not by the keyReleased inject: that
	// injection never fires for this component, so the flag stuck true after
	// the first press and every later press read as a repeat - the toggle
	// simply stopped working. AbstractContainerScreenMixin already polls for
	// Alt release for the same reason ("Mixin remapping issues with inherited
	// methods"); this is the same hazard.
	private boolean reachcrafting$toggleKeyDown = false;

	/** Clear the held flag once the toggle key is physically up again. */
	private void reachcrafting$pollToggleKeyReleased() {
		if (!reachcrafting$toggleKeyDown || this.minecraft == null) {
			return;
		}
		InputConstants.Key key =
			((KeyMappingAccessor) com.reachcrafting.client.ReachCraftingModClient.toggleCraftableFilterKey).getKey();
		// A non-keyboard binding cannot be polled this way; clear rather than
		// latch, so an unpollable binding degrades to "every press is a tap"
		// instead of never toggling again.
		if (key.getType() != InputConstants.Type.KEYBOARD
			|| key.getValue() < 0
			|| !InputConstants.isKeyDown(key.getValue())) {
			reachcrafting$toggleKeyDown = false;
		}
	}

	/**
	 * Records a qualifying press of the toggle key. Returns true only on the
	 * second tap inside the window, i.e. when the toggle should actually fire.
	 */
	private boolean reachcrafting$registerToggleTap() {
		if (reachcrafting$toggleKeyDown) {
			return false; // key repeat, not a new tap
		}
		reachcrafting$toggleKeyDown = true;
		long now = System.currentTimeMillis();
		if (now - reachcrafting$lastToggleTapMillis <= TOGGLE_DOUBLE_TAP_WINDOW_MS) {
			reachcrafting$lastToggleTapMillis = 0L;
			return true;
		}
		reachcrafting$lastToggleTapMillis = now;
		return false;
	}
	private int reachcrafting$preservedPageIndex = -1;
	private boolean reachcrafting$dropKeyHeldFromHover = false;
	private boolean reachcrafting$offhandKeyHeldFromHover = false;

	@Shadow
	private String lastSearch;

	@Shadow
	protected RecipeBookMenu menu;

	/** isVisible is AbstractWidget's in 26.4, and a shadow only sees the target class itself. */
	private boolean reachcrafting$isVisible() {
		return ((RecipeBookComponent<?>) (Object) this).isVisible();
	}

	/** The key the screen already ran through reachcrafting$handleKeyPressed. */
	private KeyEvent reachcrafting$screenHandledKey;

	@Shadow
	protected Minecraft minecraft;

	@Shadow
	protected abstract void updateCollections(boolean resetPage, boolean filtering);

	@Shadow
	protected abstract void checkSearchStringUpdate(String string);

	@Inject(method = "init", at = @At("TAIL"))
	private void reachcrafting$onInit(int width, int height, Minecraft client, CallbackInfo ci) {
		if (!ReachCraftingConfig.get().enabled()) return;
		reachcrafting$dropKeyHeldFromHover = false;
		reachcrafting$offhandKeyHeldFromHover = false;
		boolean automatedReopen = com.reachcrafting.client.RecipeBookChunkedScheduler.consumePendingAutomatedRecipeBookReopen();
		boolean manualInit = !automatedReopen;
		if (manualInit) {
			com.reachcrafting.client.RecipeBookChunkedScheduler.resetFrozenPageState("manual_screen_init");
		}
		lastScreenOpenTime = System.currentTimeMillis();
		reachcrafting$applyAutoFocus();
		if (manualInit && this.reachcrafting$isVisible()) {
			net.minecraft.client.gui.screens.recipebook.RecipeBookPage page = ((RecipeBookComponentAccessor) this).getRecipeBookPage();
			if (page != null) {
				RecipeBookPageAccessor pageAccessor = (RecipeBookPageAccessor) page;
				if (pageAccessor.getCurrentPage() != 0) {
					pageAccessor.setCurrentPage(0);
					pageAccessor.invokeUpdateButtonsForPage();
				}
				com.reachcrafting.client.RecipeBookChunkedScheduler.noteVisiblePageIndex(0);
			}
		}
		com.reachcrafting.client.ReachCraftingModClient.forceNextInventorySearchFocus = false;
	}

	@Inject(method = "setVisible", at = @At("TAIL"))
	private void reachcrafting$onSetVisible(boolean visible, CallbackInfo ci) {
		if (!ReachCraftingConfig.get().enabled()) return;
		reachcrafting$dropKeyHeldFromHover = false;
		reachcrafting$offhandKeyHeldFromHover = false;
		com.reachcrafting.client.RecipeBookChunkedScheduler.onRecipeBookVisibilityChanged(visible);
		if (visible) {
			lastScreenOpenTime = System.currentTimeMillis();
			reachcrafting$resetSearchHistoryNavigation();
			reachcrafting$applyAutoFocus();
		} else {
			reachcrafting$commitCurrentSearchToHistory();
			reachcrafting$resetSearchHistoryNavigation();
		}
	}

	@Inject(method = "mouseClicked", at = @At("HEAD"))
	private void reachcrafting$onMouseClicked(MouseButtonEvent click, boolean filtering, CallbackInfoReturnable<Boolean> cir) {
		if (!ReachCraftingConfig.get().enabled()) return;
		if (this.searchBox != null && this.reachcrafting$isVisible() && reachcrafting$isSupportedScreen()) {
			reachcrafting$commitCurrentSearchToHistory();
			ReachCraftingConfig.setLastSearchText(this.searchBox.getValue());
		}
	}

	@Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
	private void reachcrafting$onKeyPressedHead(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
		if (event == reachcrafting$screenHandledKey) {
			// AbstractRecipeBookScreenMixin already ran it on the way in.
			reachcrafting$screenHandledKey = null;
			return;
		}
		Boolean result = reachcrafting$handleKeyPressed(event);
		if (result != null) {
			cir.setReturnValue(result);
		}
	}

	/**
	 * Every key the recipe book screen receives, before vanilla sees it.
	 * 26.3's screen handed each key to the component first; 26.4 only routes
	 * keys down the focus path, so the screen calls this itself.
	 * Null lets the key continue; TRUE consumes it; FALSE asks the screen to
	 * treat it as a hotbar key (digits while searching).
	 */
	@Override
	public Boolean reachcrafting$keyPressedFromScreen(KeyEvent event) {
		reachcrafting$screenHandledKey = event;
		return reachcrafting$handleKeyPressed(event);
	}

	private Boolean reachcrafting$handleKeyPressed(KeyEvent event) {
		if (!ReachCraftingConfig.get().enabled()) return null;
		reachcrafting$lastKeyPressedWasToggle = false;
		if (event.key() == InputConstants.KEY_SPACE
			&& reachcrafting$isToggleBoundToSpace()
			&& reachcrafting$isSearchReadyToReplace()
			&& reachcrafting$registerToggleTap()
			&& reachcrafting$toggleCraftabilityAndClearSearch()) {
			reachcrafting$lastKeyPressedWasToggle = true;
			return true;
		}
		if (ReachCraftingConfig.get().recipeBookPageNavigation()
			&& (event.key() == InputConstants.KEY_LEFT || event.key() == InputConstants.KEY_RIGHT)
			&& reachcrafting$shouldPageWithArrowKey()) {
			if (reachcrafting$turnRecipeBookPage(event.key() == InputConstants.KEY_RIGHT)) {
				return true;
			}
		}
		if (this.searchBox != null && this.searchBox.isFocused()) {
			int key = event.key();
			if (key == InputConstants.KEY_UP || key == InputConstants.KEY_DOWN) {
				if (reachcrafting$navigateSearchHistory(key == InputConstants.KEY_UP)) {
					return true;
				}
			}

			// If focused, let number keys through to the screen for hotbar switching
			if (reachcrafting$isDigitKey(key)) {
				return false;
			}
		}

		if (event.key() == InputConstants.KEY_LALT || event.key() == InputConstants.KEY_RALT) {
			ContainerUtils.handleAutoCraftKeyPress();
			return true;
		} else if (com.reachcrafting.client.ReachCraftingModClient.toggleCraftableFilterKey.matches(event)) {
			boolean isSpace = event.key() == InputConstants.KEY_SPACE;
			boolean requestModifierHeld = com.reachcrafting.client.RecipeBookFocusManager.isControlKeyDown(this.minecraft)
				|| com.reachcrafting.client.RecipeBookFocusManager.isShiftKeyDown(this.minecraft)
				|| (ReachCraftingConfig.get().altAsRequestKey() && com.reachcrafting.client.RecipeBookFocusManager.isAltKeyDown(this.minecraft));
			boolean isSearchBoxFocused = this.searchBox != null && this.searchBox.isFocused();
			boolean canToggle = !isSearchBoxFocused
				|| (isSpace && (this.searchBox.getValue().isEmpty() || reachcrafting$isSearchReadyToReplace()));

			if (this.reachcrafting$isVisible() && canToggle && !(isSpace && requestModifierHeld)
				&& reachcrafting$registerToggleTap()) {
				if (reachcrafting$toggleCraftabilityAndClearSearch()) {
					reachcrafting$lastKeyPressedWasToggle = true;
					return true;
				}
			}
		} else if (ContainerUtils.isAutoCraftTogglePending()) {
			ContainerUtils.cancelAutoCraftToggle();
		}

		if (ReachCraftingConfig.get().typeToFocusSearch() && this.searchBox != null && this.reachcrafting$isVisible() && !this.searchBox.isFocused()) {
			if (reachcrafting$isEligibleKey(event)) {
				boolean textInputWasActive = SDLKeyboard.SDL_TextInputActive(this.minecraft.getWindow().handle());
				RecipeBookCompat.focusSearch((RecipeBookComponent<?>) (Object) this);
				this.searchBox.setCursorPosition(this.searchBox.getValue().length());
				this.searchBox.setHighlightPos(0);
				if (!textInputWasActive) {
					reachcrafting$typeFocusingKey(event);
				}
			}
		}

		return null;
	}

	// SDL only emits text for a key while text input is on, and focusing the
	// search box is what turns it on, so the key that focused it produces no
	// text of its own. Type that first character from the keymap instead.
	private void reachcrafting$typeFocusingKey(KeyEvent event) {
		// A Ctrl/Alt/Super chord is a shortcut, not typing: SDL sends no text
		// for it, but the keymap lookup below ignores those modifiers.
		if (event.hasControlDown() || event.hasAltDown()
			|| (event.modifiers() & InputConstants.MOD_SUPER) != 0) {
			return;
		}
		int codepoint = SDLKeyboard.SDL_GetKeyFromScancode(event.key(), (short) event.modifiers(), false);
		if ((codepoint & SDLKeycode.SDLK_SCANCODE_MASK) != 0 || !StringUtil.isAllowedChatCharacter(codepoint)) {
			return;
		}
		((RecipeBookComponent<?>) (Object) this).charTyped(new CharacterEvent(codepoint));
	}

	@Inject(method = "keyReleased", at = @At("HEAD"), cancellable = true)
	private void reachcrafting$onKeyReleased(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
		if (!ReachCraftingConfig.get().enabled()) return;
		if (this.minecraft != null && this.minecraft.options != null) {
			if (this.minecraft.options.keyDrop.matches(event)) {
				reachcrafting$dropKeyHeldFromHover = false;
			}
			if (this.minecraft.options.keySwapOffhand.matches(event)) {
				reachcrafting$offhandKeyHeldFromHover = false;
			}
		}
		if (com.reachcrafting.client.ReachCraftingModClient.toggleCraftableFilterKey.matches(event)) {
			reachcrafting$toggleKeyDown = false;
		}
		if (event.key() == InputConstants.KEY_LALT || event.key() == InputConstants.KEY_RALT) {
			ContainerUtils.handleAutoCraftKeyReleased();
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "keyPressed", at = @At("TAIL"))
	private void reachcrafting$onKeyPressed(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
		if (!ReachCraftingConfig.get().enabled()) return;
		if (this.searchBox != null && this.reachcrafting$isVisible() && reachcrafting$isSupportedScreen()) {
			if (this.searchBox.isFocused()) {
				int key = event.key();
				if (key != InputConstants.KEY_UP && key != InputConstants.KEY_DOWN) {
					reachcrafting$resetSearchHistoryNavigation();
				}
			}
			ReachCraftingConfig.setLastSearchText(this.searchBox.getValue());
			this.checkSearchStringUpdate(this.searchBox.getValue());
		}
	}

	@Inject(method = "charTyped", at = @At("HEAD"), cancellable = true)
	private void reachcrafting$onCharTypedHead(CharacterEvent event, CallbackInfoReturnable<Boolean> cir) {
		if (!ReachCraftingConfig.get().enabled()) return;
		if (reachcrafting$lastKeyPressedWasToggle) {
			reachcrafting$lastKeyPressedWasToggle = false;
			cir.setReturnValue(true);
			return;
		}
		if (event.codepoint() == ' ' && reachcrafting$isToggleBoundToSpace() && reachcrafting$isSearchReadyToReplace()) {
			if (reachcrafting$toggleCraftabilityAndClearSearch()) {
				reachcrafting$lastKeyPressedWasToggle = true;
				cir.setReturnValue(true);
				return;
			}
		}
		if (this.searchBox != null && this.searchBox.isFocused()) {
			if (Character.isDigit(event.codepoint())) {
				cir.setReturnValue(false);
			}
		}
	}

	@Inject(method = "charTyped", at = @At("TAIL"))
	private void reachcrafting$onCharTyped(CharacterEvent event, CallbackInfoReturnable<Boolean> cir) {
		if (!ReachCraftingConfig.get().enabled()) return;
		if (this.searchBox != null && this.reachcrafting$isVisible() && reachcrafting$isSupportedScreen()) {
			if (this.searchBox.isFocused()) {
				reachcrafting$resetSearchHistoryNavigation();
			}
			ReachCraftingConfig.setLastSearchText(this.searchBox.getValue());
			this.checkSearchStringUpdate(this.searchBox.getValue());
		}
	}

	/**
	 * Revolving recipe buttons cycle on a clock vanilla only stops while Ctrl
	 * is held. A queue rebuilds its request from the button on every scroll,
	 * so a cycle mid-queue swapped the variant (moss to pale moss): hold the
	 * clock while a request is queued.
	 */
	@Redirect(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;hasControlDown()Z"))
	private boolean reachcrafting$holdVariantCycleWhileQueuing(Minecraft minecraft) {
		if (minecraft.hasControlDown()) {
			return true;
		}
		ReachCraftingConfig config = ReachCraftingConfig.get();
		return config.enabled() && config.freezeRevolvingWhileQueuing() && ContainerUtils.isInputQueueActive();
	}

	// Before the overlay's stratum, so the counts stay under an open overlay.
	@Inject(method = "extractWidgetRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;nextStratum()V"))
	private void reachcrafting$onRender(net.minecraft.client.gui.GuiGraphicsExtractor guiGraphics, CallbackInfo ci) {
		if (!ReachCraftingConfig.get().enabled()) {
			return;
		}
		reachcrafting$pollToggleKeyReleased();
		if (!this.reachcrafting$isVisible()) {
			return;
		}

		// Draw indicators for the buttons on the current page.
		// Since we're at the TAIL of RecipeBookComponent.render, all buttons are already drawn.
		net.minecraft.client.gui.screens.recipebook.RecipeBookPage page = ((RecipeBookComponentAccessor) this).getRecipeBookPage();
		if (page != null) {
			com.reachcrafting.client.RecipeBookChunkedScheduler.noteVisiblePageIndex(((RecipeBookPageAccessor) page).getCurrentPage());
			java.util.List<net.minecraft.client.gui.screens.recipebook.RecipeButton> buttons = ((RecipeBookPageAccessor) page).getButtons();
			com.reachcrafting.client.RecipeBookChunkedScheduler.noteVisibleButtons(buttons);
			for (net.minecraft.client.gui.screens.recipebook.RecipeButton button : buttons) {
				if (button.isVisible()) {
					com.reachcrafting.client.RecipeButtonQueuedCountIndicator.render(guiGraphics, button);
				}
			}
		}
	}

	private boolean reachcrafting$isResetPage = false;

	@Inject(method = "updateCollections", at = @At("HEAD"))
	private void reachcrafting$capturePageBeforeUpdate(boolean resetPage, boolean filtering, CallbackInfo ci) {
		reachcrafting$isResetPage = resetPage;
		if (!ReachCraftingConfig.get().enabled()) {
			reachcrafting$preservedPageIndex = -1;
			return;
		}
		if (!(com.reachcrafting.client.RecipeBookChunkedScheduler.shouldFreezeResort() || ContainerUtils.isAnySessionActive())) {
			reachcrafting$preservedPageIndex = -1;
			return;
		}
		net.minecraft.client.gui.screens.recipebook.RecipeBookPage page = ((RecipeBookComponentAccessor) this).getRecipeBookPage();
		if (page == null) {
			reachcrafting$preservedPageIndex = -1;
			return;
		}
		int currentPage = ((RecipeBookPageAccessor) page).getCurrentPage();
		reachcrafting$preservedPageIndex = currentPage;
		// com.reachcrafting.ReachCraftingMod.diag(
		// 	"[recipe_sort] capture_page_before_update resetPage={} filtering={} current_page={} frozen_page={} preserved_page={} freeze={} active_session={}",
		// 	resetPage,
		// 	filtering,
		// 	currentPage,
		// 	frozenPage,
		// 	reachcrafting$preservedPageIndex,
		// 	com.reachcrafting.client.RecipeBookChunkedScheduler.shouldFreezeResort(),
		// 	ContainerUtils.isAnySessionActive()
		// );
	}

	@Inject(method = "updateCollections", at = @At("TAIL"))
	private void reachcrafting$restorePageAfterUpdate(boolean resetPage, boolean filtering, CallbackInfo ci) {
		net.minecraft.client.gui.screens.recipebook.RecipeBookPage page = ((RecipeBookComponentAccessor) this).getRecipeBookPage();
		if (page == null) {
			reachcrafting$preservedPageIndex = -1;
			return;
		}
		RecipeBookPageAccessor pageAccessor = (RecipeBookPageAccessor) page;
		if (reachcrafting$preservedPageIndex < 1) {
			if (reachcrafting$isResetPage) {
				pageAccessor.invokeUpdateButtonsForPage();
			}
			reachcrafting$preservedPageIndex = -1;
			return;
		}
		
		int totalPages = Math.max(1, pageAccessor.getTotalPages());
		int targetPage = Math.min(reachcrafting$preservedPageIndex, totalPages - 1);
		int currentPage = pageAccessor.getCurrentPage();
		if (targetPage != currentPage) {
			pageAccessor.setCurrentPage(targetPage);
		}
		pageAccessor.invokeUpdateButtonsForPage();
		com.reachcrafting.client.RecipeBookChunkedScheduler.noteVisiblePageIndex(pageAccessor.getCurrentPage());
		reachcrafting$preservedPageIndex = -1;
	}

	@ModifyArg(
		method = "updateCollections",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/gui/screens/recipebook/RecipeBookPage;updateCollections(Ljava/util/List;ZZ)V"
		),
		index = 0
	)
	private List<RecipeCollection> reachcrafting$sortRecipeBookCollections(List<RecipeCollection> collections) {
		if (!ReachCraftingConfig.get().enabled()) {
			return collections;
		}
		boolean eager = (this.searchBox != null && !this.searchBox.getValue().isBlank())
			|| com.reachcrafting.client.RecipeBookChunkedScheduler.consumeForceEagerNextSort();
			
		boolean explicitTrigger = eager || reachcrafting$isResetPage;
		if (com.reachcrafting.client.ExistingOutputRetrievalController.isEnabled() && !explicitTrigger) {
			List<RecipeCollection> combined = VirtualRetrievalRecipeBookEntries.injectCollections((RecipeBookComponent<?>) (Object) this, collections);
			return RecipeBookSmartSorter.preservePresentedOrder(combined);
		}

		List<RecipeCollection> combined = VirtualRetrievalRecipeBookEntries.injectCollections((RecipeBookComponent<?>) (Object) this, collections);
		return RecipeBookSmartSorter.sorted(combined, eager);
	}

	private void reachcrafting$applyAutoFocus() {
		if (this.minecraft == null || this.minecraft.player == null) {
			return;
		}

		if (this.searchBox == null || !this.reachcrafting$isVisible() || this.menu == null) {
			return;
		}

		if (!reachcrafting$isSupportedScreen()) {
			return;
		}

		if (ReachCraftingConfig.get().shouldRestoreLastSearch()) {
			String lastSearch = ReachCraftingConfig.getLastSearchText();
			if (!lastSearch.isEmpty()) {
				ReachCraftingConfig.pushSearchHistory(lastSearch);
				this.searchBox.setValue(lastSearch);
				this.lastSearch = lastSearch;
				boolean isFiltering = this.minecraft.player != null && this.minecraft.player.getRecipeBook().isFiltering(this.menu.getRecipeBookType());
				this.updateCollections(true, isFiltering);
				this.searchBox.setHighlightPos(0);
				this.searchBox.setCursorPosition(lastSearch.length());
			}
		}
		
		if (reachcrafting$shouldAutoFocusSearch()) {
			RecipeBookCompat.focusSearch((RecipeBookComponent<?>) (Object) this);
			this.searchBox.setCursorPosition(this.searchBox.getValue().length());
			this.searchBox.setHighlightPos(0);
			com.reachcrafting.client.ReachCraftingModClient.forceNextInventorySearchFocus = false;
		}
	}

	private boolean reachcrafting$isSupportedScreen() {
		if (this.minecraft == null || this.minecraft.gui.screen() == null) {
			return false;
		}
		return this.minecraft.gui.screen() instanceof CraftingScreen || this.minecraft.gui.screen() instanceof InventoryScreen;
	}

	private boolean reachcrafting$isEligibleKey(KeyEvent event) {
		if (this.minecraft == null || this.minecraft.options == null) {
			return false;
		}

		int key = event.key();

		// Exclude movement keys during 'coyote time' after opening the screen (prevents "wwww" searches)
		if (System.currentTimeMillis() - lastScreenOpenTime < 500) {
			if (this.minecraft.options.keyUp.matches(event) ||
				this.minecraft.options.keyDown.matches(event) ||
				this.minecraft.options.keyLeft.matches(event) ||
				this.minecraft.options.keyRight.matches(event)) {
				return false;
			}
		}

		// Exclude modifiers and space
		if (key == InputConstants.KEY_LSHIFT || key == InputConstants.KEY_RSHIFT ||
			key == InputConstants.KEY_LCONTROL || key == InputConstants.KEY_RCONTROL ||
			key == InputConstants.KEY_LALT || key == InputConstants.KEY_RALT ||
			key == InputConstants.KEY_LGUI || key == InputConstants.KEY_RGUI ||
			key == InputConstants.KEY_SPACE ||
			com.reachcrafting.client.ReachCraftingModClient.toggleCraftableFilterKey.matches(event)) {
			return false;
		}

		// Exclude numbers
		if (reachcrafting$isDigitKey(key)) {
			return false;
		}

		if (this.minecraft.options.keyDrop.matches(event)) {
			if (reachcrafting$hasHoveredStack()) {
				reachcrafting$dropKeyHeldFromHover = true;
				return false;
			}
			if (reachcrafting$dropKeyHeldFromHover) {
				return false;
			}
		}

		if (this.minecraft.options.keySwapOffhand.matches(event)) {
			if (reachcrafting$hasHoveredStack() || reachcrafting$hasOffhandStack()) {
				reachcrafting$offhandKeyHeldFromHover = true;
				return false;
			}
			if (reachcrafting$offhandKeyHeldFromHover) {
				return false;
			}
		}

		// Exclude system keys that don't produce characters
		if (key == InputConstants.KEY_ESCAPE || key == InputConstants.KEY_TAB || 
			key == InputConstants.KEY_RETURN || 
			key == InputConstants.KEY_DELETE || key == InputConstants.KEY_INSERT ||
			key == InputConstants.KEY_PAGEUP || key == InputConstants.KEY_PAGEDOWN ||
			key == InputConstants.KEY_HOME || key == InputConstants.KEY_END ||
			reachcrafting$isFunctionKey(key)) {
			return false;
		}

		return true;
	}

	// SDL scancodes are not laid out in keyboard order: digits run 1..9 then 0,
	// and the function keys are split into F1-F12 and F13-F24.
	private static boolean reachcrafting$isDigitKey(int key) {
		return (key >= InputConstants.KEY_1 && key <= InputConstants.KEY_0)
			|| (key >= InputConstants.KEY_NUMPAD1 && key <= InputConstants.KEY_NUMPAD0);
	}

	private static boolean reachcrafting$isFunctionKey(int key) {
		return (key >= InputConstants.KEY_F1 && key <= InputConstants.KEY_F12)
			|| (key >= InputConstants.KEY_F13 && key <= InputConstants.KEY_F24);
	}

	private boolean reachcrafting$navigateSearchHistory(boolean moveUp) {
		if (!ReachCraftingConfig.get().isSearchHistoryEnabled()) {
			return false;
		}
		int historySize = ReachCraftingConfig.getSearchHistorySize();
		if (moveUp) {
			if (historySize <= 0) {
				return false;
			}
			if (reachcrafting$searchHistoryIndex < 0) {
				reachcrafting$searchHistoryDraft = this.searchBox.getValue();
				reachcrafting$searchHistoryIndex = 0;
			} else if (reachcrafting$searchHistoryIndex < historySize - 1) {
				reachcrafting$searchHistoryIndex++;
			}
			reachcrafting$applySearchText(ReachCraftingConfig.getSearchHistoryEntry(reachcrafting$searchHistoryIndex));
			return true;
		}

		if (reachcrafting$searchHistoryIndex < 0) {
			reachcrafting$applySearchText("");
			return true;
		}
		reachcrafting$searchHistoryIndex--;
		if (reachcrafting$searchHistoryIndex < 0) {
			reachcrafting$applySearchText(reachcrafting$searchHistoryDraft);
			reachcrafting$searchHistoryDraft = "";
			return true;
		}
		reachcrafting$applySearchText(ReachCraftingConfig.getSearchHistoryEntry(reachcrafting$searchHistoryIndex));
		return true;
	}

	private void reachcrafting$applySearchText(String text) {
		if (this.searchBox == null) {
			return;
		}
		String updated = text != null ? text : "";
		this.searchBox.setValue(updated);
		this.lastSearch = updated;
		ReachCraftingConfig.setLastSearchText(updated);
		boolean isFiltering = this.minecraft != null
			&& this.minecraft.player != null
			&& this.menu != null
			&& this.minecraft.player.getRecipeBook().isFiltering(this.menu.getRecipeBookType());
		this.updateCollections(true, isFiltering);
		this.searchBox.setCursorPosition(updated.length());
		this.searchBox.setHighlightPos(0);
	}

	private void reachcrafting$commitCurrentSearchToHistory() {
		if (this.searchBox == null) {
			return;
		}
		ReachCraftingConfig.pushSearchHistory(this.searchBox.getValue());
	}

	private boolean reachcrafting$isSearchReadyToReplace() {
		if (this.searchBox == null || !this.searchBox.isFocused()) {
			return false;
		}
		String value = this.searchBox.getValue();
		if (value.isEmpty()) {
			return true;
		}
		int cursor = this.searchBox.getCursorPosition();
		int highlight = ((EditBoxAccessor) this.searchBox).getHighlightPos();
		int selectionStart = Math.min(cursor, highlight);
		int selectionEnd = Math.max(cursor, highlight);
		return selectionStart == 0 && selectionEnd == value.length();
	}

	private void reachcrafting$clearSearchForCraftabilityToggle() {
		if (this.searchBox == null || !reachcrafting$isSupportedScreen()) {
			return;
		}
		reachcrafting$commitCurrentSearchToHistory();
		reachcrafting$resetSearchHistoryNavigation();
		reachcrafting$applySearchText("");
	}

	private boolean reachcrafting$toggleCraftabilityAndClearSearch() {
		if (!this.reachcrafting$isVisible()) {
			return false;
		}
		net.minecraft.client.gui.components.CycleButton<Boolean> filterButton = ((RecipeBookComponentAccessor) this).getFilterButton();
		if (filterButton == null) {
			return false;
		}
		boolean newValue = !filterButton.getValue();
		reachcrafting$clearSearchForCraftabilityToggle();
		filterButton.setValue(newValue);
		if (this.minecraft.player != null) {
			this.minecraft.player.getRecipeBook().setFiltering(this.menu.getRecipeBookType(), newValue);
			((RecipeBookComponentAccessor) this).invokeSendUpdateSettings();
		}
		this.updateCollections(true, newValue);
		return true;
	}

	private boolean reachcrafting$shouldAutoFocusSearch() {
		if (com.reachcrafting.client.ReachCraftingModClient.forceNextInventorySearchFocus) {
			return true;
		}
		return switch (ReachCraftingConfig.get().autoFocusSearchMode()) {
			case DISABLED -> false;
			case CRAFTING_3X3 -> this.minecraft.gui.screen() instanceof CraftingScreen;
			case INVENTORY_2X2_AND_3X3 -> this.minecraft.gui.screen() instanceof CraftingScreen
				|| this.minecraft.gui.screen() instanceof InventoryScreen;
		};
	}

	private boolean reachcrafting$hasHoveredStack() {
		if (!(this.minecraft.gui.screen() instanceof AbstractContainerScreen<?> containerScreen)) {
			return false;
		}
		Slot hoveredSlot = RecipeBookCompat.hoveredSlot(containerScreen);
		return hoveredSlot != null && hoveredSlot.hasItem();
	}

	private boolean reachcrafting$hasOffhandStack() {
		return this.minecraft.player != null && !this.minecraft.player.getOffhandItem().isEmpty();
	}

	private boolean reachcrafting$isToggleBoundToSpace() {
		InputConstants.Key key = ((KeyMappingAccessor) com.reachcrafting.client.ReachCraftingModClient.toggleCraftableFilterKey).getKey();
		return key.getType() == InputConstants.Type.KEYBOARD && key.getValue() == InputConstants.KEY_SPACE;
	}

	private boolean reachcrafting$shouldPageWithArrowKey() {
		if (!this.reachcrafting$isVisible() || !reachcrafting$isSupportedScreen()) {
			return false;
		}
		if (this.searchBox == null) {
			return true;
		}
		return !this.searchBox.isFocused() || this.searchBox.getValue().isEmpty();
	}

	private boolean reachcrafting$turnRecipeBookPage(boolean forward) {
		net.minecraft.client.gui.screens.recipebook.RecipeBookPage page = ((RecipeBookComponentAccessor) this).getRecipeBookPage();
		if (page == null) {
			return false;
		}
		RecipeBookPageAccessor pageAccessor = (RecipeBookPageAccessor) page;
		int currentPage = pageAccessor.getCurrentPage();
		int totalPages = Math.max(1, pageAccessor.getTotalPages());
		int targetPage = forward
			? Math.min(currentPage + 1, totalPages - 1)
			: Math.max(currentPage - 1, 0);
		if (targetPage == currentPage) {
			return false;
		}
		pageAccessor.setCurrentPage(targetPage);
		pageAccessor.invokeUpdateButtonsForPage();
		com.reachcrafting.client.RecipeBookChunkedScheduler.noteVisiblePageIndex(targetPage);
		return true;
	}

	private void reachcrafting$resetSearchHistoryNavigation() {
		reachcrafting$searchHistoryIndex = -1;
		reachcrafting$searchHistoryDraft = "";
	}
}
