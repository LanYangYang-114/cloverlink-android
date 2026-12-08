package top.lyyweb.cloverlink;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkInfo;
import java.net.Inet4Address;
import org.json.JSONObject;

final class Device implements BrightnessLight.Display {
    private final Context context;
    private final PowerManager power;
    private final DevicePolicyManager admin;
    Device(Context context) {
        this.context = context;
        power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        admin = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
    }
    boolean canBrightness() { return Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(context); }
    boolean canLock() { return admin.isAdminActive(new ComponentName(context, LockAdmin.class)); }
    boolean on() { return power.isInteractive(); }
    void screen(boolean on) {
        if (on == on()) return;
        if (on) {
            // A brief wake, not an unlock. Works without a foreground Activity on legacy Android.
            wake();
        } else if (canLock()) admin.lockNow();
    }
    @SuppressWarnings("deprecation")
    private void wake() {
        PowerManager.WakeLock lock = power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                | PowerManager.ACQUIRE_CAUSES_WAKEUP, "CloverLink:screen");
        lock.acquire(3500);
    }
    @Override public int brightnessLevel() {
        int level = Settings.System.getInt(context.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 0);
        return Math.max(0, Math.min(255, level));
    }
    @Override public boolean brightness(int value) {
        if (!canBrightness() || value < 0 || value > 255) return false;
        // Explicit level takes precedence over the automatic policy.
        return auto(false) && Settings.System.putInt(context.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, value);
    }
    @Override public boolean automaticBrightness() {
        return Settings.System.getInt(context.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
                == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
    }
    @Override public boolean auto(boolean on) {
        return canBrightness() && Settings.System.putInt(context.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                on ? Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC : Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
    }
    JSONObject state() {
        JSONObject j = new JSONObject();
        State.put(j, "ip", ip());
        Intent b = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b != null) {
            int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
            if (level >= 0 && scale > 0) State.put(j, "battery", Math.round(level * 100f / scale));
            int status = b.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
            State.put(j, "charging", status == BatteryManager.BATTERY_STATUS_CHARGING);
            State.put(j, "plugged", b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0);
            State.put(j, "battery_status", status == BatteryManager.BATTERY_STATUS_CHARGING ? "charging" :
                    status == BatteryManager.BATTERY_STATUS_FULL ? "full" : status == BatteryManager.BATTERY_STATUS_DISCHARGING ?
                            "discharging" : status == BatteryManager.BATTERY_STATUS_NOT_CHARGING ? "not_charging" : "unknown");
        }
        State.put(j, "brightness", brightnessLevel());
        State.put(j, "auto_brightness", automaticBrightness());
        State.put(j, "screen", on());
        State.put(j, "can_brightness", canBrightness());
        State.put(j, "can_lock", canLock());
        return j;
    }
    @SuppressWarnings("deprecation")
    String ip() {
        String lan = lanIp();
        if (!lan.isEmpty()) return lan;
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network active = Build.VERSION.SDK_INT >= 23 ? cm.getActiveNetwork() : null;
        String preferred = address(cm, active);
        if (!preferred.isEmpty()) return preferred;
        for (Network n : cm.getAllNetworks()) {
            NetworkInfo info = cm.getNetworkInfo(n);
            if (info != null && info.isConnected() && info.getType() != ConnectivityManager.TYPE_VPN) {
                String ip = address(cm, n);
                if (!ip.isEmpty()) return ip;
            }
        }
        return "unknown";
    }
    @SuppressWarnings("deprecation")
    String lanIp() {
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        for (Network n : cm.getAllNetworks()) {
            NetworkInfo info = cm.getNetworkInfo(n);
            if (info == null || !info.isConnected()) continue;
            if (info.getType() == ConnectivityManager.TYPE_WIFI || info.getType() == ConnectivityManager.TYPE_ETHERNET) {
                String ip = address(cm, n);
                if (!ip.isEmpty()) return ip;
            }
        }
        return "";
    }
    private String address(ConnectivityManager cm, Network network) {
        LinkProperties lp = network == null ? null : cm.getLinkProperties(network);
        if (lp != null) for (LinkAddress la : lp.getLinkAddresses()) {
            if (la.getAddress() instanceof Inet4Address && !la.getAddress().isLoopbackAddress()) return la.getAddress().getHostAddress();
        }
        return "";
    }
}
