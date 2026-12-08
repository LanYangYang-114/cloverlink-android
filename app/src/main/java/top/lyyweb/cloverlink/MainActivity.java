package top.lyyweb.cloverlink;

import android.Manifest;
import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final int NOTIFICATION_REQUEST = 12;
    private Config config;
    private Device device;
    private LinearLayout rows;
    private TextView status;
    private EditText name, encryptionKey;
    private final Handler handler = new Handler();
    private final Runnable render = new Runnable() {
        @Override public void run() { refresh(); handler.postDelayed(this, 1500); }
    };

    @Override public void onCreate(Bundle previous) {
        super.onCreate(previous);
        config = new Config(this);
        device = new Device(this);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        ScrollView scroll = new ScrollView(this);
        rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(20), dp(12), dp(20), dp(24));
        rows.setFocusableInTouchMode(true);
        scroll.addView(rows);
        setContentView(scroll);
        applyInsets(scroll);

        TextView heading = text(getString(R.string.app_name), 28);
        heading.setTypeface(null, Typeface.BOLD);
        text(getString(R.string.about), 14);
        section(getString(R.string.device_status));
        status = text("", 15);
        section(getString(R.string.esp_connection));
        name = field(getString(R.string.device_name_hint, config.systemName()), config.nameOverride(), InputType.TYPE_CLASS_TEXT, 64);
        text(getString(R.string.device_name_help), 14);
        text(getString(R.string.discovery_help), 14);
        text(getString(R.string.endpoint, config.node(), EspServer.PORT), 14);
        encryptionKey = field(getString(R.string.esp_key), config.encryptionKey(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 44);
        encryptionKey.setSaveEnabled(false);
        if (Build.VERSION.SDK_INT >= 26) encryptionKey.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        text(getString(R.string.plaintext_help), 14);
        Switch boot = toggle(getString(R.string.start_on_boot), config.boot());
        boot.setOnCheckedChangeListener((button, enabled) -> config.prefs.edit().putBoolean("boot", enabled).apply());
        Switch brightnessAsLight = toggle(getString(R.string.brightness_as_light), config.brightnessAsLight());
        brightnessAsLight.setOnCheckedChangeListener((button, enabled) -> config.prefs.edit()
                .putBoolean("brightness_as_light", enabled).apply());
        button(getString(R.string.save_start), this::save);
        button(getString(R.string.stop_service), () -> stopService(new Intent(this, LinkService.class)));
        button(getString(R.string.use_generated_key), () -> encryptionKey.setText(config.pairingKey()));
        button(getString(R.string.copy_esp_key), () -> {
            String value = encryptionKey.getText().toString().trim();
            if (value.isEmpty()) toast(getString(R.string.no_key));
            else if (validKey(value)) copy(getString(R.string.esp_key), value);
        });

        section(getString(R.string.display_permissions));
        button(getString(R.string.grant_brightness), this::brightnessPermission);
        button(getString(R.string.grant_lock), this::lockPermission);
        refresh();
    }
    void refresh() {
        LinkService service = LinkService.current();
        JSONObject s = service == null ? device.state() : service.snapshot();
        JSONObject media = s.optJSONObject("media");
        String state = service == null ? getString(R.string.service_stopped) : service.apiStatus();
        String ip = s.optString("ip", "unknown");
        if ("unknown".equals(ip)) ip = getString(R.string.unknown);
        String battery = s.has("battery") ? getString(R.string.percent, s.optInt("battery")) : "—";
        String chargeSuffix = s.optBoolean("charging") ? getString(R.string.charging_suffix) : "";
        String permissions = getString(R.string.permissions, permission(device.canBrightness()), permission(device.canLock()));
        String track = media == null || media.optString("title").isEmpty() ? "" : errorText(
                getString(R.string.media_status, media.optString("title"), mediaPhase(media.optString("state"))));
        status.setText(getString(R.string.status_summary, state, getString(R.string.ip_and_battery, ip, battery),
                chargeSuffix, permissions, track, errorText(s.optString("local_error")),
                media == null ? "" : errorText(media.optString("error"))));
    }
    private String permission(boolean granted) { return getString(granted ? R.string.granted : R.string.not_granted); }
    private String mediaPhase(String state) {
        switch (state) {
            case "playing": return getString(R.string.playing);
            case "paused": return getString(R.string.paused);
            case "buffering": return getString(R.string.buffering);
            default: return getString(R.string.idle);
        }
    }
    private String errorText(String error) { return error.isEmpty() ? "" : "\n" + error; }
    private void save() {
        String key = encryptionKey.getText().toString().trim();
        if (!validKey(key)) return;
        String label = name.getText().toString().trim();
        config.prefs.edit().putString("name_override", label).putString("esp_encryption_key", key).apply();
        dispatch(LinkService.START);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !config.prefs.getBoolean("asked_notifications", false)) {
            config.prefs.edit().putBoolean("asked_notifications", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
        }
    }
    private boolean validKey(String key) {
        try { Config.decodeKey(key); return true; }
        catch (IllegalArgumentException ex) {
            encryptionKey.setError(getString(R.string.invalid_key));
            return false;
        }
    }
    private void dispatch(String action) {
        try { LinkService.start(this, action); }
        catch (RuntimeException e) { toast(getString(R.string.error_start)); }
    }
    private void brightnessPermission() {
        if (device.canBrightness()) { toast(getString(R.string.brightness_granted)); return; }
        launch(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + getPackageName())));
    }
    private void lockPermission() {
        if (device.canLock()) { toast(getString(R.string.lock_granted)); return; }
        launch(new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, new ComponentName(this, LockAdmin.class))
                .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.lock_explanation)));
    }
    private void launch(Intent intent) {
        try { startActivity(intent); }
        catch (RuntimeException e) { toast(getString(R.string.error_settings)); }
    }
    private void copy(String label, String value) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        ClipData clip = ClipData.newPlainText(label, value);
        if (Build.VERSION.SDK_INT >= 33) {
            android.os.PersistableBundle extras = new android.os.PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
        }
        clipboard.setPrimaryClip(clip);
        toast(getString(R.string.copied));
    }
    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
    @Override protected void onResume() { super.onResume(); handler.post(render); }
    @Override protected void onPause() { handler.removeCallbacks(render); super.onPause(); }
    private int dp(int n) { return (int) (n * getResources().getDisplayMetrics().density + 0.5f); }
    private TextView text(String value, int sp) {
        TextView t = new TextView(this);
        t.setText(value); t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        rows.addView(t);
        return t;
    }
    private void section(String label) {
        TextView t = text(label, 19);
        t.setTypeface(null, Typeface.BOLD);
        t.setPadding(0, dp(18), 0, dp(6));
    }
    private EditText field(String hint, String value, int input, int limit) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setSingleLine(true); e.setInputType(input);
        e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(limit)});
        e.setText(value); rows.addView(e); return e;
    }
    private Switch toggle(String title, boolean selected) {
        Switch s = new Switch(this);
        s.setPadding(0, dp(8), 0, dp(8));
        s.setText(title); s.setChecked(selected);
        rows.addView(s); return s;
    }
    private void button(String title, Runnable callback) {
        Button b = new Button(this);
        b.setText(title); b.setAllCaps(false); b.setOnClickListener(v -> callback.run());
        rows.addView(b);
    }
    static void applyInsets(View view) {
        if (Build.VERSION.SDK_INT >= 35) view.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
    }
}