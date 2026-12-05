package com.termux.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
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
 * Root/System app_process host for Trusted Virtual Display.
 * Pure headless ImageReader (no ViewGroup/UI inside app_process so OEM hooks like
 * Transsion TranAppturbo never throw SecurityException).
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

            sImageReader = ImageReader.newInstance(sWidth, sHeight, PixelFormat.RGBA_8888, 2);
            sVirtualDisplay = dm.createVirtualDisplay("fusion_trusted", sWidth, sHeight, sDpi, sImageReader.getSurface(), flags);
            if (sVirtualDisplay != null && sVirtualDisplay.getDisplay() != null) {
                sDisplayId = sVirtualDisplay.getDisplay().getDisplayId();
                writeStateFile();
            }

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
            try (ServerSocket ss = new ServerSocket(PORT, 16, java.net.InetAddress.getByName("127.0.0.1"))) {
                while (true) {
                    try (Socket s = ss.accept();
                         BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                         OutputStream out = s.getOutputStream()) {
                        String line = br.readLine();
                        String cmd = line == null ? "" : line.trim();
                        if ("FRAME".equalsIgnoreCase(cmd)) {
                            byte[] jpeg = captureFrameBytes(Bitmap.CompressFormat.JPEG, 70, 2);
                            DataOutputStream dos = new DataOutputStream(out);
                            dos.writeInt(jpeg != null ? jpeg.length : 0);
                            if (jpeg != null && jpeg.length > 0) dos.write(jpeg);
                            dos.flush();
                        } else if ("SNAP_BYTES".equalsIgnoreCase(cmd)) {
                            byte[] png = captureFrameBytes(Bitmap.CompressFormat.PNG, 95, 1);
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

    private static byte[] captureFrameBytes(Bitmap.CompressFormat fmt, int quality, int downsample) {
        if (sImageReader == null) return null;
        Image img = null;
        try {
            img = sImageReader.acquireLatestImage();
            if (img == null) return null;
            Image.Plane p = img.getPlanes()[0];
            ByteBuffer buf = p.getBuffer();
            int rowPadding = p.getRowStride() - p.getPixelStride() * sWidth;
            Bitmap bmp = Bitmap.createBitmap(
                sWidth + Math.max(0, rowPadding / Math.max(1, p.getPixelStride())),
                sHeight, Bitmap.Config.ARGB_8888);
            bmp.copyPixelsFromBuffer(buf);
            Bitmap cropped = bmp.getWidth() > sWidth
                ? Bitmap.createBitmap(bmp, 0, 0, sWidth, sHeight) : bmp;
            Bitmap scaled = downsample > 1
                ? Bitmap.createScaledBitmap(cropped, sWidth / downsample, sHeight / downsample, true)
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
            sMode = "floating".equals(target) ? "floating" : "headless";
            writeStateFile();
            return "{\"status\":\"ok\",\"mode\":\"" + sMode + "\",\"display_id\":" + sDisplayId + "}";
        } else if (cmd.toUpperCase().startsWith("SNAP ")) {
            String path = cmd.substring(5).trim();
            byte[] png = captureFrameBytes(Bitmap.CompressFormat.PNG, 95, 1);
            if (png == null) return "{\"status\":\"error\",\"message\":\"No frame available yet\"}";
            try {
                File f = new File(path);
                if (f.getParentFile() != null) f.getParentFile().mkdirs();
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    fos.write(png);
                }
                return "{\"status\":\"ok\",\"path\":\"" + path + "\",\"bytes\":" + png.length + ",\"display_id\":" + sDisplayId + "}";
            } catch (Throwable t) {
                return "{\"status\":\"error\",\"message\":\"" + String.valueOf(t.getMessage()).replace("\"", "'") + "\"}";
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
        try { if (sVirtualDisplay != null) sVirtualDisplay.release(); } catch (Throwable ignored) {}
        try { if (sImageReader != null) sImageReader.close(); } catch (Throwable ignored) {}
        try { new File("/data/local/tmp/fusion_vdisplay.state").delete(); } catch (Throwable ignored) {}
        System.exit(0);
    }
}
