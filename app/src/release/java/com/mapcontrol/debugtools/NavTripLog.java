package com.mapcontrol.debugtools;

import android.content.Context;
import android.service.notification.StatusBarNotification;

/** Normal sürüm: Google yönlendirme kaydı yalnız debug derlemede var (src/debug); burada hiçbir şey yapılmaz. */
public final class NavTripLog {

    private NavTripLog() {}

    public static void onAppStart(Context context) {}

    public static void event(Context context, String message) {}

    public static void posted(Context context, StatusBarNotification sbn) {}

    public static void removed(Context context, StatusBarNotification sbn, int reason) {}
}
