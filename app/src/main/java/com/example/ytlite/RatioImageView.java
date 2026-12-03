package com.example.ytlite;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ImageView;

/** ImageView whose height is derived from its width (ratio = width / height). */
public class RatioImageView extends ImageView {
    private float ratio = 16f / 9f;

    public RatioImageView(Context c) {
        super(c);
    }

    public RatioImageView(Context c, AttributeSet a) {
        super(c, a);
    }

    public RatioImageView(Context c, AttributeSet a, int d) {
        super(c, a, d);
    }

    public void setRatio(float r) {
        if (r > 0 && r != ratio) {
            ratio = r;
            requestLayout();
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        if (w <= 0) {
            super.onMeasure(widthSpec, heightSpec);
            return;
        }
        setMeasuredDimension(w, Math.round(w / ratio));
    }
}
