package com.termux.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Multi-VirtualDisplay host running as UID 1000 (system) via app_process.
 * Pure headless ImageReader per displayId (immune to OEM ViewGroup hooks).
 */
public final class FusionVirtualDisplayHost {

    public static final int PORT = 19847;
    private static final int VIRTUAL_DISPLAY_FLAG_TRUSTED = 1 << 10;

    private static final class DisplayEntry {
        final int displayId;
        final String name;
        final int width;
        final int height;
        final int dpi;
        final VirtualDisplay virtualDisplay;
        final ImageReader imageReader;
        volatile String mode;
        volatile boolean idle;
        volatile int slotId;
        volatile SurfaceView gpuView;
        volatile WindowManager.LayoutParams gpuLp;
        volatile boolean gpuActive;

        DisplayEntry(int displayId, int slotId, String name, int width, int height, int dpi,
                     String mode, VirtualDisplay virtualDisplay, ImageReader imageReader) {
            this.displayId = displayId;
            this.slotId = slotId;
            this.name = name;
            this.width = width;
            this.height = height;
            this.dpi = dpi;
            this.mode = mode;
            this.idle = false;
            this.virtualDisplay = virtualDisplay;
            this.imageReader = imageReader;
        }
    }

    private static final Map<Integer, DisplayEntry> DISPLAYS = new ConcurrentHashMap<>();
    private static volatile Context sSysCtx;
    private static volatile DisplayManager sDisplayManager;
    private static volatile WindowManager sWindowManager;
    private static volatile Handler sMainHandler;

    public static void main(String[] args) {
        try {
            Looper.prepareMainLooper();
            sMainHandler = new Handler(Looper.myLooper());
            sSysCtx = obtainSystemContext();
            if (sSysCtx == null) {
                System.err.println("ERROR: Failed to obtain system context");
                System.exit(1);
                return;
            }
            sDisplayManager = (DisplayManager) sSysCtx.getSystemService(Context.DISPLAY_SERVICE);
            sWindowManager = (WindowManager) sSysCtx.getSystemService(Context.WINDOW_SERVICE);
            startControlServer();
            Looper.loop();
        } catch (Throwable t) {
            t.printStackTrace();
            System.exit(2);
        }
    }

    private static Context obtainSystemContext() {
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Method systemMain = atClass.getMethod("systemMain");
            Object at = systemMain.invoke(null);
            Method getSysCtx = atClass.getMethod("getSystemContext");
            return (Context) getSysCtx.invoke(at);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void startControlServer() {
        Thread t = new Thread(() -> {
            try (ServerSocket ss = new ServerSocket(PORT, 32, java.net.InetAddress.getByName("127.0.0.1"))) {
                while (true) {
                    try (Socket s = ss.accept();
                         BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                         OutputStream out = s.getOutputStream()) {
                        String line = br.readLine();
                        String cmd = line == null ? "" : line.trim();
                        String upper = cmd.toUpperCase();
                        if (upper.startsWith("FRAME ")) {
                            int did = parseId(cmd.substring(6).trim(), -1);
                            byte[] jpeg = captureFrameBytes(did, Bitmap.CompressFormat.JPEG, 70, 2);
                            DataOutputStream dos = new DataOutputStream(out);
                            dos.writeInt(jpeg != null ? jpeg.length : 0);
                            if (jpeg != null && jpeg.length > 0) dos.write(jpeg);
                            dos.flush();
                        } else if (upper.startsWith("SNAP_BYTES ")) {
                            int did = parseId(cmd.substring(11).trim(), -1);
                            byte[] png = captureFrameBytes(did, Bitmap.CompressFormat.PNG, 95, 1);
                            DataOutputStream dos = new DataOutputStream(out);
                            dos.writeInt(png != null ? png.length : 0);
                            if (png != null && png.length > 0) dos.write(png);
                            dos.flush();
                        } else {
                            String resp = handleCommand(cmd);
                            out.write((resp + "\n").getBytes(StandardCharsets.UTF_8));
                            out.flush();
                        }
                    } catch (Throwable ignored) {}
                }
            } catch (Throwable ignored) {}
        }, "fusion-vdisplay-ctrl");
        t.setDaemon(true);
        t.start();
    }

    private static byte[] captureFrameBytes(int displayId, Bitmap.CompressFormat fmt, int quality, int downsample) {
        DisplayEntry entry = DISPLAYS.get(displayId);
        if (entry == null || entry.imageReader == null) return null;
        Image img = null;
        try {
            img = entry.imageReader.acquireLatestImage();
            if (img == null) return null;
            Image.Plane p = img.getPlanes()[0];
            ByteBuffer buf = p.getBuffer();
            int rowPadding = p.getRowStride() - p.getPixelStride() * entry.width;
            Bitmap bmp = Bitmap.createBitmap(
                entry.width + Math.max(0, rowPadding / Math.max(1, p.getPixelStride())),
                entry.height, Bitmap.Config.ARGB_8888);
            bmp.copyPixelsFromBuffer(buf);
            Bitmap cropped = bmp.getWidth() > entry.width
                ? Bitmap.createBitmap(bmp, 0, 0, entry.width, entry.height) : bmp;
            Bitmap scaled = downsample > 1
                ? Bitmap.createScaledBitmap(cropped, entry.width / downsample, entry.height / downsample, true)
                : cropped;
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            scaled.compress(fmt, quality, baos);
            if (scaled != cropped) scaled.recycle();
            if (cropped != bmp) cropped.recycle();
            bmp.recycle();
            return baos.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            if (img != null) img.close();
        }
    }

    private static String handleCommand(String cmd) {
        try {
            String upper = cmd.toUpperCase();
            if ("PING".equals(upper)) {
                return "{\"status\":\"ok\",\"alive\":true,\"count\":" + DISPLAYS.size() + "}";
            } else if (upper.startsWith("CREATE ")) {
                String[] p = cmd.substring(7).trim().split("\\s+");
                String name = p.length > 0 ? p[0] : "fusion_vdisplay";
                int w = p.length > 1 ? parseId(p[1], 720) : 720;
                int h = p.length > 2 ? parseId(p[2], 1280) : 1280;
                int dpi = p.length > 3 ? parseId(p[3], 320) : 320;
                String mode = p.length > 4 && "floating".equalsIgnoreCase(p[4]) ? "floating" : "headless";
                return createOnMain(name, w, h, dpi, mode).toString();
            } else if ("LIST".equals(upper) || "STATUS".equals(upper)) {
                JSONArray arr = new JSONArray();
                for (DisplayEntry e : DISPLAYS.values()) {
                    if (e.idle) continue;
                    arr.put(new JSONObject()
                        .put("display_id", e.displayId)
                        .put("slot_id", e.slotId)
                        .put("name", e.name)
                        .put("width", e.width)
                        .put("height", e.height)
                        .put("dpi", e.dpi)
                        .put("mode", e.mode));
                }
                return new JSONObject().put("status", "ok").put("displays", arr).toString();
            } else if (upper.startsWith("MODE ")) {
                String[] p = cmd.substring(5).trim().split("\\s+", 2);
                if (p.length < 2) return "{\"status\":\"error\",\"message\":\"Usage: MODE <id> <floating|headless>\"}";
                int did = parseId(p[0], -1);
                DisplayEntry e = resolveEntry(did);
                if (e == null || e.idle) return "{\"status\":\"error\",\"message\":\"Display not found: " + did + "\"}";
                e.mode = "floating".equalsIgnoreCase(p[1]) ? "floating" : "headless";
                return new JSONObject().put("status", "ok").put("display_id", e.displayId).put("slot_id", e.slotId).put("mode", e.mode).toString();
            } else if (upper.startsWith("DESTROY ")) {
                int did = parseId(cmd.substring(8).trim(), -1);
                DisplayEntry e = resolveEntry(did);
                if (e == null) return "{\"status\":\"error\",\"message\":\"Display not found: " + did + "\"}";
                int realId = e.displayId;
                int idleCount = 0;
                for (DisplayEntry x : DISPLAYS.values()) {
                    if (x.idle) idleCount++;
                }
                if (idleCount < 1) {
                    hideGpuOnMain(e);
                    e.idle = true;
                    e.mode = "headless";
                    return new JSONObject().put("status", "ok").put("destroyed_display_id", realId).put("slot_id", e.slotId).put("pooled", true).toString();
                }
                DISPLAYS.remove(realId);
                hideGpuOnMain(e);
                try { e.virtualDisplay.release(); } catch (Throwable ignored) {}
                try { e.imageReader.close(); } catch (Throwable ignored) {}
                return new JSONObject().put("status", "ok").put("destroyed_display_id", realId).put("slot_id", e.slotId).put("pooled", false).toString();
            } else if (upper.startsWith("GPU_SHOW ")) {
                String[] p = cmd.substring(9).trim().split("\\s+");
                if (p.length < 5) return "{\"status\":\"ok\",\"gpu\":false}";
                DisplayEntry e = resolveEntry(parseId(p[0], -1));
                if (e == null || e.idle) return "{\"status\":\"ok\",\"gpu\":false}";
                boolean ok = showGpuOnMain(e, parseId(p[1], 48), parseId(p[2], 220), parseId(p[3], 435), parseId(p[4], 774));
                return new JSONObject().put("status", "ok").put("gpu", ok).put("display_id", e.displayId).toString();
            } else if (upper.startsWith("GPU_MOVE ")) {
                String[] p = cmd.substring(9).trim().split("\\s+");
                if (p.length >= 5) {
                    DisplayEntry e = resolveEntry(parseId(p[0], -1));
                    if (e != null && e.gpuActive) {
                        moveGpuOnMain(e, parseId(p[1], 48), parseId(p[2], 220), parseId(p[3], 435), parseId(p[4], 774));
                    }
                }
                return "{\"status\":\"ok\"}";
            } else if (upper.startsWith("GPU_HIDE ")) {
                DisplayEntry e = resolveEntry(parseId(cmd.substring(9).trim(), -1));
                if (e != null) hideGpuOnMain(e);
                return "{\"status\":\"ok\"}";
            } else if ("PURGE".equals(upper)) {
                int purged = 0;
                for (Map.Entry<Integer, DisplayEntry> en : DISPLAYS.entrySet()) {
                    if (en.getValue().idle) {
                        DISPLAYS.remove(en.getKey());
                        try { en.getValue().virtualDisplay.release(); } catch (Throwable ignored) {}
                        try { en.getValue().imageReader.close(); } catch (Throwable ignored) {}
                        purged++;
                    }
                }
                return new JSONObject().put("status", "ok").put("purged", purged).toString();
            } else if ("STOP".equals(upper) || "STOP_ALL".equals(upper)) {
                for (DisplayEntry e : DISPLAYS.values()) {
                    try { e.virtualDisplay.release(); } catch (Throwable ignored) {}
                    try { e.imageReader.close(); } catch (Throwable ignored) {}
                }
                DISPLAYS.clear();
                new Thread(() -> {
                    try { Thread.sleep(80); } catch (InterruptedException ignored) {}
                    System.exit(0);
                }).start();
                return "{\"status\":\"ok\",\"stopped\":true}";
            }
        } catch (Throwable t) {
            return "{\"status\":\"error\",\"message\":\"" + String.valueOf(t.getMessage()).replace("\"", "'") + "\"}";
        }
        return "{\"status\":\"error\",\"message\":\"Unknown command\"}";
    }

    private static int nextFreeSlotId() {
        for (int s = 1; s <= 256; s++) {
            boolean used = false;
            for (DisplayEntry e : DISPLAYS.values()) {
                if (!e.idle && e.slotId == s) {
                    used = true;
                    break;
                }
            }
            if (!used) return s;
        }
        return DISPLAYS.size() + 1;
    }

    private static DisplayEntry resolveEntry(int idOrSlot) {
        DisplayEntry direct = DISPLAYS.get(idOrSlot);
        if (direct != null) return direct;
        for (DisplayEntry e : DISPLAYS.values()) {
            if (!e.idle && e.slotId == idOrSlot) return e;
        }
        return null;
    }

    private static JSONObject createOnMain(String name, int w, int h, int dpi, String mode) throws Exception {
        final int slotId = nextFreeSlotId();
        for (DisplayEntry e : DISPLAYS.values()) {
            if (e.idle && e.width == w && e.height == h && e.dpi == dpi) {
                e.idle = false;
                e.slotId = slotId;
                e.mode = mode;
                return new JSONObject().put("status", "ok").put("display_id", e.displayId).put("slot_id", slotId)
                    .put("name", name).put("width", w).put("height", h).put("dpi", dpi).put("mode", mode)
                    .put("trusted_host", true).put("reused_pool", true);
            }
        }
        final JSONObject out = new JSONObject();
        final CountDownLatch latch = new CountDownLatch(1);
        sMainHandler.post(() -> {
            try {
                ImageReader ir = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
                int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                    | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                    | VIRTUAL_DISPLAY_FLAG_TRUSTED;
                VirtualDisplay vd = sDisplayManager.createVirtualDisplay(name, w, h, dpi, ir.getSurface(), flags);
                if (vd == null || vd.getDisplay() == null) {
                    ir.close();
                    out.put("status", "error").put("message", "createVirtualDisplay returned null");
                } else {
                    int did = vd.getDisplay().getDisplayId();
                    DISPLAYS.put(did, new DisplayEntry(did, slotId, name, w, h, dpi, mode, vd, ir));
                    out.put("status", "ok").put("display_id", did).put("slot_id", slotId).put("name", name)
                       .put("width", w).put("height", h).put("dpi", dpi).put("mode", mode)
                       .put("trusted_host", true);
                }
            } catch (Throwable t) {
                try { out.put("status", "error").put("message", String.valueOf(t.getMessage())); } catch (Exception ignored) {}
            } finally {
                latch.countDown();
            }
        });
        if (!latch.await(5, TimeUnit.SECONDS)) {
            return new JSONObject().put("status", "error").put("message", "Timeout creating VirtualDisplay");
        }
        return out;
    }

    private static boolean showGpuOnMain(DisplayEntry e, int x, int y, int pw, int ph) {
        if (sWindowManager == null || sSysCtx == null) return false;
        hideGpuOnMain(e);
        final boolean[] ok = {false};
        final CountDownLatch latch = new CountDownLatch(1);
        sMainHandler.post(() -> {
            try {
                SurfaceView sv = new SurfaceView(sSysCtx);
                int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    pw, ph, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.START;
                lp.windowAnimations = 0;
                lp.x = x;
                lp.y = y;

                sv.getHolder().addCallback(new SurfaceHolder.Callback() {
                    @Override public void surfaceCreated(SurfaceHolder holder) {
                        try { e.virtualDisplay.setSurface(holder.getSurface()); } catch (Throwable ignored) {}
                    }
                    @Override public void surfaceChanged(SurfaceHolder holder, int f, int w, int h) {}
                    @Override public void surfaceDestroyed(SurfaceHolder holder) {
                        try { e.virtualDisplay.setSurface(e.imageReader.getSurface()); } catch (Throwable ignored) {}
                    }
                });

                sv.setOnTouchListener(new android.view.View.OnTouchListener() {
                    float downX, downY;
                    @Override
                    public boolean onTouch(android.view.View v, MotionEvent ev) {
                        int vw = Math.max(1, v.getWidth()), vh = Math.max(1, v.getHeight());
                        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                            downX = ev.getX(); downY = ev.getY();
                        } else if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
                            float upX = ev.getX(), upY = ev.getY();
                            int x1 = Math.max(0, Math.min(e.width - 1, (int) (downX * e.width / vw)));
                            int y1 = Math.max(0, Math.min(e.height - 1, (int) (downY * e.height / vh)));
                            int x2 = Math.max(0, Math.min(e.width - 1, (int) (upX * e.width / vw)));
                            int y2 = Math.max(0, Math.min(e.height - 1, (int) (upY * e.height / vh)));
                            double dist = Math.hypot(upX - downX, upY - downY);
                            new Thread(() -> {
                                try {
                                    String cmd = dist >= 18.0
                                        ? ("input -d " + e.displayId + " swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " 220")
                                        : ("input -d " + e.displayId + " tap " + x2 + " " + y2);
                                    Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd}).waitFor();
                                } catch (Throwable ignored) {}
                            }).start();
                        }
                        return true;
                    }
                });

                sWindowManager.addView(sv, lp);
                e.gpuView = sv;
                e.gpuLp = lp;
                e.gpuActive = true;
                ok[0] = true;
            } catch (Throwable ignored) {
                e.gpuActive = false;
            } finally {
                latch.countDown();
            }
        });
        try { latch.await(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return ok[0];
    }

    private static void moveGpuOnMain(DisplayEntry e, int x, int y, int pw, int ph) {
        sMainHandler.post(() -> {
            try {
                if (e.gpuView != null && e.gpuLp != null && sWindowManager != null) {
                    e.gpuLp.x = x; e.gpuLp.y = y; e.gpuLp.width = pw; e.gpuLp.height = ph;
                    sWindowManager.updateViewLayout(e.gpuView, e.gpuLp);
                }
            } catch (Throwable ignored) {}
        });
    }

    private static void hideGpuOnMain(DisplayEntry e) {
        if (!e.gpuActive && e.gpuView == null) return;
        e.gpuActive = false;
        sMainHandler.post(() -> {
            try { if (e.virtualDisplay != null && e.imageReader != null) e.virtualDisplay.setSurface(e.imageReader.getSurface()); } catch (Throwable ignored) {}
            try { if (e.gpuView != null && sWindowManager != null) sWindowManager.removeViewImmediate(e.gpuView); } catch (Throwable ignored) {}
            e.gpuView = null;
            e.gpuLp = null;
        });
    }

    private static int parseId(String s, int def) {
        try { return Integer.parseInt(s); } catch (Throwable ignored) { return def; }
    }
}
