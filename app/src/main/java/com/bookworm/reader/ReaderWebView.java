package com.bookworm.reader;

import android.content.Context;
import android.animation.ValueAnimator;
import android.view.animation.DecelerateInterpolator;
import android.view.*;
import android.webkit.WebView;

/** Observe legacy Android selection ActionMode without replacing its behavior. */
public final class ReaderWebView extends WebView {
    private ActionMode selection;
    private final int slop, minFling;
    private int mode;
    private float downY, downX;
    private boolean vertical;
    private VelocityTracker velocity;
    private ValueAnimator glide;

    public ReaderWebView(Context context) {
        super(context);
        ViewConfiguration config = ViewConfiguration.get(context);
        slop = config.getScaledTouchSlop();
        minFling = config.getScaledMinimumFlingVelocity();
    }
    void setMotion(int value) { stopMotion(); mode = value; }
    void stopMotion() {
        if (glide != null) { glide.cancel(); glide = null; }
        if (velocity != null) { velocity.recycle(); velocity = null; }
        vertical = false;
    }
    // Preserve native moves, clicks and text selection. Only replace the release of a vertical drag.
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (mode == 0) return super.onTouchEvent(e);
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            stopMotion();
            if (e.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) {
                velocity = VelocityTracker.obtain();
                downX = e.getX(); downY = e.getY();
            }
        }
        if (selecting() || e.getPointerCount() != 1 || action == MotionEvent.ACTION_CANCEL) stopMotion();
        if (velocity != null) {
            velocity.addMovement(e);
            if (action == MotionEvent.ACTION_MOVE && !vertical) {
                float dy = Math.abs(e.getY() - downY);
                if (e.getEventTime() - e.getDownTime() >= ViewConfiguration.getLongPressTimeout()) stopMotion();
                else if (dy > slop && dy > Math.abs(e.getX() - downX)) vertical = true;
            } else if (action == MotionEvent.ACTION_UP) {
                boolean drag = vertical;
                velocity.computeCurrentVelocity(1000);
                float speed = -velocity.getYVelocity();
                stopMotion();
                if (drag) {
                    MotionEvent cancel = MotionEvent.obtain(e);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    try { super.onTouchEvent(cancel); } finally { cancel.recycle(); }
                    if (mode == 1 && Math.abs(speed) >= minFling) coast(speed);
                    return true;
                }
            }
        }
        return super.onTouchEvent(e);
    }
    private void coast(float speed) {
        int distance = Math.min(getHeight() / 2, Math.round(Math.abs(speed) * .125f));
        if (distance == 0) return;
        int start = getScrollY();
        glide = ValueAnimator.ofInt(start, start + (speed > 0 ? distance : -distance));
        glide.setDuration(Math.min(250, Math.max(80, Math.round(2000f * distance / Math.abs(speed)))));
        glide.setInterpolator(new DecelerateInterpolator());
        glide.addUpdateListener(a -> scrollTo(getScrollX(), (Integer) a.getAnimatedValue()));
        glide.start();
    }
    public boolean selecting() { return selection != null; }
    public boolean finishSelection() { if (selection == null) return false; selection.finish(); return true; }
    @Override public ActionMode startActionMode(ActionMode.Callback callback) {
        return super.startActionMode(new ActionMode.Callback() {
            @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                boolean created = callback.onCreateActionMode(mode, menu); if (created) selection = mode; return created;
            }
            @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) { return callback.onPrepareActionMode(mode, menu); }
            @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) { return callback.onActionItemClicked(mode, item); }
            @Override public void onDestroyActionMode(ActionMode mode) { selection = null; callback.onDestroyActionMode(mode); }
        });
    }
    @Override public void destroy() { stopMotion(); finishSelection(); super.destroy(); }
}
