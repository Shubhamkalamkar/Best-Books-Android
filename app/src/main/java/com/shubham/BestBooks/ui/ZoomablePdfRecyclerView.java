package com.shubham.BestBooks.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

/**
 * RecyclerView with smooth pinch-to-zoom, double-tap zoom, panning, and single-tap callback.
 */
public class ZoomablePdfRecyclerView extends RecyclerView {

    public interface OnSingleTapListener {
        void onSingleTap();
    }

    public interface OnZoomChangedListener {
        void onZoomChanged(float scale);
    }

    private static final float MIN_SCALE = 1.0f;
    private static final float MAX_SCALE = 3.5f;
    private static final float DOUBLE_TAP_SCALE = 2.2f;

    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;

    private float scaleFactor = 1.0f;
    private float panX = 0f;
    private float panY = 0f;
    private boolean isScaling = false;

    private ValueAnimator zoomAnimator;
    private OnSingleTapListener singleTapListener;
    private OnZoomChangedListener zoomChangedListener;

    public ZoomablePdfRecyclerView(@NonNull Context context) {
        this(context, null);
    }

    public ZoomablePdfRecyclerView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ZoomablePdfRecyclerView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(@NonNull ScaleGestureDetector detector) {
                cancelZoomAnimation();
                isScaling = true;
                return true;
            }

            @Override
            public boolean onScale(@NonNull ScaleGestureDetector detector) {
                float prevScale = scaleFactor;
                float nextScale = clamp(prevScale * detector.getScaleFactor(), MIN_SCALE, MAX_SCALE);
                applyScaleAround(nextScale, prevScale, detector.getFocusX(), detector.getFocusY());
                return true;
            }

            @Override
            public void onScaleEnd(@NonNull ScaleGestureDetector detector) {
                isScaling = false;
                if (scaleFactor < 1.04f) {
                    animateZoomTo(1.0f, getWidth() / 2f, getHeight() / 2f);
                }
            }
        });

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                if (singleTapListener != null) {
                    singleTapListener.onSingleTap();
                }
                return true;
            }

            @Override
            public boolean onDoubleTap(@NonNull MotionEvent e) {
                float target = (scaleFactor > 1.2f) ? MIN_SCALE : DOUBLE_TAP_SCALE;
                animateZoomTo(target, e.getX(), e.getY());
                return true;
            }

            @Override
            public boolean onScroll(
                    @Nullable MotionEvent e1,
                    @NonNull MotionEvent e2,
                    float distanceX,
                    float distanceY
            ) {
                if (scaleFactor <= 1.01f || isScaling) {
                    return false;
                }
                panX = clamp(panX - distanceX, getMinPanX(scaleFactor), 0f);

                float minY = getMinPanY(scaleFactor);
                float desiredY = panY - distanceY;
                float clampedY = clamp(desiredY, minY, 0f);
                float leftoverY = desiredY - clampedY;
                panY = clampedY;

                // Forward remaining vertical scroll to RecyclerView so pages scroll seamlessly while zoomed
                if (Math.abs(leftoverY) > 0.5f) {
                    LayoutManager lm = getLayoutManager();
                    if (lm != null && lm.canScrollHorizontally()) {
                        scrollBy(Math.round(-leftoverY / scaleFactor), 0);
                    } else {
                        scrollBy(0, Math.round(-leftoverY / scaleFactor));
                    }
                }
                invalidate();
                return true;
            }
        });
    }

    public void setOnSingleTapListener(@Nullable OnSingleTapListener listener) {
        this.singleTapListener = listener;
    }

    public void setOnZoomChangedListener(@Nullable OnZoomChangedListener listener) {
        this.zoomChangedListener = listener;
    }

    public float getZoomScale() {
        return scaleFactor;
    }

    public void resetZoom() {
        cancelZoomAnimation();
        scaleFactor = MIN_SCALE;
        panX = 0f;
        panY = 0f;
        notifyZoomChanged();
        invalidate();
    }

    private void applyScaleAround(float nextScale, float prevScale, float focusX, float focusY) {
        float contentX = (focusX - panX) / prevScale;
        float contentY = (focusY - panY) / prevScale;

        scaleFactor = nextScale;
        panX = focusX - contentX * nextScale;
        panY = focusY - contentY * nextScale;

        clampPan();
        notifyZoomChanged();
        invalidate();
    }

    private void animateZoomTo(float targetScale, float focusX, float focusY) {
        cancelZoomAnimation();
        final float startScale = scaleFactor;
        final float startPanX = panX;
        final float startPanY = panY;

        final float endPanX;
        final float endPanY;
        if (targetScale <= 1.01f) {
            endPanX = 0f;
            endPanY = 0f;
        } else {
            float contentX = (focusX - startPanX) / startScale;
            float contentY = (focusY - startPanY) / startScale;
            endPanX = clamp(focusX - contentX * targetScale, getMinPanX(targetScale), 0f);
            endPanY = clamp(focusY - contentY * targetScale, getMinPanY(targetScale), 0f);
        }

        zoomAnimator = ValueAnimator.ofFloat(0f, 1f);
        zoomAnimator.setDuration(220);
        zoomAnimator.setInterpolator(new DecelerateInterpolator());
        zoomAnimator.addUpdateListener(anim -> {
            float t = (float) anim.getAnimatedValue();
            scaleFactor = startScale + (targetScale - startScale) * t;
            panX = startPanX + (endPanX - startPanX) * t;
            panY = startPanY + (endPanY - startPanY) * t;
            clampPan();
            notifyZoomChanged();
            invalidate();
        });
        zoomAnimator.start();
    }

    private void cancelZoomAnimation() {
        if (zoomAnimator != null && zoomAnimator.isRunning()) {
            zoomAnimator.cancel();
        }
    }

    private void clampPan() {
        if (scaleFactor <= 1.0f) {
            panX = 0f;
            panY = 0f;
        } else {
            panX = clamp(panX, getMinPanX(scaleFactor), 0f);
            panY = clamp(panY, getMinPanY(scaleFactor), 0f);
        }
    }

    private float getMinPanX(float scale) {
        return -(getWidth() * Math.max(0f, scale - 1f));
    }

    private float getMinPanY(float scale) {
        return -(getHeight() * Math.max(0f, scale - 1f));
    }

    private void notifyZoomChanged() {
        if (zoomChangedListener != null) {
            zoomChangedListener.onZoomChanged(scaleFactor);
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        if (e.getPointerCount() > 1 || scaleFactor > 1.01f) {
            return true;
        }
        return super.onInterceptTouchEvent(e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        scaleDetector.onTouchEvent(e);
        boolean gestureHandled = gestureDetector.onTouchEvent(e);
        if (e.getPointerCount() > 1 || isScaling || scaleFactor > 1.01f) {
            return true;
        }
        return super.onTouchEvent(e) || gestureHandled;
    }

    @Override
    public void dispatchDraw(@NonNull Canvas canvas) {
        int saveCount = canvas.save();
        canvas.translate(panX, panY);
        canvas.scale(scaleFactor, scaleFactor);
        super.dispatchDraw(canvas);
        canvas.restoreToCount(saveCount);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
