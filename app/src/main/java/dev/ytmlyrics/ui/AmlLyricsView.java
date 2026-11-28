package dev.ytmlyrics.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import dev.ytmlyrics.core.Candidate;
import dev.ytmlyrics.core.TimedLyrics;
import dev.ytmlyrics.source.LyricsJson;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.zip.ZipFile;

/** Local-only AMLL surface. The host's network, playback and navigation stay native. */
@SuppressLint("ViewConstructor")
final class AmlLyricsView extends FrameLayout {
    interface Callbacks { void seek(long positionMs); void changed(); }
    private static final Executor PREPARE = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "ytm-lyrics-renderer"); thread.setDaemon(true); return thread;
    });
    // Accessed only by PREPARE.
    private static LocalLyricsDocument cachedDocument;
    private static String cachedApk;
    private final String moduleApk;
    private final Callbacks callbacks;
    private WebView web;
    private boolean active, translation = true;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final RendererSession session;
    private long serial;
    private long pageGeneration;
    private Candidate candidate;
    private String lastPlayback, payload;
    private final RendererHandoff handoff = new RendererHandoff();
    private boolean waitingForArtwork;
    private float navigationEdge = -1;
    private ArtworkFrame artwork=ArtworkFrame.empty(0);

    AmlLyricsView(Context context,String moduleApk,Callbacks callbacks) {
        super(context); this.moduleApk=moduleApk; this.callbacks=callbacks;
        session=new RendererSession(new RendererSession.Driver() {
            @Override public void create(){createWeb();}
            @Override public void destroy(){destroyWeb();}
            @Override public void schedule(Runnable task,long delay){main.postDelayed(task,delay);}
            @Override public void cancel(Runnable task){main.removeCallbacks(task);}
            @Override public void changed(){callbacks.changed();}
        });
        setBackgroundColor(ArtworkFrame.DEFAULT_COLOR);
    }
    boolean available() { return session.ready() && handoff.available(); }
    boolean preparing() { return candidate != null && !available() && !session.failed(); }
    String status() { return session.ready() && !available() ? "正在排版歌词" : session.status(); }
    void data(Candidate value,List<TimedLyrics.Line> lines,long id,boolean showTranslation) {
        candidate=value; serial=id; translation=showTranslation; lastPlayback=null; payload=null;
        handoff.timeline(id); waitingForArtwork=false;
        if (lines.isEmpty()) return;
        PREPARE.execute(() -> {
            final String encoded;
            try { encoded=LyricsJson.payload(value,lines,id,showTranslation); }
            catch (IllegalArgumentException error) {
                main.post(() -> {
                    if (id==serial) { payload=null; session.failed("歌词数据无法编码",false); }
                });
                return;
            }
            main.post(() -> {
                if (id!=serial) return;
                payload=encoded; sendData();
            });
        });
    }
    void translation(boolean value) {
        translation=value;
        if (handoff.sent()) call("setTranslation",Boolean.toString(value));
    }
    void navigationEdge(float overlapDp) {
        if (navigationEdge==overlapDp) return;
        navigationEdge=overlapDp;
        call("setNavigationEdge",Float.toString(overlapDp));
    }
    void artwork(ArtworkFrame value) {
        if(artwork==value)return;
        artwork=value;setBackgroundColor(value.color());
        if (available() && !waitingForArtwork) call("setArtwork",value.json());
    }
    void sync(long position,boolean playing,float speed,long epoch,int advanceMs) {
        lastPlayback=LyricsJson.playback(serial,position,playing,speed,epoch,advanceMs);
        if (handoff.sent()) call("sync",lastPlayback);
    }
    void active(boolean value) {
        if (active != value && web != null) {
            if(value)web.onResume(); else web.onPause();
            call("setVisible",Boolean.toString(value));
        }
        active=value;
        session.active(value);
        if (value) sendData();
    }
    void retry() {
        session.retry();
    }
    private void sendData() {
        if (!session.ready() || !active || payload==null || lastPlayback==null || !handoff.markSent()) return;
        call("setData",payload+","+lastPlayback+","+translation+","+ArtworkFrame.colorJson(artwork.color()));
    }
    private void call(String method,String argument) {
        if(session.ready() && web!=null)web.evaluateJavascript("window.YtmLyricsHost."+method+"("+argument+");",null);
    }
    private void createWeb() {
        long page=++pageGeneration;
        PREPARE.execute(() -> {
            try {
                var document=localDocument(moduleApk);
                main.post(() -> {
                    if (page != pageGeneration) return;
                    // Let the native sheet lay out before Chromium joins the UI thread.
                    postOnAnimation(() -> postOnAnimation(() -> mountWeb(document,page)));
                });
            } catch(IOException error) { fail("APK 内歌词资源读取失败",page); }
        });
    }
    @SuppressLint({"SetJavaScriptEnabled","AddJavascriptInterface"}) // Only the bundled CSP-restricted local page can reach this bridge.
    private void mountWeb(LocalLyricsDocument document,long page) {
        if (page!=pageGeneration) return;
        try {
            web=new WebView(getContext()); web.setBackgroundColor(Color.TRANSPARENT);
            WebSettings settings=web.getSettings(); settings.setJavaScriptEnabled(true);
            settings.setAllowFileAccess(false); settings.setAllowContentAccess(false);
            settings.setDomStorageEnabled(false); settings.setBlockNetworkLoads(true);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            web.addJavascriptInterface(new Bridge(page),"YtmLyricsBridge");
            web.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return true;}
                @Override public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest request){
                    var response=document.request(request.getUrl().toString(),request.getMethod(),request.isForMainFrame());
                    return new WebResourceResponse(response.mimeType(),"UTF-8",response.status(),response.reason(),
                            java.util.Map.of("Cache-Control","no-store","X-Content-Type-Options","nosniff"),
                            new ByteArrayInputStream(response.body()));
                }
                @Override public void onReceivedError(WebView view,WebResourceRequest request,android.webkit.WebResourceError error){
                    if(view==web && request.isForMainFrame())fail("本地歌词页加载失败（"+error.getErrorCode()+"）",page);
                }
                @Override public void onReceivedHttpError(WebView view,WebResourceRequest request,WebResourceResponse error){
                    if(view==web && request.isForMainFrame())fail("本地歌词页加载失败（HTTP "+error.getStatusCode()+"）",page);
                }
                @Override public boolean onRenderProcessGone(WebView view,RenderProcessGoneDetail detail){
                    if(view==web && page==pageGeneration)session.failed("WebView 渲染进程退出",true);
                    return true;
                }
            });
            addView(web,new LayoutParams(-1,-1));
            // loadDataWithBaseURL may enter shouldInterceptRequest as a data: main frame.
            // Serve one explicit local HTTPS document instead; every other request stays blocked.
            web.loadUrl(LocalLyricsDocument.URL);
            if (!active) web.onPause();
        }catch(RuntimeException error){session.failed(error.getMessage()==null?"初始化失败":error.getMessage(),false);}
    }
    private static LocalLyricsDocument localDocument(String moduleApk) throws IOException {
        if(moduleApk.equals(cachedApk))return cachedDocument;
        try(var zip=new ZipFile(moduleApk)){
            var entry=zip.getEntry("assets/amll/lyrics.html");
            if(entry==null)throw new IOException("APK 缺少 AMLL 本地资源");
            try(var input=zip.getInputStream(entry)){cachedDocument=new LocalLyricsDocument(input.readAllBytes());}
            cachedApk=moduleApk;
        }
        return cachedDocument;
    }
    private void fail(String reason,long page) {
        main.post(() -> {
            if(page!=pageGeneration)return;
            session.failed(reason==null?"初始化失败":reason,false);
        });
    }
    private void destroyWeb() {
        pageGeneration++;
        handoff.newPage();
        waitingForArtwork=false;
        WebView old=web; web=null;
        if(old!=null){removeView(old);old.removeJavascriptInterface("YtmLyricsBridge");old.destroy();}
    }
    @Override protected void onAttachedToWindow(){super.onAttachedToWindow();session.attached(true);}
    @Override protected void onDetachedFromWindow(){session.attached(false);super.onDetachedFromWindow();}
    public final class Bridge {
        private final long page;
        Bridge(long page){this.page=page;}
        @JavascriptInterface public void ready(){main.post(() -> {
            if(web==null || page!=pageGeneration)return;
            session.readyPage();
            call("setNavigationEdge",Float.toString(navigationEdge));
            call("setVisible",Boolean.toString(active));
            sendData();
        });}
        @JavascriptInterface public void composed(long id){main.post(() -> {
            WebView view=web;
            if(view==null || page!=pageGeneration || !handoff.waitingFor(id))return;
            view.postVisualStateCallback(id,new WebView.VisualStateCallback(){
                @Override public void onComplete(long drawn) {
                    if(view!=web || page!=pageGeneration || !handoff.reveal(drawn))return;
                    waitingForArtwork=true;
                    callbacks.changed();
                    postDelayed(() -> {
                        if(view!=web || page!=pageGeneration || drawn!=serial)return;
                        waitingForArtwork=false;
                        if(available())call("setArtwork",artwork.json());
                    },200);
                }
            });
        });}
        @JavascriptInterface public void failed(String reason){fail(reason,page);}
        @JavascriptInterface public void backgroundFailed(String reason){
            post(()->{if(web!=null && page==pageGeneration)android.util.Log.w("YtmLyrics","AMLL 背景使用静态回退："+reason);});
        }
        @JavascriptInterface public void seek(long id,long position){post(() -> {
            if(session.ready() && page==pageGeneration && id==serial && candidate!=null && position>=0
                    && (candidate.durationMs()<=0 || position<=candidate.durationMs()))callbacks.seek(position);
        });}
    }
}
