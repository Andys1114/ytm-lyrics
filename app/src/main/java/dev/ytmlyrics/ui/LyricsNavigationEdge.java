package dev.ytmlyrics.ui;

import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import java.util.function.IntConsumer;

/** Paints behind the transparent gesture bar without altering YTM's window or inset policy. */
final class LyricsNavigationEdge implements ViewTreeObserver.OnPreDrawListener {
    private final View panel;
    private final IntConsumer overlapChanged;
    private final Rect visible = new Rect();
    private final ColorDrawable fill = new ColorDrawable();
    private ViewGroup decor;
    private ViewTreeObserver observer;
    private int overlap = -1;
    private int color;

    LyricsNavigationEdge(View panel, IntConsumer overlapChanged) {
        this.panel = panel;
        this.overlapChanged = overlapChanged;
    }

    void update(boolean enabled, int color) {
        this.color = color;
        if (!enabled || !panel.isAttachedToWindow() || !(panel.getRootView() instanceof ViewGroup root) || root == panel) {
            stop();
            return;
        }
        if (decor != root) {
            stop();
            decor = root;
            observer = root.getViewTreeObserver();
            observer.addOnPreDrawListener(this);
        }
        onPreDraw();
    }

    void stop() {
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(this);
        if (decor != null && overlap >= 0) decor.getOverlay().remove(fill);
        observer = null;
        decor = null;
        report(-1);
    }

    @Override public boolean onPreDraw() {
        ViewGroup root = decor;
        if (root == null) return true;
        WindowInsets insets = root.getRootWindowInsets();
        int covered = -1;
        int bottom = 0;
        if (insets != null && isOpaqueAndShown(panel) && panel.getGlobalVisibleRect(visible)) {
            var nav = insets.getInsets(WindowInsets.Type.navigationBars());
            var taps = insets.getInsets(WindowInsets.Type.tappableElement());
            bottom = nav.bottom;
            if (nav.left == 0 && nav.right == 0) {
                covered = overlap(root.getWidth(),root.getHeight(),bottom,taps.bottom,
                        insets.isVisible(WindowInsets.Type.ime()),visible.left,visible.top,visible.right,visible.bottom);
            }
        }
        if (covered < 0) {
            if (overlap >= 0) root.getOverlay().remove(fill);
        } else {
            if (fill.getColor() != color) fill.setColor(color);
            fill.setBounds(0,root.getHeight()-bottom,root.getWidth(),root.getHeight());
            if (overlap < 0) root.getOverlay().add(fill);
        }
        report(covered);
        return true;
    }

    private void report(int next) {
        if (next == overlap) return;
        overlap = next;
        overlapChanged.accept(next);
    }

    private static boolean isOpaqueAndShown(View view) {
        if (view.getWindowVisibility() != View.VISIBLE || !view.isShown()) return false;
        for (View parent = view; parent != null;
                parent = parent.getParent() instanceof View next ? next : null) {
            if (parent.getAlpha() < 1f) return false;
        }
        return true;
    }

    /** -1: leave the host alone; 0: touches the safe edge; >0: body extends under the bar. */
    static int overlap(int width, int height, int navigation, int tappable, boolean ime,
                       int left, int top, int right, int bottom) {
        if (width <= 0 || navigation <= 0 || navigation >= height || tappable != 0 || ime) return -1;
        int safeBottom = height-navigation;
        // A side panel, floating sheet or another screen above the bottom must not recolor the bar.
        if (left > 1 || right < width-1 || top >= safeBottom || bottom < safeBottom-1) return -1;
        return Math.max(0,Math.min(navigation,bottom-safeBottom));
    }
}
