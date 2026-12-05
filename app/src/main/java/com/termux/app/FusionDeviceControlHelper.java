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

    public static int resolveDisplayId(int idOrSlot) {
        Integer mapped = SLOT_TO_DISPLAY.get(idOrSlot);
        return mapped != null ? mapped : idOrSlot;
    }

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
    private static final Map<Integer, FloatingWindowHolder> FLOATING_WINDOWS = new ConcurrentHashMap<>();
    private static final Map<Integer, int[]> HOST_DISPLAY_DIMS = new ConcurrentHashMap<>();
    private static final Map<Integer, Integer> SLOT_TO_DISPLAY = new ConcurrentHashMap<>();
    private static volatile boolean sStealthActive = false;
    private static volatile int sSavedBrightness = 128;
    private static volatile int sSavedBrightnessMode = 1;
    private static volatile int sLastHostDisplayId = -1;

    private static final class FloatingWindowHolder {
        final android.view.View view;
        volatile Thread thread;
        volatile boolean running = true;
        FloatingWindowHolder(android.view.View view, Thread thread) {
            this.view = view;
            this.thread = thread;
        }
    }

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

    public static JSONObject createVirtualDisplay(Context ctx, String name, int width, int height, int dpi, String mode, PrivExecutor priv) {
        JSONObject res = new JSONObject();
        try {
            if (ctx == null) return err("No Android context");
            int w = Math.max(360, Math.min(2400, width));
            int h = Math.max(640, Math.min(3200, height));
            int d = Math.max(120, Math.min(640, dpi));
            String safeName = (name == null || name.trim().isEmpty()) ? "fusion_vdisplay" : name.trim();
            boolean wantFloating = "floating".equalsIgnoreCase(mode);

            if (isRootAvailable(priv)) {
                String ping = sendHostControl("PING");
                if (ping == null) {
                    priv.execFast(
                        "APK=$(pm path com.termux | head -n1 | cut -d: -f2); " +
                        "touch /data/local/tmp/fusion_vdisplay.log && chmod 666 /data/local/tmp/fusion_vdisplay.log; " +
                        "su 1000 sh -c \"CLASSPATH=\\\"$APK\\\" nohup app_process / com.termux.app.FusionVirtualDisplayHost " +
                        "</dev/null >/data/local/tmp/fusion_vdisplay.log 2>&1 &\""
                    );
                    for (int i = 0; i < 20; i++) {
                        try { Thread.sleep(150L); } catch (InterruptedException ignored) {}
                        if (sendHostControl("PING") != null) break;
                    }
                }
                String modeStr = wantFloating ? "floating" : "headless";
                String createResp = sendHostControl("CREATE " + safeName + " " + w + " " + h + " " + d + " " + modeStr);
                if (createResp != null) {
                    JSONObject parsed = new JSONObject(createResp);
                    int did = parsed.optInt("display_id", -1);
                    int slotId = parsed.optInt("slot_id", did);
                    if (did > 0) {
                        sLastHostDisplayId = did;
                        HOST_DISPLAY_DIMS.put(did, new int[]{w, h});
                        if (slotId > 0) SLOT_TO_DISPLAY.put(slotId, did);
                        com.termux.app.launcher.LockAccessibilityService.setPreferredDisplayId(did);
                        if (wantFloating) showFloatingPreview(ctx, w, h, did, slotId, priv);
                    }
                    return parsed;
                }
                return err("Trusted VirtualDisplay host failed to start (check /data/local/tmp/fusion_vdisplay.log)");
            }

            DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            if (dm == null) return err("DisplayManager unavailable");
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
            res.put("mode", wantFloating ? "floating" : "headless");
            res.put("trusted_host", false);
            if (wantFloating) showFloatingPreview(ctx, w, h, displayId, displayId, priv);
        } catch (Throwable t) {
            return err(t.getMessage());
        }
        return res;
    }

    public static JSONObject setVirtualDisplayMode(Context ctx, int displayId, String mode, PrivExecutor priv) {
        int resolved = displayId > 0 ? resolveDisplayId(displayId) : sLastHostDisplayId;
        int did = resolved;
        if (did <= 0) return err("No active VirtualDisplay");
        String m = "floating".equalsIgnoreCase(mode) ? "floating" : "headless";
        String resp = sendHostControl("MODE " + did + " " + m);
        if (resp == null) {
            VirtualDisplayHolder vh = VIRTUAL_DISPLAYS.get(did);
            if (vh == null) return err("Trusted VirtualDisplay host is not running");
            if ("floating".equals(m)) {
                showFloatingPreview(ctx, vh.width, vh.height, did, did, priv);
            } else {
                hideFloatingPreview(ctx, did);
            }
            try {
                return new JSONObject().put("status", "ok").put("display_id", did).put("mode", m).put("trusted_host", false);
            } catch (Throwable t) { return err(t.getMessage()); }
        }
        if ("floating".equals(m)) {
            int[] dims = HOST_DISPLAY_DIMS.get(did);
            int w = dims != null ? dims[0] : 720;
            int h = dims != null ? dims[1] : 1280;
            int slotId = did;
            for (Map.Entry<Integer, Integer> en : SLOT_TO_DISPLAY.entrySet()) {
                if (en.getValue() == did) { slotId = en.getKey(); break; }
            }
            showFloatingPreview(ctx, w, h, did, slotId, priv);
        } else {
            hideFloatingPreview(ctx, did);
        }
        try { return new JSONObject(resp); } catch (Throwable t) { return err(resp); }
    }

    private static android.widget.ImageView makeFloatingIconBtn(Context ctx, String kind, int color) {
        android.widget.ImageView iv = new android.widget.ImageView(ctx);
        final float strokePx = Math.max(2f, ctx.getResources().getDisplayMetrics().density * 1.5f);
        final float rPx = ctx.getResources().getDisplayMetrics().density * 3.5f;
        iv.setImageDrawable(new android.graphics.drawable.Drawable() {
            final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            {
                p.setColor(color);
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setStrokeWidth(strokePx);
                p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            }
            @Override
            public void draw(@NonNull android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                if ("monitor".equals(kind)) {
                    c.drawRect(cx - rPx * 1.15f, cy - rPx * 0.85f, cx + rPx * 1.15f, cy + rPx * 0.45f, p);
                    c.drawLine(cx, cy + rPx * 0.45f, cx, cy + rPx * 0.9f, p);
                    c.drawLine(cx - rPx * 0.6f, cy + rPx * 0.95f, cx + rPx * 0.6f, cy + rPx * 0.95f, p);
                } else if ("back".equals(kind)) {
                    c.drawLine(cx + rPx * 0.45f, cy - rPx, cx - rPx * 0.55f, cy, p);
                    c.drawLine(cx - rPx * 0.55f, cy, cx + rPx * 0.45f, cy + rPx, p);
                } else if ("min".equals(kind)) {
                    c.drawLine(cx - rPx, cy, cx + rPx, cy, p);
                } else if ("resize".equals(kind)) {
                    c.drawRect(cx - rPx, cy - rPx, cx + rPx, cy + rPx, p);
                } else if ("close".equals(kind)) {
                    c.drawLine(cx - rPx, cy - rPx, cx + rPx, cy + rPx, p);
                    c.drawLine(cx + rPx, cy - rPx, cx - rPx, cy + rPx, p);
                }
            }
            @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
            @Override public void setColorFilter(android.graphics.ColorFilter cf) { p.setColorFilter(cf); }
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        });
        return iv;
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static void showFloatingPreview(Context ctx, int w, int h, int displayId, int slotId, PrivExecutor priv) {
        if (ctx == null) return;
        hideFloatingPreview(ctx, displayId);
        final int offsetStep = FLOATING_WINDOWS.size();
        final int topBarH = dp(ctx, 26);
        final int initX = dp(ctx, 16 + (offsetStep * 28));
        final int initY = dp(ctx, 64 + (offsetStep * 28));
        final int[] presetW = {dp(ctx, 145), dp(ctx, 205), dp(ctx, 275)};
        final int[] presetScreenH = {
            Math.round(presetW[0] * (float) h / Math.max(1, w)),
            Math.round(presetW[1] * (float) h / Math.max(1, w)),
            Math.round(presetW[2] * (float) h / Math.max(1, w))
        };

        new Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                android.view.WindowManager wm = (android.view.WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
                if (wm == null) return;
                final int[] sizeStep = {0};
                final int[] presetH = {
                    presetScreenH[0] + topBarH,
                    presetScreenH[1] + topBarH,
                    presetScreenH[2] + topBarH
                };

                android.widget.LinearLayout root = new android.widget.LinearLayout(ctx);
                root.setOrientation(android.widget.LinearLayout.VERTICAL);
                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                bg.setColor(android.graphics.Color.parseColor("#E6111827"));
                bg.setCornerRadius(dp(ctx, 10));
                bg.setStroke(dp(ctx, 1), android.graphics.Color.parseColor("#44FFFFFF"));
                root.setBackground(bg);
                root.setClipToOutline(true);

                // Clean normal top bar (no blue overlay)
                android.widget.LinearLayout topBar = new android.widget.LinearLayout(ctx);
                topBar.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                topBar.setGravity(android.view.Gravity.CENTER_VERTICAL);
                topBar.setBackgroundColor(android.graphics.Color.parseColor("#CC0B0F19"));
                android.widget.LinearLayout.LayoutParams tbLp = new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 26));

                android.widget.LinearLayout dragArea = new android.widget.LinearLayout(ctx);
                dragArea.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                dragArea.setGravity(android.view.Gravity.CENTER_VERTICAL);
                dragArea.setPadding(dp(ctx, 6), 0, 0, 0);

                android.widget.ImageView monitorIcon = makeFloatingIconBtn(ctx, "monitor", android.graphics.Color.parseColor("#9CA3AF"));
                dragArea.addView(monitorIcon, new android.widget.LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 26)));

                android.widget.TextView idLabel = new android.widget.TextView(ctx);
                idLabel.setText(String.valueOf(slotId > 0 ? slotId : displayId));
                idLabel.setTextColor(android.graphics.Color.parseColor("#9CA3AF"));
                idLabel.setTextSize(9.5f);
                idLabel.setPadding(dp(ctx, 3), 0, 0, 0);
                idLabel.setGravity(android.view.Gravity.CENTER_VERTICAL);
                dragArea.addView(idLabel, new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, android.widget.LinearLayout.LayoutParams.MATCH_PARENT));

                topBar.addView(dragArea, new android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 1f));

                int btnW = dp(ctx, 20);
                int btnH = dp(ctx, 26);
                android.widget.ImageView backBtn = makeFloatingIconBtn(ctx, "back", android.graphics.Color.parseColor("#E5E7EB"));
                topBar.addView(backBtn, new android.widget.LinearLayout.LayoutParams(btnW, btnH));

                android.widget.ImageView minBtn = makeFloatingIconBtn(ctx, "min", android.graphics.Color.parseColor("#E5E7EB"));
                topBar.addView(minBtn, new android.widget.LinearLayout.LayoutParams(btnW, btnH));

                android.widget.ImageView resizeBtn = makeFloatingIconBtn(ctx, "resize", android.graphics.Color.parseColor("#E5E7EB"));
                topBar.addView(resizeBtn, new android.widget.LinearLayout.LayoutParams(btnW, btnH));

                android.widget.ImageView closeBtn = makeFloatingIconBtn(ctx, "close", android.graphics.Color.parseColor("#FCA5A5"));
                topBar.addView(closeBtn, new android.widget.LinearLayout.LayoutParams(dp(ctx, 22), btnH));

                root.addView(topBar, tbLp);

                final android.view.SurfaceView sv = new android.view.SurfaceView(ctx);
                sv.getHolder().setFixedSize(w, h);
                final int cornerR = dp(ctx, 10);
                sv.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override
                    public void getOutline(android.view.View view, android.graphics.Outline outline) {
                        if (view.getWidth() <= 0 || view.getHeight() <= 0) return;
                        outline.setRoundRect(0, -cornerR, view.getWidth(), view.getHeight(), cornerR);
                    }
                });
                sv.setClipToOutline(true);
                root.addView(sv, new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

                final android.widget.ImageView iv = new android.widget.ImageView(ctx);
                iv.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
                iv.setVisibility(android.view.View.GONE);
                root.addView(iv, new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

                int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : android.view.WindowManager.LayoutParams.TYPE_PHONE;
                android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    presetW[0], presetH[0], type,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    android.graphics.PixelFormat.TRANSLUCENT);
                lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
                lp.windowAnimations = 0;
                lp.x = initX;
                lp.y = initY;

                dragArea.setOnTouchListener(new android.view.View.OnTouchListener() {
                    int ix, iy; float dx, dy;
                    @Override
                    public boolean onTouch(android.view.View v, android.view.MotionEvent e) {
                        switch (e.getActionMasked()) {
                            case android.view.MotionEvent.ACTION_DOWN:
                                ix = lp.x; iy = lp.y; dx = e.getRawX(); dy = e.getRawY(); return true;
                            case android.view.MotionEvent.ACTION_MOVE:
                                lp.x = ix + (int) (e.getRawX() - dx);
                                lp.y = iy + (int) (e.getRawY() - dy);
                                try { wm.updateViewLayout(root, lp); } catch (Throwable ignored) {}
                                return true;
                        }
                        return false;
                    }
                });

                android.view.View.OnTouchListener previewTouchListener = new android.view.View.OnTouchListener() {
                    float downX, downY;
                    @Override
                    public boolean onTouch(android.view.View v, android.view.MotionEvent e) {
                        if (priv == null) return true;
                        int vw = Math.max(1, v.getWidth());
                        int vh = Math.max(1, v.getHeight());
                        switch (e.getActionMasked()) {
                            case android.view.MotionEvent.ACTION_DOWN:
                                downX = e.getX();
                                downY = e.getY();
                                return true;
                            case android.view.MotionEvent.ACTION_UP:
                                float upX = e.getX(), upY = e.getY();
                                int x1 = Math.max(0, Math.min(w - 1, (int) (downX * w / vw)));
                                int y1 = Math.max(0, Math.min(h - 1, (int) (downY * h / vh)));
                                int x2 = Math.max(0, Math.min(w - 1, (int) (upX * w / vw)));
                                int y2 = Math.max(0, Math.min(h - 1, (int) (upY * h / vh)));
                                double dist = Math.hypot(upX - downX, upY - downY);
                                new Thread(() -> {
                                    if (dist >= 18.0) {
                                        priv.execFast("input -d " + displayId + " swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " 220");
                                    } else {
                                        priv.execFast("input -d " + displayId + " tap " + x2 + " " + y2);
                                    }
                                }).start();
                                return true;
                        }
                        return true;
                    }
                };
                sv.setOnTouchListener(previewTouchListener);
                iv.setOnTouchListener(previewTouchListener);

                backBtn.setOnClickListener(v -> {
                    if (priv != null) new Thread(() -> priv.execFast("input -d " + displayId + " keyevent 4")).start();
                });

                minBtn.setOnClickListener(v -> new Thread(() -> setVirtualDisplayMode(ctx, displayId, "headless", priv)).start());

                resizeBtn.setOnClickListener(v -> {
                    sizeStep[0] = (sizeStep[0] + 1) % 3;
                    lp.width = presetW[sizeStep[0]];
                    lp.height = presetH[sizeStep[0]];
                    try { wm.updateViewLayout(root, lp); } catch (Throwable ignored) {}
                });

                closeBtn.setOnClickListener(v -> new Thread(() -> destroyVirtualDisplay(ctx, displayId, priv)).start());

                final FloatingWindowHolder[] holderRef = new FloatingWindowHolder[1];
                holderRef[0] = new FloatingWindowHolder(root, null);
                FLOATING_WINDOWS.put(displayId, holderRef[0]);

                sv.getHolder().addCallback(new android.view.SurfaceHolder.Callback() {
                    @Override
                    public void surfaceCreated(android.view.SurfaceHolder holder) {
                        FusionSurfaceProvider.putSurface(displayId, holder.getSurface());
                        new Thread(() -> {
                            boolean gpuOk = false;
                            try {
                                String resp = sendHostControl("ATTACH_SURFACE " + displayId);
                                if (resp != null) gpuOk = new JSONObject(resp).optBoolean("gpu", false);
                            } catch (Throwable ignored) {}
                            if (!gpuOk) {
                                VirtualDisplayHolder vh = VIRTUAL_DISPLAYS.get(displayId);
                                if (vh != null && vh.display != null && holder.getSurface() != null && holder.getSurface().isValid()) {
                                    try {
                                        vh.display.setSurface(holder.getSurface());
                                        gpuOk = true;
                                    } catch (Throwable ignored) {}
                                }
                            }
                            if (!gpuOk) {
                                FusionSurfaceProvider.removeSurface(displayId);
                                root.post(() -> {
                                    FloatingWindowHolder h = holderRef[0];
                                    if (h == null || !h.running) return;
                                    sv.setVisibility(android.view.View.GONE);
                                    iv.setVisibility(android.view.View.VISIBLE);
                                    if (h.thread == null) {
                                        h.thread = startFallbackPolling(h, iv, displayId);
                                    }
                                });
                            }
                        }, "fusion-surface-attach-" + displayId).start();
                    }

                    @Override
                    public void surfaceChanged(android.view.SurfaceHolder holder, int format, int width, int height) {}

                    @Override
                    public void surfaceDestroyed(android.view.SurfaceHolder holder) {
                        FusionSurfaceProvider.removeSurface(displayId);
                        VirtualDisplayHolder vh = VIRTUAL_DISPLAYS.get(displayId);
                        if (vh != null && vh.display != null && vh.reader != null) {
                            try { vh.display.setSurface(vh.reader.getSurface()); } catch (Throwable ignored) {}
                        }
                        new Thread(() -> sendHostControl("DETACH_SURFACE " + displayId), "fusion-surface-detach-" + displayId).start();
                    }
                });

                wm.addView(root, lp);
            } catch (Throwable ignored) {}
        });
    }

    private static Thread startFallbackPolling(FloatingWindowHolder holder, android.widget.ImageView iv, int displayId) {
        Thread t = new Thread(() -> {
            Bitmap reusable = null;
            while (holder != null && holder.running) {
                try (java.net.Socket s = new java.net.Socket("127.0.0.1", FusionVirtualDisplayHost.PORT)) {
                    s.setSoTimeout(1500);
                    s.getOutputStream().write(("FRAME " + displayId + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    s.getOutputStream().flush();
                    java.io.DataInputStream dis = new java.io.DataInputStream(s.getInputStream());
                    int len = dis.readInt();
                    if (len > 0 && len < 4_000_000) {
                        byte[] buf = new byte[len];
                        dis.readFully(buf);
                        android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
                        opts.inMutable = true;
                        if (reusable != null && !reusable.isRecycled()) opts.inBitmap = reusable;
                        Bitmap bmp = null;
                        try {
                            bmp = android.graphics.BitmapFactory.decodeByteArray(buf, 0, len, opts);
                        } catch (IllegalArgumentException iae) {
                            opts.inBitmap = null;
                            bmp = android.graphics.BitmapFactory.decodeByteArray(buf, 0, len, opts);
                        }
                        if (bmp != null) reusable = bmp;
                        final Bitmap toShow = bmp;
                        if (toShow != null && holder.running) {
                            iv.post(() -> {
                                if (holder.running) {
                                    iv.setImageBitmap(toShow);
                                    iv.invalidate();
                                }
                            });
                        }
                    }
                } catch (Throwable ignored) {}
                try { Thread.sleep(110L); } catch (InterruptedException ignored) { break; }
            }
        }, "fusion-vdisplay-preview-" + displayId);
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static void hideFloatingPreview(Context ctx, int displayId) {
        FusionSurfaceProvider.removeSurface(displayId);
        new Thread(() -> sendHostControl("DETACH_SURFACE " + displayId), "fusion-surface-detach-" + displayId).start();
        FloatingWindowHolder holder = FLOATING_WINDOWS.remove(displayId);
        if (holder != null) {
            holder.running = false;
            if (holder.thread != null) holder.thread.interrupt();
            if (holder.view != null && ctx != null) {
                new Handler(android.os.Looper.getMainLooper()).post(() -> {
                    try {
                        android.view.WindowManager wm = (android.view.WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
                        if (wm != null) wm.removeViewImmediate(holder.view);
                    } catch (Throwable ignored) {}
                });
            }
        }
    }

    private static byte[] fetchHostBinary(String cmd) {
        try (java.net.Socket s = new java.net.Socket("127.0.0.1", FusionVirtualDisplayHost.PORT)) {
            s.setSoTimeout(4000);
            s.getOutputStream().write((cmd + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            s.getOutputStream().flush();
            java.io.DataInputStream dis = new java.io.DataInputStream(s.getInputStream());
            int len = dis.readInt();
            if (len <= 0 || len > 16_000_000) return null;
            byte[] buf = new byte[len];
            dis.readFully(buf);
            return buf;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String sendHostControl(String cmd) {
        try (java.net.Socket s = new java.net.Socket("127.0.0.1", FusionVirtualDisplayHost.PORT)) {
            s.setSoTimeout(3000);
            java.io.OutputStream out = s.getOutputStream();
            out.write((cmd + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.flush();
            java.io.BufferedReader br = new java.io.BufferedReader(
                new java.io.InputStreamReader(s.getInputStream(), java.nio.charset.StandardCharsets.UTF_8));
            return br.readLine();
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static JSONObject listVirtualDisplays(Context ctx) {
        JSONObject res = new JSONObject();
        try {
            JSONArray arr = new JSONArray();
            String hostList = sendHostControl("LIST");
            if (hostList != null) {
                try {
                    JSONArray hArr = new JSONObject(hostList).optJSONArray("displays");
                    if (hArr != null) {
                        for (int i = 0; i < hArr.length(); i++) arr.put(hArr.getJSONObject(i));
                    }
                } catch (Throwable ignored) {}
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
        displayId = resolveDisplayId(displayId);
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
                    com.termux.app.launcher.LockAccessibilityService.setPreferredDisplayId(displayId);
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

    public static JSONObject screenshotVirtualDisplay(int displayId, String outPath) {
        displayId = resolveDisplayId(displayId);
        String target = (outPath == null || outPath.trim().isEmpty())
            ? ("/sdcard/vdisplay_" + displayId + ".png")
            : outPath.trim();
        if (!SAFE_PATH_PATTERN.matcher(target).matches()) return err("Invalid output path");

        VirtualDisplayHolder h = VIRTUAL_DISPLAYS.get(displayId);
        if (h == null) {
            byte[] png = fetchHostBinary("SNAP_BYTES " + displayId);
            if (png != null && png.length > 0) {
                try {
                    File f = new File(target);
                    if (f.getParentFile() != null) f.getParentFile().mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(f)) {
                        fos.write(png);
                    }
                    return new JSONObject().put("status", "ok").put("display_id", displayId)
                        .put("path", target).put("bytes", png.length);
                } catch (Throwable t) {
                    return err(t.getMessage());
                }
            }
            return err("VirtualDisplay not found or no frame ready: " + displayId);
        }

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

    public static JSONObject destroyVirtualDisplay(Context ctx, int displayId, PrivExecutor priv) {
        displayId = resolveDisplayId(displayId);
        hideFloatingPreview(ctx, displayId);
        HOST_DISPLAY_DIMS.remove(displayId);
        final int realId = displayId;
        SLOT_TO_DISPLAY.values().removeIf(v -> v == realId);
        com.termux.app.launcher.LockAccessibilityService.setPreferredDisplayId(-1);
        if (isRootAvailable(priv) && displayId > 0) {
            priv.execFast(
                "BLK=$(dumpsys activity activities | awk '/Display #" + displayId + " /{f=1;next} /Display #|ResumedActivity:|mFocusedApp/{f=0} f'); " +
                "for p in $(printf '%s\\n' \"$BLK\" | grep -oE 'u0 [a-zA-Z0-9._]+/' | cut -d' ' -f2 | tr -d '/' | sort -u); do " +
                "case \"$p\" in com.termux|com.android.systemui|com.transsion.*) ;; *) am force-stop \"$p\";; esac; done; " +
                "sleep 0.25"
            );
        }
        VirtualDisplayHolder h = VIRTUAL_DISPLAYS.remove(displayId);
        if (h == null) {
            String hostStop = sendHostControl("DESTROY " + displayId);
            if (hostStop != null) {
                try { return new JSONObject(hostStop); } catch (Throwable ignored) {}
            }
            return err("VirtualDisplay not found: " + displayId);
        }
        try {
            h.display.release();
            h.reader.close();
            return new JSONObject().put("status", "ok").put("destroyed_display_id", displayId);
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
            String cleanUrl = resolveProxyHostname(proxyUrl.trim());
            JSONObject r = priv.execFast(
                "BIN=/data/local/tmp/termux-tproxy-relay; " +
                "[ -x \"$BIN\" ] || BIN=/data/local/nhsystem/kalifs/usr/local/bin/termux-tproxy-relay; " +
                "[ -x \"$BIN\" ] || BIN=/usr/local/bin/termux-tproxy-relay; " +
                "for p in $(ps -eo pid,comm | awk '/termux-tproxy/ {print $1}'); do kill -9 $p 2>/dev/null; done; " +
                "nohup \"$BIN\" 12345 '" + cleanUrl + "' </dev/null >/data/local/tmp/tproxy.log 2>&1 & " +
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

    private static String resolveProxyHostname(String url) {
        try {
            int schemeIdx = url.indexOf("://");
            if (schemeIdx < 0) return url;
            String prefix = url.substring(0, schemeIdx + 3);
            String rest = url.substring(schemeIdx + 3);
            int atIdx = rest.lastIndexOf('@');
            String auth = atIdx >= 0 ? rest.substring(0, atIdx + 1) : "";
            String hostPort = atIdx >= 0 ? rest.substring(atIdx + 1) : rest;
            int slashIdx = hostPort.indexOf('/');
            if (slashIdx >= 0) hostPort = hostPort.substring(0, slashIdx);
            int colonIdx = hostPort.lastIndexOf(':');
            if (colonIdx <= 0) return url;
            String host = hostPort.substring(0, colonIdx);
            String port = hostPort.substring(colonIdx);
            if (!host.matches("^\\d+\\.\\d+\\.\\d+\\.\\d+$")) {
                String ip = java.net.InetAddress.getByName(host).getHostAddress();
                if (ip != null && !ip.isEmpty()) return prefix + auth + ip + port;
            }
        } catch (Throwable ignored) {}
        return url;
    }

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
