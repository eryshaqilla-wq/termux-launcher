package com.termux.app.launcher;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

public class LockAccessibilityService extends AccessibilityService {

    private static LockAccessibilityService sInstance;

    @Override
    protected void onServiceConnected() {
        sInstance = this;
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
    }

    @Override
    public void onInterrupt() {
    }

    public static boolean isServiceConnected() {
        return sInstance != null;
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

    public static JSONObject dumpActiveWindowJson() {
        JSONObject res = new JSONObject();
        try {
            LockAccessibilityService service = sInstance;
            if (service == null) {
                return res.put("status", "error").put("message", "AccessibilityService not connected");
            }
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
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
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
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
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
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
        if (byId) {
            String id = node.getViewIdResourceName();
            if (id != null && (id.equals(needle) || id.endsWith(":id/" + needle))) return node;
        } else {
            String lower = needle.toLowerCase(java.util.Locale.ROOT);
            CharSequence txt = node.getText();
            if (txt != null && txt.toString().toLowerCase(java.util.Locale.ROOT).contains(lower)) return node;
            CharSequence desc = node.getContentDescription();
            if (desc != null && desc.toString().toLowerCase(java.util.Locale.ROOT).contains(lower)) return node;
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo hit = findNode(node.getChild(i), needle, byId);
            if (hit != null) return hit;
        }
        return null;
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
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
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
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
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
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (target == null || !target.isEditable()) {
            target = findFirstEditable(root);
        }
        if (target == null) return false;
        return target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
    }
}
