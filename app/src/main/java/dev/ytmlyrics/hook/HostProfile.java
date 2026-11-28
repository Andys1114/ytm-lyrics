package dev.ytmlyrics.hook;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Known native UI shapes; a version number alone cannot validate an obfuscated binding. */
record HostProfile(String label, String controller, String panel, String header, String holder,
                   String layout, String flags, String transition, String tabModel, String tabData, String textDrawable,
                   String register, String panelId, String ready, String round, String style,
                   String snackbar, String notification, String presenter, String renderer, String elements,
                   String proto, String builder, String extension, String bytes,
                   String model, String endpoint, String identifier, String text, String headerContent,
                   String headerModel, String body, String bodyContent, String show, HostPlaybackProfile playback) {
    static final HostProfile V941 = new HostProfile("9.41.52", "vlf", "vke", "vly", "vko", "vmc", "vui", "vkm",
            "afop", "a", "fsd", "w", "w", "W", "C", "F", "jgp", "aeav", "jma", "akmt", "armg",
            "aicy", "aics", "aich", "aibu", "akpp", "ajrz", "akpj", "akwe", "akpu", "akpo", "akpn", "apjo", "apsq", HostPlaybackProfile.V941);
    static final HostProfile V945 = new HostProfile("9.45.51", "voy", "vnx", "vpr", "voh", "vpv", "vyi", "vof",
            "afzz", "b", "fqk", "x", "x", "Y", "D", "G", "jgk", "aelx", "jlw", "akya", "aryu",
            "ainz", "aint", "aini", "aimv", "alax", "akda", "alar", "alhl", "albc", "alaw", "alav", "apvy", "aqfd", HostPlaybackProfile.V945);

    static HostProfile detect(ClassLoader loader, DiagnosticJournal diagnostics) {
        for (HostProfile profile : new HostProfile[]{V945, V941}) {
            try {
                profile.checkShape(loader);
                if (diagnostics != null) diagnostics.event(DiagnosticJournal.Event.PROFILE_SELECTED, profile.label, null);
                return profile;
            } catch (ReflectiveOperationException | LinkageError error) {
                if (diagnostics != null) diagnostics.event(DiagnosticJournal.Event.PROFILE_REJECTED, profile.label, error);
                // Unknown shapes are never hooked by choosing the closest version number.
            }
        }
        return null;
    }

    Class<?> type(ClassLoader loader, String name) throws ClassNotFoundException {
        return Class.forName(name, false, loader);
    }

    private void checkShape(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> control = type(loader, controller), page = type(loader, panel);
        Class<?> modelType = type(loader, model), holderType = type(loader, holder);
        require(control.getMethod(register, modelType).getReturnType() == void.class);
        require(control.getMethod("c", String.class).getReturnType() == holderType);
        require(control.getMethod("e", type(loader, endpoint), type(loader, transition)).getReturnType() == holderType);
        require(page.getDeclaredMethod("c").getReturnType() == View.class);
        require(page.getMethod(panelId).getReturnType() == String.class);
        require(page.getDeclaredMethod(ready).getReturnType() == void.class);
        require(ViewGroup.class.isAssignableFrom(page.getField("h").getType()));
    }

    void checkHeader(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> title = type(loader, header);
        require(title.getDeclaredMethod("c", Context.class).getReturnType() == View.class);
        require(title.getDeclaredField("F").getType() == LinearLayout.class);
        require(title.getDeclaredField("J").getType() == TextView.class);
        require(title.getDeclaredField("O").getType() == String.class);
    }

    private static void require(boolean condition) throws NoSuchMethodException {
        if (!condition) throw new NoSuchMethodException("Host method or field type changed");
    }
}
