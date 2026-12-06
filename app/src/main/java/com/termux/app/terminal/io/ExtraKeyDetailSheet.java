package com.termux.app.terminal.io;

import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.TextViewCompat;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.bottomsheet.BottomSheetDragHandleView;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.shape.MaterialShapeDrawable;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.termux.R;
import com.termux.app.TermuxActivity;
import com.termux.app.material.M3;
import com.termux.shared.termux.extrakeys.ExtraKeysConstants;
import com.termux.shared.termux.font.NerdFontSpans;

/**
 * Everything about one key, in a bottom sheet over the editor page: what a tap does, what a swipe
 * up does, and the label each of them shows. Edits land on the draft {@link ExtraKeysLayoutModel.Key}
 * as they happen and the page is told after each one, so its live row keeps up while the sheet is
 * open. Removing the key is the one action that closes the sheet by itself.
 */
public final class ExtraKeyDetailSheet {

    /** How the sheet reports back to the page that owns the draft. */
    public interface Host {
        /** The key changed; redraw whatever shows it. */
        void onKeyChanged();

        /** The user asked for this key to go. */
        void onRemoveKey();
    }

    private final Context context;
    private final ExtraKeysLayoutModel.Key key;
    private final ExtraKeysConstants.ExtraKeyDisplayMap displayMap;
    private final Host host;
    private final float density;

    private final int colorText;
    private final int colorSubtle;
    private final int colorCap;
    private final int colorError;

    private BottomSheetDialog dialog;
    private LinearLayout body;
    private TextView headerCap;
    private TextView headerTitle;
    private TextView headerDetail;
    @Nullable private Runnable onDismissListener;

    public void setOnDismissListener(@Nullable Runnable onDismiss) {
        this.onDismissListener = onDismiss;
        if (dialog != null) {
            dialog.setOnDismissListener(d -> {
                if (onDismissListener != null) onDismissListener.run();
            });
        }
    }

    public ExtraKeyDetailSheet(@NonNull Context context, @NonNull ExtraKeysLayoutModel.Key key,
                               @NonNull ExtraKeysConstants.ExtraKeyDisplayMap displayMap,
                               @NonNull Host host) {
        this.context = context;
        this.key = key;
        this.displayMap = displayMap;
        this.host = host;
        this.density = context.getResources().getDisplayMetrics().density;
        this.colorText = M3.onSurface(context);
        this.colorSubtle = M3.onSurfaceVariant(context);
        this.colorCap = M3.color(context,
            com.google.android.material.R.attr.colorSurfaceContainerHighest,
            com.google.android.material.R.color.m3_sys_color_dark_surface_container_highest);
        this.colorError = M3.error(context);
    }

    public void show() {
        dialog = new BottomSheetDialog(context);
        LinearLayout root = column();
        root.setPadding(dp(20), 0, dp(20), dp(8));
        root.addView(new BottomSheetDragHandleView(context), new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(header());

        body = column();
        ScrollView scroller = new ScrollView(context);
        scroller.addView(body);
        scroller.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroller);
        renderBody();

        root.addView(actions());

        dialog.setContentView(root);
        BottomSheetBehavior<?> behavior = dialog.getBehavior();
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        behavior.setSkipCollapsed(true);
        dialog.setOnDismissListener(d -> {
            if (onDismissListener != null) onDismissListener.run();
        });
        dialog.show();
    }

    /** Cap, action title and identifier; retitled in place as the fields below change. */
    private View header() {
        LinearLayout header = row();
        header.setPadding(0, dp(8), 0, dp(12));
        headerCap = cap(64, 44, 20);
        header.addView(headerCap);

        LinearLayout titles = column();
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.setMarginStart(dp(16));
        titles.setLayoutParams(titleParams);
        headerTitle = new TextView(context);
        headerTitle.setTextAppearance(
            com.google.android.material.R.style.TextAppearance_Material3_TitleMedium);
        headerTitle.setTextColor(colorText);
        headerTitle.setMaxLines(2);
        headerTitle.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(headerTitle);
        headerDetail = new TextView(context);
        headerDetail.setTextAppearance(
            com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        headerDetail.setTextColor(colorSubtle);
        headerDetail.setSingleLine(true);
        headerDetail.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        titles.addView(headerDetail);
        header.addView(titles);
        refreshHeader();
        return header;
    }

    private void refreshHeader() {
        headerCap.setText(NerdFontSpans.span(context, ExtraKeyActionLabels.capText(key, displayMap)));
        headerTitle.setText(ExtraKeyActionLabels.title(context, key));
        String detail = ExtraKeyActionLabels.detail(key);
        headerDetail.setText(detail == null ? "" : detail);
        headerDetail.setVisibility(detail == null ? View.GONE : View.VISIBLE);
    }

    /** The editable part. Rebuilt whenever an action changes; label typing updates in place. */
    private void renderBody() {
        body.removeAllViews();

        body.addView(sectionLabel(context.getString(R.string.settings_extra_keys_sheet_tap)));
        body.addView(selectorRow(ExtraKeyActionLabels.title(context, key), null, () ->
            openActionPicker(picked -> {
                key.key = picked.key;
                key.macro = picked.macro;
                // The label follows the action: a tool arrives with its title, a plain key with
                // none, and the field below is right there for anyone who wants their own.
                key.display = picked.display;
                if (TermuxActivity.isDefaultLauncherToolKey(picked.key)
                        || (picked.key != null && (picked.key.startsWith("app:") || ExtraKeyActionLabels.isNamedKey(picked.key)))) {
                    key.target = null;
                    key.env = null;
                }
                changed(true);
            })));
        body.addView(commandField("Command / Script / Key", "e.g. htop, clear, ./script.sh, ESC", key));
        body.addView(labelField(context.getString(R.string.settings_extra_keys_sheet_label),
            context.getString(R.string.settings_extra_keys_sheet_label_hint), key));

        boolean isCustomScriptOrShell = key.key != null && !key.key.isEmpty()
            && !TermuxActivity.isDefaultLauncherToolKey(key.key)
            && !key.key.startsWith("app:")
            && !ExtraKeyActionLabels.isNamedKey(key.key)
            && !"AIRPLANE".equalsIgnoreCase(key.key)
            && !com.termux.app.FusionPublicIpHelper.isPublicIpKey(key.key)
            && !com.termux.app.FusionAndroidFakerHelper.isRandomFakerKey(key.key)
            && !"BOOST".equalsIgnoreCase(key.key)
            && !"KEYBOARD".equalsIgnoreCase(key.key)
            && !key.key.startsWith("tool:backup.");

        if (isCustomScriptOrShell) {
            body.addView(sectionLabel("Target Eksekusi & Lingkungan OS"));
            String targetDesc;
            if (key.isBackground()) {
                targetDesc = "⚡ Background (Latar Belakang)";
            } else if (key.isForeground()) {
                targetDesc = "🖥️ Foreground (Tab Baru di Kanvas Tengah)";
            } else {
                targetDesc = "💻 Tab Aktif (Inline)";
            }
            body.addView(selectorRow("Mode: " + targetDesc, null, () -> {
                final String[] modeNames = new String[]{
                    "⚡ Background (Latar Belakang - Tanpa Terminal)",
                    "🖥️ Foreground (Tab Baru di Kanvas Tengah)",
                    "💻 Tab Aktif (Inline - Kirim ke Sesi Aktif)"
                };
                final String[] modeKeys = new String[]{
                    "background",
                    "foreground",
                    "inline"
                };
                int curIdx = 0;
                if (key.isForeground()) curIdx = 1;
                else if ("inline".equalsIgnoreCase(key.target)) curIdx = 2;

                new com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
                    .setTitle("Pilih Mode Eksekusi")
                    .setSingleChoiceItems(modeNames, curIdx, (d, which) -> {
                        key.target = modeKeys[which];
                        d.dismiss();
                        changed(true);
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            }));

            if (key.isForeground() || key.isBackground()) {
                String envDesc;
                String curEnv = key.getResolvedEnv();
                if ("chroot".equalsIgnoreCase(curEnv)) envDesc = "🐉 Kali NetHunter Chroot";
                else if ("droidspaces".equalsIgnoreCase(curEnv)) envDesc = "📦 Droidspaces Container (Ubuntu)";
                else if ("proot".equalsIgnoreCase(curEnv)) envDesc = "🐧 PRoot Distro";
                else if ("native".equalsIgnoreCase(curEnv)) envDesc = "💻 Native Termux";
                else envDesc = "⚡ Auto-Detect (Chroot / PRoot / Native)";

                body.addView(selectorRow("Lingkungan: " + envDesc, null, () -> {
                    final String[] envNames = new String[]{
                        "⚡ Auto-Detect (Chroot / PRoot / Native) [Default]",
                        "🐉 Kali NetHunter Chroot",
                        "📦 Droidspaces Container (Ubuntu)",
                        "🐧 PRoot Distro",
                        "💻 Native Termux"
                    };
                    final String[] envKeys = new String[]{
                        "auto",
                        "chroot",
                        "droidspaces",
                        "proot",
                        "native"
                    };
                    new com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
                        .setTitle("Pilih Lingkungan Eksekusi")
                        .setItems(envNames, (d, which) -> {
                            key.env = envKeys[which];
                            changed(true);
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
                }));
            }
        } else if (TermuxActivity.isDefaultLauncherToolKey(key.key)) {
            key.target = null;
            key.env = null;
            body.addView(sectionLabel("Tipe Aksi"));
            body.addView(selectorRow("⚙️ Fitur Default Launcher (Natif)", null, () -> openActionPicker(picked -> {
                key.key = picked.key;
                key.macro = picked.macro;
                key.display = picked.display;
                key.target = null;
                key.env = null;
                changed(true);
            })));
        } else if (key.key != null && key.key.startsWith("app:")) {
            key.target = null;
            key.env = null;
            body.addView(sectionLabel("Tipe Aksi"));
            body.addView(selectorRow("📱 Aplikasi Android (Natif)", null, () -> openActionPicker(picked -> {
                key.key = picked.key;
                key.macro = picked.macro;
                key.display = picked.display;
                key.target = null;
                key.env = null;
                changed(true);
            })));
        }

        body.addView(sectionLabel(context.getString(R.string.settings_extra_keys_color)));
        body.addView(ExtraKeyColorSwatches.build(context, key.color, role -> {
            key.color = role;
            changed(false);
        }));

        body.addView(sectionLabel(context.getString(R.string.settings_extra_keys_sheet_swipe_up)));
        if (key.popup == null) {
            body.addView(selectorRow(context.getString(R.string.settings_extra_keys_sheet_none),
                null, () -> openActionPicker(picked -> {
                    key.popup = picked;
                    changed(true);
                })));
        } else {
            final ExtraKeysLayoutModel.Key popup = key.popup;
            body.addView(selectorRow(ExtraKeyActionLabels.title(context, popup), () -> {
                key.popup = null;
                changed(true);
            }, () -> openActionPicker(picked -> {
                key.popup = picked;
                changed(true);
            })));
            body.addView(commandField("Swipe Command / Script / Key", "e.g. htop, clear, ./script.sh, ESC", popup));
            body.addView(labelField(context.getString(R.string.settings_extra_keys_sheet_swipe_label),
                context.getString(R.string.settings_extra_keys_sheet_swipe_label_hint), popup));
        }
    }

    private void changed(boolean rebuild) {
        refreshHeader();
        host.onKeyChanged();
        if (rebuild) renderBody();
    }

    private View actions() {
        LinearLayout actions = row();
        actions.setPadding(0, dp(12), 0, dp(8));
        MaterialButton remove = new MaterialButton(context, null,
            androidx.appcompat.R.attr.borderlessButtonStyle);
        remove.setText(R.string.settings_extra_keys_sheet_remove);
        remove.setTextColor(colorError);
        remove.setOnClickListener(v -> {
            dialog.dismiss();
            host.onRemoveKey();
        });
        actions.addView(remove);

        View spacer = new View(context);
        actions.addView(spacer, new LinearLayout.LayoutParams(0, 0, 1f));

        MaterialButton done = new MaterialButton(context);
        done.setText(R.string.settings_extra_keys_sheet_done);
        done.setOnClickListener(v -> dialog.dismiss());
        actions.addView(done);
        return actions;
    }

    /** One sheet at a time: this one hides while a picker is up and returns when it closes. */
    private void openActionPicker(@NonNull ExtraKeyActionPicker.OnPicked onPicked) {
        dialog.hide();
        ExtraKeyActionPicker.show(context, onPicked, () -> dialog.show());
    }

    private void openGlyphPicker(@NonNull EditText field) {
        dialog.hide();
        ExtraKeyGlyphPicker.show(context, field.getText().toString(), glyph -> {
            Editable text = field.getText();
            int start = clampToText(field.getSelectionStart(), text.length());
            int end = clampToText(field.getSelectionEnd(), text.length());
            text.replace(Math.min(start, end), Math.max(start, end), glyph);
        }, () -> dialog.show());
    }

    /** An unfocused field reports a -1 selection, which {@code replace} would throw on. */
    private static int clampToText(int index, int length) {
        return index < 0 ? length : Math.min(index, length);
    }

    /**
     * A label field with the glyph catalogue beside it. Typing writes straight to the key and
     * retitles the header; the page redraws its row on every change too.
     */
    private View labelField(@NonNull String label, @NonNull String hint,
                            @NonNull ExtraKeysLayoutModel.Key target) {
        LinearLayout fieldRow = row();
        fieldRow.setPadding(0, dp(4), 0, dp(4));

        TextInputLayout fieldLayout = new TextInputLayout(context);
        fieldLayout.setHint(hint);
        TextInputEditText field = new TextInputEditText(fieldLayout.getContext());
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setContentDescription(label);
        fieldLayout.addView(field, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (target.display != null) field.setText(NerdFontSpans.span(context, target.display));
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                NerdFontSpans.applyTo(context, s);
                String text = s.toString().trim();
                target.display = text.isEmpty() ? null : text;
                changed(false);
            }
        });
        fieldLayout.setLayoutParams(new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        fieldRow.addView(fieldLayout);

        MaterialButton glyphs = new MaterialButton(context, null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle);
        glyphs.setText("Ω");
        glyphs.setContentDescription(context.getString(R.string.settings_extra_keys_glyph_insert));
        glyphs.setMinWidth(dp(56));
        glyphs.setOnClickListener(v -> openGlyphPicker(field));
        LinearLayout.LayoutParams glyphParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glyphParams.setMarginStart(dp(8));
        glyphs.setLayoutParams(glyphParams);
        fieldRow.addView(glyphs);
        return fieldRow;
    }

    /**
     * A text field for directly entering or editing a custom shell command, script, or key spec.
     */
    private View commandField(@NonNull String label, @NonNull String hint,
                              @NonNull ExtraKeysLayoutModel.Key target) {
        LinearLayout fieldRow = row();
        fieldRow.setPadding(0, dp(4), 0, dp(4));

        TextInputLayout fieldLayout = new TextInputLayout(context);
        fieldLayout.setHint(hint);
        TextInputEditText field = new TextInputEditText(fieldLayout.getContext());
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setContentDescription(label);
        fieldLayout.addView(field, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        String raw = target.key;
        boolean hasEnter = raw != null && raw.endsWith("\n");
        String displayCommand = (hasEnter && raw.length() > 1) ? raw.substring(0, raw.length() - 1) : (raw == null ? "" : raw);
        field.setText(displayCommand);

        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String val = s.toString().trim();
                if (!val.isEmpty()) {
                    if (hasEnter || (!ExtraKeyActionLabels.isNamedKey(val) && !val.startsWith("tool:"))) {
                        target.key = val.endsWith("\n") ? val : (val + "\n");
                    } else {
                        target.key = val;
                    }
                } else {
                    target.key = "";
                }
                refreshHeader();
                host.onKeyChanged();
            }
        });

        fieldLayout.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        fieldRow.addView(fieldLayout);

        MaterialButton browseBtn = new MaterialButton(context, null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle);
        browseBtn.setText("📁");
        browseBtn.setContentDescription("Pilih Berkas Script");
        browseBtn.setMinWidth(dp(56));
        browseBtn.setOnClickListener(v -> {
            dialog.hide();
            FusionScriptFilePickerSheet.show(context, pickedKey -> {
                target.key = pickedKey.key;
                if (pickedKey.display != null && (target.display == null || target.display.isEmpty())) {
                    target.display = pickedKey.display;
                }
                if (pickedKey.target != null) target.target = pickedKey.target;
                if (pickedKey.env != null) target.env = pickedKey.env;
                changed(true);
                dialog.show();
            });
        });
        LinearLayout.LayoutParams browseParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        browseParams.setMarginStart(dp(8));
        browseBtn.setLayoutParams(browseParams);
        fieldRow.addView(browseBtn);

        return fieldRow;
    }

    /** A tappable value row with a trailing chevron, and an optional clear control before it. */
    private View selectorRow(@NonNull String value, @Nullable Runnable onClear,
                             @Nullable Runnable onClick) {
        MaterialCardView card = M3.clickableCard(context, onClick != null);
        if (onClick != null) {
            card.setOnClickListener(v -> onClick.run());
        } else {
            card.setClickable(false);
            card.setFocusable(false);
        }
        LinearLayout rowView = row();
        rowView.setMinimumHeight(dp(52));
        rowView.setPaddingRelative(dp(14), dp(6), dp(8), dp(6));
        card.addView(rowView);

        TextView valueView = new TextView(context);
        valueView.setText(value);
        M3.textAppearance(valueView, com.google.android.material.R.attr.textAppearanceBodyLarge);
        valueView.setTextColor(colorText);
        valueView.setMaxLines(2);
        valueView.setEllipsize(TextUtils.TruncateAt.END);
        rowView.addView(valueView, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (onClear != null) {
            MaterialButton clear = new MaterialButton(context, null,
                com.google.android.material.R.attr.materialIconButtonStyle);
            clear.setIconResource(R.drawable.ic_symbol_close);
            clear.setIconTint(android.content.res.ColorStateList.valueOf(colorSubtle));
            clear.setContentDescription(context.getString(
                R.string.settings_extra_keys_sheet_clear_swipe_up));
            clear.setOnClickListener(v -> onClear.run());
            rowView.addView(clear, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        if (onClick != null) {
            TextView chevron = new TextView(context);
            chevron.setText("›");
            M3.textAppearance(chevron, com.google.android.material.R.attr.textAppearanceTitleLarge);
            chevron.setTextColor(colorSubtle);
            chevron.setPadding(dp(6), 0, dp(6), 0);
            rowView.addView(chevron);
        }
        return card;
    }

    private TextView sectionLabel(@NonNull String text) {
        TextView view = new TextView(context);
        view.setText(text);
        M3.textAppearance(view, com.google.android.material.R.attr.textAppearanceLabelLarge);
        view.setTextColor(colorSubtle);
        view.setPaddingRelative(dp(2), dp(14), 0, dp(6));
        return view;
    }

    /** A key cap drawn the way the list draws one, at the size the header wants. */
    private TextView cap(int widthDp, int heightDp, int maxSp) {
        TextView view = new TextView(context);
        view.setGravity(Gravity.CENTER);
        view.setTextColor(colorText);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setPadding(dp(6), 0, dp(6), 0);
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(view, 10,
            maxSp, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        MaterialShapeDrawable background = M3.surface(context,
            com.google.android.material.R.attr.shapeAppearanceCornerMedium, colorCap);
        view.setBackground(background);
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(widthDp), dp(heightDp)));
        return view;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private int dp(float dp) {
        return Math.round(dp * density);
    }
}
