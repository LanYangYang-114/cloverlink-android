package top.lyyweb.cloverlink;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class EspDiscovery {
    private final NsdManager nsd;
    private final Context context;
    private volatile boolean requested, closed;
    private volatile String registeredName;
    private volatile Integer failure;
    private final NsdManager.RegistrationListener listener = new NsdManager.RegistrationListener() {
        @Override public void onServiceRegistered(NsdServiceInfo info) {
            if (closed) unregister();
            else registeredName = info.getServiceName();
        }
        @Override public void onRegistrationFailed(NsdServiceInfo info, int error) {
            requested = false; failure = error;
        }
        @Override public void onServiceUnregistered(NsdServiceInfo info) { requested = false; }
        @Override public void onUnregistrationFailed(NsdServiceInfo info, int error) {}
    };
    EspDiscovery(Context context, Config config, String friendlyName, boolean encrypted) {
        this.context = context;
        nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        try {
            NsdServiceInfo info = new NsdServiceInfo();
            info.setServiceName(config.node());
            info.setServiceType("_esphomelib._tcp.");
            info.setPort(EspServer.PORT);
            info.setAttribute("version", EspServer.ESPHOME_COMPAT_VERSION);
            if (friendlyName.getBytes(StandardCharsets.UTF_8).length <= 241)
                info.setAttribute("friendly_name", friendlyName);
            info.setAttribute("mac", config.mac().replace(":", "").toLowerCase(Locale.ROOT));
            info.setAttribute("board", "host");
            info.setAttribute("platform", "HOST");
            info.setAttribute("network", "wifi");
            if (encrypted) info.setAttribute("api_encryption", "NOISE");
            requested = true;
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener);
        } catch (RuntimeException ex) { requested = false; failure = 0; }
    }
    String status() {
        Integer error = failure;
        String name = registeredName;
        if (error != null) return error == 0 ? context.getString(R.string.mdns_unavailable)
                : context.getString(R.string.mdns_error, error);
        return name == null ? context.getString(R.string.mdns_starting) : "mDNS: " + name;
    }
    void close() { closed = true; unregister(); }
    private void unregister() {
        if (requested) {
            try { nsd.unregisterService(listener); }
            catch (RuntimeException ignored) {}
        }
    }
}
