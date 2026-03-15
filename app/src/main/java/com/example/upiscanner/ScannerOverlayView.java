package com.example.upiscanner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

public class ScannerOverlayView extends View {

    private Paint backgroundPaint;
    private Paint holePaint;
    private Paint cornerPaint;
    
    // We use a Path to draw the hole so we can easily give it rounded corners
    private Path holePath;

    public ScannerOverlayView(Context context) {
        super(context);
        init();
    }

    public ScannerOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        // Essential to allow DST_OUT to work correctly on a View layer
        setLayerType(LAYER_TYPE_HARDWARE, null);

        backgroundPaint = new Paint();
        // 60% Black
        backgroundPaint.setColor(Color.parseColor("#99000000"));
        backgroundPaint.setStyle(Paint.Style.FILL);

        holePaint = new Paint();
        holePaint.setColor(Color.TRANSPARENT);
        holePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        holePaint.setAntiAlias(true);

        cornerPaint = new Paint();
        cornerPaint.setColor(Color.WHITE);
        cornerPaint.setStyle(Paint.Style.STROKE);
        // 8dp equivalent stroke
        cornerPaint.setStrokeWidth(24f); 
        cornerPaint.setStrokeCap(Paint.Cap.ROUND);
        cornerPaint.setAntiAlias(true);

        holePath = new Path();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        int canvasWidth = getWidth();
        int canvasHeight = getHeight();

        // 70% of screen width for the scanner box
        float rectWidth = canvasWidth * 0.7f;
        float rectHeight = rectWidth;

        float left = (canvasWidth - rectWidth) / 2f;
        float top = (canvasHeight - rectHeight) / 2f;
        float right = left + rectWidth;
        float bottom = top + rectHeight;

        float cornerRadius = 64f; // 32dp equivalent

        // 1. Draw the semi-transparent black background
        canvas.drawRect(0, 0, canvasWidth, canvasHeight, backgroundPaint);

        // 2. Punch the hole
        holePath.reset();
        holePath.addRoundRect(new RectF(left, top, right, bottom), cornerRadius, cornerRadius, Path.Direction.CW);
        canvas.drawPath(holePath, holePaint);

        // 3. Draw the brackets
        float length = 120f; // 48dp equivalent

        // Top Left
        canvas.drawLine(left, top + cornerRadius, left, top + length, cornerPaint);
        canvas.drawLine(left + cornerRadius, top, left + length, top, cornerPaint);
        canvas.drawArc(new RectF(left, top, left + cornerRadius * 2, top + cornerRadius * 2), 180, 90, false, cornerPaint);

        // Top Right
        canvas.drawLine(right, top + cornerRadius, right, top + length, cornerPaint);
        canvas.drawLine(right - cornerRadius, top, right - length, top, cornerPaint);
        canvas.drawArc(new RectF(right - cornerRadius * 2, top, right, top + cornerRadius * 2), 270, 90, false, cornerPaint);

        // Bottom Left
        canvas.drawLine(left, bottom - cornerRadius, left, bottom - length, cornerPaint);
        canvas.drawLine(left + cornerRadius, bottom, left + length, bottom, cornerPaint);
        canvas.drawArc(new RectF(left, bottom - cornerRadius * 2, left + cornerRadius * 2, bottom), 90, 90, false, cornerPaint);

        // Bottom Right
        canvas.drawLine(right, bottom - cornerRadius, right, bottom - length, cornerPaint);
        canvas.drawLine(right - cornerRadius, bottom, right - length, bottom, cornerPaint);
        canvas.drawArc(new RectF(right - cornerRadius * 2, bottom - cornerRadius * 2, right, bottom), 0, 90, false, cornerPaint);
    }
}
