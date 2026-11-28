package dev.ytmlyrics.hook;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import io.github.libxposed.api.XposedModule;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.WeakHashMap;

import static dev.ytmlyrics.hook.DiagnosticJournal.Event.*;

/** Uses YTM's own engagement-panel controller, header, dismissal and content container. */
final class ModernPlayerAdapter {
    private static final String LOADING = "com.google.android.libraries.youtube.rendering.ui.widget.loadingframe.LoadingFrameLayout";
    private final XposedModule api;
    private final LyricsRuntime runtime;
    private final LyricsRuntime.Logger logger;
    private final WeakHashMap<ViewGroup, Boolean> customPanels = new WeakHashMap<>();
    private WeakReference<Object> controller = new WeakReference<>(null);
    private HostPanelFactory factory;
    private Class<?> panelClass;
    private Class<?> endpointClass;
    private Class<?> transitionClass;
    private long pendingLyricsClick;
    private final HostProfile profile;
    private final DiagnosticJournal diagnostics;
    private boolean actionBoundLogged, playerBarLogged, reorderLogged, controllerLogged;

    ModernPlayerAdapter(XposedModule api, LyricsRuntime runtime, LyricsRuntime.Logger logger, HostProfile profile,
                        DiagnosticJournal diagnostics) {
        this.api = api; this.runtime = runtime; this.logger = logger; this.profile = profile;
        this.diagnostics = diagnostics;
    }
    private void diagnostic(DiagnosticJournal.Event event, String detail, Throwable error) {
        if (diagnostics != null) diagnostics.event(event, detail, error);
    }
    void install(ClassLoader loader) throws ReflectiveOperationException {
        factory = new HostPanelFactory(loader, profile);
        panelClass = factory.type(profile.model()); endpointClass = factory.type(profile.endpoint()); transitionClass = factory.type(profile.transition());
        Class<?> controllerClass = factory.type(profile.controller());
        for (Method method : controllerClass.getDeclaredMethods()) {
            if (method.getReturnType() != void.class || method.getParameterCount() == 0
                    || method.getParameterTypes()[0] != panelClass) continue;
            api.hook(method).intercept(chain -> {
                Object result = chain.proceed();
                controller = new WeakReference<>(chain.getThisObject());
                if (diagnostics != null && !controllerLogged) {
                    controllerLogged = true;
                    diagnostic(CONTROLLER_CAPTURED, null, null);
                }
                return result;
            });
        }
        Class<?> panel = factory.type(profile.panel());
        api.hook(panel.getDeclaredMethod("c")).intercept(chain -> {
            Object result = chain.proceed();
            try {
                String id = (String) HostPanelFactory.call(chain.getThisObject(), profile.panelId());
                if (!LyricsAction.panel(id) || !(result instanceof ViewGroup loading)) return result;
                pendingLyricsClick = 0;
                boolean custom = HostPanelFactory.ID.equals(id);
                diagnostic(custom ? FALLBACK_BODY : NATIVE_BODY, null, null);
                if (custom) customPanels.put(loading, true);
                // Only replace the content returned to the native presenter; keep its shell.
                View replacement = runtime.attach(loading);
                if (custom) HostPanelFactory.call(chain.getThisObject(), profile.ready());
                if (replacement != null) {
                    diagnostic(BODY_MOUNTED, "modern", null);
                    return replacement;
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                diagnostic(BODY_FAILED, "modern", error);
                logger.write("歌词正文替换失败，保留原生正文", error);
            }
            return result;
        });
        optional("原生歌词标题", () -> installHeader(loader));
        optional("标题背景联动", () -> installHeaderTint(controllerClass));
        optional("原生加载态", () -> installLoading(loader));
        optional("无歌词提示替换", this::installSnackbar);
        optional("歌词按钮激活", this::installButtons);
        optional("歌词按钮着色", () -> LyricsActionAppearance.install(api,loader,profile,this::isLyricsAction));
        optional("歌词按钮顺序", this::installLyricsActionOrder);
        logger.write(profile.label() + " modern player hooks installed", null);
    }

    private interface Install { void run() throws ReflectiveOperationException; }
    private void optional(String feature, Install install) {
        try { install.run(); diagnostic(FEATURE_INSTALLED, feature, null); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            diagnostic(FEATURE_FAILED, feature, error);
            logger.write(feature + "不可用，保留其他歌词功能", error);
        }
    }

    private void installHeader(ClassLoader loader) throws ReflectiveOperationException {
        profile.checkHeader(loader);
        Class<?> header=factory.type(profile.header());
        api.hook(header.getDeclaredMethod("c",Context.class)).intercept(chain->{
            try {
                Object previous=HostPanelFactory.get(chain.getThisObject(),"F");
                if(previous instanceof View view)runtime.unbindLyricsHeader(view);
            } catch (ReflectiveOperationException | RuntimeException error) {
                logger.write("无法恢复原生歌词标题",error);
            }
            Object result=chain.proceed();
            try {
                String id=(String)HostPanelFactory.get(chain.getThisObject(),"O");
                if(LyricsAction.panel(id) && result instanceof View view) {
                    Object title=HostPanelFactory.get(chain.getThisObject(),"J");
                    if(!runtime.bindLyricsHeader(view,title instanceof android.widget.TextView text?text:null,
                            title(view.getContext())))logger.write("原生标题槽未匹配，使用正文内快捷行",null);
                }
            } catch (ReflectiveOperationException | RuntimeException error) {
                logger.write("原生歌词标题不可用，保留正文内快捷行",error);
            }
            return result;
        });
    }

    private void installHeaderTint(Class<?> controllerClass) throws ReflectiveOperationException {
        // The host may replace the rounded shell's background after the header is bound.
        api.hook(controllerClass.getDeclaredMethod(profile.round(),android.graphics.drawable.GradientDrawable.class,int.class))
                .intercept(chain->{Object result=chain.proceed();runtime.tintHeaders();return result;});
        api.hook(controllerClass.getDeclaredMethod(profile.style(),factory.type(profile.holder())))
                .intercept(chain->{Object result=chain.proceed();runtime.tintHeaders();return result;});
        api.hook(factory.type(profile.layout()).getDeclaredMethod("g",Context.class,boolean.class,boolean.class,boolean.class,
                boolean.class,View.class,View.class,factory.type(profile.flags()),boolean.class)).intercept(chain->{
            boolean first=chain.getArg(5) instanceof View view && runtime.restoreHeaderBackground(view);
            boolean second=chain.getArg(6) instanceof View view && runtime.restoreHeaderBackground(view);
            try { return chain.proceed(); }
            finally { if(first || second)runtime.tintHeaders(); }
        });
    }

    private void installButtons() throws ReflectiveOperationException {
        // Server-rendered Chinese labels can coexist with English local resources. Track the
        // actual lyric action instead of assuming its feedback uses the local resource language.
        api.hook(View.class.getDeclaredMethod("performClick")).intercept(chain -> {
            View clicked = (View) chain.getThisObject();
            boolean lyricsAction = isLyricsAction(clicked);
            pendingLyricsClick = lyricsAction ? android.os.SystemClock.uptimeMillis() : 0;
            if (lyricsAction) diagnostic(ACTION_CLICKED, null, null);
            Object result=chain.proceed();
            if(lyricsAction && Boolean.FALSE.equals(result)) {
                diagnostic(ACTION_UNHANDLED, null, null);
                try {if(openCustom(clicked.getContext()))return true;}
                catch(ReflectiveOperationException|RuntimeException|LinkageError error){
                    diagnostic(FALLBACK_FAILED,"click",error);
                    logger.write("歌词按钮打开失败",error);
                }
            }
            return result;
        });
        // Litho may apply the disabled properties before it binds the accessibility label.
        // Repair once at label binding, then keep only this action enabled across rebinds.
        var binding=new LyricsActionBinding<>(new LyricsActionBinding.Port<View>() {
            @Override public boolean matches(View view){return isLyricsAction(view);}
            @Override public boolean enabled(View view){return view.isEnabled();}
            @Override public boolean clickable(View view){return view.isClickable();}
            @Override public float alpha(View view){return view.getAlpha();}
            @Override public void apply(View view,boolean enabled,boolean clickable,float alpha){view.setEnabled(enabled);view.setClickable(clickable);view.setAlpha(alpha);}
        });
        Class<?> action=factory.type("com.facebook.litho.ComponentHost");
        api.hook(action.getMethod("setContentDescription",CharSequence.class)).intercept(chain->{
            View view=(View)chain.getThisObject();binding.beforeLabel(view);
            Object result=chain.proceed();binding.afterLabel(view);
            if (diagnostics != null && !actionBoundLogged && isLyricsAction(view)) {
                actionBoundLogged = true;
                diagnostic(ACTION_BOUND, null, null);
            }
            return result;
        });
        for(String name:new String[]{"setEnabled","setClickable","setAlpha"}) {
            boolean alpha=name.equals("setAlpha");
            api.hook(action.getMethod(name,alpha?float.class:boolean.class)).intercept(chain->{
                Object original=chain.getArg(0);
                Object value=binding.requested((View)chain.getThisObject(),name,original);
                return value.equals(original) ? chain.proceed():chain.proceed(new Object[]{value});
            });
        }
    }

    private void installLoading(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> loading = Class.forName(LOADING, false, loader);
        Method contentState = loading.getDeclaredMethod("g", int.class);
        contentState.setAccessible(true);
        api.hook(contentState).intercept(chain -> {
            Object result = chain.proceed();
            ViewGroup root = (ViewGroup) chain.getThisObject();
            try {
                if (customPanels.containsKey(root) && (Integer) chain.getArg(0) != 2) contentState.invoke(root, 2);
                runtime.loadingChanged(root);
            } catch (ReflectiveOperationException | RuntimeException error) {
                logger.write("歌词加载态处理失败，保留原生加载态",error);
            }
            return result;
        });
    }

    private void installSnackbar() throws ReflectiveOperationException {
        // Exact native snackbar sink for the no-lyrics action; other notifications and native
        // lyric endpoints are unchanged. Only a successful native-panel open replaces the feedback.
        api.hook(factory.type(profile.snackbar()).getDeclaredMethod("d", factory.type(profile.notification()))).intercept(chain -> {
            try {
                Context current = (Context) HostPanelFactory.get(chain.getThisObject(), "a");
                CharSequence text = (CharSequence) HostPanelFactory.call(chain.getArg(0), "e");
                if (text != null && current.getPackageName().equals("com.google.android.apps.youtube.music")) {
                    String expected = HostResources.text(current, "lyrics_not_available_at_this_time");
                    boolean fromLyricsAction = pendingLyricsClick > 0 && android.os.SystemClock.uptimeMillis() - pendingLyricsClick < 1500;
                    if ((!expected.isEmpty() && expected.contentEquals(text)) || fromLyricsAction) {
                        diagnostic(NO_LYRICS_FEEDBACK, null, null);
                        pendingLyricsClick = 0;
                        if (openCustom(current)) return null;
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                diagnostic(FALLBACK_FAILED, "feedback", error);
                logger.write("无法打开原生自定义歌词面板，保留原生提示", error);
            }
            return chain.proceed();
        });
    }

    private void installLyricsActionOrder() throws ReflectiveOperationException {
        // The presenter renders both client-generated and server-provided player action bars.
        // Only replace the Elements bytes of this bar; do not reorder mounted RecyclerView children.
        Class<?> presenter = factory.type(profile.presenter());
        Class<?> renderer = factory.type(profile.renderer());
        Class<?> extension = factory.type(profile.extension());
        Class<?> byteString = factory.type(profile.bytes());
        Field bar = presenter.getDeclaredField("a");
        bar.setAccessible(true);
        Object elements = factory.type(profile.elements()).getField("a").get(null);
        Method read = renderer.getMethod("b", extension);
        Method bytes = byteString.getMethod("G");
        Method wrap = byteString.getMethod("J", byte[].class);
        Method toBuilder = factory.type(profile.proto()).getMethod("toBuilder");
        Method write = factory.type(profile.builder()).getMethod("e", extension, Object.class);
        api.hook(presenter.getDeclaredMethod("b", renderer, boolean.class)).intercept(chain -> {
            Object original = chain.getArg(0);
            Object replacement = original;
            try {
                if (bar.get(chain.getThisObject()) instanceof View view && HostResources.named(view, "video_action_bar")) {
                    if (diagnostics != null && !playerBarLogged) {
                        playerBarLogged = true;
                        diagnostic(PLAYER_BAR, null, null);
                    }
                    byte[] before = (byte[]) bytes.invoke(read.invoke(original, elements));
                    byte[] after = LyricsActionOrder.moveFallback(before, title(view.getContext()));
                    if (before != after) {
                        Object builder = toBuilder.invoke(original);
                        write.invoke(builder, elements, wrap.invoke(null, after));
                        replacement = HostPanelFactory.call(builder, "build");
                        if (diagnostics != null && !reorderLogged) {
                            reorderLogged = true;
                            diagnostic(ACTION_REORDERED, null, null);
                        }
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException error) {
                logger.write("歌词按钮重排失败，保留播放器原始排列", error);
            }
            return replacement == original ? chain.proceed() : chain.proceed(new Object[]{replacement, chain.getArg(1)});
        });
    }
    private boolean openCustom(Context current) throws ReflectiveOperationException {
        Object host = controller.get();
        if (host == null) { diagnostic(FALLBACK_NO_CONTROLLER,null,null); return false; }
        Method find = host.getClass().getMethod("c", String.class); find.setAccessible(true);
        if (find.invoke(host, HostPanelFactory.ID) == null) {
            diagnostic(FALLBACK_REGISTER, null, null);
            Method register = host.getClass().getMethod(profile.register(), panelClass); register.setAccessible(true);
            register.invoke(host, factory.model(title(current)));
        }
        if (find.invoke(host, HostPanelFactory.ID) == null) {
            diagnostic(FALLBACK_NOT_REGISTERED, null, null);
            logger.write("原生歌词面板未注册，保留原生提示", null); return false;
        }
        Method show = host.getClass().getMethod("e", endpointClass, transitionClass); show.setAccessible(true);
        Object shown = show.invoke(host, factory.endpoint(), null);
        if (shown == null) {
            diagnostic(FALLBACK_NOT_SHOWN, null, null);
            logger.write("原生控制器未打开歌词面板，保留原生提示", null); return false;
        }
        diagnostic(FALLBACK_SHOWN, null, null);
        logger.write("custom lyrics opened in native engagement panel", null);
        return true;
    }
    private static String title(Context context) {
        String value = HostResources.text(context, "lyrics_tab_title");
        return value.isEmpty() ? "Lyrics" : value;
    }
    private boolean isLyricsAction(View view) {
        if(!view.getClass().getName().equals("com.facebook.litho.ComponentHost"))return false;
        String label=view.getContentDescription()==null?"":view.getContentDescription().toString();
        return LyricsAction.matches(view.getClass().getName(),label,title(view.getContext()));
    }
}
