package com.termux.app.launcher;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.util.SparseArray;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

public class LockAccessibilityService extends AccessibilityService {

    private static LockAccessibilityService sInstance;
    private static volatile int sPreferredDisplayId = -1;
    private static final ThreadLocal<Integer> sThreadDisplayId = new ThreadLocal<>();
    private static final Object WINDOW_LOCK = new Object();
    private static volatile String sLastPackage = "";
    private static volatile long sLastWindowChangeMs = 0L;
    private static volatile String sLastToastText = "";
    private static volatile String sLastToastPkg = "";
    private static volatile long sLastToastTimeMs = 0L;

    @Override
    protected void onServiceConnected() {
        sInstance = this;
        try {
            android.accessibilityservice.AccessibilityServiceInfo info = getServiceInfo();
            if (info != null) {
                info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
                setServiceInfo(info);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onDestroy() {
        if (sInstance == this) {
            sInstance = null;
        }
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            CharSequence pkg = event.getPackageName();
            if (pkg != null && pkg.length() > 0) {
                synchronized (WINDOW_LOCK) {
                    sLastPackage = pkg.toString();
                    sLastWindowChangeMs = android.os.SystemClock.uptimeMillis();
                    WINDOW_LOCK.notifyAll();
                }
            }
        } else if (type == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            java.util.List<CharSequence> texts = event.getText();
            if (texts != null && !texts.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (CharSequence cs : texts) {
                    if (cs != null && cs.length() > 0) {
                        if (sb.length() > 0) sb.append(' ');
                        sb.append(cs);
                    }
                }
                if (sb.length() > 0) {
                    sLastToastText = sb.toString();
                    sLastToastPkg = event.getPackageName() != null ? event.getPackageName().toString() : "";
                    sLastToastTimeMs = System.currentTimeMillis();
                }
            }
        }
    }

    @Override
    public void onInterrupt() {
    }

    public static boolean isServiceConnected() {
        return sInstance != null;
    }

    public static void setPreferredDisplayId(int displayId) {
        sPreferredDisplayId = displayId;
    }

    public static void setThreadDisplayId(int displayId) {
        sThreadDisplayId.set(displayId);
    }

    public static void clearThreadDisplayId() {
        sThreadDisplayId.remove();
    }

    private static AccessibilityNodeInfo getTargetRoot(LockAccessibilityService service) {
        if (service == null) return null;
        Integer tid = sThreadDisplayId.get();
        int targetDisplay = (tid != null && tid > 0) ? tid : sPreferredDisplayId;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && targetDisplay > 0) {
            try {
                SparseArray<List<AccessibilityWindowInfo>> all = service.getWindowsOnAllDisplays();
                if (all != null) {
                    List<AccessibilityWindowInfo> wins = all.get(targetDisplay);
                    if (wins != null) {
                        AccessibilityNodeInfo fallback = null;
                        for (int i = wins.size() - 1; i >= 0; i--) {
                            AccessibilityWindowInfo w = wins.get(i);
                            if (w == null) continue;
                            AccessibilityNodeInfo r = w.getRoot();
                            if (r == null) continue;
                            if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) return r;
                            if (fallback == null) fallback = r;
                        }
                        if (fallback != null) return fallback;
                    }
                }
            } catch (Throwable ignored) {}
            if (tid != null && tid > 0) return null;
        }
        return service.getRootInActiveWindow();
    }

    public static boolean lockScreen() {
        LockAccessibilityService service = sInstance;
        return service != null
            && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            && service.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }

    public static boolean performAction(int globalAction) {
        LockAccessibilityService service = sInstance;
        return service != null && service.performGlobalAction(globalAction);
    }

    public static boolean dispatchTap(float x, float y) {
        return dispatchSwipe(x, y, x, y, 50L);
    }

    public static boolean dispatchSwipe(float x1, float y1, float x2, float y2, long durationMs) {
        LockAccessibilityService service = sInstance;
        if (service == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        Path path = new Path();
        path.moveTo(x1, y1);
        if (x1 != x2 || y1 != y2) {
            path.lineTo(x2, y2);
        }
        GestureDescription.StrokeDescription stroke =
            new GestureDescription.StrokeDescription(path, 0L, Math.max(20L, durationMs));
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
        return service.dispatchGesture(gesture, null, null);
    }

    public static boolean dispatchPinch(float cx, float cy, float startDist, float endDist, long durationMs) {
        LockAccessibilityService service = sInstance;
        if (service == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        float sh = Math.max(10f, startDist * 0.5f);
        float eh = Math.max(10f, endDist * 0.5f);
        long dur = Math.max(80L, durationMs);
        Path p1 = new Path();
        p1.moveTo(cx - sh, cy);
        p1.lineTo(cx - eh, cy);
        Path p2 = new Path();
        p2.moveTo(cx + sh, cy);
        p2.lineTo(cx + eh, cy);
        GestureDescription gesture = new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(p1, 0L, dur))
            .addStroke(new GestureDescription.StrokeDescription(p2, 0L, dur))
            .build();
        return service.dispatchGesture(gesture, null, null);
    }

    public static JSONObject dumpActiveWindowJson() {
        JSONObject res = new JSONObject();
        try {
            LockAccessibilityService service = sInstance;
            if (service == null) {
                return res.put("status", "error").put("message", "AccessibilityService not connected");
            }
            AccessibilityNodeInfo root = getTargetRoot(service);
            if (root == null) {
                return res.put("status", "error").put("message", "No active window root");
            }
            int[] counter = new int[]{0};
            CharSequence pkg = root.getPackageName();
            res.put("status", "ok");
            res.put("package", pkg != null ? pkg.toString() : "");
            res.put("root", dumpNode(root, 0, counter));
            res.put("nodeCount", counter[0]);
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
        }
        return res;
    }

    private static JSONObject dumpNode(AccessibilityNodeInfo node, int depth, int[] counter) throws Exception {
        counter[0]++;
        JSONObject obj = new JSONObject();
        CharSequence cls = node.getClassName();
        if (cls != null) obj.put("class", cls.toString());
        String id = node.getViewIdResourceName();
        if (id != null && !id.isEmpty()) obj.put("id", id);
        CharSequence txt = node.getText();
        if (txt != null && txt.length() > 0) {
            String s = txt.toString();
            obj.put("text", s.length() > 120 ? s.substring(0, 120) : s);
        }
        CharSequence desc = node.getContentDescription();
        if (desc != null && desc.length() > 0) obj.put("desc", desc.toString());
        if (node.isClickable()) obj.put("clickable", true);
        if (node.isEditable()) obj.put("editable", true);
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        obj.put("bounds", new JSONArray().put(r.left).put(r.top).put(r.right).put(r.bottom));
        if (depth < 12 && counter[0] < 300) {
            JSONArray children = new JSONArray();
            int n = node.getChildCount();
            for (int i = 0; i < n && counter[0] < 300; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null && child.isVisibleToUser()) {
                    children.put(dumpNode(child, depth + 1, counter));
                }
            }
            if (children.length() > 0) obj.put("children", children);
        }
        return obj;
    }

    public static JSONObject clickNodeByQuery(String rawQuery) {
        JSONObject res = new JSONObject();
        try {
            LockAccessibilityService service = sInstance;
            if (service == null) {
                return res.put("status", "error").put("message", "AccessibilityService not connected");
            }
            AccessibilityNodeInfo root = getTargetRoot(service);
            if (root == null) {
                return res.put("status", "error").put("message", "No active window root");
            }
            String q = rawQuery == null ? "" : rawQuery.trim();
            boolean byId = q.startsWith("id:");
            String needle = byId ? q.substring(3).trim() : (q.startsWith("text:") ? q.substring(5).trim() : q);
            AccessibilityNodeInfo match = findNode(root, needle, byId);
            if (match == null) {
                return res.put("status", "error").put("message", "Node not found: " + rawQuery);
            }
            AccessibilityNodeInfo target = match;
            while (target != null && !target.isClickable()) {
                target = target.getParent();
            }
            if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return res.put("status", "ok").put("method", "actionClick").put("query", rawQuery);
            }
            Rect r = new Rect();
            match.getBoundsInScreen(r);
            boolean tapped = dispatchTap(r.centerX(), r.centerY());
            return res.put("status", tapped ? "ok" : "error")
                .put("method", "gestureTap").put("x", r.centerX()).put("y", r.centerY());
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    public static JSONObject inputTextGlobal(String text, String rawTarget) {
        JSONObject res = new JSONObject();
        try {
            LockAccessibilityService service = sInstance;
            if (service == null) {
                return res.put("status", "error").put("message", "AccessibilityService not connected");
            }
            AccessibilityNodeInfo root = getTargetRoot(service);
            if (root == null) {
                return res.put("status", "error").put("message", "No active window root");
            }
            AccessibilityNodeInfo target = null;
            if (rawTarget != null && !rawTarget.trim().isEmpty()) {
                String q = rawTarget.trim();
                boolean byId = q.startsWith("id:");
                String needle = byId ? q.substring(3).trim() : (q.startsWith("text:") ? q.substring(5).trim() : q);
                target = findNode(root, needle, byId);
            }
            if (target == null) {
                target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            }
            if (target == null || !target.isEditable()) {
                target = findFirstEditable(root);
            }
            if (target == null) {
                return res.put("status", "error").put("message", "No editable input field found");
            }
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            boolean ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            return res.put("status", ok ? "ok" : "error").put("length", text.length());
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    private static AccessibilityNodeInfo findNode(AccessibilityNodeInfo node, String needle, boolean byId) {
        if (node == null || needle.isEmpty()) return null;
        boolean exact = !byId && needle.startsWith("exact:");
        String target = exact ? needle.substring(6).trim() : needle;
        AccessibilityNodeInfo[] fallback = new AccessibilityNodeInfo[1];
        AccessibilityNodeInfo preferred = findNodeRecursive(node, target, byId, exact, fallback);
        return preferred != null ? preferred : fallback[0];
    }

    private static AccessibilityNodeInfo findNodeRecursive(AccessibilityNodeInfo node, String needle,
                                                           boolean byId, boolean exact,
                                                           AccessibilityNodeInfo[] fallback) {
        if (node == null || needle.isEmpty() || !node.isVisibleToUser()) return null;
        boolean matched = false;
        if (byId) {
            String id = node.getViewIdResourceName();
            matched = id != null && (id.equals(needle) || id.endsWith(":id/" + needle));
        } else {
            CharSequence txt = node.getText();
            CharSequence desc = node.getContentDescription();
            if (exact) {
                matched = (txt != null && needle.equalsIgnoreCase(txt.toString().trim()))
                    || (desc != null && needle.equalsIgnoreCase(desc.toString().trim()));
            } else {
                String lower = needle.toLowerCase(java.util.Locale.ROOT);
                matched = (txt != null && txt.toString().toLowerCase(java.util.Locale.ROOT).contains(lower))
                    || (desc != null && desc.toString().toLowerCase(java.util.Locale.ROOT).contains(lower));
            }
        }
        if (matched) {
            if (byId || exact || hasClickableAncestor(node)) return node;
            if (fallback[0] == null) fallback[0] = node;
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo hit = findNodeRecursive(node.getChild(i), needle, byId, exact, fallback);
            if (hit != null) return hit;
        }
        return null;
    }

    private static boolean hasClickableAncestor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo cur = node;
        for (int i = 0; i < 4 && cur != null; i++) {
            if (cur.isClickable()) return true;
            cur = cur.getParent();
        }
        return false;
    }

    private static AccessibilityNodeInfo findFirstEditable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEditable() && node.isVisibleToUser()) return node;
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo hit = findFirstEditable(node.getChild(i));
            if (hit != null) return hit;
        }
        return null;
    }

    public static JSONObject findNodesJson(String rawQuery) {
        JSONObject res = new JSONObject();
        try {
            LockAccessibilityService service = sInstance;
            if (service == null) {
                return res.put("status", "error").put("message", "AccessibilityService not connected");
            }
            AccessibilityNodeInfo root = getTargetRoot(service);
            if (root == null) {
                return res.put("status", "error").put("message", "No active window root");
            }
            String q = rawQuery == null ? "" : rawQuery.trim();
            boolean byId = q.startsWith("id:");
            String needle = byId ? q.substring(3).trim() : (q.startsWith("text:") ? q.substring(5).trim() : q);
            JSONArray matches = new JSONArray();
            collectMatchingNodes(root, needle, byId, matches);
            return res.put("status", "ok").put("count", matches.length()).put("matches", matches);
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    private static void collectMatchingNodes(AccessibilityNodeInfo node, String needle, boolean byId, JSONArray out) throws Exception {
        if (node == null || needle.isEmpty() || out.length() >= 40) return;
        boolean matched = false;
        if (byId) {
            String id = node.getViewIdResourceName();
            matched = id != null && (id.equals(needle) || id.endsWith(":id/" + needle));
        } else {
            String lower = needle.toLowerCase(java.util.Locale.ROOT);
            CharSequence txt = node.getText();
            CharSequence desc = node.getContentDescription();
            matched = (txt != null && txt.toString().toLowerCase(java.util.Locale.ROOT).contains(lower))
                || (desc != null && desc.toString().toLowerCase(java.util.Locale.ROOT).contains(lower));
        }
        if (matched && node.isVisibleToUser()) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            JSONObject mo = new JSONObject();
            if (node.getViewIdResourceName() != null) mo.put("id", node.getViewIdResourceName());
            if (node.getText() != null) mo.put("text", node.getText().toString());
            if (node.getContentDescription() != null) mo.put("desc", node.getContentDescription().toString());
            mo.put("cx", r.centerX()).put("cy", r.centerY());
            mo.put("bounds", new JSONArray().put(r.left).put(r.top).put(r.right).put(r.bottom));
            mo.put("clickable", node.isClickable());
            out.put(mo);
        }
        int n = node.getChildCount();
        for (int i = 0; i < n && out.length() < 40; i++) {
            collectMatchingNodes(node.getChild(i), needle, byId, out);
        }
    }

    public static JSONObject scrollActiveWindow(String dir) {
        JSONObject res = new JSONObject();
        try {
            LockAccessibilityService service = sInstance;
            if (service == null) {
                return res.put("status", "error").put("message", "AccessibilityService not connected");
            }
            AccessibilityNodeInfo root = getTargetRoot(service);
            if (root == null) {
                return res.put("status", "error").put("message", "No active window root");
            }
            String d = dir == null ? "down" : dir.trim().toLowerCase(java.util.Locale.ROOT);
            boolean backward = "up".equals(d) || "left".equals(d) || "backward".equals(d);
            AccessibilityNodeInfo scrollable = findFirstScrollable(root);
            if (scrollable != null) {
                int act = backward
                    ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
                if (scrollable.performAction(act)) {
                    return res.put("status", "ok").put("method", "nodeScroll").put("direction", d);
                }
            }
            android.util.DisplayMetrics dm = service.getResources().getDisplayMetrics();
            float cx = dm.widthPixels / 2f;
            float y1 = backward ? dm.heightPixels * 0.3f : dm.heightPixels * 0.7f;
            float y2 = backward ? dm.heightPixels * 0.7f : dm.heightPixels * 0.3f;
            boolean ok = dispatchSwipe(cx, y1, cx, y2, 260L);
            return res.put("status", ok ? "ok" : "error").put("method", "gestureSwipe").put("direction", d);
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    private static AccessibilityNodeInfo findFirstScrollable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isScrollable() && node.isVisibleToUser()) return node;
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo hit = findFirstScrollable(node.getChild(i));
            if (hit != null) return hit;
        }
        return null;
    }

    public static JSONObject waitForNodeJson(String rawQuery, long timeoutMs) {
        JSONObject res = new JSONObject();
        try {
            if (sInstance == null) {
                return res.put("status", "error").put("message", "AccessibilityService not connected");
            }
            long start = android.os.SystemClock.uptimeMillis();
            long deadline = start + Math.max(200L, Math.min(timeoutMs, 15000L));
            while (true) {
                JSONObject found = findNodesJson(rawQuery);
                if ("ok".equals(found.optString("status")) && found.optInt("count", 0) > 0) {
                    found.put("elapsedMs", android.os.SystemClock.uptimeMillis() - start);
                    return found;
                }
                if (android.os.SystemClock.uptimeMillis() >= deadline) {
                    return res.put("status", "timeout")
                        .put("query", rawQuery)
                        .put("elapsedMs", android.os.SystemClock.uptimeMillis() - start);
                }
                try {
                    Thread.sleep(35L);
                } catch (InterruptedException e) {
                    return res.put("status", "error").put("message", "Interrupted");
                }
            }
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    public static boolean submitFocusedInput() {
        LockAccessibilityService service = sInstance;
        if (service == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false;
        AccessibilityNodeInfo root = getTargetRoot(service);
        if (root == null) return false;
        AccessibilityNodeInfo target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (target == null || !target.isEditable()) {
            target = findFirstEditable(root);
        }
        if (target == null) return false;
        return target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
    }

    public static boolean waitForPackage(String pkg, long timeoutMs) {
        if (sInstance == null || pkg == null || pkg.isEmpty()) return false;
        long deadline = android.os.SystemClock.uptimeMillis() + Math.max(300L, Math.min(timeoutMs, 15000L));
        synchronized (WINDOW_LOCK) {
            while (true) {
                if (pkg.equals(sLastPackage)) return true;
                AccessibilityNodeInfo root = getTargetRoot(sInstance);
                if (root != null && root.getPackageName() != null && pkg.equals(root.getPackageName().toString())) {
                    sLastPackage = pkg;
                    return true;
                }
                long rem = deadline - android.os.SystemClock.uptimeMillis();
                if (rem <= 0) return false;
                try {
                    WINDOW_LOCK.wait(Math.min(rem, 150L));
                } catch (InterruptedException e) {
                    return false;
                }
            }
        }
    }

    public static JSONObject dumpInteractiveJson() {
        JSONObject res = new JSONObject();
        try {
            LockAccessibilityService service = sInstance;
            if (service == null) {
                return res.put("status", "error").put("message", "AccessibilityService not connected");
            }
            AccessibilityNodeInfo root = getTargetRoot(service);
            if (root == null) {
                return res.put("status", "error").put("message", "No active window root");
            }
            JSONArray items = new JSONArray();
            collectInteractive(root, items);
            CharSequence pkg = root.getPackageName();
            return res.put("status", "ok")
                .put("package", pkg != null ? pkg.toString() : "")
                .put("count", items.length())
                .put("items", items);
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    private static void collectInteractive(AccessibilityNodeInfo node, JSONArray out) throws Exception {
        if (node == null || out.length() >= 120 || !node.isVisibleToUser()) return;
        CharSequence txt = node.getText();
        CharSequence desc = node.getContentDescription();
        boolean hasText = (txt != null && txt.length() > 0) || (desc != null && desc.length() > 0);
        if (node.isClickable() || node.isEditable() || hasText) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (r.width() > 0 && r.height() > 0) {
                JSONObject o = new JSONObject();
                String id = node.getViewIdResourceName();
                if (id != null && !id.isEmpty()) o.put("id", id);
                if (txt != null && txt.length() > 0) {
                    String s = txt.toString();
                    o.put("text", s.length() > 100 ? s.substring(0, 100) : s);
                }
                if (desc != null && desc.length() > 0) {
                    String s = desc.toString();
                    o.put("desc", s.length() > 100 ? s.substring(0, 100) : s);
                }
                o.put("cx", r.centerX()).put("cy", r.centerY());
                if (node.isClickable()) o.put("click", true);
                if (node.isEditable()) o.put("edit", true);
                out.put(o);
            }
        }
        int n = node.getChildCount();
        for (int i = 0; i < n && out.length() < 120; i++) {
            collectInteractive(node.getChild(i), out);
        }
    }

    public static JSONObject fillFormJson(String clickQuery, String text, boolean submit) {
        JSONObject res = new JSONObject();
        try {
            if (sInstance == null) {
                return res.put("status", "error").put("message", "AccessibilityService not connected");
            }
            if (clickQuery != null && !clickQuery.trim().isEmpty()) {
                JSONObject clk = clickNodeByQuery(clickQuery.trim());
                if (!"ok".equals(clk.optString("status"))) return clk;
            }
            long deadline = android.os.SystemClock.uptimeMillis() + 3000L;
            JSONObject typed = null;
            while (android.os.SystemClock.uptimeMillis() < deadline) {
                typed = inputTextGlobal(text, null);
                if ("ok".equals(typed.optString("status"))) break;
                try { Thread.sleep(30L); } catch (InterruptedException ignored) { break; }
            }
            if (typed == null || !"ok".equals(typed.optString("status"))) {
                return typed != null ? typed : res.put("status", "error").put("message", "Editable input timeout");
            }
            boolean submitted = false;
            if (submit) {
                submitted = submitFocusedInput();
            }
            return res.put("status", "ok")
                .put("length", text != null ? text.length() : 0)
                .put("submitted", submitted);
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    public static JSONObject currentPackageJson() {
        JSONObject res = new JSONObject();
        try {
            if (sInstance == null) {
                return res.put("status", "error").put("message", "AccessibilityService not connected");
            }
            String pkg = sLastPackage;
            if (pkg == null || pkg.isEmpty()) {
                AccessibilityNodeInfo root = getTargetRoot(sInstance);
                if (root != null && root.getPackageName() != null) {
                    pkg = root.getPackageName().toString();
                    sLastPackage = pkg;
                }
            }
            return res.put("status", "ok")
                .put("package", pkg != null ? pkg : "")
                .put("lastChangeMs", sLastWindowChangeMs);
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    public static JSONObject extractVisibleTextsJson() {
        JSONObject res = new JSONObject();
        try {
            LockAccessibilityService service = sInstance;
            if (service == null) {
                return res.put("status", "error").put("message", "AccessibilityService not connected");
            }
            AccessibilityNodeInfo root = getTargetRoot(service);
            if (root == null) {
                return res.put("status", "error").put("message", "No active window root");
            }
            java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
            collectTexts(root, set);
            JSONArray arr = new JSONArray();
            for (String s : set) arr.put(s);
            CharSequence pkg = root.getPackageName();
            return res.put("status", "ok")
                .put("package", pkg != null ? pkg.toString() : "")
                .put("count", arr.length())
                .put("texts", arr);
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    private static void collectTexts(AccessibilityNodeInfo node, java.util.Set<String> out) {
        if (node == null || out.size() >= 150 || !node.isVisibleToUser()) return;
        CharSequence txt = node.getText();
        if (txt != null && txt.length() > 0) out.add(txt.toString().trim());
        CharSequence desc = node.getContentDescription();
        if (desc != null && desc.length() > 0) out.add(desc.toString().trim());
        int n = node.getChildCount();
        for (int i = 0; i < n && out.size() < 150; i++) {
            collectTexts(node.getChild(i), out);
        }
    }

    public static JSONObject clickAndWaitJson(String clickQuery, String waitQuery, long timeoutMs) {
        JSONObject res = new JSONObject();
        try {
            JSONObject clk = clickNodeByQuery(clickQuery);
            if (!"ok".equals(clk.optString("status"))) return clk;
            if (waitQuery == null || waitQuery.trim().isEmpty()) return clk;
            JSONObject waited = waitForNodeJson(waitQuery.trim(), timeoutMs);
            waited.put("clicked", clickQuery);
            return waited;
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    public static JSONObject scrollAndFindJson(String query, int maxSwipes, String dir) {
        JSONObject res = new JSONObject();
        try {
            if (sInstance == null) {
                return res.put("status", "error").put("message", "AccessibilityService not connected");
            }
            int limit = Math.max(1, Math.min(maxSwipes, 12));
            for (int i = 0; i <= limit; i++) {
                JSONObject found = findNodesJson(query);
                if ("ok".equals(found.optString("status")) && found.optInt("count", 0) > 0) {
                    found.put("swipes", i);
                    return found;
                }
                if (i == limit) break;
                scrollActiveWindow(dir);
                try { Thread.sleep(320L); } catch (InterruptedException ignored) { break; }
            }
            return res.put("status", "not_found").put("query", query).put("swipes", limit);
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    public static JSONObject longClickByQuery(String rawQuery) {
        JSONObject res = new JSONObject();
        try {
            LockAccessibilityService service = sInstance;
            if (service == null) {
                return res.put("status", "error").put("message", "AccessibilityService not connected");
            }
            String q = rawQuery == null ? "" : rawQuery.trim();
            String[] coords = q.split("\\s+");
            if (coords.length == 2 && !q.startsWith("id:") && !q.startsWith("text:")) {
                try {
                    float x = Float.parseFloat(coords[0]);
                    float y = Float.parseFloat(coords[1]);
                    boolean ok = dispatchSwipe(x, y, x, y, 600L);
                    return res.put("status", ok ? "ok" : "error")
                        .put("method", "gestureLongPress").put("x", x).put("y", y);
                } catch (NumberFormatException ignored) {}
            }
            AccessibilityNodeInfo root = getTargetRoot(service);
            if (root == null) {
                return res.put("status", "error").put("message", "No active window root");
            }
            boolean byId = q.startsWith("id:");
            String needle = byId ? q.substring(3).trim() : (q.startsWith("text:") ? q.substring(5).trim() : q);
            AccessibilityNodeInfo match = findNode(root, needle, byId);
            if (match == null) {
                return res.put("status", "error").put("message", "Node not found: " + rawQuery);
            }
            AccessibilityNodeInfo target = match;
            while (target != null && !target.isLongClickable()) {
                target = target.getParent();
            }
            if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
                return res.put("status", "ok").put("method", "actionLongClick").put("query", rawQuery);
            }
            Rect r = new Rect();
            match.getBoundsInScreen(r);
            boolean ok = dispatchSwipe(r.centerX(), r.centerY(), r.centerX(), r.centerY(), 600L);
            return res.put("status", ok ? "ok" : "error")
                .put("method", "gestureLongPress").put("x", r.centerX()).put("y", r.centerY());
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    public static JSONObject pasteToFocusedInput() {
        JSONObject res = new JSONObject();
        try {
            LockAccessibilityService service = sInstance;
            if (service == null) return res.put("status", "error").put("message", "AccessibilityService not connected");
            AccessibilityNodeInfo root = getTargetRoot(service);
            if (root == null) return res.put("status", "error").put("message", "No active window root");
            AccessibilityNodeInfo target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (target == null || !target.isEditable()) target = findFirstEditable(root);
            if (target == null) return res.put("status", "error").put("message", "No editable input field found");
            boolean ok = target.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            return res.put("status", ok ? "ok" : "error");
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    public static JSONObject doubleTapByQuery(String rawQuery) {
        JSONObject res = new JSONObject();
        try {
            LockAccessibilityService service = sInstance;
            if (service == null) return res.put("status", "error").put("message", "AccessibilityService not connected");
            String q = rawQuery == null ? "" : rawQuery.trim();
            float x = -1f, y = -1f;
            String[] coords = q.split("\\s+");
            if (coords.length == 2 && !q.startsWith("id:") && !q.startsWith("text:")) {
                try {
                    x = Float.parseFloat(coords[0]);
                    y = Float.parseFloat(coords[1]);
                } catch (NumberFormatException ignored) {}
            }
            if (x < 0f) {
                AccessibilityNodeInfo root = getTargetRoot(service);
                if (root == null) return res.put("status", "error").put("message", "No active window root");
                boolean byId = q.startsWith("id:");
                String needle = byId ? q.substring(3).trim() : (q.startsWith("text:") ? q.substring(5).trim() : q);
                AccessibilityNodeInfo match = findNode(root, needle, byId);
                if (match == null) return res.put("status", "error").put("message", "Node not found: " + rawQuery);
                Rect r = new Rect();
                match.getBoundsInScreen(r);
                x = r.centerX();
                y = r.centerY();
            }
            boolean ok1 = dispatchTap(x, y);
            try { Thread.sleep(75L); } catch (InterruptedException ignored) {}
            boolean ok2 = dispatchTap(x, y);
            return res.put("status", (ok1 && ok2) ? "ok" : "error").put("x", x).put("y", y);
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }

    public static JSONObject lastToastJson() {
        JSONObject res = new JSONObject();
        try {
            res.put("status", "ok")
                .put("package", sLastToastPkg)
                .put("text", sLastToastText)
                .put("timeMs", sLastToastTimeMs);
        } catch (Exception ignored) {}
        return res;
    }

    public static JSONObject waitForNodeGoneJson(String rawQuery, long timeoutMs) {
        JSONObject res = new JSONObject();
        try {
            if (sInstance == null) {
                return res.put("status", "error").put("message", "AccessibilityService not connected");
            }
            long start = android.os.SystemClock.uptimeMillis();
            long deadline = start + Math.max(200L, Math.min(timeoutMs, 15000L));
            while (true) {
                JSONObject found = findNodesJson(rawQuery);
                if ("ok".equals(found.optString("status")) && found.optInt("count", 0) == 0) {
                    return res.put("status", "ok")
                        .put("query", rawQuery)
                        .put("elapsedMs", android.os.SystemClock.uptimeMillis() - start);
                }
                if (android.os.SystemClock.uptimeMillis() >= deadline) {
                    return res.put("status", "timeout")
                        .put("query", rawQuery)
                        .put("elapsedMs", android.os.SystemClock.uptimeMillis() - start);
                }
                try {
                    Thread.sleep(40L);
                } catch (InterruptedException e) {
                    return res.put("status", "error").put("message", "Interrupted");
                }
            }
        } catch (Exception e) {
            try { res.put("status", "error").put("message", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return res;
        }
    }
}
