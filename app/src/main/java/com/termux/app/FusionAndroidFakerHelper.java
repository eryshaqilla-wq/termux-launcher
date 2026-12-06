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
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Native Java helper to randomize Android Faker (com.android1500.androidfaker) spoof identity
 * directly from its sqliteManger.db (devices + mcc_mnc) into LSPosed New XSharedPreferences
 * without opening the Android Faker UI.
 */
public final class FusionAndroidFakerHelper {

    public static final String ACTION_RANDOM_FAKER = "RANDOM_FAKER";
    public static final String TOOL_RANDOM_FAKER = "tool:faker.random";

    private static final String FAKER_PKG = "com.android1500.androidfaker";
    private static final String FAKER_DB_PATH = "/data/user/0/" + FAKER_PKG + "/databases/sqliteManger.db";
    private static final String FAKER_PREFS_GLOB = "/data/misc/*/prefs/" + FAKER_PKG + "/user_backup.xml";

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);
    private static final SecureRandom RNG = new SecureRandom();

    private static final Pattern STRING_TAG_PATTERN = Pattern.compile(
        "<string\\s+name=\"([^\"]+)\">([\\s\\S]*?)</string>"
    );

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
        PackageManager pm = context.getPackageManager();
        List<ApplicationInfo> installed = pm.getInstalledApplications(0);
        List<AfAppItem> list = new ArrayList<>();
        String selfPkg = context.getPackageName();
        for (ApplicationInfo ai : installed) {
            if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
            if (ai.packageName.equals(selfPkg) || ai.packageName.equals(FAKER_PKG)) continue;
            CharSequence lbl = pm.getApplicationLabel(ai);
            String label = lbl != null ? lbl.toString() : ai.packageName;
            list.add(new AfAppItem(ai.packageName, label, selected.contains(ai.packageName)));
        }
        Collections.sort(list, (a, b) -> {
            if (a.selected != b.selected) return a.selected ? -1 : 1;
            return a.appLabel.compareToIgnoreCase(b.appLabel);
        });
        return list;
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
        try {
            String prefsPath = runSuCapture("ls " + FAKER_PREFS_GLOB + " 2>/dev/null | head -n 1").trim();
            if (prefsPath.isEmpty()) {
                return "Profil AF belum terbaca (buka Android Faker 1x dulu)";
            }
            String xml = runSuCapture("cat " + shellQuote(prefsPath));
            if (xml.isEmpty()) {
                return "Profil AF kosong";
            }
            Map<String, String> vals = new LinkedHashMap<>();
            Matcher m = STRING_TAG_PATTERN.matcher(xml);
            while (m.find()) {
                vals.put(m.group(1), m.group(2));
            }
            String brand = vals.getOrDefault("spoofDevice__build_brand", "");
            String model = vals.getOrDefault("spoofDevice__build_model", "");
            String osv = vals.getOrDefault("spoofDevice__version_release", "");
            String iso = vals.getOrDefault("ciso_val", "").toUpperCase(Locale.ROOT);
            String id = vals.getOrDefault("id_val", "-");
            String imei = vals.getOrDefault("imei_val1", "-");
            String mac = vals.getOrDefault("wmac_val", "-");
            String deviceTitle = (brand + " " + model).trim();
            if (deviceTitle.isEmpty()) deviceTitle = "Unknown";
            return "Aktif: " + deviceTitle + " (A" + osv + ")" + (iso.isEmpty() ? "" : " · " + iso)
                + "\nID: " + id + " · IMEI: " + imei
                + "\nMAC: " + mac;
        } catch (Exception e) {
            return "Gagal membaca profil AF aktif";
        }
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
        String prefsPath = runSuCapture("ls " + FAKER_PREFS_GLOB + " 2>/dev/null | head -n 1").trim();
        if (prefsPath.isEmpty()) {
            throw new IllegalStateException("user_backup.xml tidak ditemukan (buka Android Faker 1x dulu)");
        }

        File tmpDb = new File(appCtx.getCacheDir(), "af_tmp_devices.db");
        String tmpDbPath = tmpDb.getAbsolutePath();
        Map<String, String> updates = new LinkedHashMap<>();

        String summaryBrand = "Random";
        String summaryModel = "Device";
        String summaryOs = "?";
        String summaryCountry = "";

        try {
            String copyRes = runSuCapture("cp " + shellQuote(FAKER_DB_PATH) + " " + shellQuote(tmpDbPath)
                + " && chmod 644 " + shellQuote(tmpDbPath) + " && echo OK").trim();
            if (!copyRes.endsWith("OK") || !tmpDb.exists()) {
                throw new IllegalStateException("Gagal membaca sqliteManger.db");
            }

            SQLiteDatabase db = SQLiteDatabase.openDatabase(tmpDbPath, null, SQLiteDatabase.OPEN_READONLY);
            try {
                try (Cursor c = db.rawQuery(
                    "SELECT osv, manufacture, buildId, display, product, board, device, brand, model, "
                        + "bootloader, radio, hardware, tag, type, fingerprint, incremental, sdk, host, user "
                        + "FROM devices ORDER BY RANDOM() LIMIT 1", null)) {
                    if (c.moveToFirst()) {
                        String osv = safeCol(c, 0);
                        String manufacture = safeCol(c, 1);
                        String buildId = safeCol(c, 2);
                        String display = safeCol(c, 3);
                        String product = safeCol(c, 4);
                        String board = safeCol(c, 5);
                        String device = safeCol(c, 6);
                        String brand = safeCol(c, 7);
                        String model = safeCol(c, 8);
                        String bootloader = safeCol(c, 9);
                        String radio = safeCol(c, 10);
                        String hardware = safeCol(c, 11);
                        String tag = safeCol(c, 12);
                        String type = safeCol(c, 13);
                        String fingerprint = safeCol(c, 14);
                        String incremental = safeCol(c, 15);
                        String sdk = safeCol(c, 16);
                        String host = safeCol(c, 17);
                        String user = safeCol(c, 18);

                        updates.put("spoofDevice__version_release", osv);
                        updates.put("spoofDevice__build_manufacturer", manufacture);
                        updates.put("spoofDevice__build_id", buildId);
                        updates.put("spoofDevice__build_display", display);
                        updates.put("spoofDevice__build_product", product);
                        updates.put("spoofDevice__build_board", board);
                        updates.put("spoofDevice__build_device", device);
                        updates.put("spoofDevice__build_brand", brand);
                        updates.put("spoofDevice__build_model", model);
                        updates.put("spoofDevice__build_bootloader", bootloader);
                        updates.put("spoofDevice__build_radio", radio);
                        updates.put("spoofDevice__build_hardware", hardware);
                        updates.put("spoofDevice__build_tags", tag);
                        updates.put("spoofDevice__build_type", type);
                        updates.put("spoofDevice__build_fingerprint", fingerprint);
                        updates.put("spoofDevice__version_incremental", incremental);
                        updates.put("spoofDevice__version_sdk", sdk);
                        if (!host.isEmpty()) updates.put("host", host);
                        if (!user.isEmpty()) updates.put("user", user);

                        summaryBrand = !brand.isEmpty() ? brand : manufacture;
                        summaryModel = model;
                        summaryOs = osv;
                    }
                }

                String mcc = "510";
                String mnc = "10";
                try (Cursor c = db.rawQuery(
                    "SELECT MCC, MNC, ISO, Country, Network FROM mcc_mnc ORDER BY RANDOM() LIMIT 1", null)) {
                    if (c.moveToFirst()) {
                        mcc = safeCol(c, 0);
                        mnc = safeCol(c, 1);
                        String iso = safeCol(c, 2).toLowerCase(Locale.ROOT);
                        String country = safeCol(c, 3);
                        String network = safeCol(c, 4);
                        updates.put("mitem_val", mcc + mnc);
                        updates.put("ciso_val", iso);
                        updates.put("citem_val", country);
                        updates.put("oitem_val", network);
                        summaryCountry = !iso.isEmpty() ? iso.toUpperCase(Locale.ROOT) : country;
                    }
                }

                updates.put("simsub_id", buildImsi(mcc, mnc));
            } finally {
                db.close();
            }
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmpDb.delete();
        }

        // Generate valid randomized identifiers
        updates.put("id_val", randomHex(16, false));
        updates.put("hserial_val", randomHex(16, false));
        updates.put("adv_val", UUID.randomUUID().toString());
        updates.put("imei_val1", generateValidImei());
        updates.put("imei_val2", generateValidImei());
        updates.put("wmac_val", randomMac());
        updates.put("wbssid_val", randomMac());
        updates.put("bmac_val", randomMac());
        updates.put("wssid_val", "\"WiFi-" + randomHex(4, true) + "\"");
        updates.put("simserial_id", "89" + randomDigits(18));
        updates.put("mobNo_val", randomDigits(10));
        updates.put("gsf_val", randomHex(16, true));
        updates.put("drm_val", randomHex(64, false));

        String currentXml = runSuCapture("cat " + shellQuote(prefsPath));
        if (currentXml.isEmpty() || !currentXml.contains("<map")) {
            throw new IllegalStateException("Isi user_backup.xml tidak valid");
        }

        String updatedXml = applyXmlStringUpdates(currentXml, updates);
        File tmpXml = new File(appCtx.getCacheDir(), "af_tmp_prefs.xml");
        try (FileOutputStream fos = new FileOutputStream(tmpXml)) {
            fos.write(updatedXml.getBytes(StandardCharsets.UTF_8));
        }

        try {
            String owner = runSuCapture("stat -c '%u:%g' " + shellQuote(prefsPath) + " 2>/dev/null").trim();
            StringBuilder cmd = new StringBuilder();
            cmd.append("cp ").append(shellQuote(tmpXml.getAbsolutePath())).append(" ").append(shellQuote(prefsPath));
            cmd.append(" && chmod 644 ").append(shellQuote(prefsPath));
            if (!owner.isEmpty() && owner.contains(":")) {
                cmd.append(" && chown ").append(owner).append(" ").append(shellQuote(prefsPath));
            }
            cmd.append(" && echo OK");
            String writeRes = runSuCapture(cmd.toString()).trim();
            if (!writeRes.endsWith("OK")) {
                throw new IllegalStateException("Gagal menulis user_backup.xml");
            }
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmpXml.delete();
        }

        Set<String> targets = getTargetPackages(appCtx);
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

        String ccPart = !summaryCountry.isEmpty() ? (" · " + summaryCountry) : "";
        return "Faker: " + summaryBrand + " " + summaryModel + " (A" + summaryOs + ")" + ccPart;
    }

    @NonNull
    private static String applyXmlStringUpdates(@NonNull String xml, @NonNull Map<String, String> updates) {
        Map<String, String> remaining = new LinkedHashMap<>(updates);
        Matcher m = STRING_TAG_PATTERN.matcher(xml);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String key = m.group(1);
            if (remaining.containsKey(key)) {
                String val = xmlEscape(remaining.remove(key));
                String repl = "<string name=\"" + xmlEscape(key) + "\">" + val + "</string>";
                m.appendReplacement(sb, Matcher.quoteReplacement(repl));
            }
        }
        m.appendTail(sb);

        String out = sb.toString();
        if (!remaining.isEmpty()) {
            int closeIdx = out.lastIndexOf("</map>");
            if (closeIdx >= 0) {
                StringBuilder extra = new StringBuilder();
                for (Map.Entry<String, String> e : remaining.entrySet()) {
                    extra.append("    <string name=\"").append(xmlEscape(e.getKey())).append("\">")
                        .append(xmlEscape(e.getValue())).append("</string>\n");
                }
                out = out.substring(0, closeIdx) + extra + out.substring(closeIdx);
            }
        }
        return out;
    }

    @NonNull
    private static String xmlEscape(@Nullable String s) {
        if (s == null) return "";
        return TextUtils.htmlEncode(s);
    }

    @NonNull
    private static String safeCol(@NonNull Cursor c, int idx) {
        String v = c.getString(idx);
        return v != null ? v.trim() : "";
    }

    @NonNull
    private static String generateValidImei() {
        StringBuilder sb = new StringBuilder(15);
        sb.append(RNG.nextBoolean() ? "35" : "86");
        for (int i = 2; i < 14; i++) {
            sb.append(RNG.nextInt(10));
        }
        int sum = 0;
        for (int i = 0; i < 14; i++) {
            int d = sb.charAt(i) - '0';
            if (i % 2 == 1) {
                d *= 2;
                if (d > 9) d -= 9;
            }
            sum += d;
        }
        int check = (10 - (sum % 10)) % 10;
        sb.append(check);
        return sb.toString();
    }

    @NonNull
    private static String buildImsi(@NonNull String mcc, @NonNull String mnc) {
        String prefix = (mcc + mnc).replaceAll("[^0-9]", "");
        if (prefix.length() >= 15) return prefix.substring(0, 15);
        return prefix + randomDigits(15 - prefix.length());
    }

    @NonNull
    private static String randomDigits(int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) sb.append(RNG.nextInt(10));
        return sb.toString();
    }

    @NonNull
    private static String randomHex(int len, boolean upper) {
        final String chars = upper ? "0123456789ABCDEF" : "0123456789abcdef";
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) sb.append(chars.charAt(RNG.nextInt(chars.length())));
        return sb.toString();
    }

    @NonNull
    private static String randomMac() {
        byte[] b = new byte[6];
        RNG.nextBytes(b);
        b[0] = (byte) ((b[0] & 0xFC) | 0x02); // unicast, locally administered
        return String.format(Locale.US, "%02x:%02x:%02x:%02x:%02x:%02x",
            b[0] & 0xFF, b[1] & 0xFF, b[2] & 0xFF, b[3] & 0xFF, b[4] & 0xFF, b[5] & 0xFF);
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
