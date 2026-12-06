package com.termux.app.terminal.io;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.launcherctl.LauncherToolRegistry;
import com.termux.shared.termux.extrakeys.ExtraKeyButton;
import com.termux.shared.termux.extrakeys.ExtraKeysConstants;

/**
 * Human wording for what a key does, shared by the editor page, the key sheet and the picker so
 * the same action never reads two ways: a terminal key is its name, a launcher action is its
 * palette title, a macro lists its keys, anything else is text the key types.
 */
public final class ExtraKeyActionLabels {

    private static final String TOOL_PREFIX = "tool:";

    private ExtraKeyActionLabels() {}

    /** The action's title as a sentence fragment: "CTRL", "Search scrollback", "Types \"ls\"". */
    @NonNull
    public static String title(@NonNull Context context, @NonNull ExtraKeysLayoutModel.Key key) {
        if (key.macro) {
            return context.getString(R.string.settings_extra_keys_action_macro_title, key.key);
        }
        String spec = key.key;
        if ("AIRPLANE".equalsIgnoreCase(spec) || "tool:airplane.toggle".equalsIgnoreCase(spec)) {
            return "Mode Pesawat (Auto Root/Shizuku)";
        }
        if (com.termux.app.FusionPublicIpHelper.isPublicIpKey(spec)) {
            return "IP Eksternal (Negara + IP Publik)";
        }
        if (com.termux.app.FusionAndroidFakerHelper.isRandomFakerKey(spec)) {
            return "Random Android Faker (Profil & ID)";
        }
        if (spec.startsWith("app:")) {
            return "Aplikasi: " + (key.display != null && !key.display.isEmpty() ? key.display : spec.substring(4));
        }
        if (spec.startsWith(TOOL_PREFIX)) {
            String rest = spec.substring(TOOL_PREFIX.length());
            int argumentStart = rest.indexOf(':');
            String name = argumentStart < 0 ? rest : rest.substring(0, argumentStart);
            String argument = argumentStart < 0 ? null : rest.substring(argumentStart + 1);
            LauncherToolRegistry.ToolMetadata tool = LauncherToolRegistry.getInstance().getTool(name);
            String label = tool != null && tool.titleRes != 0 ? context.getString(tool.titleRes) : name;
            return argument == null || argument.isEmpty() ? label : label + " · " + argument;
        }
        if (isNamedKey(spec)) return spec;
        if (spec.endsWith("\n")) {
            return "Command: " + spec.substring(0, spec.length() - 1);
        }
        return context.getString(R.string.settings_extra_keys_action_types_title, spec);
    }

    /** The identifier under the title, or null when the title already is the identifier. */
    @Nullable
    public static String detail(@NonNull ExtraKeysLayoutModel.Key key) {
        if (key.macro) return null;
        if (key.key.startsWith("app:")) return key.key;
        if (key.key.startsWith(TOOL_PREFIX)) return key.key;
        return null;
    }

    /** What the cap draws: the same resolution the live row performs. */
    @NonNull
    public static String capText(@NonNull ExtraKeysLayoutModel.Key key,
                                 @NonNull ExtraKeysConstants.ExtraKeyDisplayMap displayMap) {
        if (key.display != null && !key.display.isEmpty()) {
            return key.display;
        }
        if (com.termux.app.FusionPublicIpHelper.isPublicIpKey(key.key)) {
            return com.termux.app.FusionPublicIpHelper.getCachedChipLabel();
        }
        if (com.termux.app.FusionAndroidFakerHelper.isRandomFakerKey(key.key)) {
            return "🎲 Faker";
        }
        if (key.key.startsWith("app:")) {
            return "📱";
        }
        if (key.key.endsWith("\n")) {
            String cmd = key.key.substring(0, key.key.length() - 1).trim();
            if (cmd.length() <= 4) return cmd.toUpperCase();
            return ">_";
        }
        return ExtraKeyButton.resolveDisplay(key.key, key.display, displayMap);
    }

    /**
     * The glyph a tool's key cap draws when the tool has one worth a cap: the wall's places wear
     * the marks the status bar gives them, and the Dictate key a microphone. Null for everything else, where the title seeds the cap.
     */
    @Nullable
    public static String defaultCapGlyph(@NonNull String toolName) {
        switch (toolName) {
            case LauncherToolRegistry.TOOL_IPC_WALLET: return "👛";
            case LauncherToolRegistry.TOOL_IPC_WEB: return "🌐";
            case LauncherToolRegistry.TOOL_IPC_TELEGRAM: return "✈️";
            case LauncherToolRegistry.TOOL_IPC_AI: return "🤖";
            case LauncherToolRegistry.TOOL_IPC_RUN: return ">_";
            case LauncherToolRegistry.TOOL_WALL_WIDGETS: return "\uf015";
            case LauncherToolRegistry.TOOL_WALL_TERMINAL: return "\uf120";
            case LauncherToolRegistry.TOOL_WALL_DISPLAY: return "\uf108";
            case LauncherToolRegistry.TOOL_MOUSE_TOGGLE: return "\uDB80\uDF7D"; // nf-md-mouse
            case LauncherToolRegistry.TOOL_KEYBOARD_CYCLE_FORM: return "\uf11c";
            case LauncherToolRegistry.TOOL_APP_OPEN_APP_DRAWER: return "\uDB80\uDC3B"; // nf-md-apps
            case LauncherToolRegistry.TOOL_VOICE_DICTATE: return "\uf130"; // nf-fa-microphone
            default: return null;
        }
    }

    /** True for a name the row treats as a key rather than as text to type. */
    public static boolean isNamedKey(@NonNull String spec) {
        return ExtraKeysConstants.PRIMARY_KEY_CODES_FOR_STRINGS.containsKey(spec)
            || ExtraKeysPresets.isModifier(spec)
            || ExtraKeysPresets.isRowKey(spec)
            || "DRAWER".equals(spec);
    }
}
