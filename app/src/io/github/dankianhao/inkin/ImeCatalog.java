package io.github.dankianhao.inkin;

import android.content.Context;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 汇总系统可见的输入法，并标记启用状态。 */
public final class ImeCatalog {

    public static final class Entry {
        public final String id;
        public final String label;
        public final boolean enabled;
        public final boolean ours;

        Entry(String id, String label, boolean enabled, boolean ours) {
            this.id = id;
            this.label = label;
            this.enabled = enabled;
            this.ours = ours;
        }
    }

    private ImeCatalog() {
    }

    public static List<Entry> load(Context context) {
        InputMethodManager imm =
                (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        Map<String, Entry> result = new LinkedHashMap<>();
        if (imm == null) return new ArrayList<>();

        Set<String> enabledIds = new HashSet<>();
        List<InputMethodInfo> enabled;
        try {
            enabled = imm.getEnabledInputMethodList();
        } catch (Throwable t) {
            android.util.Log.e("IMTEST", "getEnabledInputMethodList failed: " + t);
            enabled = Collections.emptyList();
        }
        for (InputMethodInfo info : enabled) enabledIds.add(info.getId());

        List<InputMethodInfo> all;
        try {
            all = imm.getInputMethodList();
        } catch (Throwable t) {
            android.util.Log.e("IMTEST", "getInputMethodList failed: " + t);
            all = Collections.emptyList();
        }
        for (InputMethodInfo info : all) {
            String id = info.getId();
            String label = label(context, info, id);
            result.put(id, new Entry(id, label, enabledIds.contains(id),
                    ImeSwitch.OUR_ID.equals(id)));
        }

        // 某些 OEM 的全量列表可能落后于启用列表，至少不能漏掉已启用输入法。
        for (InputMethodInfo info : enabled) {
            String id = info.getId();
            if (!result.containsKey(id)) {
                String label = label(context, info, id);
                result.put(id, new Entry(id, label, true, ImeSwitch.OUR_ID.equals(id)));
            }
        }
        List<Entry> entries = new ArrayList<>(result.values());
        entries.sort((a, b) -> {
            if (a.enabled != b.enabled) return a.enabled ? -1 : 1;
            return a.label.compareToIgnoreCase(b.label);
        });
        return entries;
    }

    private static String label(Context context, InputMethodInfo info, String id) {
        try {
            return info.loadLabel(context.getPackageManager()).toString();
        } catch (Throwable t) {
            return id;
        }
    }
}
