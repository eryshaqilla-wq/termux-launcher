package com.termux.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Root app_process host for Trusted Virtual Display (--headless or --floating).
 * Runs with system context via ActivityThread so VIRTUAL_DISPLAY_FLAG_TRUSTED works
 * without showing AOSP "Menutupi #1" overlay label.
 */
public final class FusionVirtualDisplayHost {

    public static final int PORT = 19847;
    private static final int VIRTUAL_DISPLAY_FLAG_TRUSTED = 1 << 10;

    private static volatile VirtualDisplay sVirtualDisplay;
    private static volatile ImageReader sImageReader;
    private static volatile int sDisplayId = -1;
    private static volatile int sWidth = 720;
    private static volatile int sHeight = 1280;
    private static volatile int sDpi = 320;
    private static volatile String sMode = "headless";
    private static volatile WindowManager sWm;
    private static volatile View sFloatingRoot;

    public static void main(String[] args) {
        try {
            Looper.prepareMainLooper();
            for (int i = 0; i < args.length; i++) {
                if ("--floating".equalsIgnoreCase(args[i])) sMode = "floating";
                else if ("--headless".equalsIgnoreCase(args[i])) sMode = "headless";
                else if ("--width".equalsIgnoreCase(args[i]) && i + 1 < args.length) sWidth = Integer.parseInt(args[++i]);
                else if ("--height".equalsIgnoreCase(args[i]) && i + 1 < args.length) sHeight = Integer.parseInt(args[++i]);
                else if ("--dpi".equalsIgnoreCase(args[i]) && i + 1 < args.length) sDpi = Integer.parseInt(args[++i]);
            }

            Context sysCtx = obtainSystemContext();
            if (sysCtx == null) {
                System.err.println("ERROR: Failed to obtain system context");
                System.exit(1);
                return;
            }

            DisplayManager dm = (DisplayManager) sysCtx.getSystemService(Context.DISPLAY_SERVICE);
            int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                | VIRTUAL_DISPLAY_FLAG_TRUSTED;

            if ("floating".equals(sMode)) {
                setupFloatingDisplay(sysCtx, dm, flags);
            } else {
                setupHeadlessDisplay(dm, flags);
            }

            startControlServer(sysCtx);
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

    private static void setupHeadlessDisplay(DisplayManager dm, int flags) {
        sImageReader = ImageReader.newInstance(sWidth, sHeight, PixelFormat.RGBA_8888, 2);
        sVirtualDisplay = dm.createVirtualDisplay("fusion_trusted", sWidth, sHeight, sDpi, sImageReader.getSurface(), flags);
        if (sVirtualDisplay != null && sVirtualDisplay.getDisplay() != null) {
            sDisplayId = sVirtualDisplay.getDisplay().getDisplayId();
            writeStateFile();
        }
    }

    private static void setupFloatingDisplay(Context ctx, DisplayManager dm, int flags) {
        sWm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        int previewW = Math.max(240, sWidth / 2);
        int previewH = Math.max(420, sHeight / 2);

        FrameLayout root = new FrameLayout(ctx);
        GradientDrawable border = new GradientDrawable();
        border.setColor(Color.BLACK);
        border.setStroke(2, Color.parseColor("#38BDF8"));
        root.setBackground(border);

        SurfaceView sv = new SurfaceView(ctx);
        FrameLayout.LayoutParams svLp = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        svLp.setMargins(2, 2, 2, 2);
        root.addView(sv, svLp);

        // Minimal drag handle bar at top (no text clutter)
        View dragBar = new View(ctx);
        dragBar.setBackgroundColor(Color.parseColor("#3338BDF8"));
        FrameLayout.LayoutParams dbLp = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, 22, Gravity.TOP);
        root.addView(dragBar, dbLp);

        // Tiny close button top-right
        TextView closeBtn = new TextView(ctx);
        closeBtn.setText("×");
        closeBtn.setTextColor(Color.WHITE);
        closeBtn.setTextSize(12f);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setBackgroundColor(Color.parseColor("#99EF4444"));
        FrameLayout.LayoutParams cbLp = new FrameLayout.LayoutParams(26, 22, Gravity.TOP | Gravity.END);
        root.addView(closeBtn, cbLp);

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            previewW, previewH, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 40;
        lp.y = 140;

        dragBar.setOnTouchListener(new View.OnTouchListener() {
            int initX, initY;
            float downX, downY;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = lp.x; initY = lp.y;
                        downX = e.getRawX(); downY = e.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        lp.x = initX + (int) (e.getRawX() - downX);
                        lp.y = initY + (int) (e.getRawY() - downY);
                        try { sWm.updateViewLayout(root, lp); } catch (Throwable ignored) {}
                        return true;
                }
                return false;
            }
        });

        closeBtn.setOnClickListener(v -> shutdown());

        sv.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                if (sVirtualDisplay == null) {
                    sVirtualDisplay = dm.createVirtualDisplay(
                        "fusion_trusted", sWidth, sHeight, sDpi, holder.getSurface(), flags);
                    if (sVirtualDisplay != null && sVirtualDisplay.getDisplay() != null) {
                        sDisplayId = sVirtualDisplay.getDisplay().getDisplayId();
                        writeStateFile();
                    }
                } else {
                    sVirtualDisplay.setSurface(holder.getSurface());
                }
            }
            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}
            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {}
        });

        sFloatingRoot = root;
        sWm.addView(root, lp);
    }

    private static void startControlServer(Context sysCtx) {
        Thread t = new Thread(() -> {
            try (ServerSocket ss = new ServerSocket(PORT, 8, java.net.InetAddress.getByName("127.0.0.1"))) {
                while (true) {
                    try (Socket s = ss.accept();
                         BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                         OutputStream out = s.getOutputStream()) {
                        String line = br.readLine();
                        String resp = handleCommand(sysCtx, line == null ? "" : line.trim());
                        out.write((resp + "\n").getBytes(StandardCharsets.UTF_8));
                        out.flush();
                    } catch (Throwable ignored) {}
                }
            } catch (Throwable ignored) {}
        }, "fusion-vdisplay-ctrl");
        t.setDaemon(true);
        t.start();
    }

    private static String handleCommand(Context ctx, String cmd) {
        if ("STATUS".equalsIgnoreCase(cmd)) {
            return "{\"status\":\"ok\",\"display_id\":" + sDisplayId + ",\"mode\":\"" + sMode + "\",\"width\":" + sWidth + ",\"height\":" + sHeight + "}";
        } else if ("STOP".equalsIgnoreCase(cmd)) {
            new Thread(() -> {
                try { Thread.sleep(80); } catch (InterruptedException ignored) {}
                shutdown();
            }).start();
            return "{\"status\":\"ok\",\"stopped\":true}";
        } else if (cmd.toUpperCase().startsWith("MODE ")) {
            String target = cmd.substring(5).trim().toLowerCase();
            if ("headless".equals(target) && !"headless".equals(sMode)) {
                android.os.Handler h = new android.os.Handler(Looper.getMainLooper());
                h.post(() -> {
                    if (sImageReader == null) {
                        sImageReader = ImageReader.newInstance(sWidth, sHeight, PixelFormat.RGBA_8888, 2);
                    }
                    if (sVirtualDisplay != null) sVirtualDisplay.setSurface(sImageReader.getSurface());
                    if (sFloatingRoot != null && sWm != null) {
                        try { sWm.removeViewImmediate(sFloatingRoot); } catch (Throwable ignored) {}
                        sFloatingRoot = null;
                    }
                    sMode = "headless";
                    writeStateFile();
                });
                return "{\"status\":\"ok\",\"mode\":\"headless\",\"display_id\":" + sDisplayId + "}";
            } else if ("floating".equals(target) && !"floating".equals(sMode)) {
                android.os.Handler h = new android.os.Handler(Looper.getMainLooper());
                h.post(() -> {
                    DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
                    int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                        | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                        | VIRTUAL_DISPLAY_FLAG_TRUSTED;
                    setupFloatingDisplay(ctx, dm, flags);
                    sMode = "floating";
                    writeStateFile();
                });
                return "{\"status\":\"ok\",\"mode\":\"floating\",\"display_id\":" + sDisplayId + "}";
            }
            return "{\"status\":\"ok\",\"mode\":\"" + sMode + "\",\"display_id\":" + sDisplayId + "}";
        } else if (cmd.toUpperCase().startsWith("SNAP ")) {
            String path = cmd.substring(5).trim();
            if (sImageReader == null) return "{\"status\":\"error\",\"message\":\"Snapshot requires headless mode\"}";
            Image img = null;
            try {
                img = sImageReader.acquireLatestImage();
                if (img == null) return "{\"status\":\"error\",\"message\":\"No frame available yet\"}";
                Image.Plane p = img.getPlanes()[0];
                ByteBuffer buf = p.getBuffer();
                int rowPadding = p.getRowStride() - p.getPixelStride() * sWidth;
                android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                    sWidth + Math.max(0, rowPadding / Math.max(1, p.getPixelStride())),
                    sHeight, android.graphics.Bitmap.Config.ARGB_8888);
                bmp.copyPixelsFromBuffer(buf);
                android.graphics.Bitmap cropped = bmp.getWidth() > sWidth
                    ? android.graphics.Bitmap.createBitmap(bmp, 0, 0, sWidth, sHeight) : bmp;
                File f = new File(path);
                if (f.getParentFile() != null) f.getParentFile().mkdirs();
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    cropped.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, fos);
                }
                if (cropped != bmp) cropped.recycle();
                bmp.recycle();
                return "{\"status\":\"ok\",\"path\":\"" + path + "\",\"display_id\":" + sDisplayId + "}";
            } catch (Throwable t) {
                return "{\"status\":\"error\",\"message\":\"" + String.valueOf(t.getMessage()).replace("\"", "'") + "\"}";
            } finally {
                if (img != null) img.close();
            }
        }
        return "{\"status\":\"error\",\"message\":\"Unknown command\"}";
    }

    private static void writeStateFile() {
        try (FileOutputStream fos = new FileOutputStream("/data/local/tmp/fusion_vdisplay.state")) {
            String json = "{\"display_id\":" + sDisplayId + ",\"mode\":\"" + sMode + "\",\"width\":" + sWidth + ",\"height\":" + sHeight + "}";
            fos.write(json.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}
    }

    private static void shutdown() {
        try { if (sFloatingRoot != null && sWm != null) sWm.removeViewImmediate(sFloatingRoot); } catch (Throwable ignored) {}
        try { if (sVirtualDisplay != null) sVirtualDisplay.release(); } catch (Throwable ignored) {}
        try { if (sImageReader != null) sImageReader.close(); } catch (Throwable ignored) {}
        try { new File("/data/local/tmp/fusion_vdisplay.state").delete(); } catch (Throwable ignored) {}
        System.exit(0);
    }
}
