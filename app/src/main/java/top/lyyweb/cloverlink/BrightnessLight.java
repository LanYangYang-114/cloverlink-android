package top.lyyweb.cloverlink;

/** Restores the Android settings that were active before HA turned off the brightness light. */
final class BrightnessLight {
    interface Display {
        int brightnessLevel();
        boolean automaticBrightness();
        boolean brightness(int level); // Writes a level in manual mode.
        boolean auto(boolean enabled);
    }

    interface Store {
        Preset pendingLightRestore();
        boolean saveLightRestore(Preset preset);
        void clearLightRestore();
        int fallbackLightBrightness();
    }

    static final class Preset {
        final int level;
        final boolean automatic;
        Preset(int level, boolean automatic) {
            this.level = level;
            this.automatic = automatic;
        }
    }

    private final Display display;
    private final Store store;

    BrightnessLight(Display display, Store store) {
        this.display = display;
        this.store = store;
    }

    boolean command(String action) {
        int level = display.brightnessLevel();
        boolean automatic = display.automaticBrightness();
        Preset saved = store.pendingLightRestore();
        if ("OFF".equals(action)) {
            // Do not overwrite the snapshot with our own dimmed, manual state.
            if (level == 0 && !automatic) return true;
            if (!store.saveLightRestore(new Preset(level, automatic))) return false;
            return display.brightness(0);
        }

        boolean applied;
        switch (action) {
            case "ON":
                applied = saved != null ? restore(saved) : level > 0 || automatic || display.brightness(store.fallbackLightBrightness());
                break;
            case "AUTO":
                // Explicitly enabling auto overrides the saved mode, but starts from the saved level if dimmed.
                applied = level == 0 && !automatic && saved != null ? restore(new Preset(saved.level, true)) : display.auto(true);
                break;
            case "MANUAL":
                applied = level > 0 ? display.auto(false) : display.brightness(store.fallbackLightBrightness());
                break;
            default:
                applied = display.brightness(Integer.parseInt(action));
                break;
        }
        if (applied && saved != null) store.clearLightRestore();
        return applied;
    }

    private boolean restore(Preset preset) {
        return display.brightness(preset.level) && (!preset.automatic || display.auto(true));
    }
}
