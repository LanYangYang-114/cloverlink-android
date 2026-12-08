package top.lyyweb.cloverlink;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.UserManager;
import android.util.Log;

public final class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "CloverLink";
    private static final int MAX_ATTEMPTS = 3;
    private static final long RETRY_MS = 1000;

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (!isStartupAction(action)) return;
        Log.i(TAG, "Startup event: " + action);
        if (Build.VERSION.SDK_INT >= 24) {
            UserManager users = (UserManager) context.getSystemService(Context.USER_SERVICE);
            if (users == null || !users.isUserUnlocked()) {
                // BOOT_COMPLETED follows unlock; leave the configuration and Noise key in CE storage.
                Log.i(TAG, "Waiting for user unlock before starting the bridge");
                return;
            }
        }
        Config config = new Config(context);
        if (!config.boot()) {
            Log.i(TAG, "Startup skipped: disabled in CloverLink");
            return;
        }

        // Give older ROMs time to bring up system services. On Android 8+
        // request the foreground service promptly, during the broadcast start exemption.
        long delay = 0;
        if (Build.VERSION.SDK_INT < 26) delay = "xiaomi".equalsIgnoreCase(Build.MANUFACTURER) ? 4000 : 3000;
        Context app = context.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        PendingResult pending = goAsync();
        schedule(app, config, main, pending, 1, delay);
    }

    private static void schedule(Context app, Config config, Handler main, PendingResult pending,
                                 int attempt, long delay) {
        if (!main.postDelayed(() -> {
            boolean retry = false;
            try {
                if (!config.boot() || LinkService.isBridgeRunning()) return;
                LinkService.start(app, LinkService.START);
                Log.i(TAG, "Startup requested (attempt " + attempt + ")");
            } catch (RuntimeException ex) {
                Log.w(TAG, "Android refused bridge startup (attempt " + attempt + ")", ex);
                retry = attempt < MAX_ATTEMPTS;
            } finally {
                if (retry) schedule(app, config, main, pending, attempt + 1, RETRY_MS);
                else pending.finish();
            }
        }, delay)) pending.finish();
    }

    static boolean isStartupAction(String action) {
        if (action == null) return false;
        switch (action) {
            case Intent.ACTION_BOOT_COMPLETED:
            case Intent.ACTION_MY_PACKAGE_REPLACED:
            case "android.intent.action.QUICKBOOT_POWERON":
            case "com.htc.intent.action.QUICKBOOT_POWERON":
            case "com.samsung.android.intent.action.QUICKBOOT_POWERON":
            case "com.huawei.intent.action.QUICKBOOT_POWERON":
            case "com.vivo.intent.action.QUICKBOOT_POWERON":
            case "com.oppo.intent.action.QUICKBOOT_POWERON":
                return true;
            default:
                return false;
        }
    }
}
