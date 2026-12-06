package com.termux.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Event-driven external (public) IP resolver for status bar / canvas quick keys.
 * Uses ConnectivityManager.NetworkCallback so it consumes 0% CPU when idle and
 * only fetches on network/VPN changes or explicit user tap.
 */
public final class FusionPublicIpHelper {

    public static final String ACTION_PUBLIC_IP = "PUBLIC_IP";
    public static final String TOOL_PUBLIC_IP = "tool:network.public_ip";

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean FETCHING = new AtomicBoolean(false);

    private static volatile String sIp = null;
    private static volatile String sCountryCode = null;
    private static volatile String sCity = null;
    private static volatile String sIsp = null;
    private static volatile long sLastFetchMs = 0L;

    private static boolean sRegistered = false;
    private static boolean sHasBeenRequested = false;
    @Nullable private static ConnectivityManager.NetworkCallback sCallback = null;
    @Nullable private static WeakReference<Runnable> sOnUpdatedRef = null;
    @Nullable private static Runnable sPendingRefresh = null;

    private FusionPublicIpHelper() {}

    public static boolean isPublicIpKey(@Nullable String key) {
        if (key == null) return false;
        return ACTION_PUBLIC_IP.equalsIgnoreCase(key.trim())
            || TOOL_PUBLIC_IP.equalsIgnoreCase(key.trim());
    }

    @NonNull
    public static String getCachedChipLabel() {
        String ip = sIp;
        String cc = sCountryCode;
        if (ip == null || ip.isEmpty()) {
            return "IP";
        }
        if (cc != null && !cc.isEmpty()) {
            return cc + " " + ip;
        }
        return ip;
    }

    @NonNull
    public static String getSummaryText() {
        String ip = sIp;
        if (ip == null || ip.isEmpty()) {
            return "Mengecek IP eksternal...";
        }
        StringBuilder sb = new StringBuilder();
        if (sCountryCode != null && !sCountryCode.isEmpty()) {
            sb.append(sCountryCode).append(" ");
        }
        sb.append(ip);
        if (sCity != null && !sCity.isEmpty()) {
            sb.append(" · ").append(sCity);
        }
        if (sIsp != null && !sIsp.isEmpty()) {
            sb.append(" (").append(sIsp).append(")");
        }
        return sb.toString();
    }

    public static synchronized void ensureListening(@NonNull Context context, @Nullable Runnable onUpdated) {
        sHasBeenRequested = true;
        if (onUpdated != null) {
            sOnUpdatedRef = new WeakReference<>(onUpdated);
        }
        Context appCtx = context.getApplicationContext();
        if (!sRegistered) {
            ConnectivityManager cm = (ConnectivityManager) appCtx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(@NonNull Network network) {
                        scheduleDebouncedRefresh(appCtx);
                    }

                    @Override
                    public void onLost(@NonNull Network network) {
                        scheduleDebouncedRefresh(appCtx);
                    }

                    @Override
                    public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities caps) {
                        scheduleDebouncedRefresh(appCtx);
                    }
                };
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        cm.registerDefaultNetworkCallback(cb);
                    } else {
                        NetworkRequest req = new NetworkRequest.Builder()
                            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                            .build();
                        cm.registerNetworkCallback(req, cb);
                    }
                    sCallback = cb;
                    sRegistered = true;
                } catch (Exception ignored) {}
            }
        }
        if (sIp == null || (System.currentTimeMillis() - sLastFetchMs > 300_000L)) {
            refreshAsync(appCtx, null, false);
        }
    }

    public static synchronized void onHostResumed(@NonNull Context context, @Nullable Runnable onUpdated) {
        if (sHasBeenRequested) {
            ensureListening(context, onUpdated);
        }
    }

    public static synchronized void unregister(@NonNull Context context) {
        if (sPendingRefresh != null) {
            MAIN_HANDLER.removeCallbacks(sPendingRefresh);
            sPendingRefresh = null;
        }
        if (sRegistered && sCallback != null) {
            try {
                ConnectivityManager cm = (ConnectivityManager) context.getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) {
                    cm.unregisterNetworkCallback(sCallback);
                }
            } catch (Exception ignored) {}
        }
        sCallback = null;
        sRegistered = false;
    }

    public static void onChipTapped(@NonNull Activity activity, @Nullable Runnable onUpdated) {
        if (onUpdated != null) {
            sOnUpdatedRef = new WeakReference<>(onUpdated);
        }
        String currentIp = sIp;
        if (currentIp != null && !currentIp.isEmpty()) {
            copyToClipboard(activity, currentIp);
            FusionToast.show(activity, getSummaryText() + " · Disalin");
        } else {
            FusionToast.show(activity, "Mengambil IP eksternal...");
        }
        refreshAsync(activity.getApplicationContext(), activity, true);
    }

    private static synchronized void scheduleDebouncedRefresh(@NonNull Context appCtx) {
        if (sPendingRefresh != null) {
            MAIN_HANDLER.removeCallbacks(sPendingRefresh);
        }
        sPendingRefresh = () -> refreshAsync(appCtx, null, false);
        MAIN_HANDLER.postDelayed(sPendingRefresh, 900L);
    }

    private static void refreshAsync(@NonNull Context appCtx, @Nullable Activity toastActivity, boolean forceToastOnChange) {
        if (!FETCHING.compareAndSet(false, true)) return;
        EXECUTOR.execute(() -> {
            String prevIp = sIp;
            String prevCc = sCountryCode;
            boolean fetched = false;
            try {
                fetched = fetchIpInfo() || fetchIpWhoIs();
                sLastFetchMs = System.currentTimeMillis();
            } finally {
                FETCHING.set(false);
            }
            final boolean ok = fetched;
            final boolean changed = ok && (!String.valueOf(sIp).equals(String.valueOf(prevIp))
                || !String.valueOf(sCountryCode).equals(String.valueOf(prevCc)));

            MAIN_HANDLER.post(() -> {
                Runnable cb = sOnUpdatedRef != null ? sOnUpdatedRef.get() : null;
                if (cb != null) {
                    cb.run();
                }
                if (toastActivity != null && !toastActivity.isFinishing()) {
                    if (!ok && sIp == null) {
                        FusionToast.show(toastActivity, "⚠️ Gagal cek IP eksternal (offline)");
                    } else if (forceToastOnChange && changed && sIp != null) {
                        copyToClipboard(toastActivity, sIp);
                        FusionToast.show(toastActivity, getSummaryText() + " · Disalin");
                    }
                }
            });
        });
    }

    private static boolean fetchIpInfo() {
        try {
            String body = httpGet("https://ipinfo.io/json");
            if (body == null) return false;
            JSONObject obj = new JSONObject(body);
            String ip = obj.optString("ip", "").trim();
            if (ip.isEmpty()) return false;
            sIp = ip;
            sCountryCode = obj.optString("country", "").trim();
            sCity = obj.optString("city", "").trim();
            sIsp = obj.optString("org", "").trim();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean fetchIpWhoIs() {
        try {
            String body = httpGet("https://ipwho.is/");
            if (body == null) return false;
            JSONObject obj = new JSONObject(body);
            if (!obj.optBoolean("success", true)) return false;
            String ip = obj.optString("ip", "").trim();
            if (ip.isEmpty()) return false;
            sIp = ip;
            sCountryCode = obj.optString("country_code", "").trim();
            sCity = obj.optString("city", "").trim();
            JSONObject conn = obj.optJSONObject("connection");
            sIsp = conn != null ? conn.optString("isp", "").trim() : "";
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    @Nullable
    private static String httpGet(@NonNull String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "TermuxFusion/1.0");
            if (conn.getResponseCode() != 200) return null;
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line);
                }
                return sb.toString();
            }
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void copyToClipboard(@NonNull Context context, @NonNull String text) {
        try {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Public IP", text));
            }
        } catch (Exception ignored) {}
    }
}
