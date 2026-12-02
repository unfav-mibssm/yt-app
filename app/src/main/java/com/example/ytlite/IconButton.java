package com.example.ytlite;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** Remote-friendly button drawn with Canvas (no image files, no vector drawables needed on API 19). */
public class IconButton extends View {
    public static final int REWIND = 0, PLAY = 1, PAUSE = 2, FORWARD = 3, CC = 4, BACK = 5;

    private int type = PLAY;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    public IconButton(Context c) {
        super(c);
        init(c, null);
    }

    public IconButton(Context c, AttributeSet a) {
        super(c, a);
        init(c, a);
    }

    public IconButton(Context c, AttributeSet a, int d) {
        super(c, a, d);
        init(c, a);
    }

    private void init(Context c, AttributeSet a) {
        if (a != null) {
            TypedArray t = c.obtainStyledAttributes(a, R.styleable.IconButton);
            type = t.getInt(R.styleable.IconButton_iconType, PLAY);
            t.recycle();
        }
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);
    }

    public void setType(int t) {
        if (t != type) {
            type = t;
            invalidate();
        }
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    private void triangle(Canvas cv, float x1, float y1, float x2, float y2, float x3, float y3) {
        path.reset();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        path.lineTo(x3, y3);
        path.close();
        cv.drawPath(path, fill);
    }

    @Override
    protected void onDraw(Canvas cv) {
        float w = getWidth();
        float h = getHeight();
        boolean focused = isFocused();

        fill.setColor(focused ? 0xFFFFFFFF : 0x40FFFFFF);
        rect.set(0, 0, w, h);
        cv.drawRoundRect(rect, h * 0.3f, h * 0.3f, fill);

        int fg = focused ? 0xFF101010 : 0xFFFFFFFF;
        fill.setColor(fg);
        stroke.setColor(fg);
        text.setColor(fg);

        float cx = w / 2f;
        float cy = h / 2f;
        float u = h * 0.30f;

        switch (type) {
            case PLAY:
                triangle(cv, cx - u * 0.6f, cy - u, cx - u * 0.6f, cy + u, cx + u, cy);
                break;
            case PAUSE:
                cv.drawRect(cx - u * 0.8f, cy - u, cx - u * 0.2f, cy + u, fill);
                cv.drawRect(cx + u * 0.2f, cy - u, cx + u * 0.8f, cy + u, fill);
                break;
            case FORWARD: {
                float a = h * 0.16f;
                float y = h * 0.34f;
                triangle(cv, cx - 1.4f * a, y - a, cx - 1.4f * a, y + a, cx - 0.1f * a, y);
                triangle(cv, cx + 0.1f * a, y - a, cx + 0.1f * a, y + a, cx + 1.4f * a, y);
                text.setTextSize(h * 0.30f);
                cv.drawText("10", cx, h * 0.84f, text);
                break;
            }
            case REWIND: {
                float a = h * 0.16f;
                float y = h * 0.34f;
                triangle(cv, cx + 1.4f * a, y - a, cx + 1.4f * a, y + a, cx + 0.1f * a, y);
                triangle(cv, cx - 0.1f * a, y - a, cx - 0.1f * a, y + a, cx - 1.4f * a, y);
                text.setTextSize(h * 0.30f);
                cv.drawText("10", cx, h * 0.84f, text);
                break;
            }
            case CC:
                stroke.setStrokeWidth(h * 0.06f);
                rect.set(cx - h * 0.48f, h * 0.22f, cx + h * 0.48f, h * 0.78f);
                cv.drawRoundRect(rect, h * 0.10f, h * 0.10f, stroke);
                text.setTextSize(h * 0.34f);
                cv.drawText("CC", cx, h * 0.63f, text);
                break;
            case BACK:
                text.setTextSize(h * 0.38f);
                cv.drawText("BACK", cx, h * 0.65f, text);
                break;
            default:
                break;
        }
    }
}
