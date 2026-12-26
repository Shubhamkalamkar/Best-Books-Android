package com.shubham.BestBooks.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Finger-drawing signature pad that exports a transparent ink bitmap for PDF signing.
 */
public class SignaturePadView extends View {

    private final Paint inkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path inkPath = new Path();
    private boolean hasStrokes = false;

    public SignaturePadView(Context context) {
        this(context, null);
    }

    public SignaturePadView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SignaturePadView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        inkPaint.setColor(Color.parseColor("#0F172A"));
        inkPaint.setStyle(Paint.Style.STROKE);
        inkPaint.setStrokeCap(Paint.Cap.ROUND);
        inkPaint.setStrokeJoin(Paint.Join.ROUND);
        inkPaint.setStrokeWidth(7f);
    }

    public void setInkColor(int color) {
        inkPaint.setColor(color);
        invalidate();
    }

    public void setStrokeWidth(float widthPx) {
        inkPaint.setStrokeWidth(widthPx);
        invalidate();
    }

    public boolean hasSignature() {
        return hasStrokes;
    }

    public void clear() {
        inkPath.reset();
        hasStrokes = false;
        invalidate();
    }

    @Nullable
    public Bitmap exportBitmap() {
        if (!hasStrokes || getWidth() <= 0 || getHeight() <= 0) {
            return null;
        }
        Bitmap bitmap = Bitmap.createBitmap(getWidth(), getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawPath(inkPath, inkPaint);
        return bitmap;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawPath(inkPath, inkPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX();
        float y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                inkPath.moveTo(x, y);
                hasStrokes = true;
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                inkPath.lineTo(x, y);
                hasStrokes = true;
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }
}
