package com.termux.app;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Vibrator;
import android.widget.Toast;
import com.termux.R;
import com.termux.terminal.TerminalSession;
import com.termux.webview.FusionWebViewDispatcher;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/* JADX INFO: loaded from: /root/project/clean_build/classes21_new.dex */
public class TermuxIpcServer {
    public static volatile boolean isRunning;
    public static TermuxActivity sActivity;

    static class KeyboardRunnable implements Runnable {
        private final int mAction;
        private final TermuxActivity mActivity;

        KeyboardRunnable(TermuxActivity termuxActivity, int i) {
            this.mActivity = termuxActivity;
            this.mAction = i;
        }

        @Override // java.lang.Runnable
        public void run() {
            TermuxActivity termuxActivity = this.mActivity;
            if (termuxActivity == null) {
                return;
            }
            int i = this.mAction;
            com.termux.app.terminal.TerminalHost host = termuxActivity.terminalHost();
            if (i == 0 || i == 2) {
                if (host != null && host.hideInAppKeyboard(false)) {
                    return;
                }
                com.termux.shared.view.KeyboardUtils.hideSoftKeyboard(termuxActivity, termuxActivity.getCurrentFocus());
            } else if (i == 1 || i == 3) {
                if (host != null && host.showInAppKeyboard(false)) {
                    return;
                }
                com.termux.shared.view.KeyboardUtils.showSoftKeyboard(termuxActivity, termuxActivity.getTerminalView());
            } else if (i == 4) {
                if (host != null && host.showInAppKeyboard(true)) {
                    return;
                }
            } else if (i == 5) {
                if (host != null && host.hideInAppKeyboard(true)) {
                    return;
                }
            }
        }
    }

    static class ToastRunnable implements Runnable {
        private final Context mContext;
        private final String mText;

        ToastRunnable(Context context, String str) {
            this.mContext = context;
            this.mText = str;
        }

        @Override // java.lang.Runnable
        public void run() {
            FusionToast.show(this.mContext, this.mText);
        }
    }

    static class Worker extends Thread {
        private final LocalSocket mSocket;

        Worker(LocalSocket localSocket) {
            this.mSocket = localSocket;
        }

        @Override // java.lang.Thread, java.lang.Runnable
        public void run() {
            try {
                BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(this.mSocket.getInputStream()));
                OutputStream outputStream = this.mSocket.getOutputStream();
                while (true) {
                    String line = bufferedReader.readLine();
                    if (line == null) {
                        this.mSocket.close();
                        return;
                    }
                    String resp = TermuxIpcServer.processCommand(line);
                    if (resp != null && !resp.isEmpty()) {
                        outputStream.write(resp.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        outputStream.flush();
                    }
                }
            } catch (Throwable unused) {
            }
        }
    }

    public static String processCommand(String line) {
        if (line == null) return "";
        String strTrim = line.trim();
        if (strTrim.isEmpty()) return "";
        if (strTrim.length() > 6 && strTrim.substring(0, 6).equalsIgnoreCase("UI_ON ")) {
            String rest = strTrim.substring(6).trim();
            int sp = rest.indexOf(' ');
            if (sp > 0) {
                try {
                    int targetId = Integer.parseInt(rest.substring(0, sp).trim());
                    com.termux.app.launcher.LockAccessibilityService.setThreadDisplayId(
                        FusionDeviceControlHelper.resolveDisplayId(targetId));
                    strTrim = rest.substring(sp + 1).trim();
                } catch (NumberFormatException ignored) {}
            }
        }
        try {
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            OutputStream outputStream = baos;
            TermuxActivity activity;
            do {
                if (strTrim.equalsIgnoreCase("PING")) {
                    outputStream.write("PONG\n".getBytes());
                    outputStream.flush();
                } else if (strTrim.equalsIgnoreCase("CLIP_GET")) {
                    outputStream.write((TermuxIpcServer.getClipboard() + "\n").getBytes());
                    outputStream.flush();
                } else {
                            if (strTrim.startsWith("CLIP_SET ")) {
                                TermuxIpcServer.setClipboard(strTrim.substring(9));
                            } else if (strTrim.startsWith("TOAST ")) {
                                TermuxIpcServer.showToast(strTrim.substring(6));
                            } else if (strTrim.equalsIgnoreCase("VIBRATE")) {
                                TermuxIpcServer.vibrate(50);
                            } else if (strTrim.startsWith("TAB_RUN ")) {
                                String cmd = strTrim.substring(8).trim();
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act != null && !cmd.isEmpty()) {
                                    act.runOnUiThread(() -> act.launchProgramInNewTabString(cmd, null, "auto"));
                                }
                            } else if (strTrim.startsWith("RUN ")) {
                                String strSubstring = strTrim.substring(4);
                                TermuxActivity activity2 = TermuxIpcServer.getActivity();
                                if (activity2 != null) {
                                    TermuxIpcServer.injectCommand(activity2, strSubstring, true);
                                } else {
                                    FusionWebViewDispatcher.dispatch(strTrim);
                                }
                            } else if (strTrim.startsWith("INPUT ")) {
                                String strSubstring2 = strTrim.substring(6);
                                TermuxActivity activity3 = TermuxIpcServer.getActivity();
                                if (activity3 != null) {
                                    TermuxIpcServer.injectCommand(activity3, strSubstring2, false);
                                } else {
                                    FusionWebViewDispatcher.dispatch(strTrim);
                                }
                            } else if (strTrim.equalsIgnoreCase("MOUSE_OFF")) {
                                TermuxActivity activity4 = TermuxIpcServer.getActivity();
                                if (activity4 != null) {
                                    activity4.setTouchMouseModeInternal(false);
                                } else {
                                    FusionWebViewDispatcher.dispatch(strTrim);
                                }
                            } else if (strTrim.equalsIgnoreCase("MOUSE_ON")) {
                                TermuxActivity activity5 = TermuxIpcServer.getActivity();
                                if (activity5 != null) {
                                    activity5.setTouchMouseModeInternal(true);
                                } else {
                                    FusionWebViewDispatcher.dispatch(strTrim);
                                }
                            } else if (strTrim.equalsIgnoreCase("KEYBOARD_DISABLE") || strTrim.equalsIgnoreCase("DISABLE")) {
                                TermuxActivity activity6 = TermuxIpcServer.getActivity();
                                if (activity6 != null) {
                                    activity6.runOnUiThread(new KeyboardRunnable(activity6, 0));
                                } else {
                                    FusionWebViewDispatcher.dispatch(strTrim);
                                }
                            } else if (strTrim.equalsIgnoreCase("KEYBOARD_ENABLE") || strTrim.equalsIgnoreCase("ENABLE")) {
                                TermuxActivity activity7 = TermuxIpcServer.getActivity();
                                if (activity7 != null) {
                                    activity7.runOnUiThread(new KeyboardRunnable(activity7, 1));
                                } else {
                                    FusionWebViewDispatcher.dispatch(strTrim);
                                }
                            } else if (strTrim.equalsIgnoreCase("KEYBOARD_HIDE") || strTrim.equalsIgnoreCase("HIDE")) {
                                TermuxActivity activity8 = TermuxIpcServer.getActivity();
                                if (activity8 != null) {
                                    activity8.runOnUiThread(new KeyboardRunnable(activity8, 2));
                                } else {
                                    FusionWebViewDispatcher.dispatch(strTrim);
                                }
                            } else if (strTrim.equalsIgnoreCase("KEYBOARD_FOCUS_IN") || strTrim.equalsIgnoreCase("FOCUS_IN")) {
                                TermuxActivity actFocusIn = TermuxIpcServer.getActivity();
                                if (actFocusIn != null) {
                                    actFocusIn.runOnUiThread(new KeyboardRunnable(actFocusIn, 4));
                                } else {
                                    FusionWebViewDispatcher.dispatch(strTrim);
                                }
                            } else if (strTrim.equalsIgnoreCase("KEYBOARD_FOCUS_OUT") || strTrim.equalsIgnoreCase("FOCUS_OUT")) {
                                TermuxActivity actFocusOut = TermuxIpcServer.getActivity();
                                if (actFocusOut != null) {
                                    actFocusOut.runOnUiThread(new KeyboardRunnable(actFocusOut, 5));
                                } else {
                                    FusionWebViewDispatcher.dispatch(strTrim);
                                }
                            } else if (strTrim.equalsIgnoreCase("LAUNCHERCTL_ON")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act != null) {
                                    com.termux.launcherctl.LauncherCtlApiServer.getInstance().setEnabled(act, true);
                                }
                            } else if (strTrim.equalsIgnoreCase("LAUNCHERCTL_OFF")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act != null) {
                                    com.termux.launcherctl.LauncherCtlApiServer.getInstance().setEnabled(act, false);
                                }
                            } else if (strTrim.equalsIgnoreCase("LAUNCHERCTL_STATUS")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                boolean on = act != null && com.termux.launcherctl.LauncherCtlApiServer.getInstance().isEnabled(act);
                                outputStream.write((on ? "ON\n" : "OFF\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("TAB_NEW ") || strTrim.equals("TAB_NEW")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act == null) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"TermuxActivity not available\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                String argStr = strTrim.length() > 7 ? strTrim.substring(7).trim() : "";
                                String tabName = "";
                                String cmdStr = null;
                                String cwd = null;
                                String env = "auto";
                                boolean focus = true;
                                boolean stayBehind = true;

                                if (argStr.startsWith("{") && argStr.endsWith("}")) {
                                    try {
                                        JSONObject j = new JSONObject(argStr);
                                        tabName = j.optString("name", "");
                                        if (j.has("command")) cmdStr = j.optString("command", null);
                                        if (j.has("cwd")) cwd = j.optString("cwd", null);
                                        if (j.has("env")) env = j.optString("env", "auto");
                                        focus = j.optBoolean("focus", true);
                                        stayBehind = j.optBoolean("stayBehind", true);
                                    } catch (Exception ignored) {}
                                } else if (!argStr.isEmpty()) {
                                    // Parse flags: --chroot, --proot, --native, --env <target>
                                    if (argStr.contains("--chroot")) {
                                        env = "chroot";
                                        argStr = argStr.replace("--chroot", " ").trim();
                                    } else if (argStr.contains("--proot")) {
                                        env = "proot";
                                        argStr = argStr.replace("--proot", " ").trim();
                                    } else if (argStr.contains("--native") || argStr.contains("--termux")) {
                                        env = "native";
                                        argStr = argStr.replace("--native", " ").replace("--termux", " ").trim();
                                    } else if (argStr.contains("--env ")) {
                                        int eIdx = argStr.indexOf("--env ");
                                        String rem = argStr.substring(eIdx + 6).trim();
                                        int sp = rem.indexOf(" ");
                                        if (sp != -1) {
                                            env = rem.substring(0, sp).trim();
                                            argStr = (argStr.substring(0, eIdx) + " " + rem.substring(sp)).trim();
                                        } else {
                                            env = rem.trim();
                                            argStr = argStr.substring(0, eIdx).trim();
                                        }
                                    }

                                    if (argStr.startsWith("\"")) {
                                        int endQuote = argStr.indexOf("\"", 1);
                                        if (endQuote != -1) {
                                            tabName = argStr.substring(1, endQuote).trim();
                                            cmdStr = argStr.substring(endQuote + 1).trim();
                                        } else {
                                            tabName = argStr.substring(1).trim();
                                        }
                                    } else {
                                        int firstSpace = argStr.indexOf(" ");
                                        if (firstSpace != -1) {
                                            tabName = argStr.substring(0, firstSpace).trim();
                                            cmdStr = argStr.substring(firstSpace + 1).trim();
                                        } else {
                                            tabName = argStr.trim();
                                        }
                                    }
                                    if (cmdStr != null && cmdStr.isEmpty()) cmdStr = null;
                                }

                                final String finalName = tabName;
                                final List<String> cmdList = new ArrayList<>();
                                String cleanEnv = env.toLowerCase().trim();

                                if ("native".equals(cleanEnv) || "termux".equals(cleanEnv)) {
                                    if (cmdStr != null && !cmdStr.trim().isEmpty()) {
                                        cmdList.add("sh");
                                        cmdList.add("-c");
                                        cmdList.add(cmdStr.trim());
                                    }
                                } else if ("chroot".equals(cleanEnv) || "nethunter".equals(cleanEnv)) {
                                    cmdList.add("bashnh");
                                    cmdList.add("chroot");
                                    if (cmdStr != null && !cmdStr.trim().isEmpty()) {
                                        cmdList.add(cmdStr.trim());
                                    }
                                } else if ("droidspaces".equals(cleanEnv) || "ubuntu".equals(cleanEnv)) {
                                    cmdList.add("bashnh");
                                    cmdList.add("droidspaces");
                                    if (cmdStr != null && !cmdStr.trim().isEmpty()) {
                                        cmdList.add(cmdStr.trim());
                                    }
                                } else if ("proot".equals(cleanEnv)) {
                                    cmdList.add("bashnh");
                                    cmdList.add("proot");
                                    if (cmdStr != null && !cmdStr.trim().isEmpty()) {
                                        cmdList.add(cmdStr.trim());
                                    }
                                } else {
                                    // "auto" (Default): Auto-detect OS & container via bashnh
                                    boolean hasBashnh = new java.io.File("/data/data/com.termux/files/usr/bin/bashnh").exists()
                                        || new java.io.File(act.getFilesDir(), "usr/bin/bashnh").exists();
                                    if (hasBashnh) {
                                        cmdList.add("bashnh");
                                        if (cmdStr != null && !cmdStr.trim().isEmpty()) {
                                            cmdList.add(cmdStr.trim());
                                        }
                                    } else if (cmdStr != null && !cmdStr.trim().isEmpty()) {
                                        cmdList.add("sh");
                                        cmdList.add("-c");
                                        cmdList.add(cmdStr.trim());
                                    }
                                }
                                final String finalCwd = cwd;
                                final boolean finalFocus = focus;
                                final boolean finalStayBehind = stayBehind;

                                final AtomicReference<String> resultRef =
                                    new AtomicReference<>("{\"status\":\"error\",\"message\":\"timeout\"}");
                                final CountDownLatch latch = new CountDownLatch(1);

                                act.runOnUiThread(() -> {
                                    try {
                                        com.termux.app.terminal.TerminalPaneController.Window w =
                                            act.openNamedWindow(finalName, cmdList, finalCwd, finalFocus, finalStayBehind);
                                        if (w != null) {
                                            JSONObject res = new JSONObject();
                                            res.put("status", "ok");
                                            res.put("id", w.id);
                                            res.put("name", w.name != null ? w.name : "");
                                            int index = act.getWindowIndexOf(w);
                                            res.put("index", index);
                                            resultRef.set(res.toString());
                                        } else {
                                            resultRef.set("{\"status\":\"error\",\"message\":\"Failed to open window\"}");
                                        }
                                    } catch (Exception e) {
                                        resultRef.set("{\"status\":\"error\",\"message\":\"" + e.getMessage() + "\"}");
                                    } finally {
                                        latch.countDown();
                                    }
                                });

                                try {
                                    latch.await(3, TimeUnit.SECONDS);
                                } catch (InterruptedException ignored) {}

                                outputStream.write((resultRef.get() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("TAB_LIST") || strTrim.equalsIgnoreCase("TAB_LS")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act == null) {
                                    outputStream.write("[]\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                final AtomicReference<String> resultRef = new AtomicReference<>("[]");
                                final CountDownLatch latch = new CountDownLatch(1);

                                act.runOnUiThread(() -> {
                                    try {
                                        resultRef.set(act.listWindowsJson().toString());
                                    } catch (Exception ignored) {
                                    } finally {
                                        latch.countDown();
                                    }
                                });

                                try {
                                    latch.await(2, TimeUnit.SECONDS);
                                } catch (InterruptedException ignored) {}

                                outputStream.write((resultRef.get() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("TAB_CLOSE ") || strTrim.equalsIgnoreCase("TAB_CLOSE")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act == null) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"TermuxActivity not available\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                final String target = strTrim.length() > 9 ? strTrim.substring(9).trim() : "current";
                                final AtomicBoolean closedRef = new AtomicBoolean(false);
                                final CountDownLatch latch = new CountDownLatch(1);

                                act.runOnUiThread(() -> {
                                    try {
                                        closedRef.set(act.closeNamedWindow(target));
                                    } catch (Exception ignored) {
                                    } finally {
                                        latch.countDown();
                                    }
                                });

                                try {
                                    latch.await(2, TimeUnit.SECONDS);
                                } catch (InterruptedException ignored) {}

                                if (closedRef.get()) {
                                    outputStream.write("{\"status\":\"ok\",\"closed\":true}\n".getBytes());
                                } else {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"Window not found or could not be closed\"}\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("TAB_FOCUS ") || strTrim.startsWith("TAB_SWITCH ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act == null) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"TermuxActivity not available\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                final String target = strTrim.substring(strTrim.indexOf(" ") + 1).trim();
                                final AtomicBoolean focusRef = new AtomicBoolean(false);
                                final CountDownLatch latch = new CountDownLatch(1);

                                act.runOnUiThread(() -> {
                                    try {
                                        focusRef.set(act.focusNamedWindow(target));
                                    } catch (Exception ignored) {
                                    } finally {
                                        latch.countDown();
                                    }
                                });

                                try {
                                    latch.await(2, TimeUnit.SECONDS);
                                } catch (InterruptedException ignored) {}

                                if (focusRef.get()) {
                                    outputStream.write("{\"status\":\"ok\",\"focused\":true}\n".getBytes());
                                } else {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"Window not found\"}\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("TAB_RENAME ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act == null) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"TermuxActivity not available\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                String rem = strTrim.substring(11).trim();
                                int sp = rem.indexOf(" ");
                                final String target = sp != -1 ? rem.substring(0, sp).trim() : "current";
                                final String newName = sp != -1 ? rem.substring(sp + 1).trim() : rem;
                                final AtomicBoolean renameRef = new AtomicBoolean(false);
                                final CountDownLatch latch = new CountDownLatch(1);

                                act.runOnUiThread(() -> {
                                    try {
                                        renameRef.set(act.renameNamedWindow(target, newName));
                                    } catch (Exception ignored) {
                                    } finally {
                                        latch.countDown();
                                    }
                                });

                                try {
                                    latch.await(2, TimeUnit.SECONDS);
                                } catch (InterruptedException ignored) {}

                                if (renameRef.get()) {
                                    outputStream.write("{\"status\":\"ok\",\"renamed\":true}\n".getBytes());
                                } else {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"Window not found\"}\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("LEFT_CANVAS_KEYS") || strTrim.startsWith("LEFT_CANVAS keys")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act != null) {
                                    String sub = strTrim.contains(" ") ? strTrim.substring(strTrim.indexOf(" ") + 1).trim() : "";
                                    if (sub.startsWith("keys ")) sub = sub.substring(5).trim();
                                    if (sub.equalsIgnoreCase("list") || sub.isEmpty()) {
                                        String json = act.getLeftCanvasQuickKeysList() != null
                                            ? com.termux.app.terminal.io.ExtraKeysLayoutModel.serializeKeyList(act.getLeftCanvasQuickKeysList())
                                            : "[]";
                                        outputStream.write((json + "\n").getBytes());
                                    } else if (sub.equalsIgnoreCase("reset")) {
                                        if (act.getPreferences() != null) {
                                            act.getPreferences().setLeftCanvasQuickExtraKeys(
                                                com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP.DEFAULT_LEFT_CANVAS_QUICK_EXTRA_KEYS);
                                        }
                                        act.runOnUiThread(() -> {
                                            android.view.ViewGroup cluster = act.findViewById(R.id.left_canvas_quick_keys_cluster);
                                            if (cluster != null) act.populateLeftCanvasQuickKeys(cluster);
                                        });
                                        outputStream.write("{\"status\":\"ok\",\"action\":\"reset\"}\n".getBytes());
                                    } else if (sub.startsWith("set ")) {
                                        String val = sub.substring(4).trim();
                                        if (act.getPreferences() != null) {
                                            act.getPreferences().setLeftCanvasQuickExtraKeys(val);
                                        }
                                        act.runOnUiThread(() -> {
                                            android.view.ViewGroup cluster = act.findViewById(R.id.left_canvas_quick_keys_cluster);
                                            if (cluster != null) act.populateLeftCanvasQuickKeys(cluster);
                                        });
                                        outputStream.write("{\"status\":\"ok\",\"action\":\"set\"}\n".getBytes());
                                    } else if (sub.startsWith("add ")) {
                                        String keyJson = sub.substring(4).trim();
                                        java.util.List<com.termux.app.terminal.io.ExtraKeysLayoutModel.Key> list = act.getLeftCanvasQuickKeysList();
                                        java.util.List<com.termux.app.terminal.io.ExtraKeysLayoutModel.Key> toAdd =
                                            com.termux.app.terminal.io.ExtraKeysLayoutModel.parseKeyList(keyJson);
                                        if (!toAdd.isEmpty()) {
                                            list.addAll(toAdd);
                                            act.saveLeftCanvasQuickKeysList(list);
                                            act.runOnUiThread(() -> {
                                                android.view.ViewGroup cluster = act.findViewById(R.id.left_canvas_quick_keys_cluster);
                                                if (cluster != null) act.populateLeftCanvasQuickKeys(cluster);
                                            });
                                            outputStream.write(("{\"status\":\"ok\",\"action\":\"add\",\"count\":" + list.size() + "}\n").getBytes());
                                        } else {
                                            outputStream.write("{\"status\":\"error\",\"message\":\"Invalid key json\"}\n".getBytes());
                                        }
                                    } else {
                                        outputStream.write("{\"status\":\"error\",\"message\":\"Unknown keys action\"}\n".getBytes());
                                    }
                                } else {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"Activity not ready\"}\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("AIRPLANE_MODE") || strTrim.startsWith("AIRPLANE")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act != null) {
                                    String sub = strTrim.contains(" ") ? strTrim.substring(strTrim.indexOf(" ") + 1).trim().toLowerCase(java.util.Locale.ROOT) : "toggle";
                                    if (sub.equals("status") || sub.equals("check") || sub.equals("get")) {
                                        boolean on = FusionAirplaneModeHelper.isAirplaneModeOn(act);
                                        FusionAirplaneModeHelper.Mode mode = FusionAirplaneModeHelper.detectMode(act);
                                        String resp = "{\"status\":\"ok\",\"mode\":\"" + mode.name().toLowerCase(java.util.Locale.ROOT)
                                            + "\",\"airplane_mode\":" + on + "}\n";
                                        outputStream.write(resp.getBytes());
                                    } else {
                                        boolean targetOn;
                                        if (sub.equals("on") || sub.equals("enable") || sub.equals("1")) {
                                            targetOn = true;
                                        } else if (sub.equals("off") || sub.equals("disable") || sub.equals("0")) {
                                            targetOn = false;
                                        } else {
                                            targetOn = !FusionAirplaneModeHelper.isAirplaneModeOn(act);
                                        }

                                        final Object waitLock = new Object();
                                        final String[] resultJson = new String[1];
                                        FusionAirplaneModeHelper.setAirplaneMode(act, targetOn, (success, mode, message, state) -> {
                                            synchronized (waitLock) {
                                                resultJson[0] = "{\"status\":\"" + (success ? "ok" : "error")
                                                    + "\",\"mode\":\"" + mode.name().toLowerCase(java.util.Locale.ROOT)
                                                    + "\",\"airplane_mode\":" + state
                                                    + ",\"message\":\"" + message + "\"}\n";
                                                waitLock.notifyAll();
                                            }
                                        });

                                        synchronized (waitLock) {
                                            try {
                                                if (resultJson[0] == null) {
                                                    waitLock.wait(4000);
                                                }
                                            } catch (InterruptedException ignored) {}
                                        }

                                        if (resultJson[0] != null) {
                                            outputStream.write(resultJson[0].getBytes());
                                        } else {
                                            outputStream.write("{\"status\":\"error\",\"message\":\"Timeout toggling airplane mode\"}\n".getBytes());
                                        }
                                    }
                                } else {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"Activity not ready\"}\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("BACKUP_SLOT") || strTrim.startsWith("SLOT")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                String sub = strTrim.contains(" ") ? strTrim.substring(strTrim.indexOf(" ") + 1).trim() : "get";
                                String subLower = sub.toLowerCase(java.util.Locale.ROOT);

                                if (subLower.equals("get") || subLower.equals("status") || subLower.equals("current")) {
                                    String curr = FusionBackupSlotHelper.getCurrentSlotCached();
                                    outputStream.write(("{\"status\":\"ok\",\"current_slot\":\"" + curr + "\"}\n").getBytes());
                                } else if (subLower.equals("list") || subLower.equals("all")) {
                                    String curr = FusionBackupSlotHelper.getCurrentSlotCached();
                                    outputStream.write(("{\"status\":\"ok\",\"current_slot\":\"" + curr + "\"}\n").getBytes());
                                } else if (subLower.equals("next")) {
                                    if (act != null) {
                                        final Object waitLock = new Object();
                                        FusionBackupSlotHelper.nextSlot(act, () -> {
                                            act.refreshAllQuickKeysClusters();
                                            synchronized (waitLock) {
                                                waitLock.notifyAll();
                                            }
                                        });
                                        synchronized (waitLock) {
                                            try { waitLock.wait(4000); } catch (InterruptedException ignored) {}
                                        }
                                        String curr = FusionBackupSlotHelper.getCurrentSlotCached();
                                        outputStream.write(("{\"status\":\"ok\",\"action\":\"next\",\"current_slot\":\"" + curr + "\"}\n").getBytes());
                                    } else {
                                        outputStream.write("{\"status\":\"error\",\"message\":\"Activity not ready\"}\n".getBytes());
                                    }
                                } else if (subLower.equals("prev") || subLower.equals("previous")) {
                                    if (act != null) {
                                        final Object waitLock = new Object();
                                        FusionBackupSlotHelper.prevSlot(act, () -> {
                                            act.refreshAllQuickKeysClusters();
                                            synchronized (waitLock) {
                                                waitLock.notifyAll();
                                            }
                                        });
                                        synchronized (waitLock) {
                                            try { waitLock.wait(4000); } catch (InterruptedException ignored) {}
                                        }
                                        String curr = FusionBackupSlotHelper.getCurrentSlotCached();
                                        outputStream.write(("{\"status\":\"ok\",\"action\":\"prev\",\"current_slot\":\"" + curr + "\"}\n").getBytes());
                                    } else {
                                        outputStream.write("{\"status\":\"error\",\"message\":\"Activity not ready\"}\n".getBytes());
                                    }
                                } else if (subLower.equals("pick") || subLower.equals("picker")) {
                                    if (act != null) {
                                        act.runOnUiThread(() -> FusionBackupSlotHelper.showSlotPicker(act, (picked) -> act.refreshAllQuickKeysClusters()));
                                        outputStream.write("{\"status\":\"ok\",\"message\":\"Slot picker dialog opened\"}\n".getBytes());
                                    } else {
                                        outputStream.write("{\"status\":\"error\",\"message\":\"Activity not ready\"}\n".getBytes());
                                    }
                                } else if (subLower.equals("app") || subLower.equals("backup-app")) {
                                    if (act != null) {
                                        FusionBackupSlotHelper.openBackupAppPicker(act);
                                        outputStream.write("{\"status\":\"ok\",\"message\":\"Launched .backup app picker activity\"}\n".getBytes());
                                    } else {
                                        outputStream.write("{\"status\":\"error\",\"message\":\"Activity not ready\"}\n".getBytes());
                                    }
                                } else {
                                    String target = subLower.startsWith("set ") ? sub.substring(4).trim()
                                        : (subLower.startsWith("switch ") ? sub.substring(7).trim() : sub);
                                    if (act != null) {
                                        final Object waitLock = new Object();
                                        FusionBackupSlotHelper.switchToSlot(act, target, () -> {
                                            act.refreshAllQuickKeysClusters();
                                            synchronized (waitLock) {
                                                waitLock.notifyAll();
                                            }
                                        });
                                        synchronized (waitLock) {
                                            try { waitLock.wait(4000); } catch (InterruptedException ignored) {}
                                        }
                                        outputStream.write(("{\"status\":\"ok\",\"action\":\"set\",\"current_slot\":\"" + target + "\"}\n").getBytes());
                                    } else {
                                        outputStream.write("{\"status\":\"error\",\"message\":\"Activity not ready\"}\n".getBytes());
                                    }
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_SAVE_SESSION ") || strTrim.startsWith("WEBVIEW_SAVE ")) {
                                String prof = strTrim.substring(strTrim.indexOf(" ") + 1).trim();
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                String res = com.termux.webview.FusionProfileManager.exportProfileSessionToJson(act, prof);
                                if (res != null) {
                                    outputStream.write((res + "\n").getBytes());
                                } else {
                                    outputStream.write(("Gagal menyimpan sesi untuk profil [" + prof + "]\n").getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_DEFAULT_ENGINE") || strTrim.equals("WEBVIEW_GET_DEFAULT_ENGINE")
                                    || strTrim.startsWith("WEBVIEW_DEFAULT_ENGINE ") || strTrim.startsWith("WEBVIEW_ENGINE_DEFAULT ")) {
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null) {
                                    int sp = strTrim.indexOf(' ');
                                    String arg = sp > 0 ? strTrim.substring(sp + 1).trim() : "";
                                    if (!arg.isEmpty() && !"status".equalsIgnoreCase(arg) && !"get".equalsIgnoreCase(arg)) {
                                        mgr.setDefaultEngine(arg);
                                    }
                                    outputStream.write((mgr.getDefaultEngine() + "\n").getBytes());
                                } else {
                                    outputStream.write("ERROR: Manager not ready\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_LIST") || strTrim.equals("WEBVIEW_GET_TABS")) {
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                String res = mgr != null ? mgr.getTabsJson() : "[]";
                                outputStream.write((res + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_ATTACH ") || strTrim.equals("WEBVIEW_ATTACH")) {
                                String idxStr = strTrim.length() > 14 ? strTrim.substring(14).trim() : "";
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null) {
                                    int idx = 0;
                                    try { if (!idxStr.isEmpty()) idx = Integer.parseInt(idxStr); } catch (Exception ignored) {}
                                    mgr.attachTab(idx);
                                    outputStream.write("OK\n".getBytes());
                                } else {
                                    outputStream.write("ERROR: Manager not ready\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_DETACH ") || strTrim.equals("WEBVIEW_DETACH") || strTrim.startsWith("WEBVIEW_DETACH_TAB ") || strTrim.equals("WEBVIEW_DETACH_TAB")) {
                                String idxStr = "";
                                if (strTrim.startsWith("WEBVIEW_DETACH_TAB ")) idxStr = strTrim.substring(18).trim();
                                else if (strTrim.startsWith("WEBVIEW_DETACH ")) idxStr = strTrim.substring(14).trim();
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null) {
                                    int idx = -1;
                                    try { if (!idxStr.isEmpty()) idx = Integer.parseInt(idxStr); } catch (Exception ignored) {}
                                    mgr.detachTab(idx);
                                    outputStream.write("OK\n".getBytes());
                                } else {
                                    outputStream.write("ERROR: Manager not ready\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_KILL_TAB ") || strTrim.equals("WEBVIEW_KILL_TAB")) {
                                String idxStr = strTrim.length() > 16 ? strTrim.substring(16).trim() : "";
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null) {
                                    if (idxStr.isEmpty()) {
                                        mgr.killActiveTab();
                                    } else {
                                        try {
                                            mgr.killTab(Integer.parseInt(idxStr));
                                        } catch (Exception ignored) {
                                            mgr.killActiveTab();
                                        }
                                    }
                                    outputStream.write("OK\n".getBytes());
                                } else {
                                    outputStream.write("ERROR: Manager not ready\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_KILL_ALL")) {
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null) {
                                    mgr.killAllTabs();
                                    outputStream.write("OK\n".getBytes());
                                } else {
                                    outputStream.write("ERROR: Manager not ready\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_STATE") || strTrim.equals("WEBVIEW_GET_STATE")) {
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                String res = mgr != null ? mgr.getWebviewStateJson() : "{}";
                                outputStream.write((res + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_EVAL_SYNC ")) {
                                String js = strTrim.substring(18);
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null) {
                                    String res = mgr.evaluateJsSync(js, 4000);
                                    outputStream.write(((res != null ? res : "null") + "\n").getBytes());
                                } else {
                                    outputStream.write("ERROR: Manager not ready\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_TOUCH ") || strTrim.startsWith("WEBVIEW_NATIVE_CLICK ")) {
                                String coords = strTrim.substring(strTrim.indexOf(" ") + 1).trim();
                                String[] parts = coords.split("[,\\s]+");
                                if (parts.length >= 2) {
                                    try {
                                        float x = Float.parseFloat(parts[0]);
                                        float y = Float.parseFloat(parts[1]);
                                        com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                        if (mgr != null) {
                                            mgr.dispatchNativeTouch(x, y);
                                            outputStream.write("OK\n".getBytes());
                                        } else {
                                            outputStream.write("ERROR\n".getBytes());
                                        }
                                    } catch (Exception e) {
                                        outputStream.write(("ERROR: " + e.getMessage() + "\n").getBytes());
                                    }
                                } else {
                                    outputStream.write("ERROR: Invalid coordinates\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_WALLET_SET ") || strTrim.startsWith("WEBVIEW_SET_WALLET ")) {
                                String rest = strTrim.substring(strTrim.indexOf(" ") + 1).trim();
                                String[] wParts = rest.split("\\s+");
                                String wName = wParts.length > 0 ? wParts[0] : "";
                                String wAddr = wParts.length > 1 ? wParts[1] : null;
                                String wChain = wParts.length > 2 ? wParts[2] : null;
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null) {
                                    boolean ok = (wAddr != null && !wAddr.isEmpty())
                                            ? mgr.switchWalletDirect(wName, wAddr, wChain)
                                            : mgr.switchWalletByName(wName);
                                    outputStream.write((ok ? "OK\n" : "ERROR: Wallet not found\n").getBytes());
                                } else {
                                    outputStream.write("ERROR: Manager not ready\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_WALLET_TAB ")) {
                                String[] wParts = strTrim.substring(19).trim().split("\\s+");
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null && wParts.length >= 3) {
                                    try {
                                        int tabId = Integer.parseInt(wParts[0]);
                                        String wName = wParts[1];
                                        String wAddr = wParts[2];
                                        String wChain = wParts.length > 3 ? wParts[3] : null;
                                        boolean ok = mgr.switchWalletDirectOnTab(tabId, wName, wAddr, wChain);
                                        outputStream.write((ok ? "OK\n" : "ERROR: Tab not found\n").getBytes());
                                    } catch (Exception e) {
                                        outputStream.write(("ERROR: " + e.getMessage() + "\n").getBytes());
                                    }
                                } else {
                                    outputStream.write("ERROR: Invalid arguments (tabId name address [chain])\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_WALLET_DAEMON ")) {
                                String ep = strTrim.substring(22).trim();
                                if ("local".equalsIgnoreCase(ep) || "default".equalsIgnoreCase(ep) || "reset".equalsIgnoreCase(ep)) {
                                    com.termux.webview.GhostBridgeInterface.setWalletDaemonEndpoint("127.0.0.1", 3333);
                                } else {
                                    String clean = ep.replace("http://", "").replace("https://", "").split("/")[0];
                                    String[] hp = clean.split(":");
                                    String h = hp[0].trim();
                                    int p = (hp.length > 1) ? Integer.parseInt(hp[1].trim()) : 3333;
                                    com.termux.webview.GhostBridgeInterface.setWalletDaemonEndpoint(h, p);
                                }
                                outputStream.write(("{\"status\":\"ok\",\"host\":" + org.json.JSONObject.quote(com.termux.webview.GhostBridgeInterface.sWalletDaemonHost) + ",\"port\":" + com.termux.webview.GhostBridgeInterface.sWalletDaemonPort + "}\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_WALLET_NEXT")) {
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null) {
                                    String nextW = mgr.switchToNextWallet();
                                    outputStream.write(((nextW != null ? nextW : "OK") + "\n").getBytes());
                                } else {
                                    outputStream.write("ERROR: Manager not ready\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_CHAIN_SET ") || strTrim.startsWith("WEBVIEW_SET_CHAIN ")) {
                                String cKey = strTrim.substring(strTrim.indexOf(" ") + 1).trim();
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null) {
                                    boolean ok = mgr.switchChainByKey(cKey);
                                    outputStream.write((ok ? "OK\n" : "ERROR: Failed to switch chain\n").getBytes());
                                } else {
                                    outputStream.write("ERROR: Manager not ready\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_UPLOAD_FILE ") || strTrim.startsWith("WEBVIEW_FILE_UPLOAD ")) {
                                String filePath = strTrim.substring(strTrim.indexOf(" ") + 1).trim();
                                boolean ok = com.termux.webview.FusionWebChromeClient.supplyFileToPendingChooser(filePath);
                                outputStream.write((ok ? "OK\n" : "ERROR: File not found or failed\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_SWIPE ")) {
                                String params = strTrim.substring(14).trim();
                                String[] parts = params.split("[,\\s]+");
                                if (parts.length >= 4) {
                                    try {
                                        float x1 = Float.parseFloat(parts[0]);
                                        float y1 = Float.parseFloat(parts[1]);
                                        float x2 = Float.parseFloat(parts[2]);
                                        float y2 = Float.parseFloat(parts[3]);
                                        int duration = parts.length >= 5 ? Integer.parseInt(parts[4]) : 300;
                                        com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                        if (mgr != null) {
                                            mgr.dispatchNativeSwipe(x1, y1, x2, y2, duration);
                                            outputStream.write("OK\n".getBytes());
                                        } else {
                                            outputStream.write("ERROR: Manager not ready\n".getBytes());
                                        }
                                    } catch (Exception e) {
                                        outputStream.write(("ERROR: " + e.getMessage() + "\n").getBytes());
                                    }
                                } else {
                                    outputStream.write("ERROR: Invalid swipe arguments (x1 y1 x2 y2 [duration])\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_LONG_PRESS ") || strTrim.startsWith("WEBVIEW_LONGPRESS ")) {
                                String params = strTrim.substring(strTrim.indexOf(" ") + 1).trim();
                                String[] parts = params.split("[,\\s]+");
                                if (parts.length >= 2) {
                                    try {
                                        float x = Float.parseFloat(parts[0]);
                                        float y = Float.parseFloat(parts[1]);
                                        int duration = parts.length >= 3 ? Integer.parseInt(parts[2]) : 800;
                                        com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                        if (mgr != null) {
                                            mgr.dispatchNativeLongPress(x, y, duration);
                                            outputStream.write("OK\n".getBytes());
                                        } else {
                                            outputStream.write("ERROR: Manager not ready\n".getBytes());
                                        }
                                    } catch (Exception e) {
                                        outputStream.write(("ERROR: " + e.getMessage() + "\n").getBytes());
                                    }
                                } else {
                                    outputStream.write("ERROR: Invalid long press arguments (x y [duration])\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_KEYBOARD_HIDE") || strTrim.equals("KEYBOARD_HIDE")) {
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null) {
                                    mgr.hideSoftKeyboard();
                                }
                                outputStream.write("OK\n".getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_WAKELOCK")) {
                                String arg = strTrim.length() > 16 ? strTrim.substring(16).trim() : "on";
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null) {
                                    if ("off".equalsIgnoreCase(arg) || "false".equalsIgnoreCase(arg)) {
                                        mgr.releaseWakeLock();
                                    } else {
                                        mgr.acquireWakeLock();
                                    }
                                    outputStream.write("OK\n".getBytes());
                                } else {
                                    outputStream.write("ERROR: Manager not ready\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_LAST_DOWNLOAD") || strTrim.equals("WEBVIEW_DOWNLOAD_LAST")) {
                                String path = com.termux.webview.FusionDownloadListener.getLastDownloadedFilePath();
                                outputStream.write(((path != null ? path : "") + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_CLIPBOARD_GET") || strTrim.equals("CLIPBOARD_GET")) {
                                String clip = getClipboard();
                                outputStream.write(((clip != null ? clip : "") + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_CLIPBOARD_SET ") || strTrim.startsWith("CLIPBOARD_SET ")) {
                                String textToCopy = strTrim.substring(strTrim.indexOf(" ") + 1);
                                setClipboard(textToCopy);
                                outputStream.write("OK\n".getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_KILL_TAB_ID ")) {
                                String idStr = strTrim.substring(20).trim();
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null) {
                                    try {
                                        mgr.killTabById(Integer.parseInt(idStr));
                                        outputStream.write("OK\n".getBytes());
                                    } catch (Exception e) {
                                        outputStream.write(("ERROR: " + e.getMessage() + "\n").getBytes());
                                    }
                                } else {
                                    outputStream.write("ERROR: Manager not ready\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_EVAL_TAB ")) {
                                String rest = strTrim.substring(17).trim();
                                int sp = rest.indexOf(' ');
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null && sp > 0) {
                                    try {
                                        int tabId = Integer.parseInt(rest.substring(0, sp).trim());
                                        String js = rest.substring(sp + 1);
                                        String res = mgr.evaluateJsOnTabSync(tabId, js, 20000);
                                        outputStream.write(((res != null ? res : "null") + "\n").getBytes());
                                    } catch (Exception e) {
                                        outputStream.write(("ERROR: " + e.getMessage() + "\n").getBytes());
                                    }
                                } else {
                                    outputStream.write("ERROR: Invalid arguments (tabId js)\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_BRIDGE_SYNC") || strTrim.startsWith("WEBVIEW_BRIDGE_SYNC ")) {
                                int tabId = -1;
                                if (strTrim.length() > 19) {
                                    try { tabId = Integer.parseInt(strTrim.substring(19).trim()); } catch (Exception ignored) {}
                                }
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                String res = mgr != null ? mgr.evaluateBridgeSync(tabId, 5000) : "null";
                                outputStream.write(((res != null ? res : "null") + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_LOGS") || strTrim.startsWith("WEBVIEW_LOGS_TAB")) {
                                int tabId = -1;
                                if (strTrim.startsWith("WEBVIEW_LOGS_TAB ")) {
                                    try { tabId = Integer.parseInt(strTrim.substring(17).trim()); } catch (Exception ignored) {}
                                }
                                String res = com.termux.webview.FusionWebViewManager.getWebviewLogsJson(tabId);
                                outputStream.write((res + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_ACTION_TAB ")) {
                                String rest = strTrim.substring(19).trim();
                                String[] parts = rest.split("\\s+", 3);
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null && parts.length >= 2) {
                                    try {
                                        int tabId = Integer.parseInt(parts[0].trim());
                                        String action = parts[1].trim();
                                        String urlArg = parts.length >= 3 ? parts[2].trim() : null;
                                        boolean ok = mgr.navigateTabAction(tabId, action, urlArg);
                                        outputStream.write((ok ? "OK\n" : "ERROR: Tab not found\n").getBytes());
                                    } catch (Exception e) {
                                        outputStream.write(("ERROR: " + e.getMessage() + "\n").getBytes());
                                    }
                                } else {
                                    outputStream.write("ERROR: Invalid arguments (tabId action [url])\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_ENGINE_RELOAD")) {
                                com.termux.webview.FusionWebViewManager.clearAssetScriptCache();
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null && mgr.mActivity != null) {
                                    mgr.mActivity.runOnUiThread(() -> {
                                        if (mgr.mTabList != null) {
                                            for (Object obj : mgr.mTabList) {
                                                if (obj instanceof com.termux.webview.FusionTab) {
                                                    com.termux.webview.FusionTab t = (com.termux.webview.FusionTab) obj;
                                                    if (t.isGecko()) com.termux.webview.FusionGeckoHelper.injectScripts(mgr, t);
                                                    else if (t.mWebView != null) mgr.injectScripts(t.mWebView);
                                                }
                                            }
                                        }
                                    });
                                }
                                outputStream.write("OK\n".getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_NET_BLOCK ")) {
                                String pattern = strTrim.substring(18).trim();
                                boolean ok = com.termux.webview.FusionNetworkInterceptor.addBlockRule(pattern);
                                outputStream.write((ok ? "OK\n" : "ERROR\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_NET_MIRROR ")) {
                                String rest = strTrim.substring(19).trim();
                                int sp = rest.indexOf(' ');
                                boolean ok = (sp > 0) && com.termux.webview.FusionNetworkInterceptor.addLocalMirrorRule(rest.substring(0, sp).trim(), rest.substring(sp + 1).trim());
                                outputStream.write((ok ? "OK\n" : "ERROR\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_NET_MOCK ")) {
                                try {
                                    org.json.JSONObject jo = new org.json.JSONObject(strTrim.substring(17).trim());
                                    boolean ok = com.termux.webview.FusionNetworkInterceptor.addMockRule(
                                        jo.getString("pattern"),
                                        jo.optString("body", ""),
                                        jo.optInt("statusCode", 200),
                                        jo.optString("mimeType", "application/json"),
                                        jo.optString("headers", "{}")
                                    );
                                    outputStream.write((ok ? "OK\n" : "ERROR\n").getBytes());
                                } catch (Exception e) {
                                    outputStream.write(("ERROR: " + e.getMessage() + "\n").getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_NET_CLEAR")) {
                                com.termux.webview.FusionNetworkInterceptor.clearRules();
                                outputStream.write("OK\n".getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_STRICT_SSL ")) {
                                String arg = strTrim.substring(19).trim();
                                com.termux.webview.FusionWebViewClient.sStrictSslCheck = "on".equalsIgnoreCase(arg) || "true".equalsIgnoreCase(arg) || "1".equals(arg);
                                outputStream.write("OK\n".getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_PERM") || strTrim.equals("WEBVIEW_PERMISSIONS") || strTrim.startsWith("WEBVIEW_PERM ") || strTrim.startsWith("WEBVIEW_PERMISSIONS ")) {
                                String rest = "";
                                if (strTrim.startsWith("WEBVIEW_PERMISSIONS ")) rest = strTrim.substring(20).trim();
                                else if (strTrim.startsWith("WEBVIEW_PERM ")) rest = strTrim.substring(13).trim();
                                String[] p = rest.isEmpty() ? new String[0] : rest.split("\\s+");
                                if (p.length >= 2) {
                                    String scope = p[0].toLowerCase(java.util.Locale.ROOT);
                                    boolean enable = "on".equalsIgnoreCase(p[1]) || "true".equalsIgnoreCase(p[1]) || "1".equals(p[1]);
                                    if ("geo".equals(scope) || "geolocation".equals(scope) || "gps".equals(scope) || "all".equals(scope)) {
                                        com.termux.webview.FusionWebChromeClient.sAllowGeolocation = enable;
                                    }
                                    if ("drm".equals(scope) || "media-id".equals(scope) || "sensitive".equals(scope) || "all".equals(scope)) {
                                        com.termux.webview.FusionWebChromeClient.sAllowDrmId = enable;
                                    }
                                    if ("cam".equals(scope) || "camera".equals(scope) || "video".equals(scope) || "sensitive".equals(scope) || "all".equals(scope)) {
                                        com.termux.webview.FusionWebChromeClient.sAllowCamera = enable;
                                    }
                                    if ("mic".equals(scope) || "microphone".equals(scope) || "audio".equals(scope) || "sensitive".equals(scope) || "all".equals(scope)) {
                                        com.termux.webview.FusionWebChromeClient.sAllowMic = enable;
                                    }
                                    if ("sensitive".equals(scope) || "all".equals(scope)) {
                                        com.termux.webview.FusionWebChromeClient.sAllowSensitivePermissions = enable;
                                    }
                                } else if (p.length == 1 && ("on".equalsIgnoreCase(p[0]) || "off".equalsIgnoreCase(p[0]) || "true".equalsIgnoreCase(p[0]) || "false".equalsIgnoreCase(p[0]))) {
                                    boolean enable = "on".equalsIgnoreCase(p[0]) || "true".equalsIgnoreCase(p[0]);
                                    com.termux.webview.FusionWebChromeClient.sAllowGeolocation = enable;
                                    com.termux.webview.FusionWebChromeClient.sAllowSensitivePermissions = enable;
                                    com.termux.webview.FusionWebChromeClient.sAllowDrmId = enable;
                                    com.termux.webview.FusionWebChromeClient.sAllowCamera = enable;
                                    com.termux.webview.FusionWebChromeClient.sAllowMic = enable;
                                }
                                outputStream.write(("{\"geo\":" + com.termux.webview.FusionWebChromeClient.sAllowGeolocation
                                        + ",\"drm\":" + com.termux.webview.FusionWebChromeClient.sAllowDrmId
                                        + ",\"cam\":" + com.termux.webview.FusionWebChromeClient.sAllowCamera
                                        + ",\"mic\":" + com.termux.webview.FusionWebChromeClient.sAllowMic
                                        + ",\"sensitive\":" + com.termux.webview.FusionWebChromeClient.sAllowSensitivePermissions + "}\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_CDP_ON")) {
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null) {
                                    int port = mgr.setDevCdpEnabled(true, false);
                                    outputStream.write(("{\"status\":\"ok\",\"cdp\":true,\"port\":" + port + "}\n").getBytes());
                                } else {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"Manager not ready\"}\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_CDP_OFF")) {
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null) {
                                    mgr.setDevCdpEnabled(false, false);
                                    outputStream.write("{\"status\":\"ok\",\"cdp\":false}\n".getBytes());
                                } else {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"Manager not ready\"}\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_CDP_INFO")) {
                                boolean running = com.termux.webview.FusionCdpBridge.isRunning();
                                int port = com.termux.webview.FusionCdpBridge.getBoundPort();
                                outputStream.write(("{\"running\":" + running + ",\"port\":" + port + ",\"pid\":" + android.os.Process.myPid() + "}\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_TOUCH_TAB ")) {
                                String[] parts = strTrim.substring(18).trim().split("[,\\s]+");
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null && parts.length >= 3) {
                                    try {
                                        int tabId = Integer.parseInt(parts[0]);
                                        float x = Float.parseFloat(parts[1]);
                                        float y = Float.parseFloat(parts[2]);
                                        boolean ok = mgr.dispatchNativeTouchOnTab(tabId, x, y);
                                        outputStream.write((ok ? "OK\n" : "ERROR: Tab not found\n").getBytes());
                                    } catch (Exception e) {
                                        outputStream.write(("ERROR: " + e.getMessage() + "\n").getBytes());
                                    }
                                } else {
                                    outputStream.write("ERROR: Invalid arguments (tabId x y)\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_SWIPE_TAB ")) {
                                String[] parts = strTrim.substring(18).trim().split("\\s+");
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null && parts.length >= 5) {
                                    try {
                                        int tabId = Integer.parseInt(parts[0]);
                                        float x1 = Float.parseFloat(parts[1]);
                                        float y1 = Float.parseFloat(parts[2]);
                                        float x2 = Float.parseFloat(parts[3]);
                                        float y2 = Float.parseFloat(parts[4]);
                                        int dur = parts.length >= 6 ? Integer.parseInt(parts[5]) : 300;
                                        boolean ok = mgr.dispatchNativeSwipeOnTab(tabId, x1, y1, x2, y2, dur);
                                        outputStream.write((ok ? "OK\n" : "ERROR: Tab not found\n").getBytes());
                                    } catch (Exception e) {
                                        outputStream.write(("ERROR: " + e.getMessage() + "\n").getBytes());
                                    }
                                } else {
                                    outputStream.write("ERROR: Invalid arguments (tabId x1 y1 x2 y2 [dur])\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_SCREENSHOT_TAB ")) {
                                String rest = strTrim.substring(23).trim();
                                int sp = rest.indexOf(' ');
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null && sp > 0) {
                                    try {
                                        int tabId = Integer.parseInt(rest.substring(0, sp).trim());
                                        String outPath = rest.substring(sp + 1).trim();
                                        String saved = mgr.captureTabScreenshot(tabId, outPath);
                                        outputStream.write(((saved != null ? saved : "ERROR: Failed") + "\n").getBytes());
                                    } catch (Exception e) {
                                        outputStream.write(("ERROR: " + e.getMessage() + "\n").getBytes());
                                    }
                                } else {
                                    outputStream.write("ERROR: Invalid arguments (tabId path)\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_KEEPALIVE_TAB ")) {
                                String[] parts = strTrim.substring(22).trim().split("\\s+");
                                com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                if (mgr != null && parts.length >= 2) {
                                    try {
                                        int tabId = Integer.parseInt(parts[0]);
                                        boolean keep = "on".equalsIgnoreCase(parts[1]) || "true".equalsIgnoreCase(parts[1]) || "1".equals(parts[1]);
                                        boolean ok = mgr.setTabKeepAlive(tabId, keep);
                                        outputStream.write((ok ? "OK\n" : "ERROR: Tab not found\n").getBytes());
                                    } catch (Exception e) {
                                        outputStream.write(("ERROR: " + e.getMessage() + "\n").getBytes());
                                    }
                                } else {
                                    outputStream.write("ERROR: Invalid arguments (tabId on|off)\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_PROFILE_CLEAR ")) {
                                String prof = strTrim.substring(22).trim();
                                com.termux.webview.FusionProfileManager.clearProfileData(TermuxIpcServer.getActivity(), prof);
                                outputStream.write("OK\n".getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_PROFILE_WIPE ")) {
                                String prof = strTrim.substring(21).trim();
                                com.termux.webview.FusionProfileManager.wipeProfileCompletely(TermuxIpcServer.getActivity(), prof);
                                outputStream.write("OK\n".getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_WIFI_ON")) {
                                String rest = strTrim.length() > 15 ? strTrim.substring(15).trim() : "";
                                int port = com.termux.webview.FusionWifiRemoteServer.DEFAULT_PORT;
                                boolean saveAuto = true;
                                for (String tok : rest.split("\\s+")) {
                                    if (tok.isEmpty()) continue;
                                    if ("temp".equalsIgnoreCase(tok) || "no-autostart".equalsIgnoreCase(tok) || "--no-autostart".equalsIgnoreCase(tok)) {
                                        saveAuto = false;
                                    } else {
                                        try { port = Integer.parseInt(tok); } catch (Exception ignored) {}
                                    }
                                }
                                JSONObject st = com.termux.webview.FusionWifiRemoteServer.start(port);
                                if (saveAuto) {
                                    setWifiMarker("wifi_autostart", String.valueOf(port));
                                }
                                try { st.put("autostart", readWifiMarker("wifi_autostart") != null); } catch (Exception ignored) {}
                                outputStream.write((st.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_WIFI_OFF")) {
                                com.termux.webview.FusionWifiRemoteServer.stop();
                                setWifiMarker("wifi_autostart", null);
                                setWifiMarker("wifi_cdp_autostart", null);
                                outputStream.write("{\"status\":\"ok\",\"running\":false,\"autostart\":false}\n".getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_WIFI_AUTOSTART")) {
                                String arg = strTrim.length() > 22 ? strTrim.substring(22).trim().toLowerCase(java.util.Locale.ROOT) : "status";
                                if (arg.equals("on") || arg.equals("true") || arg.equals("1")) {
                                    int p = com.termux.webview.FusionWifiRemoteServer.isRunning()
                                            ? com.termux.webview.FusionWifiRemoteServer.getPort()
                                            : com.termux.webview.FusionWifiRemoteServer.DEFAULT_PORT;
                                    setWifiMarker("wifi_autostart", String.valueOf(p));
                                } else if (arg.equals("off") || arg.equals("false") || arg.equals("0")) {
                                    setWifiMarker("wifi_autostart", null);
                                    setWifiMarker("wifi_cdp_autostart", null);
                                }
                                boolean autoOn = readWifiMarker("wifi_autostart") != null;
                                boolean cdpAutoOn = readWifiMarker("wifi_cdp_autostart") != null;
                                outputStream.write(("{\"status\":\"ok\",\"wifiAutostart\":" + autoOn + ",\"cdpLanAutostart\":" + cdpAutoOn + "}\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_WIFI_CDP_AUTOSTART")) {
                                String arg = strTrim.length() > 26 ? strTrim.substring(26).trim().toLowerCase(java.util.Locale.ROOT) : "status";
                                if (arg.equals("on") || arg.equals("true") || arg.equals("1")) {
                                    int cp = com.termux.webview.FusionCdpBridge.isLanRunning() ? com.termux.webview.FusionCdpBridge.getLanBoundPort() : 9223;
                                    setWifiMarker("wifi_cdp_autostart", String.valueOf(cp));
                                } else if (arg.equals("off") || arg.equals("false") || arg.equals("0")) {
                                    setWifiMarker("wifi_cdp_autostart", null);
                                }
                                boolean cdpAutoOn = readWifiMarker("wifi_cdp_autostart") != null;
                                outputStream.write(("{\"status\":\"ok\",\"cdpLanAutostart\":" + cdpAutoOn + "}\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equals("WEBVIEW_WIFI_STATUS")) {
                                JSONObject st = com.termux.webview.FusionWifiRemoteServer.getStatusJson();
                                try {
                                    st.put("wifiAutostart", readWifiMarker("wifi_autostart") != null);
                                    st.put("cdpLanAutostart", readWifiMarker("wifi_cdp_autostart") != null);
                                } catch (Exception ignored) {}
                                outputStream.write((st.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_WIFI_CDP ")) {
                                String arg = strTrim.substring(17).trim();
                                boolean on = "on".equalsIgnoreCase(arg) || "true".equalsIgnoreCase(arg) || "1".equals(arg);
                                if (on) {
                                    com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                    if (mgr != null) mgr.setDevCdpEnabled(true, false);
                                    int lanPort = com.termux.webview.FusionCdpBridge.startLan(android.os.Process.myPid(), 9223);
                                    setWifiMarker("wifi_cdp_autostart", String.valueOf(lanPort));
                                    String ip = com.termux.webview.FusionWifiRemoteServer.getLocalLanIp();
                                    outputStream.write(("{\"status\":\"ok\",\"cdpLan\":true,\"ip\":\"" + ip + "\",\"port\":" + lanPort + "}\n").getBytes());
                                } else {
                                    com.termux.webview.FusionCdpBridge.stopLan();
                                    setWifiMarker("wifi_cdp_autostart", null);
                                    outputStream.write("{\"status\":\"ok\",\"cdpLan\":false}\n".getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WEBVIEW_CALL_NATIVE ")) {
                                try {
                                    org.json.JSONObject jo = new org.json.JSONObject(strTrim.substring(20).trim());
                                    com.termux.webview.FusionWebViewManager mgr = com.termux.webview.FusionWebViewManager.getInstance();
                                    com.termux.webview.FusionNativeBridge bridge = new com.termux.webview.FusionNativeBridge(mgr, mgr != null ? mgr.mActiveWebView : null);
                                    String res = bridge.reflect(
                                        jo.getString("className"),
                                        jo.getString("methodName"),
                                        jo.optString("args", "[]")
                                    );
                                    outputStream.write((res + "\n").getBytes());
                                } catch (Exception e) {
                                    outputStream.write(("{\"success\":false,\"error\":" + org.json.JSONObject.quote(e.getMessage()) + "}\n").getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("STATUS_GET")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                runOnUiJson(act, outputStream, () -> act.launcherStatusJson());
                                continue;
                            } else if (strTrim.equalsIgnoreCase("UI_DUMP")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                runOnUiJson(act, outputStream, () -> act.dumpUiHierarchyJson());
                                continue;
                            } else if (strTrim.startsWith("SCREENSHOT ") || strTrim.equalsIgnoreCase("SCREENSHOT")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act == null) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"TermuxActivity not available\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                final String outPath = strTrim.length() > 10 ? strTrim.substring(10).trim() : "/project/ss.jpg";
                                final AtomicReference<String> jsonRef = new AtomicReference<>("{\"status\":\"error\",\"message\":\"Timeout\"}");
                                final CountDownLatch latch = new CountDownLatch(1);
                                act.runOnUiThread(() -> act.captureScreenshotToFile(outPath, jo -> {
                                    jsonRef.set(jo.toString());
                                    latch.countDown();
                                }));
                                try {
                                    latch.await(3, TimeUnit.SECONDS);
                                } catch (InterruptedException ignored) {}
                                outputStream.write((jsonRef.get() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("CANVAS_SWITCH ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final String target = strTrim.substring(14).trim();
                                runOnUiJson(act, outputStream, () -> act.switchCanvasIpc(target));
                                continue;
                            } else if (strTrim.equalsIgnoreCase("DISPLAY_START")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                runOnUiJson(act, outputStream, () -> act.startDisplayIpc());
                                continue;
                            } else if (strTrim.equalsIgnoreCase("DISPLAY_STOP")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                runOnUiJson(act, outputStream, () -> act.stopDisplayIpc());
                                continue;
                            } else if (strTrim.equalsIgnoreCase("DISPLAY_STATUS")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                runOnUiJson(act, outputStream, () -> act.displayStatusJson());
                                continue;
                            } else if (strTrim.startsWith("TAB_READ ") || strTrim.equalsIgnoreCase("TAB_READ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                String rem = strTrim.length() > 8 ? strTrim.substring(8).trim() : "";
                                String target = "current";
                                int lines = 80;
                                if (!rem.isEmpty()) {
                                    String[] parts = rem.split("\\s+");
                                    target = parts[0];
                                    if (parts.length > 1) {
                                        try { lines = Integer.parseInt(parts[1]); } catch (NumberFormatException ignored) {}
                                    }
                                }
                                final String fTarget = target;
                                final int fLines = lines;
                                runOnUiJson(act, outputStream, () -> act.readWindowTranscriptJson(fTarget, fLines));
                                continue;
                            } else if (strTrim.startsWith("UI_TAP ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final String target = strTrim.substring(7).trim();
                                runOnUiJson(act, outputStream, () -> act.uiTapIpc(target));
                                continue;
                            } else if (strTrim.startsWith("UI_SWIPE ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                String[] p = strTrim.substring(9).trim().split("\\s+");
                                if (p.length < 4) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"Usage: UI_SWIPE x1 y1 x2 y2 [ms]\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                final float x1 = Float.parseFloat(p[0]);
                                final float y1 = Float.parseFloat(p[1]);
                                final float x2 = Float.parseFloat(p[2]);
                                final float y2 = Float.parseFloat(p[3]);
                                final long ms = p.length > 4 ? Long.parseLong(p[4]) : 220L;
                                runOnUiJson(act, outputStream, () -> act.uiSwipeIpc(x1, y1, x2, y2, ms));
                                continue;
                            } else if (strTrim.startsWith("UI_PINCH ")) {
                                String[] p = strTrim.substring(9).trim().split("\\s+");
                                if (p.length < 4) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"Usage: UI_PINCH cx cy startDist endDist [ms]\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                float cx = Float.parseFloat(p[0]);
                                float cy = Float.parseFloat(p[1]);
                                float sd = Float.parseFloat(p[2]);
                                float ed = Float.parseFloat(p[3]);
                                long ms = p.length > 4 ? Long.parseLong(p[4]) : 280L;
                                boolean ok = com.termux.app.launcher.LockAccessibilityService.dispatchPinch(cx, cy, sd, ed, ms);
                                outputStream.write(("{\"status\":\"" + (ok ? "ok" : "error") + "\",\"method\":\"accessibility_pinch\"}\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("SCREEN_STATE")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                JSONObject jo = new JSONObject();
                                try {
                                    android.content.Context ctx = act;
                                    android.os.PowerManager pm = ctx != null ? (android.os.PowerManager) ctx.getSystemService(android.content.Context.POWER_SERVICE) : null;
                                    android.app.KeyguardManager km = ctx != null ? (android.app.KeyguardManager) ctx.getSystemService(android.content.Context.KEYGUARD_SERVICE) : null;
                                    jo.put("status", "ok");
                                    jo.put("screen_on", pm != null && pm.isInteractive());
                                    jo.put("locked", km != null && km.isKeyguardLocked());
                                    jo.put("secure", km != null && km.isKeyguardSecure());
                                } catch (Exception e) {
                                    try { jo.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
                                }
                                outputStream.write((jo.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("SMS_LIST") || strTrim.startsWith("WAIT_SMS")) {
                                boolean isWait = strTrim.toUpperCase().startsWith("WAIT_SMS");
                                String rem = strTrim.length() > (isWait ? 8 : 8) ? strTrim.substring(8).trim() : "";
                                if (!isWait) {
                                    int lim = 10;
                                    if (!rem.isEmpty()) { try { lim = Math.max(1, Math.min(50, Integer.parseInt(rem))); } catch (Exception ignored) {} }
                                    outputStream.write((readSmsInboxJson(lim).toString() + "\n").getBytes());
                                } else {
                                    String[] p = rem.isEmpty() ? new String[0] : rem.split("\\s+", 2);
                                    int timeoutSec = p.length > 0 ? Math.max(1, Math.min(60, Integer.parseInt(p[0]))) : 20;
                                    String kw = p.length > 1 ? p[1].toLowerCase() : "";
                                    long baseTs = System.currentTimeMillis();
                                    JSONObject found = null;
                                    long deadline = baseTs + timeoutSec * 1000L;
                                    while (System.currentTimeMillis() < deadline) {
                                        JSONObject cur = readSmsInboxJson(5);
                                        org.json.JSONArray arr = cur.optJSONArray("messages");
                                        if (arr != null) {
                                            for (int k = 0; k < arr.length(); k++) {
                                                JSONObject m = arr.optJSONObject(k);
                                                if (m == null) continue;
                                                long mDate = m.optLong("date", 0);
                                                String body = m.optString("body", "");
                                                if (mDate >= baseTs - 2000L && (kw.isEmpty() || body.toLowerCase().contains(kw))) {
                                                    found = new JSONObject();
                                                    found.put("status", "ok").put("matched", m);
                                                    break;
                                                }
                                            }
                                        }
                                        if (found != null) break;
                                        try { Thread.sleep(400); } catch (InterruptedException ignored) { break; }
                                    }
                                    if (found == null) {
                                        found = new JSONObject();
                                        try { found.put("status", "timeout").put("message", "No matching SMS within " + timeoutSec + "s"); } catch (Exception ignored) {}
                                    }
                                    outputStream.write((found.toString() + "\n").getBytes());
                                }
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("APP_LAUNCH_USER ")) {
                                String[] p = strTrim.substring(16).trim().split("\\s+", 2);
                                if (p.length < 2) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"Usage: APP_LAUNCH_USER <userId> <package>\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                int uid = 0;
                                try { uid = Integer.parseInt(p[0].trim()); } catch (Exception ignored) {}
                                String pkg = p[1].trim();
                                JSONObject priv = runPrivilegedCommandJson("monkey --user " + uid + " -p " + pkg + " -c android.intent.category.LAUNCHER 1");
                                if (!"ok".equals(priv.optString("status")) && uid == 0) {
                                    TermuxActivity act = TermuxIpcServer.getActivity();
                                    runOnUiJson(act, outputStream, () -> act.appLaunchIpc(pkg));
                                } else {
                                    outputStream.write((priv.toString() + "\n").getBytes());
                                    outputStream.flush();
                                }
                                continue;
                            } else if (strTrim.startsWith("APP_LIST ") || strTrim.equalsIgnoreCase("APP_LIST")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final String filter = strTrim.length() > 8 ? strTrim.substring(8).trim() : null;
                                runOnUiJson(act, outputStream, () -> act.appListJson(filter));
                                continue;
                            } else if (strTrim.startsWith("APP_LAUNCH ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final String query = strTrim.substring(11).trim();
                                runOnUiJson(act, outputStream, () -> act.appLaunchIpc(query));
                                continue;
                            } else if (strTrim.equalsIgnoreCase("SYS_INFO")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                runOnUiJson(act, outputStream, () -> act.sysInfoJson());
                                continue;
                            } else if (strTrim.startsWith("SYS_CONTROL ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                String rem = strTrim.substring(12).trim();
                                int sp = rem.indexOf(' ');
                                final String action = sp > 0 ? rem.substring(0, sp).trim() : rem;
                                final String val = sp > 0 ? rem.substring(sp + 1).trim() : "";
                                runOnUiJson(act, outputStream, () -> act.sysControlIpc(action, val));
                                continue;
                            } else if (strTrim.startsWith("NOTIF_LIST ") || strTrim.equalsIgnoreCase("NOTIF_LIST")) {
                                String pkgFilter = strTrim.length() > 10 ? strTrim.substring(10).trim() : "";
                                java.util.Set<String> pkgs = pkgFilter.isEmpty()
                                    ? null : java.util.Collections.singleton(pkgFilter);
                                java.util.List<com.termux.launcherctl.LauncherCtlNotificationEvent> events =
                                    com.termux.launcherctl.LauncherCtlNotificationListener.captureActive(pkgs, false);
                                JSONObject res = new JSONObject();
                                if (events == null) {
                                    res.put("status", "error").put("message", "NotificationListener not connected");
                                } else {
                                    JSONArray arr = new JSONArray();
                                    for (com.termux.launcherctl.LauncherCtlNotificationEvent ev : events) {
                                        JSONObject no = new JSONObject();
                                        no.put("key", ev.key);
                                        no.put("package", ev.packageName);
                                        if (ev.appLabel != null) no.put("app", ev.appLabel);
                                        if (ev.title != null) no.put("title", ev.title);
                                        if (ev.sender != null) no.put("sender", ev.sender);
                                        if (ev.text != null) no.put("text", ev.text);
                                        no.put("time", ev.messageTime);
                                        arr.put(no);
                                    }
                                    res.put("status", "ok").put("count", arr.length()).put("notifications", arr);
                                }
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("NOTIF_DISMISS ")) {
                                String key = strTrim.substring(14).trim();
                                boolean ok = com.termux.launcherctl.LauncherCtlNotificationListener.dismissNotificationByKey(key);
                                JSONObject res = new JSONObject().put("status", ok ? "ok" : "error");
                                if (!ok) res.put("message", "Dismiss failed or listener disconnected");
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("PRIV_EXEC ")) {
                                String cmd = strTrim.substring(10).trim();
                                outputStream.write((runPrivilegedCommandJson(cmd).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("UI_CLICK_NODE ")) {
                                String query = strTrim.substring(14).trim();
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService.clickNodeByQuery(query).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("UI_TYPE ")) {
                                String payload = strTrim.substring(8);
                                int sep = payload.indexOf('|');
                                String target = sep > 0 ? payload.substring(0, sep).trim() : null;
                                String text = sep > 0 ? payload.substring(sep + 1) : payload;
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService.inputTextGlobal(text, target).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("FLASHLIGHT ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                String arg = strTrim.substring(11).trim();
                                final boolean on = "on".equalsIgnoreCase(arg) || "true".equalsIgnoreCase(arg) || "1".equals(arg);
                                runOnUiJson(act, outputStream, () -> act.flashlightIpc(on));
                                continue;
                            } else if (strTrim.startsWith("MEDIA_CTRL ") || strTrim.equalsIgnoreCase("MEDIA_CTRL")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final String action = strTrim.length() > 10 ? strTrim.substring(10).trim() : "toggle";
                                runOnUiJson(act, outputStream, () -> act.mediaControlIpc(action));
                                continue;
                            } else if (strTrim.equalsIgnoreCase("WIFI_INFO")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                runOnUiJson(act, outputStream, () -> act.wifiInfoJson());
                                continue;
                            } else if (strTrim.startsWith("MEDIA_SCAN ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final String path = strTrim.substring(11).trim();
                                runOnUiJson(act, outputStream, () -> act.mediaScanIpc(path));
                                continue;
                            } else if (strTrim.startsWith("BROADCAST ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                String rem = strTrim.substring(10).trim();
                                int sp = rem.indexOf(' ');
                                final String action = sp > 0 ? rem.substring(0, sp).trim() : rem;
                                final String pkg = sp > 0 ? rem.substring(sp + 1).trim() : null;
                                runOnUiJson(act, outputStream, () -> act.broadcastIpc(action, pkg));
                                continue;
                            } else if (strTrim.startsWith("PANE_SPLIT ") || strTrim.equalsIgnoreCase("PANE_SPLIT")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final String dir = strTrim.length() > 10 ? strTrim.substring(10).trim() : "auto";
                                runOnUiJson(act, outputStream, () -> act.paneSplitIpc(dir));
                                continue;
                            } else if (strTrim.startsWith("NET_TOGGLE ")) {
                                String[] p = strTrim.substring(11).trim().toLowerCase(java.util.Locale.ROOT).split("\\s+");
                                if (p.length < 2 || (!"wifi".equals(p[0]) && !"data".equals(p[0]) && !"bt".equals(p[0]))) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"Usage: NET_TOGGLE <wifi|data|bt> <on|off>\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                boolean on = "on".equals(p[1]) || "true".equals(p[1]) || "1".equals(p[1]);
                                String svcName = "bt".equals(p[0]) ? "bluetooth" : p[0];
                                String cmd = "svc " + svcName + " " + (on ? "enable" : "disable");
                                outputStream.write((runPrivilegedCommandJson(cmd).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("PKG_FORCE_STOP ")) {
                                String pkg = strTrim.substring(15).trim();
                                outputStream.write((runPrivilegedCommandJson("am force-stop " + pkg).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("CLIP_WAIT ") || strTrim.equalsIgnoreCase("CLIP_WAIT")) {
                                long timeoutMs = 15000L;
                                if (strTrim.length() > 9) {
                                    try { timeoutMs = Math.max(500L, Math.min(Long.parseLong(strTrim.substring(9).trim()), 60000L)); } catch (NumberFormatException ignored) {}
                                }
                                String initial = getClipboard();
                                long deadline = android.os.SystemClock.uptimeMillis() + timeoutMs;
                                String next = initial;
                                while (android.os.SystemClock.uptimeMillis() < deadline) {
                                    try { Thread.sleep(150L); } catch (InterruptedException ignored) { break; }
                                    next = getClipboard();
                                    if (!next.equals(initial) && !next.isEmpty()) break;
                                }
                                JSONObject res = new JSONObject();
                                if (!next.equals(initial) && !next.isEmpty()) {
                                    res.put("status", "ok").put("text", next);
                                } else {
                                    res.put("status", "timeout").put("text", next);
                                }
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("UI_DUMP_GLOBAL")) {
                                JSONObject res = com.termux.app.launcher.LockAccessibilityService.dumpActiveWindowJson();
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("WAIT_NOTIF ") || strTrim.equalsIgnoreCase("WAIT_NOTIF")) {
                                String rem = strTrim.length() > 10 ? strTrim.substring(10).trim() : "";
                                String pkgFilter = null;
                                long timeoutMs = 30000L;
                                if (!rem.isEmpty()) {
                                    String[] parts = rem.split("\\s+");
                                    if (parts.length == 1) {
                                        try {
                                            timeoutMs = Long.parseLong(parts[0]);
                                        } catch (NumberFormatException ignored) {
                                            pkgFilter = parts[0];
                                        }
                                    } else {
                                        pkgFilter = "*".equals(parts[0]) ? null : parts[0];
                                        try { timeoutMs = Long.parseLong(parts[1]); } catch (NumberFormatException ignored) {}
                                    }
                                }
                                com.termux.launcherctl.LauncherCtlNotificationEvent ev =
                                    com.termux.launcherctl.LauncherCtlNotificationListener.waitForNextNotification(pkgFilter, timeoutMs);
                                JSONObject res = new JSONObject();
                                if (ev == null) {
                                    res.put("status", "timeout").put("message", "No matching notification or listener disconnected");
                                } else {
                                    res.put("status", "ok")
                                        .put("key", ev.key)
                                        .put("package", ev.packageName);
                                    if (ev.appLabel != null) res.put("app", ev.appLabel);
                                    if (ev.title != null) res.put("title", ev.title);
                                    if (ev.sender != null) res.put("sender", ev.sender);
                                    if (ev.text != null) res.put("text", ev.text);
                                    res.put("time", ev.messageTime);
                                }
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("INTENT_OPEN ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                String rem = strTrim.substring(12).trim();
                                int sp = rem.indexOf(' ');
                                final String target = sp > 0 ? rem.substring(0, sp).trim() : rem;
                                final String pkg = sp > 0 ? rem.substring(sp + 1).trim() : null;
                                runOnUiJson(act, outputStream, () -> act.intentOpenIpc(target, pkg));
                                continue;
                            } else if (strTrim.startsWith("KEEP_AWAKE ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                String arg = strTrim.substring(11).trim();
                                final boolean on = "on".equalsIgnoreCase(arg) || "true".equalsIgnoreCase(arg) || "1".equals(arg);
                                runOnUiJson(act, outputStream, () -> act.keepAwakeIpc(on));
                                continue;
                            } else if (strTrim.startsWith("KEY_EVENT ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final String keyArg = strTrim.substring(10).trim();
                                runOnUiJson(act, outputStream, () -> act.keyEventIpc(keyArg));
                                continue;
                            } else if (strTrim.startsWith("UI_FIND ")) {
                                String query = strTrim.substring(8).trim();
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService.findNodesJson(query).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("UI_SCROLL ") || strTrim.equalsIgnoreCase("UI_SCROLL")) {
                                String dir = strTrim.length() > 9 ? strTrim.substring(9).trim() : "down";
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService.scrollActiveWindow(dir).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("SCREEN_WAKE")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                runOnUiJson(act, outputStream, () -> act.screenWakeIpc());
                                continue;
                            } else if (strTrim.equalsIgnoreCase("LOCATION_GET")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                runOnUiJson(act, outputStream, () -> act.locationGetJson());
                                continue;
                            } else if (strTrim.startsWith("CONTACTS_SEARCH ") || strTrim.equalsIgnoreCase("CONTACTS_SEARCH")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final String q = strTrim.length() > 15 ? strTrim.substring(15).trim() : "";
                                runOnUiJson(act, outputStream, () -> act.contactsSearchJson(q));
                                continue;
                            } else if (strTrim.startsWith("ALARM_SET ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                String rem = strTrim.substring(10).trim();
                                String[] p = rem.split("\\s+", 2);
                                String[] hm = p[0].split(":");
                                if (hm.length < 2) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"Usage: ALARM_SET HH:MM [label]\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                final int h = Integer.parseInt(hm[0]);
                                final int m = Integer.parseInt(hm[1]);
                                final String lbl = p.length > 1 ? p[1] : null;
                                runOnUiJson(act, outputStream, () -> act.alarmSetIpc(h, m, lbl));
                                continue;
                            } else if (strTrim.startsWith("VIBRATE_MS ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final long ms = Long.parseLong(strTrim.substring(11).trim());
                                runOnUiJson(act, outputStream, () -> act.vibrateMsIpc(ms));
                                continue;
                            } else if (strTrim.startsWith("PANE_FOCUS ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final String dir = strTrim.substring(11).trim();
                                runOnUiJson(act, outputStream, () -> act.paneFocusIpc(dir));
                                continue;
                            } else if (strTrim.equalsIgnoreCase("PANE_CLOSE")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                runOnUiJson(act, outputStream, () -> act.paneCloseIpc());
                                continue;
                            } else if (strTrim.startsWith("CALENDAR_LIST ") || strTrim.equalsIgnoreCase("CALENDAR_LIST")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                int days = 7;
                                if (strTrim.length() > 13) {
                                    try { days = Integer.parseInt(strTrim.substring(13).trim()); } catch (NumberFormatException ignored) {}
                                }
                                final int fDays = days;
                                runOnUiJson(act, outputStream, () -> act.calendarListJson(fDays));
                                continue;
                            } else if (strTrim.startsWith("WALLPAPER_SET ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final String path = strTrim.substring(14).trim();
                                runOnUiJson(act, outputStream, () -> act.wallpaperSetIpc(path));
                                continue;
                            } else if (strTrim.startsWith("APP_USAGE ") || strTrim.equalsIgnoreCase("APP_USAGE")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                int hours = 24;
                                if (strTrim.length() > 9) {
                                    try { hours = Integer.parseInt(strTrim.substring(9).trim()); } catch (NumberFormatException ignored) {}
                                }
                                final int fHours = hours;
                                runOnUiJson(act, outputStream, () -> act.appUsageJson(fHours));
                                continue;
                            } else if (strTrim.startsWith("PKG_INFO ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final String pkg = strTrim.substring(9).trim();
                                runOnUiJson(act, outputStream, () -> act.pkgInfoJson(pkg));
                                continue;
                            } else if (strTrim.equalsIgnoreCase("SENSOR_LIST")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                runOnUiJson(act, outputStream, () -> act.sensorListJson());
                                continue;
                            } else if (strTrim.startsWith("UI_WAIT ")) {
                                String rem = strTrim.substring(8).trim();
                                int lastSp = rem.lastIndexOf(' ');
                                String query = rem;
                                long timeoutMs = 5000L;
                                if (lastSp > 0) {
                                    try {
                                        timeoutMs = Long.parseLong(rem.substring(lastSp + 1).trim());
                                        query = rem.substring(0, lastSp).trim();
                                    } catch (NumberFormatException ignored) {}
                                }
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService
                                    .waitForNodeJson(query, timeoutMs).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("UI_SUBMIT")) {
                                boolean ok = com.termux.app.launcher.LockAccessibilityService.submitFocusedInput();
                                JSONObject res;
                                if (ok) {
                                    res = new JSONObject().put("status", "ok").put("method", "imeEnter");
                                } else {
                                    res = runPrivilegedCommandJson("input keyevent 66");
                                    if ("ok".equals(res.optString("status"))) res.put("method", "privKeyevent66");
                                }
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("IPC_BATCH ")) {
                                JSONArray cmds = new JSONArray(strTrim.substring(10).trim());
                                JSONArray results = new JSONArray();
                                for (int i = 0; i < cmds.length(); i++) {
                                    String subCmd = cmds.optString(i, "").trim();
                                    if (subCmd.isEmpty() || subCmd.toUpperCase(java.util.Locale.ROOT).startsWith("IPC_BATCH")) continue;
                                    String subResp = processCommand(subCmd).trim();
                                    if (subResp.startsWith("{") || subResp.startsWith("[")) {
                                        try {
                                            results.put(new org.json.JSONTokener(subResp).nextValue());
                                        } catch (Exception ignored) {
                                            results.put(subResp);
                                        }
                                    } else {
                                        results.put(subResp);
                                    }
                                }
                                JSONObject res = new JSONObject()
                                    .put("status", "ok")
                                    .put("count", results.length())
                                    .put("results", results);
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("SELF_HEAL_PERMS")) {
                                outputStream.write((runPrivilegedCommandJson(buildHealPermsCommand()).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("PRIV_FAST ")) {
                                if (!FusionDeviceControlHelper.isRootAvailable(TermuxIpcServer::runFastPrivCommandJson)) {
                                    outputStream.write((FusionDeviceControlHelper.rootRequiredError("PRIV_FAST").toString() + "\n").getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                String cmd = strTrim.substring(10).trim();
                                outputStream.write((runFastPrivCommandJson(cmd).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("UI_PASTE")) {
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService
                                    .pasteToFocusedInput().toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("UI_DOUBLE_TAP ")) {
                                String q = strTrim.substring(14).trim();
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService
                                    .doubleTapByQuery(q).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("UI_LAST_TOAST")) {
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService
                                    .lastToastJson().toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("UI_WAIT_GONE ")) {
                                String rem = strTrim.substring(13).trim();
                                int lastSp = rem.lastIndexOf(' ');
                                String query = rem;
                                long timeoutMs = 5000L;
                                if (lastSp > 0) {
                                    try {
                                        timeoutMs = Long.parseLong(rem.substring(lastSp + 1).trim());
                                        query = rem.substring(0, lastSp).trim();
                                    } catch (NumberFormatException ignored) {}
                                }
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService
                                    .waitForNodeGoneJson(query, timeoutMs).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("NOTIF_REPLY ")) {
                                String payload = strTrim.substring(12);
                                int sep = payload.indexOf('|');
                                if (sep <= 0) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"Usage: NOTIF_REPLY <key_or_pkg>|<text>\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                String keyOrPkg = payload.substring(0, sep).trim();
                                String replyText = payload.substring(sep + 1);
                                outputStream.write((com.termux.launcherctl.LauncherCtlNotificationListener
                                    .replyToNotification(keyOrPkg, replyText).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("NOTIF_ACTION ")) {
                                String payload = strTrim.substring(13);
                                int sep = payload.indexOf('|');
                                String keyOrPkg = sep > 0 ? payload.substring(0, sep).trim() : payload.trim();
                                String actionTitle = sep > 0 ? payload.substring(sep + 1).trim() : "";
                                outputStream.write((com.termux.launcherctl.LauncherCtlNotificationListener
                                    .triggerNotificationAction(keyOrPkg, actionTitle).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("TTS_SPEAK ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final String text = strTrim.substring(10).trim();
                                runOnUiJson(act, outputStream, () -> act.ttsSpeakIpc(text));
                                continue;
                            } else if (strTrim.startsWith("FILE_OPEN ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                final String path = strTrim.substring(10).trim();
                                runOnUiJson(act, outputStream, () -> act.fileOpenIpc(path));
                                continue;
                            } else if (strTrim.equalsIgnoreCase("UI_INTERACTIVE_DUMP")) {
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService
                                    .dumpInteractiveJson().toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("UI_FILL_FORM ")) {
                                String payload = strTrim.substring(13);
                                String[] parts = payload.split("\\|", 3);
                                String clickQ = parts.length >= 2 ? parts[0].trim() : "";
                                String text = parts.length >= 2 ? parts[1] : payload;
                                boolean submit = parts.length == 3 && ("1".equals(parts[2].trim())
                                    || "true".equalsIgnoreCase(parts[2].trim())
                                    || "submit".equalsIgnoreCase(parts[2].trim()));
                                JSONObject res = com.termux.app.launcher.LockAccessibilityService
                                    .fillFormJson(clickQ, text, submit);
                                if (submit && "ok".equals(res.optString("status")) && !res.optBoolean("submitted", false)) {
                                    JSONObject fb = runPrivilegedCommandJson("input keyevent 66");
                                    if ("ok".equals(fb.optString("status"))) res.put("submitted", true);
                                }
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("DEVICE_CAPABILITIES") || strTrim.equalsIgnoreCase("CAPS")) {
                                outputStream.write((FusionDeviceControlHelper.getDeviceCapabilities(TermuxIpcServer.getActivity(), TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("VDISPLAY_CREATE")) {
                                String rem = strTrim.length() > 15 ? strTrim.substring(15).trim() : "";
                                String mode = "headless";
                                if (rem.contains("--floating")) { mode = "floating"; rem = rem.replace("--floating", "").trim(); }
                                else if (rem.contains("--headless")) { mode = "headless"; rem = rem.replace("--headless", "").trim(); }
                                String[] p = rem.isEmpty() ? new String[0] : rem.split("\\s+");
                                String name = p.length > 0 ? p[0] : "fusion_vdisplay";
                                int w = p.length > 1 ? Integer.parseInt(p[1]) : 720;
                                int h = p.length > 2 ? Integer.parseInt(p[2]) : 1280;
                                int dpi = p.length > 3 ? Integer.parseInt(p[3]) : 320;
                                outputStream.write((FusionDeviceControlHelper.createVirtualDisplay(TermuxIpcServer.getActivity(), name, w, h, dpi, mode, TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("VDISPLAY_MODE ")) {
                                String[] p = strTrim.substring(14).trim().split("\\s+", 2);
                                int did = p.length == 2 ? Integer.parseInt(p[0]) : -1;
                                String m = p.length == 2 ? p[1] : p[0];
                                outputStream.write((FusionDeviceControlHelper.setVirtualDisplayMode(TermuxIpcServer.getActivity(), did, m, TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("VDISPLAY_LIST")) {
                                outputStream.write((FusionDeviceControlHelper.listVirtualDisplays(TermuxIpcServer.getActivity()).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("VDISPLAY_LAUNCH ")) {
                                String[] p = strTrim.substring(16).trim().split("\\s+", 2);
                                FusionDeviceControlHelper.PrivExecutor privExec = FusionDeviceControlHelper.isRootAvailable(TermuxIpcServer::runFastPrivCommandJson)
                                    ? TermuxIpcServer::runFastPrivCommandJson : null;
                                JSONObject res = p.length == 2
                                    ? FusionDeviceControlHelper.launchOnVirtualDisplay(TermuxIpcServer.getActivity(), Integer.parseInt(p[0]), p[1], privExec)
                                    : new JSONObject().put("status", "error").put("message", "Usage: VDISPLAY_LAUNCH <displayId> <pkg>");
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("VDISPLAY_DESTROY ")) {
                                int did = Integer.parseInt(strTrim.substring(17).trim());
                                outputStream.write((FusionDeviceControlHelper.destroyVirtualDisplay(TermuxIpcServer.getActivity(), did, TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("VDISPLAY_SCREENSHOT ") || strTrim.startsWith("VDISPLAY_SNAP ")) {
                                String rem = strTrim.startsWith("VDISPLAY_SCREENSHOT ")
                                    ? strTrim.substring(20).trim()
                                    : strTrim.substring(14).trim();
                                String[] p = rem.split("\\s+", 2);
                                int did = Integer.parseInt(p[0]);
                                String outP = p.length > 1 ? p[1] : "";
                                outputStream.write((FusionDeviceControlHelper.screenshotVirtualDisplay(did, outP).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("VDISPLAY_TAP ")) {
                                if (!FusionDeviceControlHelper.isRootAvailable(TermuxIpcServer::runFastPrivCommandJson)) {
                                    outputStream.write((FusionDeviceControlHelper.rootRequiredError("VDISPLAY_TAP").toString() + "\n").getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                String[] p = strTrim.substring(13).trim().split("\\s+");
                                JSONObject res = p.length == 3
                                    ? runFastPrivCommandJson("input -d " + FusionDeviceControlHelper.resolveDisplayId(Integer.parseInt(p[0])) + " tap " + Integer.parseInt(p[1]) + " " + Integer.parseInt(p[2]))
                                    : new JSONObject().put("status", "error").put("message", "Usage: VDISPLAY_TAP <displayId> <x> <y>");
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("VDISPLAY_SWIPE ")) {
                                if (!FusionDeviceControlHelper.isRootAvailable(TermuxIpcServer::runFastPrivCommandJson)) {
                                    outputStream.write((FusionDeviceControlHelper.rootRequiredError("VDISPLAY_SWIPE").toString() + "\n").getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                String[] p = strTrim.substring(15).trim().split("\\s+");
                                JSONObject res = p.length >= 5
                                    ? runFastPrivCommandJson("input -d " + FusionDeviceControlHelper.resolveDisplayId(Integer.parseInt(p[0])) + " swipe " + Integer.parseInt(p[1]) + " " + Integer.parseInt(p[2]) + " " + Integer.parseInt(p[3]) + " " + Integer.parseInt(p[4]) + " " + (p.length > 5 ? Integer.parseInt(p[5]) : 250))
                                    : new JSONObject().put("status", "error").put("message", "Usage: VDISPLAY_SWIPE <displayId> <x1> <y1> <x2> <y2> [ms]");
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("SCREEN_STEALTH")) {
                                String mode = strTrim.length() > 14 ? strTrim.substring(14).trim() : "status";
                                outputStream.write((FusionDeviceControlHelper.setStealthScreen(TermuxIpcServer.getActivity(), mode, TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("SCREEN_UNLOCK")) {
                                String pin = strTrim.length() > 13 ? strTrim.substring(13).trim() : "";
                                outputStream.write((FusionDeviceControlHelper.unlockScreen(TermuxIpcServer.getActivity(), pin, TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("SCREEN_LOCK")) {
                                outputStream.write((FusionDeviceControlHelper.lockScreen(TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("SMS_SEND ")) {
                                String payload = strTrim.substring(9);
                                int sep = payload.indexOf('|');
                                JSONObject res = sep > 0
                                    ? FusionDeviceControlHelper.sendSms(TermuxIpcServer.getActivity(), payload.substring(0, sep), payload.substring(sep + 1))
                                    : new JSONObject().put("status", "error").put("message", "Usage: SMS_SEND <number>|<message>");
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("USSD_CALL ")) {
                                outputStream.write((FusionDeviceControlHelper.sendUssd(TermuxIpcServer.getActivity(), strTrim.substring(10).trim()).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("CALL_DIAL ")) {
                                outputStream.write((FusionDeviceControlHelper.dialCall(TermuxIpcServer.getActivity(), strTrim.substring(10).trim()).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("CALL_ANSWER")) {
                                outputStream.write((FusionDeviceControlHelper.controlCall(TermuxIpcServer.getActivity(), "answer", TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("CALL_END")) {
                                outputStream.write((FusionDeviceControlHelper.controlCall(TermuxIpcServer.getActivity(), "end", TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("AUDIO_GET")) {
                                outputStream.write((FusionDeviceControlHelper.getAudioState(TermuxIpcServer.getActivity()).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("AUDIO_SET ")) {
                                String[] p = strTrim.substring(10).trim().split("\\s+", 2);
                                JSONObject res = p.length == 2
                                    ? FusionDeviceControlHelper.setAudio(TermuxIpcServer.getActivity(), p[0], p[1])
                                    : new JSONObject().put("status", "error").put("message", "Usage: AUDIO_SET <music|ring|alarm|notif|call> <level|mute|unmute>");
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("DND_SET ")) {
                                String v = strTrim.substring(8).trim();
                                boolean en = "on".equalsIgnoreCase(v) || "1".equals(v) || "true".equalsIgnoreCase(v);
                                outputStream.write((FusionDeviceControlHelper.setDnd(TermuxIpcServer.getActivity(), en, TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("CAM_SNAP ")) {
                                String[] p = strTrim.substring(9).trim().split("\\s+", 2);
                                JSONObject res = p.length == 2
                                    ? FusionDeviceControlHelper.captureCameraSnap(TermuxIpcServer.getActivity(), p[0], p[1])
                                    : new JSONObject().put("status", "error").put("message", "Usage: CAM_SNAP <back|front> <out_path>");
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("SCREEN_REC_START ")) {
                                String[] p = strTrim.substring(17).trim().split("\\s+", 2);
                                int sec = p.length > 1 ? Integer.parseInt(p[1]) : 60;
                                outputStream.write((FusionDeviceControlHelper.startScreenRecord(p[0], sec, TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("SCREEN_REC_STOP")) {
                                outputStream.write((FusionDeviceControlHelper.stopScreenRecord(TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("THERMAL_INFO")) {
                                outputStream.write((FusionDeviceControlHelper.getThermalAndHealth(TermuxIpcServer.getActivity()).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("PERMS_GRANT_ALL ")) {
                                outputStream.write((FusionDeviceControlHelper.grantAllRuntimePerms(TermuxIpcServer.getActivity(), strTrim.substring(16).trim(), TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("APP_FREEZE ")) {
                                String[] p = strTrim.substring(11).trim().split("\\s+", 2);
                                boolean freeze = p.length < 2 || "on".equalsIgnoreCase(p[1]) || "1".equals(p[1]) || "true".equalsIgnoreCase(p[1]);
                                outputStream.write((FusionDeviceControlHelper.freezeUserApp(TermuxIpcServer.getActivity(), p[0], freeze, TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("NET_DATA ")) {
                                String v = strTrim.substring(9).trim();
                                boolean en = "on".equalsIgnoreCase(v) || "1".equals(v) || "true".equalsIgnoreCase(v);
                                outputStream.write((FusionDeviceControlHelper.setMobileData(en, TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("UID_FW ")) {
                                String[] p = strTrim.substring(7).trim().split("\\s+", 2);
                                outputStream.write((FusionDeviceControlHelper.uidFirewall(TermuxIpcServer.getActivity(), p[0], p.length > 1 ? p[1] : "", TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("UID_PROXY")) {
                                String rem = strTrim.length() > 9 ? strTrim.substring(9).trim() : "status";
                                String[] p = rem.isEmpty() ? new String[]{"status"} : rem.split("\\s+", 3);
                                String act = p[0];
                                String pkg = p.length > 1 ? p[1] : "";
                                String url = p.length > 2 ? p[2] : "";
                                outputStream.write((FusionDeviceControlHelper.uidProxy(TermuxIpcServer.getActivity(), act, pkg, url, TermuxIpcServer::runFastPrivCommandJson).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("RAW_TAP ")) {
                                if (!FusionDeviceControlHelper.isRootAvailable(TermuxIpcServer::runFastPrivCommandJson)) {
                                    outputStream.write((FusionDeviceControlHelper.rootRequiredError("RAW_TAP").toString() + "\n").getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                String[] p = strTrim.substring(8).trim().split("\\s+");
                                JSONObject res = p.length == 2
                                    ? runFastPrivCommandJson("BIN=/data/local/tmp/termux-input-fast; [ -x \"$BIN\" ] || BIN=/data/local/nhsystem/kalifs/usr/local/bin/termux-input-fast; \"$BIN\" tap " + Integer.parseInt(p[0]) + " " + Integer.parseInt(p[1]))
                                    : new JSONObject().put("status", "error").put("message", "Usage: RAW_TAP <x> <y>");
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("RAW_SWIPE ")) {
                                if (!FusionDeviceControlHelper.isRootAvailable(TermuxIpcServer::runFastPrivCommandJson)) {
                                    outputStream.write((FusionDeviceControlHelper.rootRequiredError("RAW_SWIPE").toString() + "\n").getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                String[] p = strTrim.substring(10).trim().split("\\s+");
                                JSONObject res = p.length >= 4
                                    ? runFastPrivCommandJson("BIN=/data/local/tmp/termux-input-fast; [ -x \"$BIN\" ] || BIN=/data/local/nhsystem/kalifs/usr/local/bin/termux-input-fast; \"$BIN\" swipe " + Integer.parseInt(p[0]) + " " + Integer.parseInt(p[1]) + " " + Integer.parseInt(p[2]) + " " + Integer.parseInt(p[3]) + " " + (p.length > 4 ? Integer.parseInt(p[4]) : 250))
                                    : new JSONObject().put("status", "error").put("message", "Usage: RAW_SWIPE <x1> <y1> <x2> <y2> [ms]");
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("RAW_KEY ")) {
                                if (!FusionDeviceControlHelper.isRootAvailable(TermuxIpcServer::runFastPrivCommandJson)) {
                                    outputStream.write((FusionDeviceControlHelper.rootRequiredError("RAW_KEY").toString() + "\n").getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                int kc = Integer.parseInt(strTrim.substring(8).trim());
                                outputStream.write((runFastPrivCommandJson("BIN=/data/local/tmp/termux-input-fast; [ -x \"$BIN\" ] || BIN=/data/local/nhsystem/kalifs/usr/local/bin/termux-input-fast; \"$BIN\" key " + kc).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("APP_LAUNCH_WAIT ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act == null) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"TermuxActivity not available\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                String rem = strTrim.substring(16).trim();
                                int lastSp = rem.lastIndexOf(' ');
                                String query = rem;
                                long timeoutMs = 5000L;
                                if (lastSp > 0) {
                                    try {
                                        timeoutMs = Long.parseLong(rem.substring(lastSp + 1).trim());
                                        query = rem.substring(0, lastSp).trim();
                                    } catch (NumberFormatException ignored) {}
                                }
                                final String fQuery = query;
                                final AtomicReference<JSONObject> ref = new AtomicReference<>();
                                final CountDownLatch latch = new CountDownLatch(1);
                                act.runOnUiThread(() -> {
                                    try { ref.set(act.appLaunchIpc(fQuery)); } finally { latch.countDown(); }
                                });
                                try { latch.await(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                                JSONObject res = ref.get();
                                if (res == null) res = new JSONObject().put("status", "error").put("message", "Launch timeout");
                                if ("ok".equals(res.optString("status"))) {
                                    long t0 = android.os.SystemClock.uptimeMillis();
                                    boolean ready = com.termux.app.launcher.LockAccessibilityService
                                        .waitForPackage(res.optString("package", ""), timeoutMs);
                                    res.put("windowReady", ready);
                                    res.put("waitMs", android.os.SystemClock.uptimeMillis() - t0);
                                }
                                outputStream.write((res.toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("TAB_WAIT_TEXT ")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act == null) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"TermuxActivity not available\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                String[] parts = strTrim.substring(14).split("\\|", 3);
                                String target = parts.length >= 2 ? parts[0].trim() : "current";
                                String needle = parts.length >= 2 ? parts[1] : strTrim.substring(14);
                                long timeoutMs = 10000L;
                                if (parts.length == 3) {
                                    try { timeoutMs = Long.parseLong(parts[2].trim()); } catch (NumberFormatException ignored) {}
                                }
                                outputStream.write((act.tabWaitTextJson(target, needle, timeoutMs).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("APP_CURRENT")) {
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService
                                    .currentPackageJson().toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("UI_TEXTS")) {
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService
                                    .extractVisibleTextsJson().toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("UI_CLICK_WAIT ")) {
                                String[] parts = strTrim.substring(14).split("\\|", 3);
                                String clickQ = parts[0].trim();
                                String waitQ = parts.length >= 2 ? parts[1].trim() : "";
                                long timeoutMs = 5000L;
                                if (parts.length == 3) {
                                    try { timeoutMs = Long.parseLong(parts[2].trim()); } catch (NumberFormatException ignored) {}
                                }
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService
                                    .clickAndWaitJson(clickQ, waitQ, timeoutMs).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("SCREENSHOT_FAST ") || strTrim.equalsIgnoreCase("SCREENSHOT_FAST")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act == null) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"TermuxActivity not available\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                String rem = strTrim.length() > 15 ? strTrim.substring(15).trim() : "";
                                String outPath = "/sdcard/ss_fast.jpg";
                                float scale = 0.5f;
                                if (!rem.isEmpty()) {
                                    String[] parts = rem.split("\\s+");
                                    outPath = parts[0];
                                    if (parts.length > 1) {
                                        try { scale = Float.parseFloat(parts[1]); } catch (NumberFormatException ignored) {}
                                    }
                                }
                                final String fPath = outPath;
                                final float fScale = scale;
                                final AtomicReference<String> jsonRef = new AtomicReference<>("{\"status\":\"error\",\"message\":\"Timeout\"}");
                                final CountDownLatch latch = new CountDownLatch(1);
                                act.runOnUiThread(() -> act.captureScreenshotToFile(fPath, fScale, 75, jo -> {
                                    jsonRef.set(jo.toString());
                                    latch.countDown();
                                }));
                                try { latch.await(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                                outputStream.write((jsonRef.get() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("SCREENSHOT_B64 ") || strTrim.equalsIgnoreCase("SCREENSHOT_B64")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                if (act == null) {
                                    outputStream.write("{\"status\":\"error\",\"message\":\"TermuxActivity not available\"}\n".getBytes());
                                    outputStream.flush();
                                    continue;
                                }
                                float scale = 0.5f;
                                if (strTrim.length() > 14) {
                                    try { scale = Float.parseFloat(strTrim.substring(14).trim()); } catch (NumberFormatException ignored) {}
                                }
                                final float fScale = scale;
                                final AtomicReference<String> jsonRef = new AtomicReference<>("{\"status\":\"error\",\"message\":\"Timeout\"}");
                                final CountDownLatch latch = new CountDownLatch(1);
                                act.runOnUiThread(() -> act.captureScreenshotBase64(fScale, 75, jo -> {
                                    jsonRef.set(jo.toString());
                                    latch.countDown();
                                }));
                                try { latch.await(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                                outputStream.write((jsonRef.get() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("UI_SCROLL_FIND ")) {
                                String[] parts = strTrim.substring(15).split("\\|", 3);
                                String q = parts[0].trim();
                                int maxSwipes = 6;
                                if (parts.length >= 2) {
                                    try { maxSwipes = Integer.parseInt(parts[1].trim()); } catch (NumberFormatException ignored) {}
                                }
                                String dir = parts.length == 3 ? parts[2].trim() : "down";
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService
                                    .scrollAndFindJson(q, maxSwipes, dir).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.startsWith("UI_LONG_CLICK ")) {
                                String query = strTrim.substring(14).trim();
                                outputStream.write((com.termux.app.launcher.LockAccessibilityService
                                    .longClickByQuery(query).toString() + "\n").getBytes());
                                outputStream.flush();
                                continue;
                            } else if (strTrim.equalsIgnoreCase("APP_HOME_TERMUX")) {
                                TermuxActivity act = TermuxIpcServer.getActivity();
                                runOnUiJson(act, outputStream, () -> act.appHomeTermuxIpc());
                                continue;
                            } else if ((strTrim.equalsIgnoreCase("KEYBOARD_SHOW") || strTrim.equalsIgnoreCase("SHOW")) && (activity = TermuxIpcServer.getActivity()) != null) {
                                activity.runOnUiThread(new KeyboardRunnable(activity, 3));
                            } else {
                                FusionWebViewDispatcher.dispatch(strTrim);
                            }
                            outputStream.write("OK\n".getBytes());
                            outputStream.flush();
                        }
            } while (false);
            return new String(baos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "ERROR: " + t.getMessage() + "\n";
        } finally {
            com.termux.app.launcher.LockAccessibilityService.clearThreadDisplayId();
        }
    }

    private static final Object PRIV_SHELL_LOCK = new Object();
    private static Process sFastPrivProc;
    private static java.io.BufferedWriter sFastPrivWriter;
    private static BufferedReader sFastPrivReader;
    private static volatile boolean sAutoHealAttempted;

    private static String buildHealPermsCommand() {
        return "pm grant com.termux android.permission.READ_CONTACTS 2>/dev/null; "
            + "pm grant com.termux android.permission.READ_CALENDAR 2>/dev/null; "
            + "pm grant com.termux android.permission.SEND_SMS 2>/dev/null; "
            + "pm grant com.termux android.permission.CALL_PHONE 2>/dev/null; "
            + "pm grant com.termux android.permission.ANSWER_PHONE_CALLS 2>/dev/null; "
            + "pm grant com.termux android.permission.READ_PHONE_STATE 2>/dev/null; "
            + "pm grant com.termux android.permission.CAMERA 2>/dev/null; "
            + "pm grant com.termux android.permission.RECORD_AUDIO 2>/dev/null; "
            + "appops set com.termux GET_USAGE_STATS allow && "
            + "CUR=$(settings get secure enabled_accessibility_services); "
            + "SVC='com.termux/com.termux.app.launcher.LockAccessibilityService'; "
            + "if [ \"$CUR\" = 'null' ] || [ -z \"$CUR\" ]; then settings put secure enabled_accessibility_services \"$SVC\"; "
            + "elif echo \"$CUR\" | grep -qv \"$SVC\"; then settings put secure enabled_accessibility_services \"$CUR:$SVC\"; fi; "
            + "settings put secure accessibility_enabled 1 && echo HEALED";
    }

    public static void scheduleAutoHealPerms() {
        if (sAutoHealAttempted) return;
        sAutoHealAttempted = true;
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(2500L);
                if (!com.termux.app.launcher.LockAccessibilityService.isServiceConnected()
                    && com.termux.privileged.PrivilegedBackendManager.getInstance().isPrivilegedAvailable()) {
                    runPrivilegedCommandJson(buildHealPermsCommand());
                }
            } catch (Throwable ignored) {}
        }, "ipc-auto-heal");
        t.setDaemon(true);
        t.start();
    }

    private static JSONObject runFastPrivCommandJson(String cmd) {
        JSONObject res = new JSONObject();
        synchronized (PRIV_SHELL_LOCK) {
            try {
                if (sFastPrivProc == null || !sFastPrivProc.isAlive()) {
                    ProcessBuilder pb = new ProcessBuilder("su");
                    pb.redirectErrorStream(true);
                    sFastPrivProc = pb.start();
                    sFastPrivWriter = new java.io.BufferedWriter(new java.io.OutputStreamWriter(
                        sFastPrivProc.getOutputStream(), java.nio.charset.StandardCharsets.UTF_8));
                    sFastPrivReader = new BufferedReader(new InputStreamReader(
                        sFastPrivProc.getInputStream(), java.nio.charset.StandardCharsets.UTF_8));
                }
                String marker = "__FUSION_END_" + System.nanoTime() + "__";
                sFastPrivWriter.write(cmd + "\necho " + marker + "\n");
                sFastPrivWriter.flush();
                StringBuilder out = new StringBuilder();
                String line;
                while ((line = sFastPrivReader.readLine()) != null) {
                    if (marker.equals(line.trim())) break;
                    if (out.length() > 0) out.append('\n');
                    out.append(line);
                }
                return res.put("status", "ok").put("backend", "PERSISTENT_SU").put("output", out.toString());
            } catch (Throwable t) {
                try { if (sFastPrivProc != null) sFastPrivProc.destroy(); } catch (Throwable ignored) {}
                sFastPrivProc = null;
                sFastPrivWriter = null;
                sFastPrivReader = null;
                return runPrivilegedCommandJson(cmd);
            }
        }
    }

    private static JSONObject readSmsInboxJson(int limit) {
        JSONObject res = new JSONObject();
        org.json.JSONArray arr = new org.json.JSONArray();
        try {
            TermuxActivity act = getActivity();
            android.content.Context ctx = act;
            if (ctx != null) {
                try (android.database.Cursor c = ctx.getContentResolver().query(
                        android.net.Uri.parse("content://sms/inbox"),
                        new String[]{"address", "date", "body"},
                        null, null, "date DESC LIMIT " + limit)) {
                    if (c != null) {
                        while (c.moveToNext()) {
                            JSONObject item = new JSONObject();
                            item.put("address", c.getString(0) != null ? c.getString(0) : "");
                            item.put("date", c.getLong(1));
                            item.put("body", c.getString(2) != null ? c.getString(2) : "");
                            arr.put(item);
                        }
                        return res.put("status", "ok").put("source", "content_resolver").put("count", arr.length()).put("messages", arr);
                    }
                } catch (SecurityException ignored) {}
            }
            JSONObject priv = runPrivilegedCommandJson("content query --uri content://sms/inbox --projection address:date:body --sort 'date DESC' | head -n " + limit);
            if ("ok".equals(priv.optString("status"))) {
                String raw = priv.optString("output", "");
                for (String line : raw.split("\n")) {
                    if (!line.contains("address=") && !line.contains("body=")) continue;
                    JSONObject item = new JSONObject();
                    String addr = "", body = "";
                    long dt = 0;
                    int ai = line.indexOf("address=");
                    int di = line.indexOf(", date=");
                    int bi = line.indexOf(", body=");
                    if (ai >= 0 && di > ai) addr = line.substring(ai + 8, di).trim();
                    if (di >= 0 && bi > di) { try { dt = Long.parseLong(line.substring(di + 7, bi).trim()); } catch (Exception ignored) {} }
                    if (bi >= 0) body = line.substring(bi + 7).trim();
                    item.put("address", addr);
                    item.put("date", dt);
                    item.put("body", body);
                    arr.put(item);
                }
                return res.put("status", "ok").put("source", priv.optString("backend", "privileged")).put("count", arr.length()).put("messages", arr);
            }
            return res.put("status", "error").put("message", "READ_SMS permission or Root/Shizuku required");
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    private static JSONObject runPrivilegedCommandJson(String cmd) {
        JSONObject res = new JSONObject();
        try {
            com.termux.privileged.PrivilegedBackendManager pbm =
                com.termux.privileged.PrivilegedBackendManager.getInstance();
            com.termux.privileged.PrivilegedBackend backend = pbm.getBackend();
            if (backend == null || !pbm.isPrivilegedAvailable()) {
                return res.put("status", "error").put("message", "Privileged backend not available");
            }
            String out = backend.executeCommand(cmd).get(10, TimeUnit.SECONDS);
            return res.put("status", "ok")
                .put("backend", pbm.getBackendType().name())
                .put("output", out != null ? out : "");
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    private static void runOnUiJson(TermuxActivity act, OutputStream out,
                                      java.util.function.Supplier<JSONObject> action) throws java.io.IOException {
        if (act == null) {
            out.write("{\"status\":\"error\",\"message\":\"TermuxActivity not available\"}\n".getBytes());
            out.flush();
            return;
        }
        final AtomicReference<String> jsonRef = new AtomicReference<>("{\"status\":\"error\",\"message\":\"Timeout\"}");
        final CountDownLatch latch = new CountDownLatch(1);
        act.runOnUiThread(() -> {
            try {
                JSONObject jo = action.get();
                jsonRef.set(jo != null ? jo.toString() : "{\"status\":\"error\",\"message\":\"Null result\"}");
            } catch (Exception e) {
                try {
                    jsonRef.set(new JSONObject().put("status", "error").put("message", String.valueOf(e.getMessage())).toString());
                } catch (Exception ignored) {}
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {}
        out.write((jsonRef.get() + "\n").getBytes());
        out.flush();
    }

    public static TermuxActivity getActivity() {
        return sActivity;
    }

    public static String getClipboard() {
        ClipboardManager clipboardManager;
        ClipData primaryClip;
        ClipData.Item itemAt;
        CharSequence text;
        try {
            TermuxActivity termuxActivity = sActivity;
            return (termuxActivity == null || (clipboardManager = (ClipboardManager) termuxActivity.getSystemService("clipboard")) == null || (primaryClip = clipboardManager.getPrimaryClip()) == null || primaryClip.getItemCount() <= 0 || (itemAt = primaryClip.getItemAt(0)) == null || (text = itemAt.getText()) == null) ? "" : text.toString();
        } catch (Throwable unused) {
            return "";
        }
    }

    public static void injectCommand(TermuxActivity termuxActivity, String str, boolean z) {
        if (termuxActivity == null || str == null) {
            return;
        }
        try {
            if (isCommandDestructive(str)) {
                TerminalSession currentSession = termuxActivity.getCurrentSession();
                if (currentSession != null) {
                    currentSession.write("\r\n[SECURITY GUARD] DILARANG: Command terdeteksi destruktif & diblokir!\r\n");
                    return;
                }
                return;
            }
            TerminalSession currentSession2 = termuxActivity.getCurrentSession();
            if (currentSession2 != null) {
                currentSession2.write(str);
                if (z) {
                    currentSession2.write("\n");
                }
            }
        } catch (Throwable th) {
        }
    }

    public static boolean isCommandDestructive(String str) {
        if (str == null) {
            return false;
        }
        String strTrim = str.toLowerCase().trim();
        return ((strTrim.contains("rm ") || strTrim.contains("rm\t")) && ((strTrim.contains("-r") || strTrim.contains("-f")) && (strTrim.contains(" /") || strTrim.contains(" ~") || strTrim.contains(" *") || strTrim.contains(" $prefix")))) || strTrim.contains("mkfs") || strTrim.contains("dd if=") || strTrim.contains(":(){ :|:& };:");
    }

    public static boolean isServerRunning() {
        return isRunning;
    }

    public static void setClipboard(String str) {
        ClipboardManager clipboardManager;
        try {
            TermuxActivity termuxActivity = sActivity;
            if (termuxActivity == null || str == null || (clipboardManager = (ClipboardManager) termuxActivity.getSystemService("clipboard")) == null) {
                return;
            }
            clipboardManager.setPrimaryClip(ClipData.newPlainText("termux", str));
        } catch (Throwable unused) {
        }
    }

    public static void showToast(String str) {
        try {
            TermuxActivity r0 = sActivity;
            if (r0 != null && str != null) {
                r0.runOnUiThread(new ToastRunnable(r0, str));
            }
        } catch (Throwable unused) {
        }
    }

    private static void setWifiMarker(String name, String value) {
        String[] dirs = new String[] { "/data/data/com.termux/files/home/.fusion", "/root/.fusion" };
        for (String d : dirs) {
            try {
                java.io.File f = new java.io.File(d, name);
                if (value == null) {
                    if (f.exists()) f.delete();
                } else {
                    if (f.getParentFile() != null && !f.getParentFile().exists()) f.getParentFile().mkdirs();
                    if (f.getParentFile() != null && f.getParentFile().exists()) {
                        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(f)) {
                            fos.write(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
    }

    private static String readWifiMarker(String name) {
        String[] dirs = new String[] { "/data/data/com.termux/files/home/.fusion", "/root/.fusion" };
        for (String d : dirs) {
            try {
                java.io.File f = new java.io.File(d, name);
                if (f.exists() && f.length() > 0 && f.length() < 64) {
                    byte[] b = new byte[(int) f.length()];
                    try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
                        int n = fis.read(b);
                        if (n > 0) return new String(b, 0, n, java.nio.charset.StandardCharsets.UTF_8).trim();
                    }
                }
            } catch (Throwable ignored) {}
        }
        return null;
    }

    public static synchronized void startServer(TermuxActivity termuxActivity) {
        try {
            synchronized (TermuxIpcServer.class) {
                sActivity = termuxActivity;
                if (isRunning) {
                    return;
                }
                isRunning = true;
                new Thread() { // from class: com.termux.app.TermuxIpcServer.1
                    @Override // java.lang.Thread, java.lang.Runnable
                    public void run() {
                        try {
                            LocalServerSocket localServerSocket = new LocalServerSocket("termux_ipc");
                            while (TermuxIpcServer.isServerRunning()) {
                                LocalSocket localSocketAccept = localServerSocket.accept();
                                if (localSocketAccept != null) {
                                    new Worker(localSocketAccept).start();
                                }
                            }
                            localServerSocket.close();
                        } catch (Throwable unused) {
                        }
                    }
                }.start();
                new Thread(() -> {
                    try {
                        Thread.sleep(900);
                        String wifiPort = readWifiMarker("wifi_autostart");
                        if (wifiPort != null) {
                            int p = com.termux.webview.FusionWifiRemoteServer.DEFAULT_PORT;
                            try { p = Integer.parseInt(wifiPort); } catch (Exception ignored) {}
                            com.termux.webview.FusionWifiRemoteServer.start(p);
                        }
                        String cdpPort = readWifiMarker("wifi_cdp_autostart");
                        if (cdpPort != null) {
                            int cp = 9223;
                            try { cp = Integer.parseInt(cdpPort); } catch (Exception ignored) {}
                            if (sActivity != null) {
                                sActivity.runOnUiThread(() -> android.webkit.WebView.setWebContentsDebuggingEnabled(true));
                            }
                            com.termux.webview.FusionCdpBridge.startLan(android.os.Process.myPid(), cp);
                        }
                    } catch (Throwable ignored) {}
                }, "FusionWifiAutoStart").start();
            }
        } catch (Throwable th) {
        }
    }

    public static void vibrate(int i) {
        Vibrator vibrator;
        try {
            TermuxActivity termuxActivity = sActivity;
            if (termuxActivity == null || (vibrator = (Vibrator) termuxActivity.getSystemService("vibrator")) == null) {
                return;
            }
            vibrator.vibrate(i);
        } catch (Throwable unused) {
        }
    }
}
