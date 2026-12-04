package com.termux.app;

import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.KeyguardManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioManager;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.telephony.SmsManager;
import android.telephony.TelephonyManager;
import android.view.Display;

import androidx.annotation.NonNull;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Safe, reversible absolute device control primitives for Project Fusion.
 * Never modifies /system, /vendor, SELinux, or core OS partitions.
 */
public final class FusionDeviceControlHelper {

    public interface PrivExecutor {
        JSONObject execFast(String cmd);
    }

    private static final Pattern PKG_PATTERN = Pattern.compile("^[a-zA-Z0-9._]+$");
    private static final Pattern SAFE_PATH_PATTERN = Pattern.compile("^[a-zA-Z0-9._/\\-]+$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^[+0-9*#]{1,32}$");
    private static final Pattern PROXY_URL_PATTERN = Pattern.compile("^(http|https|socks5)://[a-zA-Z0-9._:@\\-]+(:[0-9]{1,5})?/?$");

    public static boolean isRootAvailable(PrivExecutor priv) {
        if (priv == null) return false;
        try {
            return com.termux.privileged.PrivilegedBackendManager.getInstance().isPrivilegedAvailable();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static JSONObject rootRequiredError(String feature) {
        JSONObject j = new JSONObject();
        try {
            j.put("status", "error")
             .put("root_required", true)
             .put("feature", feature)
             .put("message", "Feature '" + feature + "' requires root access (unavailable on non-root device)");
        } catch (Exception ignored) {}
        return j;
    }

    public static JSONObject getDeviceCapabilities(Context ctx, PrivExecutor priv) {
        JSONObject res = new JSONObject();
        try {
            boolean root = isRootAvailable(priv);
            boolean acc = false;
            boolean notif = false;
            try { acc = com.termux.app.launcher.LockAccessibilityService.isServiceConnected(); } catch (Throwable ignored) {}
            try { notif = com.termux.launcherctl.LauncherCtlNotificationListener.isListenerConnected(); } catch (Throwable ignored) {}
            JSONArray nonRoot = new JSONArray(Arrays.asList(
                // UI, Accessibility & Gesture
                "SCREENSHOT", "SCREENSHOT_FAST", "SCREENSHOT_B64",
                "UI_DUMP", "UI_DUMP_GLOBAL", "UI_INTERACTIVE_DUMP", "UI_TEXTS",
                "UI_FIND", "UI_WAIT", "UI_WAIT_GONE", "UI_SCROLL_FIND",
                "UI_CLICK_NODE", "UI_LONG_CLICK", "UI_DOUBLE_TAP", "UI_CLICK_WAIT",
                "UI_TYPE", "UI_PASTE", "UI_SUBMIT", "UI_FILL_FORM", "UI_LAST_TOAST",
                "UI_TAP", "UI_SWIPE", "UI_PINCH", "UI_SCROLL", "IPC_BATCH",
                // Terminal, Tab, Pane, WebView & Launcher
                "TAB_NEW", "TAB_LIST", "TAB_READ", "TAB_WAIT_TEXT", "TAB_CLOSE",
                "PANE_SPLIT", "PANE_FOCUS", "PANE_CLOSE", "CANVAS_SWITCH",
                "WEBVIEW_ATTACH", "WEBVIEW_DETACH", "WEBVIEW_EVAL_SYNC", "WEBVIEW_BRIDGE_SYNC",
                "WEBVIEW_LOGS", "WEBVIEW_STATE", "WEBVIEW_CDP_ON", "WEBVIEW_CDP_OFF",
                // App, Notif, SMS, Sensor & Info
                "APP_LIST", "APP_CURRENT", "APP_HOME_TERMUX", "APP_LAUNCH", "APP_LAUNCH_WAIT", "APP_USAGE",
                "NOTIF_LIST", "NOTIF_DISMISS", "WAIT_NOTIF", "NOTIF_REPLY", "NOTIF_ACTION",
                "SMS_LIST", "WAIT_SMS", "SMS_SEND", "USSD_CALL", "CALL_DIAL", "CALL_ANSWER", "CALL_END",
                "CLIP_GET", "CLIP_WAIT", "SYS_INFO", "WIFI_INFO", "THERMAL_INFO",
                "SCREEN_WAKE", "SCREEN_STATE", "KEEP_AWAKE", "KEY_EVENT", "VIBRATE_MS",
                "FLASHLIGHT", "MEDIA_CTRL", "AUDIO_GET", "AUDIO_SET", "DND_SET", "CAM_SNAP",
                "LOCATION_GET", "CONTACTS_SEARCH", "CALENDAR_LIST", "ALARM_SET",
                "WALLPAPER_SET", "SENSOR_LIST", "TTS_SPEAK", "FILE_OPEN", "INTENT_OPEN",
                // Virtual Display (Non-Root)
                "VDISPLAY_CREATE", "VDISPLAY_LIST", "VDISPLAY_DESTROY", "VDISPLAY_SCREENSHOT", "VDISPLAY_LAUNCH"
            ));
            JSONArray rootOnly = new JSONArray(Arrays.asList(
                // Privileged Shell & Self-Heal
                "PRIV_EXEC", "PRIV_FAST", "SELF_HEAL_PERMS",
                // System, Display & Hardware Control
                "SCREEN_STEALTH", "SCREEN_UNLOCK", "SCREEN_LOCK",
                "VDISPLAY_TAP", "VDISPLAY_SWIPE", "SCREEN_REC_START", "SCREEN_REC_STOP",
                "PERMS_GRANT_ALL", "APP_FREEZE", "AIRPLANE_MODE", "NET_DATA", "PKG_FORCE_STOP",
                // Network & Kernel Input
                "UID_FW", "UID_PROXY", "RAW_TAP", "RAW_SWIPE", "RAW_KEY"
            ));
            res.put("status", "ok")
               .put("root_available", root)
               .put("accessibility_connected", acc)
               .put("notification_listener_connected", notif)
               .put("non_root_features", nonRoot)
               .put("root_only_features", rootOnly)
               .put("root_only_enabled", root);
        } catch (Throwable t) {
            return err(t.getMessage());
        }
        return res;
    }

    private static final Set<String> CORE_PROTECTED_PACKAGES = new HashSet<>(Arrays.asList(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.phone",
        "com.android.shell",
        "com.android.providers.settings",
        "com.android.providers.telephony",
        "com.android.providers.contacts",
        "com.android.inputmethod.latin",
        "com.termux",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.topjohnwu.magisk"
    ));

    private static final Map<Integer, VirtualDisplayHolder> VIRTUAL_DISPLAYS = new ConcurrentHashMap<>();
    private static volatile boolean sStealthActive = false;
    private static volatile int sSavedBrightness = 128;
    private static volatile int sSavedBrightnessMode = 1;

    private static final class VirtualDisplayHolder {
        final int displayId;
        final String name;
        final int width;
        final int height;
        final int dpi;
        final VirtualDisplay display;
        final ImageReader reader;

        VirtualDisplayHolder(int displayId, String name, int width, int height, int dpi,
                             VirtualDisplay display, ImageReader reader) {
            this.displayId = displayId;
            this.name = name;
            this.width = width;
            this.height = height;
            this.dpi = dpi;
            this.display = display;
            this.reader = reader;
        }
    }

    private FusionDeviceControlHelper() {}

    // -------------------------------------------------------------------------
    // 1. Virtual Display (Hidden Second Screen)
    // -------------------------------------------------------------------------

    public static JSONObject createVirtualDisplay(Context ctx, String name, int width, int height, int dpi) {
        JSONObject res = new JSONObject();
        try {
            if (ctx == null) return err("No Android context");
            DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            if (dm == null) return err("DisplayManager unavailable");
            int w = Math.max(360, Math.min(2400, width));
            int h = Math.max(640, Math.min(3200, height));
            int d = Math.max(120, Math.min(640, dpi));
            String safeName = (name == null || name.trim().isEmpty()) ? "fusion_vdisplay" : name.trim();

            ImageReader reader = ImageReader.newInstance(w, h, android.graphics.PixelFormat.RGBA_8888, 2);
            int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY;
            VirtualDisplay vd = dm.createVirtualDisplay(safeName, w, h, d, reader.getSurface(), flags);
            if (vd == null || vd.getDisplay() == null) {
                reader.close();
                return err("Failed to create VirtualDisplay");
            }
            int displayId = vd.getDisplay().getDisplayId();
            VIRTUAL_DISPLAYS.put(displayId, new VirtualDisplayHolder(displayId, safeName, w, h, d, vd, reader));
            res.put("status", "ok");
            res.put("display_id", displayId);
            res.put("name", safeName);
            res.put("width", w);
            res.put("height", h);
            res.put("dpi", d);
        } catch (Throwable t) {
            return err(t.getMessage());
        }
        return res;
    }

    public static JSONObject listVirtualDisplays(Context ctx) {
        JSONObject res = new JSONObject();
        try {
            JSONArray arr = new JSONArray();
            for (VirtualDisplayHolder h : VIRTUAL_DISPLAYS.values()) {
                JSONObject item = new JSONObject();
                item.put("display_id", h.displayId);
                item.put("name", h.name);
                item.put("width", h.width);
                item.put("height", h.height);
                item.put("dpi", h.dpi);
                arr.put(item);
            }
            JSONArray allDisplays = new JSONArray();
            if (ctx != null) {
                DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
                if (dm != null) {
                    for (Display disp : dm.getDisplays()) {
                        JSONObject di = new JSONObject();
                        di.put("display_id", disp.getDisplayId());
                        di.put("name", disp.getName());
                        di.put("state", disp.getState());
                        allDisplays.put(di);
                    }
                }
            }
            res.put("status", "ok");
            res.put("virtual_displays", arr);
            res.put("all_displays", allDisplays);
        } catch (Throwable t) {
            return err(t.getMessage());
        }
        return res;
    }

    public static JSONObject launchOnVirtualDisplay(Context ctx, int displayId, String pkg, PrivExecutor priv) {
        if (!isValidPkg(pkg)) return err("Invalid package name");
        try {
            if (priv != null) {
                String component = null;
                if (ctx != null) {
                    Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                    if (launch != null && launch.getComponent() != null) {
                        component = launch.getComponent().flattenToShortString();
                    }
                }
                if (component != null && component.matches("^[a-zA-Z0-9._/]+$")) {
                    JSONObject r = priv.execFast("am start --display " + displayId + " -n " + component);
                    r.put("display_id", displayId).put("package", pkg).put("component", component);
                    return r;
                }
                JSONObject r = priv.execFast(
                    "COMP=$(cmd package resolve-activity --brief " + pkg + " | tail -n 1); " +
                    "if [ -n \"$COMP\" ] && echo \"$COMP\" | grep -q '/'; then " +
                    "am start --display " + displayId + " -n \"$COMP\"; " +
                    "else echo 'NO_LAUNCH_ACTIVITY'; fi"
                );
                r.put("display_id", displayId).put("package", pkg);
                return r;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && ctx != null) {
                Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
                    ActivityOptions opts = ActivityOptions.makeBasic();
                    opts.setLaunchDisplayId(displayId);
                    ctx.startActivity(launch, opts.toBundle());
                    return new JSONObject().put("status", "ok").put("display_id", displayId).put("package", pkg);
                }
            }
            return err("Launch intent unavailable for " + pkg);
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject uidProxy(Context ctx, String action, String pkg, String proxyUrl, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_PROXY");
        String act = action == null ? "status" : action.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(act) || "reset".equals(act)) {
            return priv.execFast(
                "iptables -t nat -F FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -D OUTPUT -j FUSION_PROXY 2>/dev/null; " +
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "echo UID_PROXY_OFF"
            );
        }
        if ("status".equals(act)) {
            return priv.execFast(
                "iptables -t nat -L FUSION_PROXY -n -v 2>/dev/null || echo NO_CHAIN; " +
                "pgrep -af termux-tproxy-relay 2>/dev/null || echo NO_RELAY"
            );
        }
        if (!"set".equals(act)) {
            return err("Usage: UID_PROXY <set <pkg> <proxy_url> | off | status>");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (proxyUrl == null || !PROXY_URL_PATTERN.matcher(proxyUrl.trim()).matches()) {
            return err("Invalid proxy URL (expected http://[u:p@]host:port or socks5://[u:p@]host:port)");
        }
        if (CORE_PROTECTED_PACKAGES.contains(pkg)) {
            return err("Blocked by safety guard: cannot proxy core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cleanUrl = proxyUrl.trim();
            JSONObject r = priv.execFast(
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "nohup /usr/local/bin/termux-tproxy-relay 12345 '" + cleanUrl + "' >/dev/null 2>&1 & " +
                "sleep 0.2; " +
                "iptables -t nat -N FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -F FUSION_PROXY; " +
                "iptables -t nat -C OUTPUT -j FUSION_PROXY 2>/dev/null || iptables -t nat -I OUTPUT 1 -j FUSION_PROXY; " +
                "iptables -t nat -A FUSION_PROXY -d 127.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 10.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 172.16.0.0/12 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 192.168.0.0/16 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -p tcp -m owner --uid-owner " + uid + " -j REDIRECT --to-ports 12345; " +
                "echo UID_PROXY_ACTIVE:" + uid
            );
            r.put("package", pkg).put("uid", uid).put("listen_port", 12345);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject screenshotVirtualDisplay(int displayId, String outPath) {
        VirtualDisplayHolder h = VIRTUAL_DISPLAYS.get(displayId);
        if (h == null) return err("VirtualDisplay not found: " + displayId);
        String target = (outPath == null || outPath.trim().isEmpty())
            ? ("/sdcard/vdisplay_" + displayId + ".png")
            : outPath.trim();
        if (!SAFE_PATH_PATTERN.matcher(target).matches()) return err("Invalid output path");

        Image img = null;
        try {
            img = h.reader.acquireLatestImage();
            if (img == null) return err("No frame rendered yet on display " + displayId);
            Image.Plane[] planes = img.getPlanes();
            if (planes == null || planes.length == 0) return err("Empty image planes");
            ByteBuffer buffer = planes[0].getBuffer();
            int pixelStride = planes[0].getPixelStride();
            int rowStride = planes[0].getRowStride();
            int rowPadding = rowStride - pixelStride * h.width;
            Bitmap bmp = Bitmap.createBitmap(
                h.width + Math.max(0, rowPadding / Math.max(1, pixelStride)),
                h.height,
                Bitmap.Config.ARGB_8888
            );
            bmp.copyPixelsFromBuffer(buffer);
            Bitmap cropped = (bmp.getWidth() > h.width)
                ? Bitmap.createBitmap(bmp, 0, 0, h.width, h.height)
                : bmp;
            File f = new File(target);
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            try (FileOutputStream fos = new FileOutputStream(f)) {
                cropped.compress(Bitmap.CompressFormat.PNG, 90, fos);
            }
            if (cropped != bmp) cropped.recycle();
            bmp.recycle();
            return new JSONObject().put("status", "ok").put("display_id", displayId)
                .put("path", target).put("width", h.width).put("height", h.height);
        } catch (Throwable t) {
            return err(t.getMessage());
        } finally {
            if (img != null) img.close();
        }
    }

    public static JSONObject destroyVirtualDisplay(int displayId) {
        VirtualDisplayHolder h = VIRTUAL_DISPLAYS.remove(displayId);
        if (h == null) return err("VirtualDisplay not found: " + displayId);
        try {
            h.display.release();
            h.reader.close();
            return new JSONObject().put("status", "ok").put("destroyed_display_id", displayId);
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject uidProxy(Context ctx, String action, String pkg, String proxyUrl, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_PROXY");
        String act = action == null ? "status" : action.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(act) || "reset".equals(act)) {
            return priv.execFast(
                "iptables -t nat -F FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -D OUTPUT -j FUSION_PROXY 2>/dev/null; " +
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "echo UID_PROXY_OFF"
            );
        }
        if ("status".equals(act)) {
            return priv.execFast(
                "iptables -t nat -L FUSION_PROXY -n -v 2>/dev/null || echo NO_CHAIN; " +
                "pgrep -af termux-tproxy-relay 2>/dev/null || echo NO_RELAY"
            );
        }
        if (!"set".equals(act)) {
            return err("Usage: UID_PROXY <set <pkg> <proxy_url> | off | status>");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (proxyUrl == null || !PROXY_URL_PATTERN.matcher(proxyUrl.trim()).matches()) {
            return err("Invalid proxy URL (expected http://[u:p@]host:port or socks5://[u:p@]host:port)");
        }
        if (CORE_PROTECTED_PACKAGES.contains(pkg)) {
            return err("Blocked by safety guard: cannot proxy core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cleanUrl = proxyUrl.trim();
            JSONObject r = priv.execFast(
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "nohup /usr/local/bin/termux-tproxy-relay 12345 '" + cleanUrl + "' >/dev/null 2>&1 & " +
                "sleep 0.2; " +
                "iptables -t nat -N FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -F FUSION_PROXY; " +
                "iptables -t nat -C OUTPUT -j FUSION_PROXY 2>/dev/null || iptables -t nat -I OUTPUT 1 -j FUSION_PROXY; " +
                "iptables -t nat -A FUSION_PROXY -d 127.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 10.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 172.16.0.0/12 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 192.168.0.0/16 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -p tcp -m owner --uid-owner " + uid + " -j REDIRECT --to-ports 12345; " +
                "echo UID_PROXY_ACTIVE:" + uid
            );
            r.put("package", pkg).put("uid", uid).put("listen_port", 12345);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    // -------------------------------------------------------------------------
    // 2. Stealth Screen & Lock Control
    // -------------------------------------------------------------------------

    public static JSONObject setStealthScreen(Context ctx, String mode, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("SCREEN_STEALTH");
        if (ctx == null) return err("Context unavailable");
        String m = mode == null ? "status" : mode.trim().toLowerCase(Locale.ROOT);
        try {
            if ("status".equals(m)) {
                int cur = Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, -1);
                return new JSONObject().put("status", "ok").put("stealth_active", sStealthActive)
                    .put("brightness", cur);
            } else if ("on".equals(m)) {
                if (!sStealthActive) {
                    sSavedBrightness = Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 100);
                    sSavedBrightnessMode = Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, 1);
                }
                JSONObject r = priv.execFast(
                    "settings put system screen_brightness_mode 0 && " +
                    "settings put system screen_brightness 0"
                );
                sStealthActive = true;
                r.put("stealth_active", true).put("saved_brightness", sSavedBrightness);
                return r;
            } else if ("off".equals(m)) {
                int restore = Math.max(20, Math.min(255, sSavedBrightness));
                int restoreMode = sSavedBrightnessMode;
                JSONObject r = priv.execFast(
                    "settings put system screen_brightness " + restore + " && " +
                    "settings put system screen_brightness_mode " + restoreMode
                );
                sStealthActive = false;
                r.put("stealth_active", false).put("restored_brightness", restore);
                return r;
            }
            return err("Usage: SCREEN_STEALTH <on|off|status>");
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject uidProxy(Context ctx, String action, String pkg, String proxyUrl, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_PROXY");
        String act = action == null ? "status" : action.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(act) || "reset".equals(act)) {
            return priv.execFast(
                "iptables -t nat -F FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -D OUTPUT -j FUSION_PROXY 2>/dev/null; " +
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "echo UID_PROXY_OFF"
            );
        }
        if ("status".equals(act)) {
            return priv.execFast(
                "iptables -t nat -L FUSION_PROXY -n -v 2>/dev/null || echo NO_CHAIN; " +
                "pgrep -af termux-tproxy-relay 2>/dev/null || echo NO_RELAY"
            );
        }
        if (!"set".equals(act)) {
            return err("Usage: UID_PROXY <set <pkg> <proxy_url> | off | status>");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (proxyUrl == null || !PROXY_URL_PATTERN.matcher(proxyUrl.trim()).matches()) {
            return err("Invalid proxy URL (expected http://[u:p@]host:port or socks5://[u:p@]host:port)");
        }
        if (CORE_PROTECTED_PACKAGES.contains(pkg)) {
            return err("Blocked by safety guard: cannot proxy core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cleanUrl = proxyUrl.trim();
            JSONObject r = priv.execFast(
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "nohup /usr/local/bin/termux-tproxy-relay 12345 '" + cleanUrl + "' >/dev/null 2>&1 & " +
                "sleep 0.2; " +
                "iptables -t nat -N FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -F FUSION_PROXY; " +
                "iptables -t nat -C OUTPUT -j FUSION_PROXY 2>/dev/null || iptables -t nat -I OUTPUT 1 -j FUSION_PROXY; " +
                "iptables -t nat -A FUSION_PROXY -d 127.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 10.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 172.16.0.0/12 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 192.168.0.0/16 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -p tcp -m owner --uid-owner " + uid + " -j REDIRECT --to-ports 12345; " +
                "echo UID_PROXY_ACTIVE:" + uid
            );
            r.put("package", pkg).put("uid", uid).put("listen_port", 12345);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject unlockScreen(Context ctx, String pin, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("SCREEN_UNLOCK");
        try {
            StringBuilder cmd = new StringBuilder();
            cmd.append("input keyevent 224 && sleep 0.25 && wm dismiss-keyguard");
            if (pin != null && !pin.trim().isEmpty()) {
                String cleanPin = pin.trim();
                if (!cleanPin.matches("^[a-zA-Z0-9]+$")) return err("Invalid PIN characters");
                cmd.append(" && sleep 0.25 && input swipe 540 1800 540 600 180 && sleep 0.3 && input text ")
                   .append(cleanPin).append(" && input keyevent 66");
            }
            JSONObject r = priv.execFast(cmd.toString());
            if (ctx != null) {
                KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
                r.put("locked_after", km != null && km.isKeyguardLocked());
            }
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject uidProxy(Context ctx, String action, String pkg, String proxyUrl, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_PROXY");
        String act = action == null ? "status" : action.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(act) || "reset".equals(act)) {
            return priv.execFast(
                "iptables -t nat -F FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -D OUTPUT -j FUSION_PROXY 2>/dev/null; " +
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "echo UID_PROXY_OFF"
            );
        }
        if ("status".equals(act)) {
            return priv.execFast(
                "iptables -t nat -L FUSION_PROXY -n -v 2>/dev/null || echo NO_CHAIN; " +
                "pgrep -af termux-tproxy-relay 2>/dev/null || echo NO_RELAY"
            );
        }
        if (!"set".equals(act)) {
            return err("Usage: UID_PROXY <set <pkg> <proxy_url> | off | status>");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (proxyUrl == null || !PROXY_URL_PATTERN.matcher(proxyUrl.trim()).matches()) {
            return err("Invalid proxy URL (expected http://[u:p@]host:port or socks5://[u:p@]host:port)");
        }
        if (CORE_PROTECTED_PACKAGES.contains(pkg)) {
            return err("Blocked by safety guard: cannot proxy core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cleanUrl = proxyUrl.trim();
            JSONObject r = priv.execFast(
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "nohup /usr/local/bin/termux-tproxy-relay 12345 '" + cleanUrl + "' >/dev/null 2>&1 & " +
                "sleep 0.2; " +
                "iptables -t nat -N FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -F FUSION_PROXY; " +
                "iptables -t nat -C OUTPUT -j FUSION_PROXY 2>/dev/null || iptables -t nat -I OUTPUT 1 -j FUSION_PROXY; " +
                "iptables -t nat -A FUSION_PROXY -d 127.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 10.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 172.16.0.0/12 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 192.168.0.0/16 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -p tcp -m owner --uid-owner " + uid + " -j REDIRECT --to-ports 12345; " +
                "echo UID_PROXY_ACTIVE:" + uid
            );
            r.put("package", pkg).put("uid", uid).put("listen_port", 12345);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject lockScreen(PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("SCREEN_LOCK");
        return priv.execFast("input keyevent 223");
    }

    // -------------------------------------------------------------------------
    // 3. Telecom: SMS_SEND, USSD_CALL, CALL_DIAL, CALL_ANSWER, CALL_END
    // -------------------------------------------------------------------------

    public static JSONObject sendSms(Context ctx, String number, String message) {
        if (ctx == null) return err("No context");
        if (number == null || !PHONE_PATTERN.matcher(number.trim()).matches()) return err("Invalid phone number");
        if (message == null || message.isEmpty()) return err("Empty SMS body");
        try {
            SmsManager sms = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? ctx.getSystemService(SmsManager.class)
                : SmsManager.getDefault();
            if (sms == null) return err("SmsManager unavailable");
            ArrayList<String> parts = sms.divideMessage(message);
            if (parts.size() > 1) {
                sms.sendMultipartTextMessage(number.trim(), null, parts, null, null);
            } else {
                sms.sendTextMessage(number.trim(), null, message, null, null);
            }
            return new JSONObject().put("status", "ok").put("to", number.trim()).put("parts", parts.size());
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject uidProxy(Context ctx, String action, String pkg, String proxyUrl, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_PROXY");
        String act = action == null ? "status" : action.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(act) || "reset".equals(act)) {
            return priv.execFast(
                "iptables -t nat -F FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -D OUTPUT -j FUSION_PROXY 2>/dev/null; " +
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "echo UID_PROXY_OFF"
            );
        }
        if ("status".equals(act)) {
            return priv.execFast(
                "iptables -t nat -L FUSION_PROXY -n -v 2>/dev/null || echo NO_CHAIN; " +
                "pgrep -af termux-tproxy-relay 2>/dev/null || echo NO_RELAY"
            );
        }
        if (!"set".equals(act)) {
            return err("Usage: UID_PROXY <set <pkg> <proxy_url> | off | status>");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (proxyUrl == null || !PROXY_URL_PATTERN.matcher(proxyUrl.trim()).matches()) {
            return err("Invalid proxy URL (expected http://[u:p@]host:port or socks5://[u:p@]host:port)");
        }
        if (CORE_PROTECTED_PACKAGES.contains(pkg)) {
            return err("Blocked by safety guard: cannot proxy core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cleanUrl = proxyUrl.trim();
            JSONObject r = priv.execFast(
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "nohup /usr/local/bin/termux-tproxy-relay 12345 '" + cleanUrl + "' >/dev/null 2>&1 & " +
                "sleep 0.2; " +
                "iptables -t nat -N FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -F FUSION_PROXY; " +
                "iptables -t nat -C OUTPUT -j FUSION_PROXY 2>/dev/null || iptables -t nat -I OUTPUT 1 -j FUSION_PROXY; " +
                "iptables -t nat -A FUSION_PROXY -d 127.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 10.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 172.16.0.0/12 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 192.168.0.0/16 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -p tcp -m owner --uid-owner " + uid + " -j REDIRECT --to-ports 12345; " +
                "echo UID_PROXY_ACTIVE:" + uid
            );
            r.put("package", pkg).put("uid", uid).put("listen_port", 12345);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject sendUssd(Context ctx, String code) {
        if (ctx == null) return err("No context");
        if (code == null || !PHONE_PATTERN.matcher(code.trim()).matches()) return err("Invalid USSD code");
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return err("USSD API requires Android 8+");
        try {
            TelephonyManager tm = (TelephonyManager) ctx.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm == null) return err("TelephonyManager unavailable");
            HandlerThread ht = new HandlerThread("fusion-ussd");
            ht.start();
            Handler h = new Handler(ht.getLooper());
            final JSONObject out = new JSONObject();
            final CountDownLatch latch = new CountDownLatch(1);
            tm.sendUssdRequest(code.trim(), new TelephonyManager.UssdResponseCallback() {
                @Override
                public void onReceiveUssdResponse(TelephonyManager telephonyManager, String request, CharSequence response) {
                    try {
                        out.put("status", "ok").put("request", request).put("response", String.valueOf(response));
                    } catch (Exception ignored) {}
                    latch.countDown();
                }

                @Override
                public void onReceiveUssdResponseFailed(TelephonyManager telephonyManager, String request, int failureCode) {
                    try {
                        out.put("status", "error").put("request", request).put("failure_code", failureCode);
                    } catch (Exception ignored) {}
                    latch.countDown();
                }
            }, h);
            boolean done = latch.await(15, TimeUnit.SECONDS);
            ht.quitSafely();
            if (!done) return err("USSD timeout after 15s");
            return out;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject uidProxy(Context ctx, String action, String pkg, String proxyUrl, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_PROXY");
        String act = action == null ? "status" : action.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(act) || "reset".equals(act)) {
            return priv.execFast(
                "iptables -t nat -F FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -D OUTPUT -j FUSION_PROXY 2>/dev/null; " +
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "echo UID_PROXY_OFF"
            );
        }
        if ("status".equals(act)) {
            return priv.execFast(
                "iptables -t nat -L FUSION_PROXY -n -v 2>/dev/null || echo NO_CHAIN; " +
                "pgrep -af termux-tproxy-relay 2>/dev/null || echo NO_RELAY"
            );
        }
        if (!"set".equals(act)) {
            return err("Usage: UID_PROXY <set <pkg> <proxy_url> | off | status>");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (proxyUrl == null || !PROXY_URL_PATTERN.matcher(proxyUrl.trim()).matches()) {
            return err("Invalid proxy URL (expected http://[u:p@]host:port or socks5://[u:p@]host:port)");
        }
        if (CORE_PROTECTED_PACKAGES.contains(pkg)) {
            return err("Blocked by safety guard: cannot proxy core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cleanUrl = proxyUrl.trim();
            JSONObject r = priv.execFast(
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "nohup /usr/local/bin/termux-tproxy-relay 12345 '" + cleanUrl + "' >/dev/null 2>&1 & " +
                "sleep 0.2; " +
                "iptables -t nat -N FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -F FUSION_PROXY; " +
                "iptables -t nat -C OUTPUT -j FUSION_PROXY 2>/dev/null || iptables -t nat -I OUTPUT 1 -j FUSION_PROXY; " +
                "iptables -t nat -A FUSION_PROXY -d 127.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 10.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 172.16.0.0/12 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 192.168.0.0/16 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -p tcp -m owner --uid-owner " + uid + " -j REDIRECT --to-ports 12345; " +
                "echo UID_PROXY_ACTIVE:" + uid
            );
            r.put("package", pkg).put("uid", uid).put("listen_port", 12345);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject dialCall(Context ctx, String number) {
        if (ctx == null) return err("No context");
        if (number == null || !PHONE_PATTERN.matcher(number.trim()).matches()) return err("Invalid phone number");
        try {
            Intent intent = new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number.trim())));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            return new JSONObject().put("status", "ok").put("dialing", number.trim());
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject uidProxy(Context ctx, String action, String pkg, String proxyUrl, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_PROXY");
        String act = action == null ? "status" : action.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(act) || "reset".equals(act)) {
            return priv.execFast(
                "iptables -t nat -F FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -D OUTPUT -j FUSION_PROXY 2>/dev/null; " +
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "echo UID_PROXY_OFF"
            );
        }
        if ("status".equals(act)) {
            return priv.execFast(
                "iptables -t nat -L FUSION_PROXY -n -v 2>/dev/null || echo NO_CHAIN; " +
                "pgrep -af termux-tproxy-relay 2>/dev/null || echo NO_RELAY"
            );
        }
        if (!"set".equals(act)) {
            return err("Usage: UID_PROXY <set <pkg> <proxy_url> | off | status>");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (proxyUrl == null || !PROXY_URL_PATTERN.matcher(proxyUrl.trim()).matches()) {
            return err("Invalid proxy URL (expected http://[u:p@]host:port or socks5://[u:p@]host:port)");
        }
        if (CORE_PROTECTED_PACKAGES.contains(pkg)) {
            return err("Blocked by safety guard: cannot proxy core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cleanUrl = proxyUrl.trim();
            JSONObject r = priv.execFast(
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "nohup /usr/local/bin/termux-tproxy-relay 12345 '" + cleanUrl + "' >/dev/null 2>&1 & " +
                "sleep 0.2; " +
                "iptables -t nat -N FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -F FUSION_PROXY; " +
                "iptables -t nat -C OUTPUT -j FUSION_PROXY 2>/dev/null || iptables -t nat -I OUTPUT 1 -j FUSION_PROXY; " +
                "iptables -t nat -A FUSION_PROXY -d 127.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 10.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 172.16.0.0/12 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 192.168.0.0/16 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -p tcp -m owner --uid-owner " + uid + " -j REDIRECT --to-ports 12345; " +
                "echo UID_PROXY_ACTIVE:" + uid
            );
            r.put("package", pkg).put("uid", uid).put("listen_port", 12345);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject controlCall(Context ctx, String action, PrivExecutor priv) {
        String act = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
        try {
            if (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                TelecomManager telecom = (TelecomManager) ctx.getSystemService(Context.TELECOM_SERVICE);
                if (telecom != null) {
                    if ("answer".equals(act)) {
                        telecom.acceptRingingCall();
                        return new JSONObject().put("status", "ok").put("action", "answer");
                    } else if ("end".equals(act)) {
                        boolean ok = telecom.endCall();
                        return new JSONObject().put("status", ok ? "ok" : "error").put("action", "end");
                    }
                }
            }
            if (priv != null) {
                int kc = "answer".equals(act) ? 5 : 6;
                return priv.execFast("input keyevent " + kc);
            }
            return err("TelecomManager unavailable");
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject uidProxy(Context ctx, String action, String pkg, String proxyUrl, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_PROXY");
        String act = action == null ? "status" : action.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(act) || "reset".equals(act)) {
            return priv.execFast(
                "iptables -t nat -F FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -D OUTPUT -j FUSION_PROXY 2>/dev/null; " +
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "echo UID_PROXY_OFF"
            );
        }
        if ("status".equals(act)) {
            return priv.execFast(
                "iptables -t nat -L FUSION_PROXY -n -v 2>/dev/null || echo NO_CHAIN; " +
                "pgrep -af termux-tproxy-relay 2>/dev/null || echo NO_RELAY"
            );
        }
        if (!"set".equals(act)) {
            return err("Usage: UID_PROXY <set <pkg> <proxy_url> | off | status>");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (proxyUrl == null || !PROXY_URL_PATTERN.matcher(proxyUrl.trim()).matches()) {
            return err("Invalid proxy URL (expected http://[u:p@]host:port or socks5://[u:p@]host:port)");
        }
        if (CORE_PROTECTED_PACKAGES.contains(pkg)) {
            return err("Blocked by safety guard: cannot proxy core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cleanUrl = proxyUrl.trim();
            JSONObject r = priv.execFast(
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "nohup /usr/local/bin/termux-tproxy-relay 12345 '" + cleanUrl + "' >/dev/null 2>&1 & " +
                "sleep 0.2; " +
                "iptables -t nat -N FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -F FUSION_PROXY; " +
                "iptables -t nat -C OUTPUT -j FUSION_PROXY 2>/dev/null || iptables -t nat -I OUTPUT 1 -j FUSION_PROXY; " +
                "iptables -t nat -A FUSION_PROXY -d 127.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 10.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 172.16.0.0/12 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 192.168.0.0/16 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -p tcp -m owner --uid-owner " + uid + " -j REDIRECT --to-ports 12345; " +
                "echo UID_PROXY_ACTIVE:" + uid
            );
            r.put("package", pkg).put("uid", uid).put("listen_port", 12345);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    // -------------------------------------------------------------------------
    // 4. Audio, DND, Headless Camera & Screen Record
    // -------------------------------------------------------------------------

    public static JSONObject getAudioState(Context ctx) {
        if (ctx == null) return err("No context");
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return err("AudioManager unavailable");
            JSONObject r = new JSONObject().put("status", "ok");
            r.put("music", am.getStreamVolume(AudioManager.STREAM_MUSIC))
             .put("music_max", am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
             .put("ring", am.getStreamVolume(AudioManager.STREAM_RING))
             .put("ring_max", am.getStreamMaxVolume(AudioManager.STREAM_RING))
             .put("alarm", am.getStreamVolume(AudioManager.STREAM_ALARM))
             .put("alarm_max", am.getStreamMaxVolume(AudioManager.STREAM_ALARM))
             .put("ringer_mode", am.getRingerMode());
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject uidProxy(Context ctx, String action, String pkg, String proxyUrl, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_PROXY");
        String act = action == null ? "status" : action.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(act) || "reset".equals(act)) {
            return priv.execFast(
                "iptables -t nat -F FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -D OUTPUT -j FUSION_PROXY 2>/dev/null; " +
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "echo UID_PROXY_OFF"
            );
        }
        if ("status".equals(act)) {
            return priv.execFast(
                "iptables -t nat -L FUSION_PROXY -n -v 2>/dev/null || echo NO_CHAIN; " +
                "pgrep -af termux-tproxy-relay 2>/dev/null || echo NO_RELAY"
            );
        }
        if (!"set".equals(act)) {
            return err("Usage: UID_PROXY <set <pkg> <proxy_url> | off | status>");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (proxyUrl == null || !PROXY_URL_PATTERN.matcher(proxyUrl.trim()).matches()) {
            return err("Invalid proxy URL (expected http://[u:p@]host:port or socks5://[u:p@]host:port)");
        }
        if (CORE_PROTECTED_PACKAGES.contains(pkg)) {
            return err("Blocked by safety guard: cannot proxy core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cleanUrl = proxyUrl.trim();
            JSONObject r = priv.execFast(
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "nohup /usr/local/bin/termux-tproxy-relay 12345 '" + cleanUrl + "' >/dev/null 2>&1 & " +
                "sleep 0.2; " +
                "iptables -t nat -N FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -F FUSION_PROXY; " +
                "iptables -t nat -C OUTPUT -j FUSION_PROXY 2>/dev/null || iptables -t nat -I OUTPUT 1 -j FUSION_PROXY; " +
                "iptables -t nat -A FUSION_PROXY -d 127.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 10.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 172.16.0.0/12 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 192.168.0.0/16 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -p tcp -m owner --uid-owner " + uid + " -j REDIRECT --to-ports 12345; " +
                "echo UID_PROXY_ACTIVE:" + uid
            );
            r.put("package", pkg).put("uid", uid).put("listen_port", 12345);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject setAudio(Context ctx, String stream, String value) {
        if (ctx == null) return err("No context");
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return err("AudioManager unavailable");
            int st;
            String s = stream == null ? "music" : stream.trim().toLowerCase(Locale.ROOT);
            switch (s) {
                case "ring": st = AudioManager.STREAM_RING; break;
                case "alarm": st = AudioManager.STREAM_ALARM; break;
                case "notif":
                case "notification": st = AudioManager.STREAM_NOTIFICATION; break;
                case "call":
                case "voice": st = AudioManager.STREAM_VOICE_CALL; break;
                default: st = AudioManager.STREAM_MUSIC; break;
            }
            String v = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
            if ("mute".equals(v)) {
                am.adjustStreamVolume(st, AudioManager.ADJUST_MUTE, 0);
            } else if ("unmute".equals(v)) {
                am.adjustStreamVolume(st, AudioManager.ADJUST_UNMUTE, 0);
            } else {
                int max = am.getStreamMaxVolume(st);
                int target = Math.max(0, Math.min(max, Integer.parseInt(v)));
                am.setStreamVolume(st, target, 0);
            }
            return new JSONObject().put("status", "ok").put("stream", s)
                .put("volume", am.getStreamVolume(st)).put("max", am.getStreamMaxVolume(st));
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject uidProxy(Context ctx, String action, String pkg, String proxyUrl, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_PROXY");
        String act = action == null ? "status" : action.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(act) || "reset".equals(act)) {
            return priv.execFast(
                "iptables -t nat -F FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -D OUTPUT -j FUSION_PROXY 2>/dev/null; " +
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "echo UID_PROXY_OFF"
            );
        }
        if ("status".equals(act)) {
            return priv.execFast(
                "iptables -t nat -L FUSION_PROXY -n -v 2>/dev/null || echo NO_CHAIN; " +
                "pgrep -af termux-tproxy-relay 2>/dev/null || echo NO_RELAY"
            );
        }
        if (!"set".equals(act)) {
            return err("Usage: UID_PROXY <set <pkg> <proxy_url> | off | status>");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (proxyUrl == null || !PROXY_URL_PATTERN.matcher(proxyUrl.trim()).matches()) {
            return err("Invalid proxy URL (expected http://[u:p@]host:port or socks5://[u:p@]host:port)");
        }
        if (CORE_PROTECTED_PACKAGES.contains(pkg)) {
            return err("Blocked by safety guard: cannot proxy core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cleanUrl = proxyUrl.trim();
            JSONObject r = priv.execFast(
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "nohup /usr/local/bin/termux-tproxy-relay 12345 '" + cleanUrl + "' >/dev/null 2>&1 & " +
                "sleep 0.2; " +
                "iptables -t nat -N FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -F FUSION_PROXY; " +
                "iptables -t nat -C OUTPUT -j FUSION_PROXY 2>/dev/null || iptables -t nat -I OUTPUT 1 -j FUSION_PROXY; " +
                "iptables -t nat -A FUSION_PROXY -d 127.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 10.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 172.16.0.0/12 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 192.168.0.0/16 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -p tcp -m owner --uid-owner " + uid + " -j REDIRECT --to-ports 12345; " +
                "echo UID_PROXY_ACTIVE:" + uid
            );
            r.put("package", pkg).put("uid", uid).put("listen_port", 12345);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject setDnd(Context ctx, boolean enable, PrivExecutor priv) {
        try {
            if (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null && nm.isNotificationPolicyAccessGranted()) {
                    nm.setInterruptionFilter(enable
                        ? NotificationManager.INTERRUPTION_FILTER_NONE
                        : NotificationManager.INTERRUPTION_FILTER_ALL);
                    return new JSONObject().put("status", "ok").put("dnd", enable);
                }
            }
            if (priv != null) {
                return priv.execFast("cmd notification set_dnd " + (enable ? "alarms" : "none"));
            }
            return err("DND policy access not granted");
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject uidProxy(Context ctx, String action, String pkg, String proxyUrl, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_PROXY");
        String act = action == null ? "status" : action.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(act) || "reset".equals(act)) {
            return priv.execFast(
                "iptables -t nat -F FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -D OUTPUT -j FUSION_PROXY 2>/dev/null; " +
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "echo UID_PROXY_OFF"
            );
        }
        if ("status".equals(act)) {
            return priv.execFast(
                "iptables -t nat -L FUSION_PROXY -n -v 2>/dev/null || echo NO_CHAIN; " +
                "pgrep -af termux-tproxy-relay 2>/dev/null || echo NO_RELAY"
            );
        }
        if (!"set".equals(act)) {
            return err("Usage: UID_PROXY <set <pkg> <proxy_url> | off | status>");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (proxyUrl == null || !PROXY_URL_PATTERN.matcher(proxyUrl.trim()).matches()) {
            return err("Invalid proxy URL (expected http://[u:p@]host:port or socks5://[u:p@]host:port)");
        }
        if (CORE_PROTECTED_PACKAGES.contains(pkg)) {
            return err("Blocked by safety guard: cannot proxy core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cleanUrl = proxyUrl.trim();
            JSONObject r = priv.execFast(
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "nohup /usr/local/bin/termux-tproxy-relay 12345 '" + cleanUrl + "' >/dev/null 2>&1 & " +
                "sleep 0.2; " +
                "iptables -t nat -N FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -F FUSION_PROXY; " +
                "iptables -t nat -C OUTPUT -j FUSION_PROXY 2>/dev/null || iptables -t nat -I OUTPUT 1 -j FUSION_PROXY; " +
                "iptables -t nat -A FUSION_PROXY -d 127.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 10.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 172.16.0.0/12 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 192.168.0.0/16 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -p tcp -m owner --uid-owner " + uid + " -j REDIRECT --to-ports 12345; " +
                "echo UID_PROXY_ACTIVE:" + uid
            );
            r.put("package", pkg).put("uid", uid).put("listen_port", 12345);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject captureCameraSnap(Context ctx, String facing, String outPath) {
        if (ctx == null) return err("No context");
        if (outPath == null || !SAFE_PATH_PATTERN.matcher(outPath.trim()).matches()) {
            return err("Invalid output path");
        }
        final String targetPath = outPath.trim();
        final boolean wantFront = "front".equalsIgnoreCase(facing);
        HandlerThread thread = new HandlerThread("fusion-cam");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        final JSONObject result = new JSONObject();
        final CountDownLatch latch = new CountDownLatch(1);
        final CameraDevice[] openedCam = new CameraDevice[1];
        final ImageReader[] readerHolder = new ImageReader[1];
        try {
            CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) {
                thread.quitSafely();
                return err("CameraManager unavailable");
            }
            String chosenId = null;
            int targetLens = wantFront
                ? CameraCharacteristics.LENS_FACING_FRONT
                : CameraCharacteristics.LENS_FACING_BACK;
            for (String cid : cm.getCameraIdList()) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(cid);
                Integer lens = cc.get(CameraCharacteristics.LENS_FACING);
                if (lens != null && lens == targetLens) {
                    chosenId = cid;
                    break;
                }
            }
            if (chosenId == null && cm.getCameraIdList().length > 0) chosenId = cm.getCameraIdList()[0];
            if (chosenId == null) {
                thread.quitSafely();
                return err("No camera found");
            }

            final ImageReader reader = ImageReader.newInstance(1280, 720, ImageFormat.JPEG, 2);
            readerHolder[0] = reader;
            reader.setOnImageAvailableListener(ir -> {
                try (Image img = ir.acquireLatestImage()) {
                    if (img != null) {
                        ByteBuffer buf = img.getPlanes()[0].getBuffer();
                        byte[] bytes = new byte[buf.remaining()];
                        buf.get(bytes);
                        File f = new File(targetPath);
                        if (f.getParentFile() != null) f.getParentFile().mkdirs();
                        try (FileOutputStream fos = new FileOutputStream(f)) {
                            fos.write(bytes);
                        }
                        result.put("status", "ok").put("path", targetPath).put("bytes", bytes.length);
                    }
                } catch (Throwable e) {
                    try { result.put("status", "error").put("message", e.getMessage()); } catch (Exception ignored) {}
                } finally {
                    latch.countDown();
                }
            }, handler);

            cm.openCamera(chosenId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(@NonNull CameraDevice camera) {
                    openedCam[0] = camera;
                    try {
                        camera.createCaptureSession(Collections.singletonList(reader.getSurface()),
                            new CameraCaptureSession.StateCallback() {
                                @Override
                                public void onConfigured(@NonNull CameraCaptureSession session) {
                                    try {
                                        CaptureRequest.Builder req = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                                        req.addTarget(reader.getSurface());
                                        req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                                        session.capture(req.build(), null, handler);
                                    } catch (Throwable e) {
                                        try { result.put("status", "error").put("message", e.getMessage()); } catch (Exception ignored) {}
                                        latch.countDown();
                                    }
                                }

                                @Override
                                public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                                    try { result.put("status", "error").put("message", "Camera configure failed"); } catch (Exception ignored) {}
                                    latch.countDown();
                                }
                            }, handler);
                    } catch (Throwable e) {
                        try { result.put("status", "error").put("message", e.getMessage()); } catch (Exception ignored) {}
                        latch.countDown();
                    }
                }

                @Override
                public void onDisconnected(@NonNull CameraDevice camera) {
                    camera.close();
                    latch.countDown();
                }

                @Override
                public void onError(@NonNull CameraDevice camera, int error) {
                    camera.close();
                    try { result.put("status", "error").put("message", "Camera error " + error); } catch (Exception ignored) {}
                    latch.countDown();
                }
            }, handler);

            boolean ok = latch.await(8, TimeUnit.SECONDS);
            if (!ok && !result.has("status")) return err("Camera capture timeout");
            return result;
        } catch (Throwable t) {
            return err(t.getMessage());
        } finally {
            try { if (openedCam[0] != null) openedCam[0].close(); } catch (Throwable ignored) {}
            try { if (readerHolder[0] != null) readerHolder[0].close(); } catch (Throwable ignored) {}
            thread.quitSafely();
        }
    }

    public static JSONObject startScreenRecord(String outPath, int maxSec, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("SCREEN_REC_START");
        if (outPath == null || !SAFE_PATH_PATTERN.matcher(outPath.trim()).matches()) {
            return err("Invalid output path");
        }
        int sec = Math.max(5, Math.min(180, maxSec));
        String p = outPath.trim();
        return priv.execFast("pkill -INT screenrecord 2>/dev/null; nohup screenrecord --time-limit " + sec + " " + p + " >/dev/null 2>&1 & echo RECORDING:" + p);
    }

    public static JSONObject stopScreenRecord(PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("SCREEN_REC_STOP");
        return priv.execFast("pkill -INT screenrecord && echo STOPPED || echo NOT_RUNNING");
    }

    // -------------------------------------------------------------------------
    // 5. Thermal, Perms, Safe App Freeze, Data & Safe UID Firewall
    // -------------------------------------------------------------------------

    public static JSONObject getThermalAndHealth(Context ctx) {
        JSONObject r = new JSONObject();
        try {
            r.put("status", "ok");
            if (ctx != null) {
                Intent bat = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (bat != null) {
                    int tempTenths = bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
                    int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    int voltMv = bat.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
                    r.put("battery_temp_c", tempTenths / 10.0);
                    r.put("battery_percent", (level * 100) / Math.max(1, scale));
                    r.put("battery_mv", voltMv);
                }
                ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) {
                    ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                    am.getMemoryInfo(mi);
                    r.put("ram_avail_mb", mi.availMem / (1024L * 1024L));
                    r.put("ram_total_mb", mi.totalMem / (1024L * 1024L));
                    r.put("low_memory", mi.lowMemory);
                }
            }
        } catch (Throwable t) {
            return err(t.getMessage());
        }
        return r;
    }

    public static JSONObject grantAllRuntimePerms(Context ctx, String pkg, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("PERMS_GRANT_ALL");
        if (ctx == null) return err("Context unavailable");
        if (!isValidPkg(pkg)) return err("Invalid package name");
        try {
            PackageManager pm = ctx.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
            if (pi.requestedPermissions == null) {
                return new JSONObject().put("status", "ok").put("granted", 0);
            }
            StringBuilder sb = new StringBuilder();
            int count = 0;
            for (String perm : pi.requestedPermissions) {
                try {
                    PermissionInfo pinfo = pm.getPermissionInfo(perm, 0);
                    int prot = pinfo.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE;
                    if (prot == PermissionInfo.PROTECTION_DANGEROUS) {
                        if (sb.length() > 0) sb.append("; ");
                        sb.append("pm grant ").append(pkg).append(' ').append(perm).append(" 2>/dev/null");
                        count++;
                    }
                } catch (Throwable ignored) {}
            }
            if (count == 0) return new JSONObject().put("status", "ok").put("granted", 0);
            JSONObject r = priv.execFast(sb.toString());
            r.put("package", pkg).put("attempted_perms", count);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject uidProxy(Context ctx, String action, String pkg, String proxyUrl, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_PROXY");
        String act = action == null ? "status" : action.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(act) || "reset".equals(act)) {
            return priv.execFast(
                "iptables -t nat -F FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -D OUTPUT -j FUSION_PROXY 2>/dev/null; " +
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "echo UID_PROXY_OFF"
            );
        }
        if ("status".equals(act)) {
            return priv.execFast(
                "iptables -t nat -L FUSION_PROXY -n -v 2>/dev/null || echo NO_CHAIN; " +
                "pgrep -af termux-tproxy-relay 2>/dev/null || echo NO_RELAY"
            );
        }
        if (!"set".equals(act)) {
            return err("Usage: UID_PROXY <set <pkg> <proxy_url> | off | status>");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (proxyUrl == null || !PROXY_URL_PATTERN.matcher(proxyUrl.trim()).matches()) {
            return err("Invalid proxy URL (expected http://[u:p@]host:port or socks5://[u:p@]host:port)");
        }
        if (CORE_PROTECTED_PACKAGES.contains(pkg)) {
            return err("Blocked by safety guard: cannot proxy core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cleanUrl = proxyUrl.trim();
            JSONObject r = priv.execFast(
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "nohup /usr/local/bin/termux-tproxy-relay 12345 '" + cleanUrl + "' >/dev/null 2>&1 & " +
                "sleep 0.2; " +
                "iptables -t nat -N FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -F FUSION_PROXY; " +
                "iptables -t nat -C OUTPUT -j FUSION_PROXY 2>/dev/null || iptables -t nat -I OUTPUT 1 -j FUSION_PROXY; " +
                "iptables -t nat -A FUSION_PROXY -d 127.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 10.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 172.16.0.0/12 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 192.168.0.0/16 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -p tcp -m owner --uid-owner " + uid + " -j REDIRECT --to-ports 12345; " +
                "echo UID_PROXY_ACTIVE:" + uid
            );
            r.put("package", pkg).put("uid", uid).put("listen_port", 12345);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject freezeUserApp(Context ctx, String pkg, boolean freeze, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("APP_FREEZE");
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (CORE_PROTECTED_PACKAGES.contains(pkg) || pkg.startsWith("com.android.") || pkg.startsWith("android.")) {
            return err("Blocked by anti-bootloop guard: cannot freeze core package " + pkg);
        }
        try {
            if (ctx != null) {
                android.content.pm.ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
                boolean isSystem = (ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
                if (isSystem) {
                    return err("Blocked by anti-bootloop guard: system app cannot be frozen (" + pkg + ")");
                }
            }
            String cmd = freeze ? ("pm disable-user --user 0 " + pkg) : ("pm enable " + pkg);
            return priv.execFast(cmd);
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject uidProxy(Context ctx, String action, String pkg, String proxyUrl, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_PROXY");
        String act = action == null ? "status" : action.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(act) || "reset".equals(act)) {
            return priv.execFast(
                "iptables -t nat -F FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -D OUTPUT -j FUSION_PROXY 2>/dev/null; " +
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "echo UID_PROXY_OFF"
            );
        }
        if ("status".equals(act)) {
            return priv.execFast(
                "iptables -t nat -L FUSION_PROXY -n -v 2>/dev/null || echo NO_CHAIN; " +
                "pgrep -af termux-tproxy-relay 2>/dev/null || echo NO_RELAY"
            );
        }
        if (!"set".equals(act)) {
            return err("Usage: UID_PROXY <set <pkg> <proxy_url> | off | status>");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (proxyUrl == null || !PROXY_URL_PATTERN.matcher(proxyUrl.trim()).matches()) {
            return err("Invalid proxy URL (expected http://[u:p@]host:port or socks5://[u:p@]host:port)");
        }
        if (CORE_PROTECTED_PACKAGES.contains(pkg)) {
            return err("Blocked by safety guard: cannot proxy core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cleanUrl = proxyUrl.trim();
            JSONObject r = priv.execFast(
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "nohup /usr/local/bin/termux-tproxy-relay 12345 '" + cleanUrl + "' >/dev/null 2>&1 & " +
                "sleep 0.2; " +
                "iptables -t nat -N FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -F FUSION_PROXY; " +
                "iptables -t nat -C OUTPUT -j FUSION_PROXY 2>/dev/null || iptables -t nat -I OUTPUT 1 -j FUSION_PROXY; " +
                "iptables -t nat -A FUSION_PROXY -d 127.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 10.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 172.16.0.0/12 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 192.168.0.0/16 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -p tcp -m owner --uid-owner " + uid + " -j REDIRECT --to-ports 12345; " +
                "echo UID_PROXY_ACTIVE:" + uid
            );
            r.put("package", pkg).put("uid", uid).put("listen_port", 12345);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject setMobileData(boolean enable, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("NET_DATA");
        return priv.execFast("svc data " + (enable ? "enable" : "disable"));
    }

    public static JSONObject uidFirewall(Context ctx, String action, String pkg, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_FW");
        String act = action == null ? "list" : action.trim().toLowerCase(Locale.ROOT);
        if ("reset".equals(act)) {
            return priv.execFast("iptables -F FUSION_FW 2>/dev/null; iptables -D OUTPUT -j FUSION_FW 2>/dev/null; echo FW_RESET");
        }
        if ("list".equals(act)) {
            return priv.execFast("iptables -L FUSION_FW -n -v 2>/dev/null || echo EMPTY");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (CORE_PROTECTED_PACKAGES.contains(pkg) && "block".equals(act)) {
            return err("Blocked by safety guard: cannot firewall core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            if ("block".equals(act)) {
                return priv.execFast(
                    "iptables -N FUSION_FW 2>/dev/null; " +
                    "iptables -C OUTPUT -j FUSION_FW 2>/dev/null || iptables -I OUTPUT 1 -j FUSION_FW; " +
                    "iptables -C FUSION_FW -m owner --uid-owner " + uid + " -j DROP 2>/dev/null || " +
                    "iptables -A FUSION_FW -m owner --uid-owner " + uid + " -j DROP; " +
                    "echo BLOCKED_UID:" + uid
                );
            } else if ("allow".equals(act)) {
                return priv.execFast("iptables -D FUSION_FW -m owner --uid-owner " + uid + " -j DROP 2>/dev/null; echo ALLOWED_UID:" + uid);
            }
            return err("Usage: UID_FW <block|allow|reset|list> [pkg]");
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    public static JSONObject uidProxy(Context ctx, String action, String pkg, String proxyUrl, PrivExecutor priv) {
        if (!isRootAvailable(priv)) return rootRequiredError("UID_PROXY");
        String act = action == null ? "status" : action.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(act) || "reset".equals(act)) {
            return priv.execFast(
                "iptables -t nat -F FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -D OUTPUT -j FUSION_PROXY 2>/dev/null; " +
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "echo UID_PROXY_OFF"
            );
        }
        if ("status".equals(act)) {
            return priv.execFast(
                "iptables -t nat -L FUSION_PROXY -n -v 2>/dev/null || echo NO_CHAIN; " +
                "pgrep -af termux-tproxy-relay 2>/dev/null || echo NO_RELAY"
            );
        }
        if (!"set".equals(act)) {
            return err("Usage: UID_PROXY <set <pkg> <proxy_url> | off | status>");
        }
        if (!isValidPkg(pkg)) return err("Invalid package name");
        if (proxyUrl == null || !PROXY_URL_PATTERN.matcher(proxyUrl.trim()).matches()) {
            return err("Invalid proxy URL (expected http://[u:p@]host:port or socks5://[u:p@]host:port)");
        }
        if (CORE_PROTECTED_PACKAGES.contains(pkg)) {
            return err("Blocked by safety guard: cannot proxy core package " + pkg);
        }
        try {
            if (ctx == null) return err("No context");
            int uid = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cleanUrl = proxyUrl.trim();
            JSONObject r = priv.execFast(
                "pkill -f termux-tproxy-relay 2>/dev/null; " +
                "nohup /usr/local/bin/termux-tproxy-relay 12345 '" + cleanUrl + "' >/dev/null 2>&1 & " +
                "sleep 0.2; " +
                "iptables -t nat -N FUSION_PROXY 2>/dev/null; " +
                "iptables -t nat -F FUSION_PROXY; " +
                "iptables -t nat -C OUTPUT -j FUSION_PROXY 2>/dev/null || iptables -t nat -I OUTPUT 1 -j FUSION_PROXY; " +
                "iptables -t nat -A FUSION_PROXY -d 127.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 10.0.0.0/8 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 172.16.0.0/12 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -d 192.168.0.0/16 -j RETURN; " +
                "iptables -t nat -A FUSION_PROXY -p tcp -m owner --uid-owner " + uid + " -j REDIRECT --to-ports 12345; " +
                "echo UID_PROXY_ACTIVE:" + uid
            );
            r.put("package", pkg).put("uid", uid).put("listen_port", 12345);
            return r;
        } catch (Throwable t) {
            return err(t.getMessage());
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static boolean isValidPkg(String pkg) {
        return pkg != null && PKG_PATTERN.matcher(pkg.trim()).matches();
    }

    private static JSONObject err(String msg) {
        JSONObject j = new JSONObject();
        try {
            j.put("status", "error").put("message", msg == null ? "unknown error" : msg);
        } catch (Exception ignored) {}
        return j;
    }
}
