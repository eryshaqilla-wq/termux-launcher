package com.termux.app.terminal.io;

import android.content.Context;
import android.os.Build;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDragHandleView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.termux.R;
import com.termux.app.material.M3;
import com.termux.launcherctl.LauncherToolRegistry;
import com.termux.shared.termux.extrakeys.ExtraKeysConstants;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The one place a key's action is chosen, shared by the extra-keys row editor and reusable by any
 * later surface that binds an action (bindings editor, keyboard layout editor).
 *
 * <p>It offers the same three vocabularies the row already accepts: terminal keys
 * ({@link ExtraKeysConstants#PRIMARY_KEY_CODES_FOR_STRINGS}), launcher actions from
 * {@link LauncherToolRegistry} written as {@code tool:<name>[:arg=value]}, and literal text or a
 * macro. Registry actions are listed rather than typed because {@code tool:} specs are otherwise
 * only discoverable from the web wiki.
 *
 * <p>The caller may pass an {@code onClosed} runnable, invoked exactly once when the picker (and
 * any follow-up argument prompt) is gone — the row editor hides its own sheet while the picker is
 * up so two sheets never stack (F-05).
 */
public final class ExtraKeyActionPicker {

    /** What the picker hands back: the value to store plus a display suggestion. */
    public interface OnPicked {
        void onPicked(@NonNull ExtraKeysLayoutModel.Key key);
    }

    private final Context context;
    private final float density;
    private final int colorText;
    private final int colorSubtle;

    @Nullable private Runnable onClosed;
    /** True while an argument prompt owns the close callback instead of the picker sheet. */
    private boolean handedOffToPrompt;

    public ExtraKeyActionPicker(@NonNull Context context) {
        this.context = context;
        this.density = context.getResources().getDisplayMetrics().density;
        this.colorText = M3.onSurface(context);
        this.colorSubtle = M3.onSurfaceVariant(context);
    }

    public static void show(@NonNull Context context, @NonNull OnPicked onPicked) {
        show(context, onPicked, null);
    }

    public static void show(@NonNull Context context, @NonNull OnPicked onPicked,
                            @Nullable Runnable onClosed) {
        ExtraKeyActionPicker picker = new ExtraKeyActionPicker(context);
        picker.onClosed = onClosed;
        picker.open(onPicked);
    }

    public void open(@NonNull OnPicked onPicked) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        LinearLayout root = column();
        root.setPadding(pad(20), 0, pad(20), 0);
        root.addView(new BottomSheetDragHandleView(context), new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Fixed header: back arrow + title, then the sticky search field. Only results scroll.
        LinearLayout headerRow = row();
        MaterialButton back = new MaterialButton(context, null,
            com.google.android.material.R.attr.materialIconButtonStyle);
        back.setIconResource(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        back.setContentDescription(context.getString(R.string.settings_extra_keys_action_back));
        back.setOnClickListener(v -> dialog.dismiss());
        headerRow.addView(back);
        TextView titleView = title(context.getString(
            R.string.settings_extra_keys_action_picker_title));
        headerRow.addView(titleView);
        root.addView(headerRow);

        LinearLayout searchRow = row();
        TextInputLayout searchLayout = new TextInputLayout(context);
        searchLayout.setEndIconMode(TextInputLayout.END_ICON_CLEAR_TEXT);
        searchLayout.setHint(context.getString(R.string.settings_extra_keys_action_search_hint));
        TextInputEditText search = new TextInputEditText(searchLayout.getContext());
        search.setSingleLine(true);
        searchLayout.addView(search, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        searchLayout.setLayoutParams(new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        searchRow.addView(searchLayout);
        root.addView(searchRow);

        LinearLayout results = column();
        ScrollView scroller = new ScrollView(context);
        scroller.addView(results);
        scroller.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        scroller.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                bottom = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.ime()).bottom;
            } else {
                bottom = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(0, 0, 0, bottom);
            return insets;
        });
        root.addView(scroller);

        OnPicked pick = key -> {
            dialog.dismiss();
            onPicked.onPicked(key);
        };
        renderResults(results, "", pick, dialog, onPicked);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                renderResults(results, s.toString(), pick, dialog, onPicked);
                scroller.scrollTo(0, 0);
            }
        });

        dialog.setContentView(root);
        View sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (sheet != null) {
            ViewGroup.LayoutParams params = sheet.getLayoutParams();
            if (params != null) {
                params.height = ViewGroup.LayoutParams.MATCH_PARENT;
                sheet.setLayoutParams(params);
            }
        }
        BottomSheetBehavior<?> behavior = dialog.getBehavior();
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        behavior.setSkipCollapsed(true);
        dialog.setOnDismissListener(d -> {
            if (!handedOffToPrompt && onClosed != null) onClosed.run();
        });
        dialog.show();
    }

    private void renderResults(@NonNull LinearLayout results, @NonNull String query,
                               @NonNull OnPicked pick, @NonNull BottomSheetDialog dialog,
                               @NonNull OnPicked rawOnPicked) {
        results.removeAllViews();
        String needle = query.trim().toLowerCase(Locale.ROOT);

        if (!needle.isEmpty()) {
            // Anything typed is also usable as-is: the literal always leads the results (F-10),
            // a space-separated value can additionally become a macro.
            String typed = query.trim();
            results.addView(entry(
                "Run command: \"" + typed + "\"",
                "Runs '" + typed + "' in terminal with Enter",
                () -> pick.onPicked(new ExtraKeysLayoutModel.Key(typed.endsWith("\n") ? typed : (typed + "\n"), false, typed, null))));
            results.addView(entry(
                context.getString(R.string.settings_extra_keys_action_send_text, typed), null,
                () -> pick.onPicked(new ExtraKeysLayoutModel.Key(typed))));
            if (typed.contains(" ")) {
                results.addView(entry(typed,
                    context.getString(R.string.settings_extra_keys_action_macro_summary),
                    () -> pick.onPicked(
                        new ExtraKeysLayoutModel.Key(typed, true, null, null))));
            }
        }

        // The row's modifier toggles are not terminal key codes, so they were unreachable here
        // except by typing the name and choosing "send as text" (issue #22).
        renderNamedKeys(results, context.getString(R.string.settings_extra_keys_action_modifiers),
            ExtraKeysPresets.MODIFIER_KEYS, needle, pick);

        List<String> keys = new ArrayList<>(
            ExtraKeysConstants.PRIMARY_KEY_CODES_FOR_STRINGS.keySet());
        // Natural order so F1..F9 precede F10..F12 (F-11).
        Collections.sort(keys, ExtraKeyActionPicker::compareNatural);
        boolean headerWritten = false;
        for (String key : keys) {
            if (!matches(key, needle)) continue;
            if (!headerWritten) {
                results.addView(header(context.getString(R.string.settings_extra_keys_action_keys)));
                headerWritten = true;
            }
            results.addView(entry(key, null,
                () -> pick.onPicked(new ExtraKeysLayoutModel.Key(key))));
        }

        renderNamedKeys(results, context.getString(R.string.settings_extra_keys_action_row_keys),
            ExtraKeysPresets.ROW_KEYS, needle, pick);

        // Script / Program File Picker
        if (needle.isEmpty() || matches("script", needle) || matches("file", needle) || matches("program", needle) || matches("berkas", needle)) {
            results.addView(entry("📁 Pilih Script / Program (File Picker)",
                "Jelajahi berkas .sh, .py, .cjs, binary di sistem dan buat shortcut",
                () -> {
                    dialog.dismiss();
                    FusionScriptFilePickerSheet.show(context, rawOnPicked::onPicked);
                }));
        }

        // System Fast Tools
        if (needle.isEmpty() || matches("airplane", needle) || matches("mode pesawat", needle) || matches("pesawat", needle)) {
            results.addView(entry("✈️ Mode Pesawat", "Toggle Mode Pesawat (Auto Root / Shizuku / Non-root)", () -> {
                ExtraKeysLayoutModel.Key airplaneKey = new ExtraKeysLayoutModel.Key("AIRPLANE", false, "✈️", null);
                pick.onPicked(airplaneKey);
            }));
        }
        if (needle.isEmpty() || matches("ip", needle) || matches("public ip", needle) || matches("external", needle) || matches("eksternal", needle)) {
            results.addView(entry("IP Eksternal", "Tampilkan kode negara & IP publik (mis. ID 103.x.x.x); ketuk untuk refresh & salin", () -> {
                ExtraKeysLayoutModel.Key ipKey = new ExtraKeysLayoutModel.Key(
                    com.termux.app.FusionPublicIpHelper.ACTION_PUBLIC_IP, false, null, null);
                pick.onPicked(ipKey);
            }));
        }
        if (needle.isEmpty() || matches("faker", needle) || matches("random", needle) || matches("spoof", needle) || matches("imei", needle)) {
            boolean isRoot = com.termux.app.FusionBackupSlotHelper.isRootAvailable();
            if (!isRoot) {
                results.addView(disabledEntry("Random Faker", "Acak profil HP & ID Android Faker dari DB bawaan (Perlu Root)", "Non-Root"));
            } else if (com.termux.app.FusionAndroidFakerHelper.isFakerInstalled(context)) {
                results.addView(entry("Random Faker", "Acak profil HP & ID Android Faker dari DB bawaan tanpa buka app", () -> {
                    ExtraKeysLayoutModel.Key fakerKey = new ExtraKeysLayoutModel.Key(
                        com.termux.app.FusionAndroidFakerHelper.ACTION_RANDOM_FAKER, false, "Faker", null);
                    pick.onPicked(fakerKey);
                }));
            } else {
                results.addView(disabledEntry("Random Faker", "Acak profil HP & ID Android Faker tanpa buka app", "Belum terpasang"));
            }
        }

        // Backup Profile Slots (.backup)
        if (needle.isEmpty() || matches("slot", needle) || matches("backup", needle) || matches("profile", needle)) {
            boolean isRoot = com.termux.app.FusionBackupSlotHelper.isRootAvailable();
            results.addView(header(isRoot ? "Profile Slots (.backup)" : "Profile Slots (.backup) · Wajib Root"));
            if (isRoot) {
                results.addView(entry("◀ Slot Sebelumnya", "Pindah langsung ke slot sebelumnya (.backup)", () -> {
                    ExtraKeysLayoutModel.Key prevKey = new ExtraKeysLayoutModel.Key("BACKUP_SLOT_PREV", false, "◀ Slot", null);
                    pick.onPicked(prevKey);
                }));
                results.addView(entry("Slot Picker / Aktif", "Tampilkan slot aktif & buka picker pilihan slot (.backup)", () -> {
                    ExtraKeysLayoutModel.Key pickKey = new ExtraKeysLayoutModel.Key("BACKUP_SLOT_PICK", false, "Slot", null);
                    pick.onPicked(pickKey);
                }));
                results.addView(entry("Slot Berikutnya ▶", "Pindah langsung ke slot berikutnya (.backup)", () -> {
                    ExtraKeysLayoutModel.Key nextKey = new ExtraKeysLayoutModel.Key("BACKUP_SLOT_NEXT", false, "Slot ▶", null);
                    pick.onPicked(nextKey);
                }));
            } else {
                results.addView(disabledEntry("◀ Slot Sebelumnya", "Pindah langsung ke slot sebelumnya (.backup) (Perlu Root)", "Non-Root"));
                results.addView(disabledEntry("Slot Picker / Aktif", "Tampilkan slot aktif & buka picker pilihan slot (Perlu Root)", "Non-Root"));
                results.addView(disabledEntry("Slot Berikutnya ▶", "Pindah langsung ke slot berikutnya (.backup) (Perlu Root)", "Non-Root"));
            }
        }

        Map<String, List<LauncherToolRegistry.ToolMetadata>> grouped =
            LauncherToolRegistry.getInstance().getUiToolsByCategory();
        for (Map.Entry<String, List<LauncherToolRegistry.ToolMetadata>> group : grouped.entrySet()) {
            boolean groupHeaderWritten = false;
            for (LauncherToolRegistry.ToolMetadata tool : group.getValue()) {
                // No title is what marks a tool agent-only, the same rule the command palette
                // reads: a state query has nothing to put on a key cap.
                if (tool.titleRes == 0) continue;
                // A key carries one action and no keyboard, so an action that insists on two
                // typed values can never be bound right from here.
                if (requiredArgumentCount(tool.schema) > 1) continue;
                String label = context.getString(tool.titleRes);
                String required = firstRequiredArgument(tool.schema);
                List<String> choices = enumChoices(tool.schema, required);
                if (!matches(tool.name, needle) && !matches(label, needle)
                    && !matches(group.getKey(), needle)
                    && !matchesAny(choices, needle)) continue;
                if (!groupHeaderWritten) {
                    results.addView(header(categoryHeaderTitle(group.getKey())));
                    groupHeaderWritten = true;
                }
                if (choices != null) {
                    // A fixed set of values is a row each - "Pane layout · grid" - so binding one
                    // is picking rather than typing a value the user would have to already know.
                    for (String choice : choices) {
                        String choiceLabel = label + " · " + choice;
                        results.addView(entry(choiceLabel,
                            tool.name + ":" + required + "=" + choice,
                            () -> pick.onPicked(
                                toolKey(tool.name, required, choice, choiceLabel))));
                    }
                    continue;
                }
                results.addView(entry(label, tool.name + (required == null ? "" : " · " + required),
                    () -> {
                        if (required == null) {
                            pick.onPicked(toolKey(tool.name, null, null, label));
                        } else {
                            // The picker sheet leaves before the argument prompt appears, so the
                            // two are never stacked; the prompt inherits the close callback.
                            handedOffToPrompt = true;
                            dialog.dismiss();
                            promptForArgument(tool, required, label, rawOnPicked);
                        }
                    }));
            }
        }

        // Installed Apps section
        try {
            com.termux.app.launcher.data.LauncherAppDataProvider provider =
                com.termux.app.launcher.data.LauncherAppDataProvider.getInstance(context);
            if (provider != null) {
                List<com.termux.app.launcher.model.LauncherAppEntry> allApps = provider.getAllAppsBlocking();
                if (allApps != null && !allApps.isEmpty()) {
                    boolean appHeaderWritten = false;
                    for (com.termux.app.launcher.model.LauncherAppEntry app : allApps) {
                        if (app == null || app.appRef == null) continue;
                        if (!needle.isEmpty() && !matches(app.label, needle)
                            && !matches(app.appRef.packageName, needle)) {
                            continue;
                        }
                        if (!appHeaderWritten) {
                            results.addView(header("Aplikasi Terinstall (Apps)"));
                            appHeaderWritten = true;
                        }
                        final com.termux.app.launcher.model.LauncherAppEntry pickedApp = app;
                        results.addView(entry(app.label, app.appRef.packageName, () -> {
                            ExtraKeysLayoutModel.Key key = new ExtraKeysLayoutModel.Key(
                                "app:" + pickedApp.appRef.stableId(), false, pickedApp.label, null);
                            pick.onPicked(key);
                        }));
                    }
                }
            }
        } catch (Throwable ignored) {}

        if (results.getChildCount() == 0) {
            results.addView(header(context.getString(R.string.settings_extra_keys_action_no_match)));
        }
    }

    /** A titled group of plain key names, written only when at least one matches the search. */
    private void renderNamedKeys(@NonNull LinearLayout results, @NonNull String title,
                                 @NonNull String[] names, @NonNull String needle,
                                 @NonNull OnPicked pick) {
        boolean headerWritten = false;
        for (String name : names) {
            if (!matches(name, needle)) continue;
            if (!headerWritten) {
                results.addView(header(title));
                headerWritten = true;
            }
            results.addView(entry(name, null,
                () -> pick.onPicked(new ExtraKeysLayoutModel.Key(name))));
        }
    }

    /** Tools with a required argument get one prompt; the value is folded into the key spec. */
    private void promptForArgument(@NonNull LauncherToolRegistry.ToolMetadata tool,
                                   @NonNull String argument, @NonNull String label,
                                   @NonNull OnPicked onPicked) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        LinearLayout root = column();
        root.setPadding(pad(20), 0, pad(20), pad(20));
        root.addView(new BottomSheetDragHandleView(context), new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(title(label));
        root.addView(header(argument));
        TextInputLayout inputLayout = new TextInputLayout(context);
        inputLayout.setHint(tool.name + ":" + argument + "=…");
        TextInputEditText input = new TextInputEditText(inputLayout.getContext());
        input.setSingleLine(true);
        inputLayout.addView(input, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(inputLayout);
        View confirm = entry(context.getString(android.R.string.ok), null, () -> {
            String value = input.getText().toString().trim();
            dialog.dismiss();
            onPicked.onPicked(toolKey(tool.name, argument, value.isEmpty() ? null : value, label));
        });
        root.addView(confirm);
        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            if (onClosed != null) onClosed.run();
        });
        dialog.show();
    }

    @NonNull
    private static ExtraKeysLayoutModel.Key toolKey(@NonNull String toolName,
                                                    @Nullable String argument,
                                                    @Nullable String value,
                                                    @NonNull String label) {
        String spec = "tool:" + toolName;
        if (argument != null && value != null) spec += ":" + argument + "=" + value;
        // A tool with a glyph of its own wears it; otherwise the label seeds the display text and
        // the user can shorten it in the key sheet.
        String glyph = ExtraKeyActionLabels.defaultCapGlyph(toolName);
        return new ExtraKeysLayoutModel.Key(spec, false, glyph != null ? glyph : label, null);
    }

    /** How many values a tool insists on, so the ones a key cannot supply stay out. */
    private static int requiredArgumentCount(@Nullable JSONObject schema) {
        if (schema == null) return 0;
        JSONArray required = schema.optJSONArray("required");
        return required == null ? 0 : required.length();
    }

    /** The fixed values an argument accepts, or null when it is free text. */
    @Nullable
    private static List<String> enumChoices(@Nullable JSONObject schema,
                                            @Nullable String argument) {
        if (schema == null || argument == null) return null;
        JSONObject properties = schema.optJSONObject("properties");
        JSONObject property = properties == null ? null : properties.optJSONObject(argument);
        JSONArray values = property == null ? null : property.optJSONArray("enum");
        if (values == null || values.length() == 0) return null;
        List<String> choices = new ArrayList<>(values.length());
        for (int i = 0; i < values.length(); i++) {
            String value = values.optString(i, "");
            if (!value.isEmpty()) choices.add(value);
        }
        return choices.isEmpty() ? null : choices;
    }

    private static boolean matchesAny(@Nullable List<String> candidates, @NonNull String needle) {
        if (candidates == null || needle.isEmpty()) return false;
        for (String candidate : candidates) if (matches(candidate, needle)) return true;
        return false;
    }

    @Nullable
    private static String firstRequiredArgument(@Nullable JSONObject schema) {
        if (schema == null) return null;
        JSONArray required = schema.optJSONArray("required");
        if (required == null || required.length() == 0) return null;
        String name = required.optString(0, null);
        return name == null || name.isEmpty() ? null : name;
    }

    private static boolean matches(@NonNull String candidate, @NonNull String needle) {
        return needle.isEmpty() || candidate.toLowerCase(Locale.ROOT).contains(needle);
    }

    /** Letter prefix first, numeric suffix as a number: F1..F9 before F10 (F-11). */
    private static int compareNatural(@NonNull String a, @NonNull String b) {
        int prefixCompare = alphaPart(a).compareToIgnoreCase(alphaPart(b));
        if (prefixCompare != 0) return prefixCompare;
        long numberCompare = numericSuffix(a) - numericSuffix(b);
        if (numberCompare != 0) return numberCompare < 0 ? -1 : 1;
        return a.compareTo(b);
    }

    @NonNull
    private static String alphaPart(@NonNull String value) {
        int end = value.length();
        while (end > 0 && Character.isDigit(value.charAt(end - 1))) end--;
        return value.substring(0, end);
    }

    private static long numericSuffix(@NonNull String value) {
        int start = value.length();
        while (start > 0 && Character.isDigit(value.charAt(start - 1))) start--;
        if (start == value.length()) return -1;
        try {
            return Long.parseLong(value.substring(start));
        } catch (NumberFormatException e) {
            return -1;
        }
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

    private TextView title(@NonNull String text) {
        TextView view = new TextView(context);
        view.setText(text);
        M3.textAppearance(view, com.google.android.material.R.attr.textAppearanceTitleLarge);
        view.setTextColor(colorText);
        view.setPaddingRelative(pad(4), 0, 0, 0);
        return view;
    }

    @NonNull
    private String categoryHeaderTitle(@NonNull String category) {
        if (LauncherToolRegistry.CATEGORY_IPC.equals(category)) {
            return context.getString(R.string.settings_extra_keys_category_ipc);
        }
        return category;
    }

    private TextView header(@NonNull String text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setAllCaps(true);
        M3.textAppearance(view, com.google.android.material.R.attr.textAppearanceLabelMedium);
        view.setTextColor(colorSubtle);
        view.setPadding(0, pad(12), 0, pad(4));
        return view;
    }

    /** One result: human label primary, internal identifier secondary and quieter (F-11). */
    private View entry(@NonNull String label, @Nullable String summary,
                       @NonNull Runnable onClick) {
        MaterialCardView card = M3.clickableCard(context, true);
        card.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.setMargins(0, pad(2), 0, pad(2));
        card.setLayoutParams(cardParams);

        LinearLayout entry = column();
        entry.setMinimumHeight(pad(48));
        entry.setGravity(Gravity.CENTER_VERTICAL);
        entry.setPadding(pad(12), pad(8), pad(12), pad(8));
        card.addView(entry);

        TextView primary = new TextView(context);
        primary.setText(label);
        M3.textAppearance(primary, com.google.android.material.R.attr.textAppearanceBodyLarge);
        primary.setTextColor(colorText);
        entry.addView(primary);

        if (summary != null && !summary.isEmpty()) {
            TextView secondary = new TextView(context);
            secondary.setText(summary);
            M3.textAppearance(secondary, com.google.android.material.R.attr.textAppearanceBodySmall);
            secondary.setTextColor(colorSubtle);
            entry.addView(secondary);
        }
        return card;
    }

    private View disabledEntry(@NonNull String label, @Nullable String summary,
                               @Nullable String reason) {
        MaterialCardView card = M3.clickableCard(context, false);
        card.setEnabled(false);
        card.setClickable(false);
        card.setFocusable(false);
        card.setAlpha(0.38f);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.setMargins(0, pad(2), 0, pad(2));
        card.setLayoutParams(cardParams);

        LinearLayout entry = column();
        entry.setMinimumHeight(pad(48));
        entry.setGravity(Gravity.CENTER_VERTICAL);
        entry.setPadding(pad(12), pad(8), pad(12), pad(8));
        card.addView(entry);

        TextView primary = new TextView(context);
        primary.setText(reason != null ? (label + " · " + reason) : label);
        M3.textAppearance(primary, com.google.android.material.R.attr.textAppearanceBodyLarge);
        primary.setTextColor(colorSubtle);
        entry.addView(primary);

        if (summary != null && !summary.isEmpty()) {
            TextView secondary = new TextView(context);
            secondary.setText(summary);
            M3.textAppearance(secondary, com.google.android.material.R.attr.textAppearanceBodySmall);
            secondary.setTextColor(colorSubtle);
            entry.addView(secondary);
        }
        return card;
    }

    private int pad(float dp) {
        return Math.round(dp * density);
    }
}
