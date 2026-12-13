package org.darksiders2.android;

import java.util.Locale;

/** Original launcher-side contract for the separately installed Eden application. */
final class BackendContract {
    static final String ACTIVITY = "org.yuzu.yuzu_emu.activities.EmulationActivity";
    static final String MIME = "application/octet-stream";
    private static final String[] PACKAGES = {
        "dev.eden.eden_emulator",
        "dev.legacy.eden_emulator",
        "dev.eden.eden_emulator.nightly",
        "dev.legacy.eden_emulator.nightly"
    };

    private BackendContract() {}
    static String[] packages() { return PACKAGES.clone(); }
    static boolean supportedPackage(String name) {
        for (String p : PACKAGES) if (p.equals(name)) return true;
        return false;
    }
    static boolean supportedFile(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        // Containers or open homebrew test programs supplied by the user.
        return lower.endsWith(".nsp") || lower.endsWith(".xci") || lower.endsWith(".nro");
    }
}
