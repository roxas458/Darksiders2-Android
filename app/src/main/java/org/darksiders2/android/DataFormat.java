package org.darksiders2.android;

import java.util.Locale;

final class DataFormat {
    private DataFormat() {}
    static String identify(String name, byte[] header, int count) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (count >= 4 && header[0] == 'N' && header[1] == 'S' && header[2] == 'O' && header[3] == '0') return "NSO";
        if (count >= 4 && header[0] == 'N' && header[1] == 'R' && header[2] == 'O' && header[3] == '0') return "NRO candidate";
        if (count >= 20 && header[16] == 'N' && header[17] == 'R' && header[18] == 'O' && header[19] == '0') return "NRO";
        if (count >= 2 && header[0] == 'M' && header[1] == 'Z') return "Windows executable candidate";
        if (lower.endsWith(".nsp") || lower.endsWith(".xci") || lower.endsWith(".nca")) return "Container (not supported)";
        if (lower.endsWith(".pak") || lower.endsWith(".arc") || lower.endsWith(".zip") || lower.endsWith(".bin")) return "Resource candidate";
        return "Unknown";
    }
}
