package com.termux.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Exposes Termux-owned SurfaceView Surfaces to UID 1000 (FusionVirtualDisplayHost)
 * via Binder ContentProvider so VirtualDisplay renders zero-copy GPU 60fps
 * without hitting OEM ViewGroup/SurfaceView hooks in app_process.
 */
public final class FusionSurfaceProvider extends ContentProvider {

    public static final String AUTHORITY = "com.termux.fusion.surface";
    private static final Map<Integer, Surface> SURFACES = new ConcurrentHashMap<>();

    public static void putSurface(int displayId, Surface surface) {
        if (surface != null) SURFACES.put(displayId, surface);
    }

    public static void removeSurface(int displayId) {
        SURFACES.remove(displayId);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Nullable
    @Override
    public Bundle call(@NonNull String method, @Nullable String arg, @Nullable Bundle extras) {
        int uid = Binder.getCallingUid();
        if (uid != 0 && uid != 1000 && uid != 2000 && uid != Process.myUid()) {
            throw new SecurityException("Unauthorized UID: " + uid);
        }
        Bundle out = new Bundle();
        if ("get_surface".equals(method) && arg != null) {
            try {
                int did = Integer.parseInt(arg.trim());
                Surface s = SURFACES.get(did);
                if (s != null && s.isValid()) {
                    out.putParcelable("surface", s);
                }
            } catch (Throwable ignored) {}
        }
        return out;
    }

    @Nullable @Override public Cursor query(@NonNull Uri u, @Nullable String[] p, @Nullable String s, @Nullable String[] a, @Nullable String o) { return null; }
    @Nullable @Override public String getType(@NonNull Uri u) { return null; }
    @Nullable @Override public Uri insert(@NonNull Uri u, @Nullable ContentValues v) { return null; }
    @Override public int delete(@NonNull Uri u, @Nullable String s, @Nullable String[] a) { return 0; }
    @Override public int update(@NonNull Uri u, @Nullable ContentValues v, @Nullable String s, @Nullable String[] a) { return 0; }
}
