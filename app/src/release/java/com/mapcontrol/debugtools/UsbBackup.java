package com.mapcontrol.debugtools;

import android.content.Context;
import android.view.ViewGroup;

/** Normal sürüm: USB yedek yalnız debug derlemede var (src/debug); burada hiçbir şey yapılmaz. */
public final class UsbBackup {

    private UsbBackup() {}

    public static void onAppStart(Context context) {}

    public static void addSettings(Context context, ViewGroup parent) {}
}
