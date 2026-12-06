package com.termux.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Native Java helper to randomize Android Faker (com.android1500.androidfaker) spoof identity
 * (both Device IDs, Fingerprint, and SIM) via LSPosed FakerUnlocker broadcast hook without
 * opening the Android Faker UI or Virtual Display.
 */
public final class FusionAndroidFakerHelper {

    public static final String ACTION_RANDOM_FAKER = "RANDOM_FAKER";
    public static final String TOOL_RANDOM_FAKER = "tool:faker.random";

    private static final String FAKER_PKG = "com.android1500.androidfaker";
    private static final String FAKER_RECEIVER = FAKER_PKG + "/.data.logger.LoggerReceiver";
    private static final String ACTION_AF_RANDOMIZE = "com.termux.AF_RANDOMIZE";
    private static final String FAKER_LAST_RANDOM_PATH = "/data/user/0/" + FAKER_PKG + "/files/af_last_random.txt";
    private static final String FAKER_LOG_DB_PATH = "/data/user/0/" + FAKER_PKG + "/databases/app_database";
    private static final String LSP_MODULES_DB_PATH = "/data/adb/lspd/config/modules_config.db";

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);

    private static final String PREFS_NAME = "fusion_backup_slot_prefs";
    private static final String KEY_AUTO_RANDOM_ON_SLOT = "fusion_af_auto_on_slot_switch";
    private static final String KEY_AF_TARGET_PACKAGES = "fusion_af_target_packages";

    public static final class AfAppItem {
        public final String packageName;
        public final String appLabel;
        public final boolean selected;

        public AfAppItem(@NonNull String packageName, @NonNull String appLabel, boolean selected) {
            this.packageName = packageName;
            this.appLabel = appLabel;
            this.selected = selected;
        }
    }

    private FusionAndroidFakerHelper() {}

    public static boolean isAutoRandomOnSlotSwitch(@NonNull Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getBoolean(KEY_AUTO_RANDOM_ON_SLOT, false);
    }

    public static void setAutoRandomOnSlotSwitch(@NonNull Context context, boolean enabled) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putBoolean(KEY_AUTO_RANDOM_ON_SLOT, enabled).apply();
    }

    @NonNull
    public static Set<String> getTargetPackages(@NonNull Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        Set<String> stored = prefs.getStringSet(KEY_AF_TARGET_PACKAGES, null);
        return stored != null ? new LinkedHashSet<>(stored) : new LinkedHashSet<>();
    }

    public static void setTargetPackages(@NonNull Context context, @NonNull Set<String> packages) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putStringSet(KEY_AF_TARGET_PACKAGES, new LinkedHashSet<>(packages)).apply();
    }

    @NonNull
    public static List<AfAppItem> listSelectableApps(@NonNull Context context) {
        Set<String> selected = getTargetPackages(context);
        Set<String> enabledInAf = readAfScopedPackages(context);
        PackageManager pm = context.getPackageManager();
        List<AfAppItem> list = new ArrayList<>();
        String selfPkg = context.getPackageName();
        for (String pkg : enabledInAf) {
            if (pkg == null || pkg.isEmpty()) continue;
            if (pkg.equals(selfPkg) || pkg.equals(FAKER_PKG)) continue;
            String label = pkg;
            try {
                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                CharSequence lbl = pm.getApplicationLabel(ai);
                if (lbl != null) label = lbl.toString();
            } catch (PackageManager.NameNotFoundException ignored) {
                continue;
            }
            list.add(new AfAppItem(pkg, label, selected.contains(pkg)));
        }
        Collections.sort(list, (a, b) -> {
            if (a.selected != b.selected) return a.selected ? -1 : 1;
            return a.appLabel.compareToIgnoreCase(b.appLabel);
        });
        return list;
    }

    @NonNull
    private static Set<String> readAfScopedPackages(@NonNull Context context) {
        Set<String> pkgs = new LinkedHashSet<>();
        File cacheDir = context.getCacheDir();
        if (cacheDir == null) return pkgs;
        File tmpDb = new File(cacheDir, "af_tmp_lsp_modules.db");
        File tmpWal = new File(cacheDir, "af_tmp_lsp_modules.db-wal");
        File tmpShm = new File(cacheDir, "af_tmp_lsp_modules.db-shm");
        String p = tmpDb.getAbsolutePath();
        try {
            String copyCmd = "cp " + shellQuote(LSP_MODULES_DB_PATH) + " " + shellQuote(p)
                + " && cp " + shellQuote(LSP_MODULES_DB_PATH + "-wal") + " " + shellQuote(p + "-wal") + " 2>/dev/null; "
                + "cp " + shellQuote(LSP_MODULES_DB_PATH + "-shm") + " " + shellQuote(p + "-shm") + " 2>/dev/null; "
                + "chmod 644 " + shellQuote(p) + " " + shellQuote(p + "-wal") + " " + shellQuote(p + "-shm") + " 2>/dev/null; "
                + "echo OK";
            String res = runSuCapture(copyCmd).trim();
            if (res.endsWith("OK") && tmpDb.exists()) {
                SQLiteDatabase db = SQLiteDatabase.openDatabase(p, null, SQLiteDatabase.OPEN_READONLY);
                try (Cursor c = db.rawQuery(
                    "SELECT s.app_pkg_name FROM scope s "
                        + "INNER JOIN modules m ON s.mid = m.mid "
                        + "WHERE m.module_pkg_name = ? AND m.enabled = 1",
                    new String[]{FAKER_PKG})) {
                    while (c.moveToNext()) {
                        String pkg = safeCol(c, 0);
                        if (!pkg.isEmpty()) pkgs.add(pkg);
                    }
                } finally {
                    db.close();
                }
            }
        } catch (Exception ignored) {
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmpDb.delete();
            //noinspection ResultOfMethodCallIgnored
            tmpWal.delete();
            //noinspection ResultOfMethodCallIgnored
            tmpShm.delete();
        }
        return pkgs;
    }

    @Nullable
    public static String randomizeForSlotSwitch(@NonNull Context appCtx) {
        if (!isAutoRandomOnSlotSwitch(appCtx) || !isFakerInstalled(appCtx)) {
            return null;
        }
        try {
            return performRandomize(appCtx);
        } catch (Exception e) {
            return null;
        }
    }

    @NonNull
    public static String readCurrentSpoofSummary() {
        StringBuilder sb = new StringBuilder();
        try {
            String last = runSuCapture("cat " + shellQuote(FAKER_LAST_RANDOM_PATH) + " 2>/dev/null").trim();
            if (!last.isEmpty()) {
                sb.append("Acak terakhir: ").append(last);
            }
        } catch (Exception ignored) {}

        try {
            Map<String, String> latestLogs = readLatestHookLogs();
            if (!latestLogs.isEmpty()) {
                String brand = latestLogs.getOrDefault("Build.BRAND", "");
                String model = latestLogs.getOrDefault("Build.MODEL", "");
                String osv = latestLogs.getOrDefault("Version.RELEASE", "");
                String serial = latestLogs.getOrDefault("Build.SERIAL", "");
                String deviceTitle = (brand + " " + model).trim();
                if (!deviceTitle.isEmpty()) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append("Hook log: ").append(deviceTitle);
                    if (!osv.isEmpty()) sb.append(" (A").append(osv).append(")");
                    if (!serial.isEmpty()) sb.append(" · SN: ").append(serial);
                }
            }
        } catch (Exception ignored) {}

        if (sb.length() == 0) {
            return "Belum ada profil acak (aktifkan FakerUnlocker di LSPosed lalu tekan Acak)";
        }
        return sb.toString();
    }

    @NonNull
    private static Map<String, String> readLatestHookLogs() throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        File cacheDir = resolveCacheDir();
        if (cacheDir == null) return out;
        File tmpDb = new File(cacheDir, "af_tmp_logs.db");
        File tmpWal = new File(cacheDir, "af_tmp_logs.db-wal");
        File tmpShm = new File(cacheDir, "af_tmp_logs.db-shm");
        String p = tmpDb.getAbsolutePath();
        try {
            String copyCmd = "cp " + shellQuote(FAKER_LOG_DB_PATH) + " " + shellQuote(p)
                + " && cp " + shellQuote(FAKER_LOG_DB_PATH + "-wal") + " " + shellQuote(p + "-wal") + " 2>/dev/null; "
                + "cp " + shellQuote(FAKER_LOG_DB_PATH + "-shm") + " " + shellQuote(p + "-shm") + " 2>/dev/null; "
                + "chmod 644 " + shellQuote(p) + " " + shellQuote(p + "-wal") + " " + shellQuote(p + "-shm") + " 2>/dev/null; "
                + "echo OK";
            String res = runSuCapture(copyCmd).trim();
            if (!res.endsWith("OK") || !tmpDb.exists()) return out;

            SQLiteDatabase db = SQLiteDatabase.openDatabase(p, null, SQLiteDatabase.OPEN_READONLY);
            try (Cursor c = db.rawQuery(
                "SELECT hookName, spoofedValue FROM logs ORDER BY id DESC LIMIT 40", null)) {
                while (c.moveToNext()) {
                    String hook = safeCol(c, 0);
                    String val = safeCol(c, 1);
                    if (!hook.isEmpty() && !out.containsKey(hook)) {
                        out.put(hook, val);
                    }
                }
            } finally {
                db.close();
            }
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmpDb.delete();
            //noinspection ResultOfMethodCallIgnored
            tmpWal.delete();
            //noinspection ResultOfMethodCallIgnored
            tmpShm.delete();
        }
        return out;
    }

    @Nullable
    private static File resolveCacheDir() {
        try {
            Object app = Class.forName("android.app.ActivityThread")
                .getMethod("currentApplication").invoke(null);
            if (app instanceof Context) {
                return ((Context) app).getCacheDir();
            }
        } catch (Exception ignored) {}
        File fallback = new File("/data/user/0/com.termux/cache");
        return fallback.exists() ? fallback : null;
    }

    public static boolean isRandomFakerKey(@Nullable String key) {
        if (key == null) return false;
        String k = key.trim();
        return ACTION_RANDOM_FAKER.equalsIgnoreCase(k) || TOOL_RANDOM_FAKER.equalsIgnoreCase(k);
    }

    public static boolean isFakerInstalled(@NonNull Context context) {
        try {
            context.getPackageManager().getPackageInfo(FAKER_PKG, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    public static void randomizeNow(@NonNull Activity activity) {
        if (!isFakerInstalled(activity)) {
            FusionToast.show(activity, "⚠️ Android Faker belum terpasang");
            return;
        }
        if (!FusionBackupSlotHelper.isRootAvailable()) {
            FusionToast.show(activity, "⚠️ Random Faker membutuhkan akses Root");
            return;
        }
        if (!BUSY.compareAndSet(false, true)) {
            FusionToast.show(activity, "Sedang memproses Random Faker...");
            return;
        }

        final Context appCtx = activity.getApplicationContext();
        EXECUTOR.execute(() -> {
            String toastMsg;
            try {
                toastMsg = performRandomize(appCtx);
            } catch (Exception e) {
                toastMsg = "⚠️ Gagal Random Faker: " + (e.getMessage() != null ? e.getMessage() : "Error");
            } finally {
                BUSY.set(false);
            }

            final String finalMsg = toastMsg;
            MAIN_HANDLER.post(() -> {
                if (!activity.isFinishing()) {
                    FusionToast.show(activity, finalMsg);
                }
            });
        });
    }

    @NonNull
    private static String performRandomize(@NonNull Context appCtx) throws Exception {
        Set<String> targets = getTargetPackages(appCtx);
        runSuCapture("rm -f " + shellQuote(FAKER_LAST_RANDOM_PATH)
            + "; am force-stop " + shellQuote(FAKER_PKG));
        StringBuilder bcastCmd = new StringBuilder();
        bcastCmd.append("am broadcast -n ").append(shellQuote(FAKER_RECEIVER))
            .append(" -a ").append(shellQuote(ACTION_AF_RANDOMIZE));
        if (!targets.isEmpty()) {
            StringBuilder pkgsCsv = new StringBuilder();
            for (String pkg : targets) {
                if (pkg != null && !pkg.trim().isEmpty()) {
                    if (pkgsCsv.length() > 0) pkgsCsv.append(',');
                    pkgsCsv.append(pkg.trim());
                }
            }
            if (pkgsCsv.length() > 0) {
                bcastCmd.append(" --esa packages ").append(shellQuote(pkgsCsv.toString()));
            }
        }
        String bcastOut = runSuCapture(bcastCmd.toString()).trim();
        if (!bcastOut.contains("Broadcast completed")) {
            throw new IllegalStateException("Broadcast Android Faker gagal: " + bcastOut);
        }

        String summary = "";
        for (int i = 0; i < 10; i++) {
            summary = runSuCapture("cat " + shellQuote(FAKER_LAST_RANDOM_PATH) + " 2>/dev/null").trim();
            if (!summary.isEmpty()) break;
            Thread.sleep(200);
        }
        if (summary.isEmpty()) {
            throw new IllegalStateException("FakerUnlocker belum merespons (cek modul aktif di LSPosed)");
        }

        if (!targets.isEmpty()) {
            StringBuilder stopCmd = new StringBuilder();
            for (String pkg : targets) {
                if (pkg != null && !pkg.trim().isEmpty()) {
                    stopCmd.append("am force-stop ").append(shellQuote(pkg.trim())).append("; ");
                }
            }
            if (stopCmd.length() > 0) {
                try {
                    runSuCapture(stopCmd.toString());
                } catch (Exception ignored) {}
            }
        }

        return "Faker: " + summary;
    }

    @NonNull
    private static String safeCol(@NonNull Cursor c, int idx) {
        String v = c.getString(idx);
        return v != null ? v.trim() : "";
    }

    @NonNull
    private static String shellQuote(@NonNull String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    @NonNull
    private static String runSuCapture(@NonNull String cmd) throws Exception {
        Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
        StringBuilder out = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (out.length() > 0) out.append('\n');
                out.append(line);
            }
        }
        p.waitFor();
        return out.toString();
    }
}
