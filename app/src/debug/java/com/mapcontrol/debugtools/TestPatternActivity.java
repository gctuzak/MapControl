package com.mapcontrol.debugtools;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.View;

/** Yalnız debug: ekranı kenarlara kadar beyaz doldurur, ızgara ve kenar çerçevesi çizer (maske/kırpma denemesi). */
public final class TestPatternActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(new Pattern(this));
        // Yansıtma kapalıyken göstergede duran karşılama katmanı deseni örtmesin.
        com.mapcontrol.util.DisplayHelper.hideBootSplash();
    }

    static final class Pattern extends View {
        private static final int STEP = 120;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Pattern(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth();
            int h = getHeight();
            c.drawColor(Color.WHITE);
            paint.setColor(Color.GRAY);
            paint.setStrokeWidth(2);
            for (int x = 0; x <= w; x += STEP) {
                c.drawLine(x, 0, x, h, paint);
            }
            for (int y = 0; y <= h; y += STEP) {
                c.drawLine(0, y, w, y, paint);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(12);
            paint.setColor(Color.RED);
            c.drawRect(6, 6, w - 6, h - 6, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.BLACK);
            paint.setTextSize(48);
            paint.setTextAlign(Paint.Align.CENTER);
            c.drawText(w + " x " + h, w / 2f, h / 2f, paint);
        }
    }
}
