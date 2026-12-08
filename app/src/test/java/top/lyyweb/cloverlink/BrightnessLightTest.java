package top.lyyweb.cloverlink;

import static org.junit.Assert.*;
import org.junit.Test;

public class BrightnessLightTest {
    @Test public void restoresManualAndAutomaticModesAfterRepeatedOffAndBridgeRestart() {
        for (boolean automatic : new boolean[]{false, true}) {
            FakeDisplay display = new FakeDisplay(91, automatic);
            FakeStore store = new FakeStore();
            BrightnessLight light = new BrightnessLight(display, store);

            assertTrue(light.command("OFF"));
            assertDisplay(display, 0, false);
            assertTrue(light.command("OFF"));
            assertEquals(1, store.saves);

            assertTrue(new BrightnessLight(display, store).command("ON"));
            assertDisplay(display, 91, automatic);
            assertNull(store.pending);
        }
    }

    @Test public void automaticModeAtZeroIsStillSavedAndRestored() {
        FakeDisplay display = new FakeDisplay(0, true);
        FakeStore store = new FakeStore();
        BrightnessLight light = new BrightnessLight(display, store);
        assertTrue(light.command("OFF"));
        assertDisplay(display, 0, false);
        assertTrue(light.command("ON"));
        assertDisplay(display, 0, true);
    }

    @Test public void explicitBrightnessAndEffectsOverrideSavedMode() {
        FakeDisplay display = new FakeDisplay(91, true);
        FakeStore store = new FakeStore();
        BrightnessLight light = new BrightnessLight(display, store);
        assertTrue(light.command("OFF"));
        assertTrue(light.command("50"));
        assertDisplay(display, 50, false);
        assertNull(store.pending);
        assertTrue(light.command("OFF"));
        assertTrue(light.command("AUTO"));
        assertDisplay(display, 50, true);
        assertNull(store.pending);
        assertTrue(light.command("OFF"));
        assertTrue(light.command("MANUAL"));
        assertDisplay(display, 50, false);
        assertNull(store.pending);
    }

    @Test public void doesNotDimBeforeSavingAndKeepsSnapshotIfRestoreFails() {
        FakeDisplay display = new FakeDisplay(91, true);
        FakeStore store = new FakeStore();
        BrightnessLight light = new BrightnessLight(display, store);
        store.saveBlocked = true;
        assertFalse(light.command("OFF"));
        assertDisplay(display, 91, true);
        store.saveBlocked = false;
        assertTrue(light.command("OFF"));
        display.autoBlocked = true;
        assertFalse(light.command("ON"));
        assertNotNull(store.pending);
        display.autoBlocked = false;
        assertTrue(light.command("ON"));
        assertDisplay(display, 91, true);
    }

    @Test public void legacyFallbackRestoresBrightnessWithoutInventingAnAutomaticMode() {
        FakeDisplay display = new FakeDisplay(0, false);
        FakeStore store = new FakeStore();
        BrightnessLight light = new BrightnessLight(display, store);
        assertTrue(light.command("OFF"));
        assertNull(store.pending);
        assertTrue(light.command("ON"));
        assertDisplay(display, 128, false);
    }

    private static void assertDisplay(FakeDisplay display, int level, boolean automatic) {
        assertEquals(level, display.level);
        assertEquals(automatic, display.automatic);
    }

    private static final class FakeDisplay implements BrightnessLight.Display {
        int level;
        boolean automatic, autoBlocked;
        FakeDisplay(int level, boolean automatic) { this.level = level; this.automatic = automatic; }
        @Override public int brightnessLevel() { return level; }
        @Override public boolean automaticBrightness() { return automatic; }
        @Override public boolean brightness(int level) { this.level = level; automatic = false; return true; }
        @Override public boolean auto(boolean enabled) {
            if (autoBlocked) return false;
            automatic = enabled;
            return true;
        }
    }

    private static final class FakeStore implements BrightnessLight.Store {
        BrightnessLight.Preset pending;
        int saves, fallback = 128;
        boolean saveBlocked;
        @Override public BrightnessLight.Preset pendingLightRestore() { return pending; }
        @Override public boolean saveLightRestore(BrightnessLight.Preset preset) {
            if (saveBlocked) return false;
            pending = preset;
            if (preset.level > 0) fallback = preset.level;
            saves++;
            return true;
        }
        @Override public void clearLightRestore() { pending = null; }
        @Override public int fallbackLightBrightness() { return fallback; }
    }
}
