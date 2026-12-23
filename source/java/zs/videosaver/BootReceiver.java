package zs.videosaver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Restores the floating button after a device reboot (setting: boot_start)
 *  and re-arms the account-watcher alarm (self-disables when watch_on is off). */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        if (ctx.getSharedPreferences(OverlayService.PREFS, Context.MODE_PRIVATE)
                .getInt("boot_start", 1) == 1) {
            Intent svc = new Intent(ctx, OverlayService.class);
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(svc);
            else ctx.startService(svc);
        }
        // v5.0 (ج1): the watcher alarm is always re-armed after boot
        WatchService.scheduleNext(ctx);
    }
}
