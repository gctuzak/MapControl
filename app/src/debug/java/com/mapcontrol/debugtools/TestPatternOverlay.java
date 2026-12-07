package com.mapcontrol.debugtools;

import android.content.Context;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.view.WindowManager;

import com.mapcontrol.util.AppLaunchHelper;
import com.mapcontrol.util.DiagJournal;

/** Yalnız debug: aynı test desenini göstergede uygulamaların üstündeki katmana (overlay penceresi) koyar. */
final class TestPatternOverlay {

    private static View view;
    private static WindowManager manager;

    private TestPatternOverlay() {}

    static void set(Context context, boolean on) {
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                if (view != null) {
                    manager.removeView(view);
                    view = null;
                }
                if (!on) {
                    DiagJournal.event("kumealan", "üst katman deseni kapandı");
                    return;
                }
                com.mapcontrol.util.DisplayHelper.hideBootSplash();
                DisplayManager dm = context.getSystemService(DisplayManager.class);
                Display display = dm.getDisplay(AppLaunchHelper.getClusterDisplayId(context));
                Context windowContext = context.createDisplayContext(display)
                        .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
                manager = windowContext.getSystemService(WindowManager.class);
                WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.OPAQUE);
                p.setTitle("kume-test-katman");
                view = new TestPatternActivity.Pattern(windowContext);
                manager.addView(view, p);
                DiagJournal.event("kumealan", "üst katman deseni açıldı");
            } catch (Throwable t) {
                view = null;
                Log.w("NaviAreaProbe", "üst katman", t);
                DiagJournal.event("kumealan", "üst katman açılamadı: " + t);
            }
        });
    }
}
