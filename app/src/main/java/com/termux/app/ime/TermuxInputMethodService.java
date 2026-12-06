package com.termux.app.ime;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.termux.R;
import com.termux.app.FusionToast;
import com.termux.ai.TaiModelSpec;
import com.termux.ai.TaiSettings;
import com.termux.ai.TaiSpeechModels;
import com.termux.app.TermuxActivity;
import com.termux.app.terminal.ClipboardHistory;
import com.termux.app.terminal.inappkeyboard.ClipboardPanelController;
import com.termux.app.terminal.inappkeyboard.ClipboardPanelView;
import com.termux.app.terminal.inappkeyboard.InAppKeyboardColorScheme;
import com.termux.app.terminal.inappkeyboard.InAppKeyboardExtraKeys;
import com.termux.app.terminal.inappkeyboard.InAppKeyboardPaletteFactory;
import com.termux.app.terminal.inappkeyboard.KeyPopupController;
import com.termux.app.terminal.inappkeyboard.KeyPopupPalette;
import com.termux.app.terminal.inappkeyboard.LauncherKeyboardLayouts;
import com.termux.app.terminal.inappkeyboard.voice.VoiceInputSession;
import com.termux.app.terminal.inappkeyboard.voice.VoiceLanguage;
import com.termux.app.terminal.inappkeyboard.voice.VoiceMicSensitivity;
import com.termux.app.theme.TermuxThemeManager;
import com.termux.shared.termux.font.FileTypefaces;
import com.termux.shared.termux.font.NerdFontSpans;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;

import java.io.File;
import java.util.ArrayList;
import java.util.Locale;

import juloo.keyboard2.Config;
import juloo.keyboard2.Keyboard2View;
import juloo.keyboard2.KeyboardData;
import juloo.keyboard2.LayoutModifier;
import juloo.keyboard2.Theme;

/**
 * All-in-One system-wide InputMethodService exposing the Termux keyboard across Android.
 * Shares the exact same solid themes, layouts, symbols, and preferences configured in Termux.
 */
public class TermuxInputMethodService extends InputMethodService {

    private TermuxAppSharedPreferences mPreferences;
    private Keyboard2View mKeyboardView;
    private FrameLayout mInputContainer;
    private FrameLayout mKeyboardWrapper;
    private KeyPopupController mKeyPopup;
    private ImeKeyEventHandler mKeyEventHandler;
    private String mAppliedSettingsSignature = "";
    private SpeechRecognizer mSpeechRecognizer;
    private VoiceInputSession mVoiceInputSession;
    private ClipboardPanelController mClipboardPanel;
    private boolean mIsListeningVoice;
    private int mSelectionStart = -1;
    private int mSelectionEnd = -1;

    public boolean isListeningVoice() {
        return mIsListeningVoice;
    }

    public boolean hasActiveSelection() {
        return mSelectionStart >= 0 && mSelectionEnd >= 0 && mSelectionStart != mSelectionEnd;
    }

    public void clearSelectionState() {
        mSelectionStart = -1;
        mSelectionEnd = -1;
    }

    @Override
    public void onCreate() {
        setTheme(R.style.Theme_TermuxIME);
        super.onCreate();
        mPreferences = TermuxAppSharedPreferences.build(this);
        TermuxThemeManager.applyThemeOverlays(this);
        mKeyEventHandler = new ImeKeyEventHandler(this);
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        // Prevent fullscreen extract edit box in landscape so user can see what they type
        return false;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP
            || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
            || keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
            || !isInputViewShown()) {
            return false;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP
            || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
            || keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
            || !isInputViewShown()) {
            return false;
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override
    public View onCreateCandidatesView() {
        return null;
    }

    @Override
    public boolean onEvaluateInputViewShown() {
        super.onEvaluateInputViewShown();
        return true;
    }

    @Override
    public boolean onShowInputRequested(int flags, boolean configChange) {
        return true;
    }

    @Override
    public void onConfigureWindow(Window win, boolean isFullscreen, boolean isCandidatesOnly) {
        super.onConfigureWindow(win, isFullscreen, isCandidatesOnly);
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            win.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
            win.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        }
        applyWindowStyling(win);
    }

    @Override
    public void onWindowShown() {
        super.onWindowShown();
        updateBackDisposition();
        applyWindowStyling(getWindow() != null ? getWindow().getWindow() : null);
    }

    @Override
    public View onCreateInputView() {
        Context context = this;
        if (mPreferences == null) {
            mPreferences = TermuxAppSharedPreferences.build(context);
        }

        mInputContainer = new FrameLayout(context);
        mInputContainer.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mInputContainer.setClipChildren(false);
        mInputContainer.setClipToPadding(false);

        rebuildKeyboardView();
        updateBackDisposition();
        return mInputContainer;
    }

    private void rebuildKeyboardView() {
        if (mInputContainer == null) return;
        if (mKeyPopup != null) {
            mKeyPopup.destroy();
            mKeyPopup = null;
        }
        if (mClipboardPanel != null) {
            mClipboardPanel.drop();
            mClipboardPanel = null;
        }
        mInputContainer.removeAllViews();

        Context context = this;
        String theme = mPreferences != null ? mPreferences.getInAppKeyboardTheme() : "system";
        mAppliedSettingsSignature = computeSettingsSignature();

        int bgColor = InAppKeyboardPaletteFactory.isSolidTheme(theme)
            ? InAppKeyboardPaletteFactory.getSolidBackgroundColor(context, theme)
            : (InAppKeyboardPaletteFactory.resolveDockGlassBaseColor(context) | 0xFF000000);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        Config.Builder configBuilder = new Config.Builder(getResources(), mKeyEventHandler);
        // Important: In a system IME, do not cap keyboard height to 42% of the input frame!
        configBuilder.maxKeyboardHeightFraction = 1.0f;
        // Standard Android keyboard row heights: 54dp in portrait, 44dp in landscape
        configBuilder.rowHeightPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, landscape ? 44f : 54f, dm);
        // Comfortable chin padding at the bottom above gesture navigation bar
        int userBottomPadding = mPreferences != null ? mPreferences.getInAppKeyboardBottomPadding() : 0;
        configBuilder.bottomMarginPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, Math.max(8f, userBottomPadding), dm);
        // Horizontal side insets matching Termux settings
        int horizontalInset = mPreferences != null ? mPreferences.getInAppKeyboardHorizontalInset() : 0;
        configBuilder.horizontalMarginPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, Math.max(3f, horizontalInset), dm);

        configBuilder.hapticEnabled = mPreferences != null && mPreferences.isInAppKeyboardHapticsEnabled();
        configBuilder.keySoundEnabled = mPreferences != null && mPreferences.isInAppKeyboardKeySoundEnabled();
        configBuilder.labelFont = loadLabelFont();
        configBuilder.symbolFont = NerdFontSpans.typeface(context);

        Theme.Palette palette;
        if (InAppKeyboardPaletteFactory.isSolidTheme(theme)) {
            palette = InAppKeyboardPaletteFactory.createSolid(context, theme);
        } else {
            palette = InAppKeyboardPaletteFactory.createGlass(context, theme,
                com.termux.app.chrome.GlassLook.of(mPreferences));
        }

        InAppKeyboardColorScheme scheme = InAppKeyboardColorScheme.fromJson(context,
            mPreferences != null ? mPreferences.getInAppKeyboardColorScheme() : "");
        if (scheme.shouldApplyImportedPalette(theme)) {
            palette = scheme.applyToPalette(palette);
        }
        Integer customBg = scheme.resolvedKeyboardBackground();
        if (customBg != null) {
            bgColor = customBg;
        }

        mKeyboardView = new Keyboard2View(context, configBuilder.build(), palette);

        // Layout
        String activeLayoutId = mPreferences != null ? mPreferences.getInAppKeyboardActiveLayout() : null;
        LauncherKeyboardLayouts.Layout layoutDef = activeLayoutId != null
            ? LauncherKeyboardLayouts.find(getResources(), activeLayoutId) : null;
        int layoutResId = (layoutDef != null && layoutDef.xmlResId != 0)
            ? layoutDef.xmlResId : juloo.keyboard2.R.xml.termux_launcher_qwerty;
        KeyboardData layout = KeyboardData.load(getResources(), layoutResId);
        if (layout != null) {
            LayoutModifier.LayoutOptions options = new LayoutModifier.LayoutOptions(
                true, false, true,
                InAppKeyboardExtraKeys.resolve(mPreferences != null ? mPreferences.getInAppKeyboardExtraKeys() : ""));
            mKeyboardView.setKeyboard(LayoutModifier.modify(layout, options, getResources()));
        }

        // Apply custom color scheme & key color overrides (e.g. Enter key color) AFTER setKeyboard
        mKeyboardView.setKeyColorOverrides(scheme.resolvedOverrides());

        // Sizing & Appearance synchronized with Termux preferences
        if (mPreferences != null) {
            float marginScale = mPreferences.getInAppKeyboardKeyMarginScale();
            mKeyboardView.setKeyMarginScale(marginScale);
            float radiusDp = mPreferences.getInAppKeyboardKeyCornerRadiusDp();
            if (radiusDp >= 0f) {
                mKeyboardView.setKeyCornerRadiusOverride(radiusDp * dm.density);
            }
            float heightScale = mPreferences.getInAppKeyboardHeightScale();
            if (heightScale > 0f) {
                mKeyboardView.setHeightScale(heightScale);
            }
            int keyOpacity = mPreferences.getInAppKeyboardKeyOpacity();
            mKeyboardView.setKeyOpacity(keyOpacity < 0 ? -1f : keyOpacity / 100f);
        }

        int popupSpacePx = Math.round(44f * dm.density);
        FrameLayout keyboardWrapper = new FrameLayout(context);
        keyboardWrapper.setBackgroundColor(bgColor);
        keyboardWrapper.setClipChildren(false);
        keyboardWrapper.setClipToPadding(false);

        FrameLayout.LayoutParams kbdLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kbdLp.gravity = Gravity.BOTTOM;
        keyboardWrapper.addView(mKeyboardView, kbdLp);

        FrameLayout.LayoutParams wrapLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wrapLp.topMargin = popupSpacePx;
        wrapLp.gravity = Gravity.BOTTOM;
        mInputContainer.addView(keyboardWrapper, wrapLp);
        mKeyboardWrapper = keyboardWrapper;

        // Key popup preview overlay (identical to in-app keyboard popup)
        mKeyPopup = new KeyPopupController(mInputContainer, mKeyboardView);
        KeyPopupPalette defaultPopupPalette = KeyPopupPalette.resolve(context);
        int popupPrimary = (scheme.hasPinnedSwatches() && scheme.getSwatch(1) != 0)
            ? scheme.getSwatch(1)
            : (palette.actionKeyBackground != 0 ? (palette.actionKeyBackground | 0xFF000000) : defaultPopupPalette.primary);
        int popupInk = (scheme.hasPinnedSwatches() && scheme.getSwatch(3) != 0)
            ? scheme.getSwatch(3)
            : (palette.labelColor != 0 ? (palette.labelColor | 0xFF000000) : defaultPopupPalette.ink);
        mKeyPopup.overlay().setPalette(new KeyPopupPalette(popupPrimary, popupInk));
        mKeyPopup.overlay().setTypefaces(mKeyboardView.labelFont(), juloo.keyboard2.Theme.getKeyFont(context), NerdFontSpans.typeface(context));
        boolean popupEnabled = mPreferences == null || mPreferences.isInAppKeyboardKeyPopupEnabled();
        mKeyPopup.setEnabled(popupEnabled);

        // Synchronize window navigation bar and background
        applyWindowStyling(getWindow() != null ? getWindow().getWindow() : null);
        updateBackDisposition();
        updateEditorAction(getCurrentInputEditorInfo());
    }

    private void updateBackDisposition() {
        boolean showButton = mPreferences != null
            ? mPreferences.isNavBarKeyboardButtonEnabled()
            : SystemNavBarHelper.isNavBarKeyboardButtonEnabled(this);
        setBackDisposition(showButton
            ? InputMethodService.BACK_DISPOSITION_DEFAULT
            : InputMethodService.BACK_DISPOSITION_ADJUST_NOTHING);
    }

    private void applyWindowStyling(@Nullable Window win) {
        if (win == null) return;
        win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        win.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        win.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        }
        Context context = this;
        String theme = mPreferences != null ? mPreferences.getInAppKeyboardTheme() : "system";
        int bgColor = InAppKeyboardPaletteFactory.isSolidTheme(theme)
            ? InAppKeyboardPaletteFactory.getSolidBackgroundColor(context, theme)
            : (InAppKeyboardPaletteFactory.resolveDockGlassBaseColor(context) | 0xFF000000);

        if (mPreferences != null) {
            InAppKeyboardColorScheme scheme = InAppKeyboardColorScheme.fromJson(context,
                mPreferences.getInAppKeyboardColorScheme());
            Integer customBg = scheme.resolvedKeyboardBackground();
            if (customBg != null) {
                bgColor = customBg;
            }
        }

        View decorView = win.getDecorView();
        if (decorView != null) {
            decorView.setBackgroundColor(Color.TRANSPARENT);
            int flags = decorView.getSystemUiVisibility();
            flags &= ~View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                boolean isLight = (theme != null && theme.contains("light"))
                    || (Color.red(bgColor) * 0.299 + Color.green(bgColor) * 0.587 + Color.blue(bgColor) * 0.114 > 160);
                if (isLight) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                } else {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            decorView.setSystemUiVisibility(flags);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            win.setNavigationBarColor(bgColor);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            win.setNavigationBarDividerColor(0);
        }
    }

    @Override
    public void onComputeInsets(InputMethodService.Insets outInsets) {
        super.onComputeInsets(outInsets);
        if (mKeyboardWrapper != null && mKeyboardWrapper.getVisibility() == View.VISIBLE && mKeyboardWrapper.getHeight() > 0) {
            int[] loc = new int[2];
            mKeyboardWrapper.getLocationInWindow(loc);
            if (loc[1] >= 0) {
                outInsets.contentTopInsets = loc[1];
                outInsets.visibleTopInsets = loc[1];
                outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_CONTENT;
            }
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        stopVoiceTyping();
        if (mClipboardPanel != null) {
            mClipboardPanel.drop();
            mClipboardPanel = null;
        }
        if (mKeyPopup != null) {
            mKeyPopup.destroy();
            mKeyPopup = null;
        }
    }

    private String computeSettingsSignature() {
        if (mPreferences == null) return "";
        return mPreferences.getInAppKeyboardTheme() + "|"
            + mPreferences.getInAppKeyboardColorScheme() + "|"
            + mPreferences.getInAppKeyboardActiveLayout() + "|"
            + InAppKeyboardPaletteFactory.signature(this) + "|"
            + mPreferences.isInAppKeyboardKeyPopupEnabled() + "|"
            + mPreferences.getInAppKeyboardHeightScale() + "|"
            + mPreferences.getInAppKeyboardKeyMarginScale() + "|"
            + mPreferences.getInAppKeyboardKeyCornerRadiusDp() + "|"
            + mPreferences.getInAppKeyboardExtraKeys() + "|"
            + mPreferences.getInAppKeyboardFontPath() + "|"
            + mPreferences.getInAppKeyboardBottomPadding() + "|"
            + mPreferences.getInAppKeyboardHorizontalInset() + "|"
            + mPreferences.getInAppKeyboardKeyOpacity() + "|"
            + mPreferences.isNavBarKeyboardButtonEnabled() + "|"
            + mPreferences.isInAppKeyboardHapticsEnabled() + "|"
            + mPreferences.isInAppKeyboardKeySoundEnabled();
    }

    @Override
    public void onStartInput(EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        if (mKeyboardView != null) {
            updateEditorAction(attribute);
        }
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        if (mKeyEventHandler != null) {
            mKeyEventHandler.reset();
        }
        if (info != null) {
            mSelectionStart = info.initialSelStart;
            mSelectionEnd = info.initialSelEnd;
        } else {
            clearSelectionState();
        }

        mPreferences = TermuxAppSharedPreferences.build(this);
        TermuxThemeManager.applyThemeOverlays(this);
        updateBackDisposition();

        // Refresh keyboard view if any keyboard preferences changed in Settings
        String currentSignature = computeSettingsSignature();
        if (!currentSignature.equals(mAppliedSettingsSignature)) {
            rebuildKeyboardView();
        } else {
            applyWindowStyling(getWindow() != null ? getWindow().getWindow() : null);
        }
        updateEditorAction(info);
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart, int newSelEnd,
            int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd);
        mSelectionStart = newSelStart;
        mSelectionEnd = newSelEnd;
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        stopVoiceTyping();
        if (mClipboardPanel != null && mClipboardPanel.isShowing()) {
            mClipboardPanel.hide();
        }
        clearSelectionState();
        if (mKeyEventHandler != null) {
            mKeyEventHandler.reset();
        }
        if (mKeyboardView != null) {
            mKeyboardView.setEditorAction(EditorInfo.IME_ACTION_UNSPECIFIED, null);
        }
    }

    private void updateEditorAction(@Nullable EditorInfo info) {
        if (mKeyboardView == null) return;
        if (info == null) {
            mKeyboardView.setEditorAction(EditorInfo.IME_ACTION_UNSPECIFIED, null);
            return;
        }

        int action = info.imeOptions & EditorInfo.IME_MASK_ACTION;
        int effectiveAction = action;
        if (effectiveAction == EditorInfo.IME_ACTION_UNSPECIFIED || effectiveAction == EditorInfo.IME_ACTION_NONE) {
            if (info.actionId > 0) {
                effectiveAction = info.actionId;
            }
        }

        boolean multiLine = (info.inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0;
        boolean noEnterAction = (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;

        // In a multiline field, suppress action only when explicit noEnterAction is set
        // or there is no specific action requested.
        if (multiLine && (noEnterAction || effectiveAction == EditorInfo.IME_ACTION_UNSPECIFIED || effectiveAction == EditorInfo.IME_ACTION_NONE)) {
            mKeyboardView.setEditorAction(EditorInfo.IME_ACTION_UNSPECIFIED, null);
            return;
        }

        String label = (info.actionLabel != null && info.actionLabel.length() > 0)
            ? info.actionLabel.toString() : null;
        mKeyboardView.setEditorAction(effectiveAction, label);
    }

    public void showClipboardPanel() {
        clipboardPanel().show();
    }

    public void hideClipboardPanel() {
        if (mClipboardPanel != null) {
            mClipboardPanel.hide();
        }
    }

    public void toggleClipboardPanel() {
        ClipboardPanelController panel = clipboardPanel();
        if (panel.isShowing()) {
            panel.hide();
        } else {
            panel.show();
        }
    }

    private ClipboardPanelController clipboardPanel() {
        if (mClipboardPanel == null) {
            mClipboardPanel = new ClipboardPanelController(new ClipboardPanelController.Host() {
                @Nullable
                @Override
                public FrameLayout keyboardViewHost() {
                    return mKeyboardWrapper;
                }

                @Nullable
                @Override
                public View keyboardView() {
                    return mKeyboardView;
                }

                @Override
                public boolean isCard() {
                    return false;
                }

                @Override
                public boolean isReducedMotionEnabled() {
                    return false;
                }

                @NonNull
                @Override
                public ClipboardPanelView.Palette palette() {
                    String theme = mPreferences != null ? mPreferences.getInAppKeyboardTheme() : "system";
                    Context context = TermuxInputMethodService.this;
                    int surfaceColor;
                    Theme.Palette p;
                    if (InAppKeyboardPaletteFactory.isSolidTheme(theme)) {
                        surfaceColor = InAppKeyboardPaletteFactory.getSolidBackgroundColor(context, theme);
                        p = InAppKeyboardPaletteFactory.createSolid(context, theme);
                    } else {
                        surfaceColor = InAppKeyboardPaletteFactory.resolveDockGlassBaseColor(context) | 0xFF000000;
                        p = InAppKeyboardPaletteFactory.createGlass(context, theme,
                            com.termux.app.chrome.GlassLook.of(mPreferences));
                    }
                    int onSurface = p != null && p.labelColor != 0 ? p.labelColor : 0xFFFFFFFF;
                    int onSurfaceVariant = p != null && p.subLabelColor != 0 ? p.subLabelColor : 0x88FFFFFF;
                    int accent = p != null && p.actionKeyBackground != 0 ? p.actionKeyBackground : 0xFF38BDF8;
                    return new ClipboardPanelView.Palette(surfaceColor, onSurface, onSurfaceVariant, accent);
                }

                @Override
                public void pasteFromHistory(@NonNull String text) {
                    if (text == null || text.isEmpty()) return;
                    try {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText(null, text));
                        }
                    } catch (Throwable ignored) {}
                    InputConnection ic = getCurrentInputConnection();
                    if (ic != null) {
                        ic.commitText(text, 1);
                    }
                }

                @Override
                public int defaultHeightPx() {
                    DisplayMetrics dm = getResources().getDisplayMetrics();
                    return Math.round(260f * dm.density);
                }
            }, ClipboardHistory.get(this));
        }
        return mClipboardPanel;
    }

    public void toggleVoiceTyping(boolean chooser) {
        if (mIsListeningVoice) {
            stopVoiceTyping();
            return;
        }
        startVoiceTyping(chooser);
    }

    private void startVoiceTyping(boolean chooser) {
        if (ContextCompat.checkSelfPermission(this,
                android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            FusionToast.makeText(this,
                R.string.voice_input_permission_denied, Toast.LENGTH_SHORT).show();
            try {
                Intent intent = new Intent(this, TermuxActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                intent.putExtra("request_mic_permission", true);
                startActivity(intent);
            } catch (Exception ignored) {}
            return;
        }

        // Try on-device Tai/Whisper voice engine first if model is resolved or configured
        if (!chooser && voiceUsesOnDevice()) {
            if (startOnDeviceVoiceTyping()) {
                return;
            }
        }

        // Fall back to Android SpeechRecognizer
        startAndroidSpeechRecognizer(chooser);
    }

    private boolean voiceUsesOnDevice() {
        if (mPreferences != null && mPreferences.isInAppKeyboardVoiceEngineChosen()) {
            return mPreferences.isInAppKeyboardVoiceOnDevice();
        }
        return TaiSpeechModels.resolveActive(this) != null;
    }

    private boolean startOnDeviceVoiceTyping() {
        TaiModelSpec model = TaiSpeechModels.resolveActive(this);
        if (model == null) return false;

        String modelId = model.id;
        int windowSeconds = TaiSpeechModels.windowSeconds(model);
        if (windowSeconds <= 0) {
            TaiSettings tai = new TaiSettings(this);
            windowSeconds = tai.getSttWindowSeconds();
        }

        String langSetting = mPreferences != null ? mPreferences.getInAppKeyboardVoiceLanguage() : null;
        VoiceLanguage.Choice language = VoiceLanguage.Choice.NONE;
        if (!TaiSpeechModels.isEnglishOnly(model)) {
            VoiceLanguage.Resolution resolution = VoiceLanguage.resolve(langSetting, null, Locale.getDefault());
            language = VoiceLanguage.Choice.forWhisper(resolution);
        }

        VoiceInputSession.Config config = new VoiceInputSession.Config(
            modelId,
            language.forced,
            language.hint,
            mPreferences != null ? mPreferences.getInAppKeyboardVoicePauseMs() : 600,
            windowSeconds,
            mPreferences != null ? mPreferences.getInAppKeyboardVoiceSilenceTimeoutMs() : 0,
            mPreferences != null && mPreferences.isInAppKeyboardVoiceSoundsEnabled(),
            mPreferences != null && mPreferences.isInAppKeyboardHapticsEnabled(),
            VoiceMicSensitivity.NORMAL
        );

        VoiceInputSession session = new VoiceInputSession(this, config, new VoiceInputSession.Host() {
            @Override
            public void onListening() {
                mIsListeningVoice = true;
                if (mKeyboardView != null) {
                    mKeyboardView.setVoiceTypingActive(true);
                }
                FusionToast.makeText(TermuxInputMethodService.this,
                    R.string.voice_input_listening, Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onSegmentCaptured() {}

            @Override
            public void onSegmentSettled() {}

            @Override
            public void onSpeechReady() {}

            @Override
            public void onLevel(float rms, boolean voiced, float noiseFloor) {}

            @Override
            public void onSpeechLanguage(@NonNull String iso, boolean differsFromHint) {}

            @Override
            public void onTranscript(@NonNull String text) {
                commitVoiceTranscript(text);
            }

            @Override
            public void onDraining() {}

            @Override
            public void onFailure(@NonNull String code, @NonNull String message, boolean anyTranscriptDelivered) {
                stopVoiceTyping();
                if (!anyTranscriptDelivered) {
                    // Try android speech recognizer fallback
                    startAndroidSpeechRecognizer(false);
                } else {
                    FusionToast.makeText(TermuxInputMethodService.this, message, Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onEnded(@NonNull VoiceInputSession.EndReason reason) {
                stopVoiceTyping();
            }
        });

        if (!session.start()) {
            return false;
        }

        mVoiceInputSession = session;
        return true;
    }

    private void commitVoiceTranscript(@NonNull String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic != null && text != null && !text.isEmpty()) {
            CharSequence before = null;
            try {
                before = ic.getTextBeforeCursor(1, 0);
            } catch (Exception ignored) {}
            if (before != null && before.length() > 0) {
                char last = before.charAt(before.length() - 1);
                if (!Character.isWhitespace(last) && last != '(' && last != '[' && last != '{') {
                    text = " " + text;
                }
            }
            ic.commitText(text, 1);
        }
    }

    private void startAndroidSpeechRecognizer(boolean chooser) {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            FusionToast.makeText(this,
                R.string.voice_typing_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            destroySpeechRecognizer();

            boolean created = false;
            if (!chooser && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
                try {
                    mSpeechRecognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
                    created = true;
                } catch (Throwable t) {
                    mSpeechRecognizer = null;
                }
            }
            if (!created || mSpeechRecognizer == null) {
                mSpeechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            }

            mSpeechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    mIsListeningVoice = true;
                    if (mKeyboardView != null) {
                        mKeyboardView.setVoiceTypingActive(true);
                    }
                    FusionToast.makeText(TermuxInputMethodService.this,
                        R.string.voice_input_listening, Toast.LENGTH_SHORT).show();
                }

                @Override
                public void onBeginningOfSpeech() {}

                @Override
                public void onRmsChanged(float rmsdB) {}

                @Override
                public void onBufferReceived(byte[] buffer) {}

                @Override
                public void onEndOfSpeech() {
                    mIsListeningVoice = false;
                    if (mKeyboardView != null) {
                        mKeyboardView.setVoiceTypingActive(false);
                    }
                }

                @Override
                public void onError(int error) {
                    mIsListeningVoice = false;
                    if (mKeyboardView != null) {
                        mKeyboardView.setVoiceTypingActive(false);
                    }
                    destroySpeechRecognizer();
                    if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        FusionToast.makeText(TermuxInputMethodService.this,
                            R.string.voice_typing_unavailable, Toast.LENGTH_SHORT).show();
                    }
                }

                @Override
                public void onResults(Bundle results) {
                    mIsListeningVoice = false;
                    if (mKeyboardView != null) {
                        mKeyboardView.setVoiceTypingActive(false);
                    }
                    if (results != null) {
                        ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (matches != null && !matches.isEmpty()) {
                            commitVoiceTranscript(matches.get(0));
                        }
                    }
                    destroySpeechRecognizer();
                }

                @Override
                public void onPartialResults(Bundle partialResults) {}

                @Override
                public void onEvent(int eventType, Bundle params) {}
            });

            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());

            String lang = mPreferences != null ? mPreferences.getInAppKeyboardVoiceLanguage() : null;
            if (lang != null && !lang.isEmpty() && !"auto".equalsIgnoreCase(lang) && !"fallback".equalsIgnoreCase(lang)) {
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
            }

            mSpeechRecognizer.startListening(intent);
            mIsListeningVoice = true;
            if (mKeyboardView != null) {
                mKeyboardView.setVoiceTypingActive(true);
            }
        } catch (Exception e) {
            mIsListeningVoice = false;
            if (mKeyboardView != null) {
                mKeyboardView.setVoiceTypingActive(false);
            }
            destroySpeechRecognizer();
            FusionToast.makeText(this,
                R.string.voice_typing_unavailable, Toast.LENGTH_SHORT).show();
        }
    }

    public void stopVoiceTyping() {
        mIsListeningVoice = false;
        if (mKeyboardView != null) {
            mKeyboardView.setVoiceTypingActive(false);
        }
        if (mVoiceInputSession != null) {
            try {
                if (!mVoiceInputSession.isStopRequested()) {
                    mVoiceInputSession.stop(VoiceInputSession.EndReason.USER);
                }
            } catch (Exception ignored) {}
            mVoiceInputSession = null;
        }
        if (mSpeechRecognizer != null) {
            try {
                mSpeechRecognizer.stopListening();
            } catch (Exception ignored) {}
            destroySpeechRecognizer();
        }
    }

    private void destroySpeechRecognizer() {
        if (mSpeechRecognizer != null) {
            try {
                mSpeechRecognizer.cancel();
                mSpeechRecognizer.destroy();
            } catch (Exception ignored) {}
            mSpeechRecognizer = null;
        }
    }

    @Nullable
    private Typeface loadLabelFont() {
        if (mPreferences == null) return null;
        String fontPath = mPreferences.getInAppKeyboardFontPath();
        if (fontPath == null || fontPath.isEmpty()) return null;
        File file = new File(fontPath);
        if (file.isFile()) {
            try {
                return FileTypefaces.load(file);
            } catch (RuntimeException ignored) {}
        }
        return null;
    }
}
