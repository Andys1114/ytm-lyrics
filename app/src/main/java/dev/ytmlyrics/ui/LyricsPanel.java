package dev.ytmlyrics.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;
import dev.ytmlyrics.core.Candidate;
import dev.ytmlyrics.core.LyricsOffset;
import dev.ytmlyrics.core.TimedLyrics;
import java.util.List;

/** Replaces the page content returned to the host; native content is mounted only as fallback. */
@android.annotation.SuppressLint("ViewConstructor") // Created only in code with its playback actions.
public final class LyricsPanel extends FrameLayout {
    public interface Actions {
        void settings(Context context);
        void sync(View anchor);
        void revealSync(View anchor);
        void collapseSync();
        void adjustOffset(String songKey,int value,boolean relative);
        int offsetMs();
        void choose(Context context);
        void sources(Context context);
        void retry();
        void seek(long timeMs);
        void visible();
        default boolean translations() { return true; }
        default void translations(boolean value) {}
    }
    private static final int INK = Color.rgb(15, 15, 15);
    private final TextView status;
    private final ListView scroll;
    private final FallbackRows fallback = new FallbackRows();
    private final Actions actions;
    private final AmlLyricsView renderer;
    private final LyricsNavigationEdge navigation;
    private final LinearLayout menuRow;
    private final LyricsQuickActions quickActions;
    private long serial;
    private String message = "";
    private final FrameLayout custom;
    private final ExclusiveContent<View> content;
    private View nativeContent;
    private List<TimedLyrics.Line> lines = List.of();
    private Candidate selected;
    private int active = -1;
    private boolean snap = true;
    private long positionMs;
    private long lastTouch;
    private int edgeColor=ArtworkFrame.DEFAULT_COLOR;

    public LyricsPanel(Context context, Actions actions) { this(context,actions,null); }
    public LyricsPanel(Context context, Actions actions, String moduleApk) {
        super(context);
        this.actions = actions;
        setContentDescription("自定义歌词");
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        addView(column, new LayoutParams(-1, -1));
        menuRow = new LinearLayout(context);
        menuRow.setGravity(Gravity.CENTER_VERTICAL);
        menuRow.setPadding(dp(16), dp(4), dp(8), dp(4));
        TextView title=text("歌词",20);title.setTypeface(null,Typeface.BOLD);
        var titleParams=new LinearLayout.LayoutParams(-2,dp(48));
        titleParams.setMarginEnd(dp(8));
        menuRow.addView(title,titleParams);
        quickActions=new LyricsQuickActions(context,actions);
        menuRow.addView(quickActions,new LinearLayout.LayoutParams(0,dp(48),1));
        column.addView(menuRow,new LinearLayout.LayoutParams(-1,-2));
        status = text("播放歌曲后查询歌词", 14);
        status.setTextColor(Color.LTGRAY);
        status.setBackgroundColor(INK);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setPadding(dp(16), dp(8), dp(16), dp(8));
        column.addView(status, new LinearLayout.LayoutParams(-1, -2));
        scroll = new ListView(context) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN || event.getActionMasked() == MotionEvent.ACTION_MOVE)
                    lastTouch = SystemClock.uptimeMillis();
                return super.dispatchTouchEvent(event);
            }
            @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
                super.onSizeChanged(w, h, oldw, oldh);
                if (h > 0 && oldh == 0 && active >= 0) post(() -> {
                    if (getVisibility() == VISIBLE && active >= 0 && !manualScroll()) align(active, false);
                });
            }
        };
        scroll.setBackgroundColor(INK);
        scroll.setVisibility(GONE);
        scroll.setPadding(dp(24), dp(24), dp(24), dp(24));
        scroll.setDivider(null);
        scroll.setAdapter(fallback);
        scroll.setOnItemClickListener((parent, view, position, id) -> {
            if (position < lines.size()) actions.seek(lines.get(position).startMs());
        });
        FrameLayout body = new FrameLayout(context);
        content = new ExclusiveContent<>(new ExclusiveContent.Mount<View>() {
            @Override public void add(View view) { body.addView(view,new FrameLayout.LayoutParams(-1,-1)); }
            @Override public void remove(View view) { body.removeView(view); }
        });
        custom = new FrameLayout(context);
        renderer = moduleApk == null ? null : new AmlLyricsView(context,moduleApk,new AmlLyricsView.Callbacks() {
            @Override public void seek(long time) { actions.seek(time); }
            @Override public void changed() { updateBody(); }
        });
        if(renderer!=null)custom.addView(renderer,new FrameLayout.LayoutParams(-1,-1));
        // Keep WebView visible to the compositor, below the opaque fallback until its first frame is ready.
        custom.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        navigation = new LyricsNavigationEdge(body, this::navigationOverlap);
        body.addOnAttachStateChangeListener(new OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { updateNavigation(); }
            @Override public void onViewDetachedFromWindow(View view) { navigation.stop(); }
        });
        column.addView(body,new LinearLayout.LayoutParams(-1,0,1));
    }
    public void display(Candidate candidate, String message) {
        this.message=message;
        if (selected != candidate) {
            selected = candidate;
            lines = candidate == null ? List.of() : candidate.timeline();
            serial++;
            active = -1;
            snap = true;
            lastTouch = 0;
            fallback.notifyDataSetChanged();
            if(renderer!=null)renderer.data(candidate,lines,serial,actions.translations());
        }
        menuRow.setBackgroundColor(!lines.isEmpty()?edgeColor:INK);
        updateBody();
        setBackgroundColor(INK);
    }
    /** Called once before the host receives this replacement view. */
    public void nativeContent(View view) { nativeContent=view; updateBody(); }
    public void headerMenuAttached(boolean attached) { menuRow.setVisibility(attached?GONE:VISIBLE); }
    public void syncExpansion(View anchor,String songKey,int offsetMs) {
        quickActions.syncState(anchor,songKey,offsetMs);
    }
    public View syncAnchor(){return quickActions.syncAnchor();}
    private final class FallbackRows extends BaseAdapter {
        @Override public int getCount() { return selected == null ? 0 : Math.max(1, lines.size()); }
        @Override public Object getItem(int position) { return lines.isEmpty() ? selected.plain() : lines.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int position) { return lines.isEmpty() ? 1 : 0; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int position) { return !lines.isEmpty(); }
        @android.annotation.SuppressLint("SetTextI18n") // Lyrics and provider translations stay verbatim.
        @Override public View getView(int position, View recycled, ViewGroup parent) {
            if (lines.isEmpty()) {
                TextView plain = recycled instanceof TextView view ? view : text("", 21);
                plain.setText(selected.plain());
                plain.setLineSpacing(dp(8), 1);
                plain.setTextIsSelectable(true);
                return plain;
            }
            TextView row = recycled instanceof TextView view ? view : text("", 22);
            TimedLyrics.Line line = lines.get(position);
            row.setText((line.text().isBlank() ? "♪" : line.text())
                    + (actions.translations() && !line.translation().isBlank() ? "\n" + line.translation() : ""));
            row.setPadding(0, dp(10), 0, dp(10));
            row.setContentDescription(line.text() + "，点击跳转播放");
            style(row, position == active);
            return row;
        }
    }
    public void artwork(ArtworkFrame value) {
        edgeColor=value.color();
        if(renderer!=null)renderer.artwork(value);
        // Old-tab fallback header uses the same edge color as the WebView.
        menuRow.setBackgroundColor(!lines.isEmpty()?edgeColor:INK);
        updateNavigation();
    }
    public void restartRenderer() { if(renderer!=null)renderer.retry(); }
    public boolean preparingRenderer() { return renderer!=null && !lines.isEmpty() && renderer.preparing(); }
    public String rendererStatus() {
        return !lines.isEmpty() && renderer!=null && !renderer.available() ? renderer.status():"";
    }
    public void translationChanged() {
        if(renderer!=null)renderer.translation(actions.translations());
        fallback.notifyDataSetChanged();
    }
    private void updateBody() {
        boolean available=selected!=null;
        content.show(available ? custom : nativeContent);
        boolean web=!lines.isEmpty() && renderer!=null && renderer.available();
        int fallbackVisibility=available && !web ? VISIBLE:GONE;
        if (scroll.getVisibility() != fallbackVisibility) {
            scroll.setVisibility(fallbackVisibility);
            if (fallbackVisibility == VISIBLE) { snap = true; position(positionMs); }
        }
        if(renderer!=null)renderer.active(canRender());
        updateNavigation();
        // The fallback already shows timed lyrics. Avoid moving the viewport when startup ends.
        String notice=available ? (preparingRenderer() ? "" : rendererStatus()) : message;
        if (!android.text.TextUtils.equals(status.getText(),notice)) status.setText(notice);
        int noticeVisibility=notice.isBlank() ? GONE : VISIBLE;
        if (status.getVisibility() != noticeVisibility) status.setVisibility(noticeVisibility);
    }
    public void position(long positionMs, boolean playing, float speed, long epoch) {
        this.positionMs = positionMs;
        if(renderer!=null && !lines.isEmpty()) {
            renderer.sync(positionMs,playing,speed,epoch,actions.offsetMs());
            if(renderer.available())return;
        }
        position(positionMs);
    }
    public void position(long positionMs) {
        this.positionMs = positionMs;
        if (scroll.getVisibility() != VISIBLE || lines.isEmpty()) return;
        int next = TimedLyrics.activeLine(lines, LyricsOffset.at(positionMs,actions.offsetMs()));
        if (next == active && !snap) return;
        int first = scroll.getFirstVisiblePosition();
        if (scroll.getChildAt(active-first) instanceof TextView prior) style(prior,false);
        active = next;
        if (scroll.getChildAt(next-first) instanceof TextView row) style(row,true);
        if (snap) align(Math.max(0, next), false);
        else if (next >= 0 && !manualScroll()) align(next, true);
        snap = false;
    }
    private boolean manualScroll() { return lastTouch != 0 && SystemClock.uptimeMillis() - lastTouch <= 3000; }
    private void align(int index, boolean animate) {
        int top = Math.max(0, scroll.getHeight() / 4 - scroll.getPaddingTop());
        if (animate) scroll.smoothScrollToPositionFromTop(index, top, 220);
        else scroll.setSelectionFromTop(index, top);
    }
    private boolean canRender() {
        return !lines.isEmpty() && isShown() && getWindowVisibility()==VISIBLE;
    }
    private void updateNavigation() {
        if (navigation==null) return;
        boolean web = renderer!=null && renderer.available();
        navigation.update(canRender() && hasWindowFocus(),web ? edgeColor : INK);
    }
    private void navigationOverlap(int pixels) {
        int padding = dp(24)+Math.max(0,pixels);
        if (scroll.getPaddingBottom()!=padding) scroll.setPadding(dp(24),dp(24),dp(24),padding);
        if (renderer!=null) renderer.navigationEdge(pixels < 0 ? -1f : pixels/getResources().getDisplayMetrics().density);
    }
    private void style(TextView row, boolean highlighted) {
        row.setTextColor(highlighted ? Color.WHITE : Color.GRAY);
        row.setTypeface(null, highlighted ? Typeface.BOLD : Typeface.NORMAL);
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow(); updateBody(); post(actions::visible);
    }
    @Override protected void onDetachedFromWindow() {
        navigation.stop();
        if(renderer!=null)renderer.active(false);
        super.onDetachedFromWindow();
    }
    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if(renderer!=null)renderer.active(canRender());
        updateNavigation();
        if (actions != null && visibility == VISIBLE) post(actions::visible);
    }
    @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        updateNavigation();
    }
    @Override protected void onVisibilityChanged(View changedView,int visibility) {
        super.onVisibilityChanged(changedView,visibility);
        if(renderer!=null)renderer.active(canRender());
        updateNavigation();
        if(actions!=null && isAttachedToWindow())post(actions::visible);
    }
    private TextView text(String value, float size) {
        TextView view = new TextView(getContext());
        view.setText(value); view.setTextSize(size); view.setTextColor(Color.WHITE);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
