package com.mapcontrol.debugtools;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mapcontrol.R;
import com.mapcontrol.ui.theme.UiStyles;

/**
 * Debug derlemenin USB yedek giriş noktası. Normal sürümde (src/release) aynı adlı sınıf hiçbir şey yapmaz.
 */
public final class UsbBackup {

    private UsbBackup() {}

    /** Uygulama süreci her başladığında: yedek açıksa servisi sürdürür. */
    public static void onAppStart(Context context) {
        UsbBackupService.startIfEnabled(context, "uygulama başladı");
    }

    /** Ayarlar sekmesine "USB yedek (test)" kartını ekler. */
    public static void addSettings(Context context, ViewGroup parent) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = UiStyles.dimenPx(context, R.dimen.oem_card_inner_padding);
        card.setPadding(pad, pad, pad, pad);
        UiStyles.setGlassCardBackground(card);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiStyles.dimenPx(context, R.dimen.spacing_medium);
        parent.addView(card, lp);

        TextView title = text(context, "USB yedek (test sürümü)", R.dimen.text_size_medium, R.color.textPrimary);
        UiStyles.setFontStyle(title, Typeface.BOLD);
        card.addView(title);

        card.addView(text(context,
                "Açıkken takılan USB belleğe aracın okunabilen her şeyini kopyalar: yazılım bölümleri, yüklü "
                        + "uygulamalar ve dahili depolama. Kesilirse (araç kapandı, bellek çekildi) bir sonraki "
                        + "seferde kaldığı yerden sürer; bitene kadar kendiliğinden çalışır. Bellekte "
                        + "\"MapControl_yedek\" klasörü, bitince içinde \"TAMAM\" dosyası olur.",
                R.dimen.text_size_small, R.color.textHint));

        boolean on = UsbBackupService.isEnabled(context);
        UiStyles.addBinarySegmentedControl(context, card, null,
                context.getString(R.string.common_on), context.getString(R.string.common_off),
                "Bellek takılınca kopyalama başlar.", "Kopyalama yapılmaz.",
                on, enabled -> UsbBackupService.setEnabled(context, enabled));

        TextView status = text(context, "", R.dimen.text_size_small, R.color.textPrimary);
        status.setPadding(0, 12, 0, 4);
        card.addView(status);
        TextView volumes = text(context, "", R.dimen.text_size_small, R.color.textHint);
        card.addView(volumes);

        Handler h = new Handler(Looper.getMainLooper());
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                // Kart ekrandan kalkınca (sekme yeniden kuruldu) yenileme durur.
                if (card.isAttachedToWindow()) card.setTag(Boolean.TRUE);
                else if (card.getTag() != null) return;
                boolean enabled = UsbBackupService.isEnabled(context);
                String last = UsbBackupService.prefs(context).getString(UsbBackupService.KEY_LAST, null);
                status.setText("Durum: " + (enabled ? UsbBackupService.status : "Kapalı")
                        + (last != null ? "\nSon tamamlanan: " + last : ""));
                volumes.setText("Görülen depolama birimleri:\n" + UsbBackupService.describeVolumes(context));
                h.postDelayed(this, 1000);
            }
        };
        h.post(tick);
    }

    private static TextView text(Context c, String s, int sizeRes, int colorRes) {
        TextView t = new TextView(c);
        t.setText(s);
        UiStyles.setTextSize(t, sizeRes);
        t.setTextColor(UiStyles.color(c, colorRes));
        t.setPadding(0, 0, 0, 8);
        return t;
    }
}
