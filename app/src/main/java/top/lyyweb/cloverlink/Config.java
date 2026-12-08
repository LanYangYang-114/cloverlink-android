package top.lyyweb.cloverlink;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import android.os.Build;
import android.provider.Settings;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.UUID;

final class Config implements BrightnessLight.Store {
    final SharedPreferences prefs;
    private final Context context;
    Config(Context context) {
        this.context = context;
        prefs = context.getSharedPreferences("cloverlink", Context.MODE_PRIVATE);
    }
    String id() { return persistentId("id"); }
    private String persistentId(String key) {
        String value = prefs.getString(key, "");
        if (value.isEmpty()) {
            value = UUID.randomUUID().toString().replace("-", "");
            prefs.edit().putString(key, value).apply();
        }
        return value;
    }
    String nameOverride() {
        return prefs.getString("name_override", "").trim();
    }
    String name() {
        String custom = nameOverride();
        return custom.isEmpty() ? systemName() : custom;
    }
    String systemName() {
        String name = null;
        try {
            name = Settings.Global.getString(context.getContentResolver(), "device_name");
            if (name == null || name.trim().isEmpty())
                name = Settings.Secure.getString(context.getContentResolver(), "bluetooth_name");
        } catch (SecurityException ignored) { /* Some builds restrict settings reads. */ }
        name = name == null || name.trim().isEmpty() ? Build.MODEL : name.trim();
        return name == null || name.trim().isEmpty() ? context.getString(R.string.app_name) : name.trim();
    }
    String node() { return "cloverlink-" + id().substring(0, 10); }
    String mac() {
        String hex = ("02" + id().substring(0, 10)).toUpperCase(Locale.ROOT);
        return hex.replaceAll("(..)(?!$)", "$1:");
    }
    String pairingKey() {
        String value = prefs.getString("noise_key", "");
        if (value.isEmpty()) {
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            value = Base64.encodeToString(bytes, Base64.NO_WRAP);
            prefs.edit().putString("noise_key", value).apply();
        }
        return value;
    }
    String encryptionKey() { return prefs.getString("esp_encryption_key", ""); }
    static byte[] decodeKey(String value) {
        if (value.isEmpty()) return null;
        if (!value.matches("[A-Za-z0-9+/]{43}=")) throw new IllegalArgumentException("Invalid ESPHome key");
        byte[] raw = Base64.decode(value, Base64.NO_WRAP);
        if (raw.length != 32 || !Base64.encodeToString(raw, Base64.NO_WRAP).equals(value))
            throw new IllegalArgumentException("Invalid ESPHome key");
        return raw;
    }
    boolean boot() { return prefs.getBoolean("boot", false); }
    boolean brightnessAsLight() { return prefs.getBoolean("brightness_as_light", false); }
    @Override public BrightnessLight.Preset pendingLightRestore() {
        int level = prefs.getInt("light_restore_level", -1);
        return level >= 0 && level <= 255 ? new BrightnessLight.Preset(level, prefs.getBoolean("light_restore_auto", false)) : null;
    }
    @Override public boolean saveLightRestore(BrightnessLight.Preset preset) {
        SharedPreferences.Editor edit = prefs.edit().putInt("light_restore_level", preset.level)
                .putBoolean("light_restore_auto", preset.automatic);
        if (preset.level > 0) edit.putInt("last_light_brightness", preset.level);
        // Persist both values before changing the Android settings, even if the bridge gets killed.
        return edit.commit();
    }
    @Override public void clearLightRestore() {
        prefs.edit().remove("light_restore_level").remove("light_restore_auto").apply();
    }
    @Override public int fallbackLightBrightness() { return prefs.getInt("last_light_brightness", 128); }
}
