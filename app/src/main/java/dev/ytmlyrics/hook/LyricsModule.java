package dev.ytmlyrics.hook;

import android.app.Application;
import android.app.Instrumentation;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import dev.ytmlyrics.BuildConfig;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import static dev.ytmlyrics.hook.DiagnosticJournal.Event.*;

public final class LyricsModule extends XposedModule {
    private static final String TARGET = "com.google.android.apps.youtube.music";
    private static final String TABS = "com.google.android.apps.youtube.music.ui.tabs.TabbedView";
    private static final String LOADING = "com.google.android.apps.youtube.music.ui.components.loading.LoadingFrameLayout";
    private LyricsRuntime runtime;
    private boolean installed;
    private String processName;
    private boolean missingTabLogged;
    private DiagnosticJournal diagnostics;

    @Override public void onModuleLoaded(ModuleLoadedParam param) {
        processName = param.getProcessName();
        report("framework=" + getFrameworkName() + " " + getFrameworkVersion() + ", api=" + getApiVersion(), null);
    }
    @Override public void onPackageReady(PackageReadyParam param) {
        if (!TARGET.equals(param.getPackageName()) || !TARGET.equals(processName) || installed) return;
        installed = true;
        if (BuildConfig.DEBUG) startDiagnostics();
        ClassLoader loader = param.getClassLoader();
        HostProfile profile = HostProfile.detect(loader, diagnostics);
        if (profile == null) {
            diagnostic(PROFILE_UNKNOWN, null, null);
            report("未识别宿主播放器接口，保留 YouTube Music 原样", null); return;
        }
        runtime = new LyricsRuntime(this::report, getModuleApplicationInfo().sourceDir, diagnostics);
        try {
            hook(MediaSession.class.getDeclaredMethod("setMetadata", MediaMetadata.class)).intercept(chain -> {
                Object result = chain.proceed();
                runtime.metadata((MediaSession) chain.getThisObject(), (MediaMetadata) chain.getArg(0));
                return result;
            });
            hook(MediaSession.class.getDeclaredMethod("setPlaybackState", PlaybackState.class)).intercept(chain -> {
                Object result = chain.proceed();
                runtime.playback((MediaSession) chain.getThisObject(), (PlaybackState) chain.getArg(0));
                return result;
            });
        } catch (ReflectiveOperationException | RuntimeException error) {
            diagnostic(MEDIA_HOOKS_FAILED, null, error);
            report("媒体会话 Hook 初始化失败", error); return;
        }
        installPart("modern lyrics", () -> new ModernPlayerAdapter(this, runtime, this::report, profile, diagnostics).install(loader));
        installPart("legacy lyrics", () -> installTabs(loader, profile));
        installPart("playback type", () -> new PlaybackTypeAdapter(this,this::report).install(loader, profile));
        installPart("playlist preload", () -> new QueueAdapter(this,runtime,this::report).install(loader, profile));
    }
    private void startDiagnostics() {
        diagnostics = DevDiagnostics.create(this);
        diagnostic(PACKAGE_READY, "module=" + BuildConfig.VERSION_NAME + " xposedApi=" + getApiVersion(), null);
        try {
            // onPackageReady precedes Application creation. Keep the probe results buffered
            // until the host has a context, even when there is no recognized player profile.
            hook(Instrumentation.class.getMethod("callApplicationOnCreate", Application.class)).intercept(chain -> {
                try {
                    if (chain.getArg(0) instanceof Application app && TARGET.equals(app.getPackageName())) {
                        diagnostics.start(new DevDiagnostics(app));
                        var version = app.getPackageManager().getPackageInfo(TARGET, 0);
                        diagnostic(HOST_CONTEXT, "versionCode=" + version.getLongVersionCode()
                                + " sdk=" + android.os.Build.VERSION.SDK_INT, null);
                    }
                } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException error) {
                    report("无法建立开发版诊断日志", error);
                }
                return chain.proceed();
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            report("无法安装开发版诊断入口", error);
        }
    }
    private void diagnostic(DiagnosticJournal.Event event, String detail, Throwable error) {
        if (diagnostics != null) diagnostics.event(event, detail, error);
    }
    private interface Install { void run() throws ReflectiveOperationException; }
    private void installPart(String name, Install install) {
        try { install.run(); diagnostic(FEATURE_INSTALLED, name, null); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            diagnostic(FEATURE_FAILED, name, error);
            report(name + " 接缝不可用，其余功能不受影响", error);
        }
    }
    private void installTabs(ClassLoader loader, HostProfile profile) throws ReflectiveOperationException {
        Class<?> tabs = Class.forName(TABS, false, loader);
        // jfr is an immutable pager entry. Supply its replacement content before native C
        // constructs it, rather than mutating the entry or adding an overlay afterward.
        hook(tabs.getDeclaredMethod("C", Class.forName(profile.tabModel(), false, loader), View.class, View.class))
                .intercept(chain -> {
                    Object[] args=chain.getArgs().toArray();
                    try {
                        ViewGroup tabView=(ViewGroup)chain.getThisObject();
                        if(HostResources.named(tabView, "bottom_sheet_tabbed_view") && args[2] instanceof ViewGroup root
                                && isLyricsTab(args[0], tabView, profile)) {
                            diagnostic(LEGACY_BODY, null, null);
                            var replacement=runtime.attach(root);
                            if(replacement!=null){args[2]=replacement;diagnostic(BODY_MOUNTED,"legacy",null);}
                        }
                    } catch(ReflectiveOperationException|RuntimeException error) {
                        diagnostic(BODY_FAILED,"legacy",error);
                        report("旧歌词正文替换失败，保留原生入口",error);
                    }
                    return chain.proceed(args);
                });
        hook(tabs.getDeclaredMethod("r", int.class)).intercept(chain -> {
            Object result = chain.proceed();
            try { attachLyrics((ViewGroup) chain.getThisObject(), profile); }
            catch (ReflectiveOperationException | RuntimeException error) { report("歌词页适配失败", error); }
            return result;
        });
        Class<?> loading = Class.forName(LOADING, false, loader);
        hook(loading.getDeclaredMethod("h", int.class)).intercept(chain -> {
            Object result = chain.proceed();
            runtime.loadingChanged((ViewGroup) chain.getThisObject());
            return result;
        });
    }
    private static boolean isLyricsTab(Object tab, View view, HostProfile profile) throws ReflectiveOperationException {
        Object model = field(tab, profile.tabData());
        String title = HostResources.text(view.getContext(), "lyrics_tab_title");
        return model != null && !title.isEmpty() && title.contentEquals(String.valueOf(field(model, "e")));
    }
    private void attachLyrics(ViewGroup tabs, HostProfile profile) throws ReflectiveOperationException {
        if (!HostResources.named(tabs, "bottom_sheet_tabbed_view")) return;
        Object pager = field(tabs, "a");
        List<?> entries = (List<?>) invoke(pager, "c", new Class<?>[0]);
        Object tabBar = field(tabs, "b");
        int tabCount = (Integer) invoke(tabBar, "b", new Class<?>[0]);
        if (tabCount != entries.size()) return; // Native construction/clear notification, not a ready pager.
        boolean found = false;
        for (int physicalIndex = 0; physicalIndex < entries.size(); physicalIndex++) {
            Object entry = entries.get(physicalIndex);
            if (!isLyricsTab(field(entry, "d"), tabs, profile)) continue;
            Object content = field(entry, "c");
            if (!(content instanceof ViewGroup root)) continue;
            found = true;
            // Entries use physical order; TabbedView.j(int) would apply a second RTL mapping.
            Object nativeTab = invoke(tabBar, "c", new Class<?>[]{int.class}, physicalIndex);
            View header = (View) field(nativeTab, "g");
            header.setEnabled(true); header.setAlpha(1f);
            // Content was supplied at C(), before the native pager stored its immutable entry.
        }
        if (!found && !entries.isEmpty() && !missingTabLogged) {
            missingTabLogged = true;
            report("原生播放器未提供旧歌词 tab；使用 action-bar / engagement-panel 适配", null);
        }
    }
    private static Object field(Object object, String name) throws ReflectiveOperationException {
        for (Class<?> type = object.getClass(); type != null; type = type.getSuperclass()) {
            try { Field field = type.getDeclaredField(name); field.setAccessible(true); return field.get(object); }
            catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(object.getClass().getName() + "." + name);
    }
    private static Object invoke(Object object, String name, Class<?>[] types, Object... args) throws ReflectiveOperationException {
        Method method = object.getClass().getMethod(name, types); method.setAccessible(true); return method.invoke(object, args);
    }
    private void report(String message, Throwable error) {
        if (error == null) { Log.i("YtmLyrics", message); log(Log.INFO, "YtmLyrics", message); }
        else { Log.e("YtmLyrics", message, error); log(Log.ERROR, "YtmLyrics", message, error); }
    }
}
