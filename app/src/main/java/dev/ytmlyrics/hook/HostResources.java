package dev.ytmlyrics.hook;

import android.content.Context;
import android.content.res.Resources;
import android.view.View;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/** Host resource names survive renumbering in new APK builds. Never reuse a missing numeric ID. */
@android.annotation.SuppressLint("DiscouragedApi")
public final class HostResources {
    private static final String PACKAGE = "com.google.android.apps.youtube.music";
    private static final Map<Resources, Map<String, Integer>> IDS = new WeakHashMap<>();
    private HostResources() {}

    public static synchronized int id(Context context, String type, String name) {
        Resources resources = context.getResources();
        return IDS.computeIfAbsent(resources, ignored -> new HashMap<>()).computeIfAbsent(type + "/" + name,
                ignored -> resources.getIdentifier(name, type, PACKAGE));
    }
    public static boolean named(View view, String name) {
        if (view.getId() == View.NO_ID) return false;
        int target = id(view.getContext(), "id", name);
        return target != 0 && view.getId() == target;
    }
    static String text(Context context, String name) {
        int id = id(context, "string", name);
        return id == 0 ? "" : context.getString(id);
    }
}
