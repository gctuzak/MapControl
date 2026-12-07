package com.mapcontrol.debugtools;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Yalnız debug: açılışta, güncellemede ve bellek takılınca USB yedek açıksa servisi başlatır. */
public class UsbBackupReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        NavTripLog.export(context);
        UsbBackupService.startIfEnabled(context, intent != null ? String.valueOf(intent.getAction()) : "yayın");
    }
}
