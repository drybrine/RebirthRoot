package com.rebirthroot;

import android.os.Build;

import java.util.Locale;

/**
 * Exact device/kernel profiles. A rooted engine is only allowed when both the
 * device codename and the kernel release select a profile whose exploit is
 * enabled for this app build.
 */
final class DeviceProfile {
    static final String PONG_KERNEL =
            "5.10.252-android12-9-00029-g6315c5776365-ab15925896";
    static final String TETRIS_KERNEL =
            "6.1.162-android14-11-g65896c4edca1-ab15242664";

    static final DeviceProfile PONG = new DeviceProfile(
            "pong-b41-261014-1615",
            "Nothing Phone 2 — Pong",
            "Pong",
            "B4.1-261014-1615",
            PONG_KERNEL,
            "pwn_stage",
            true);

    static final DeviceProfile TETRIS = new DeviceProfile(
            "tetris-b41-261028-1606-ind",
            "CMF Phone 1 — Tetris",
            "Tetris",
            "B4.1-261028-1606",
            TETRIS_KERNEL,
            "profiles/tetris-b41-261028-1606/pwn_stage",
            false);

    final String id;
    final String label;
    final String codename;
    final String expectedBuild;
    final String kernelRelease;
    final String exploitAsset;
    final boolean exploitEnabled;

    private DeviceProfile(String id, String label, String codename, String expectedBuild,
                          String kernelRelease, String exploitAsset, boolean exploitEnabled) {
        this.id = id;
        this.label = label;
        this.codename = codename;
        this.expectedBuild = expectedBuild;
        this.kernelRelease = kernelRelease;
        this.exploitAsset = exploitAsset;
        this.exploitEnabled = exploitEnabled;
    }

    /** Returns null when this device/kernel has no known profile. */
    static DeviceProfile current() {
        String kernel = System.getProperty("os.version", "");
        if (PONG_KERNEL.equals(kernel) && matchesDevice("Pong")) return PONG;
        if (TETRIS_KERNEL.equals(kernel) && matchesDevice("Tetris")) return TETRIS;
        return null;
    }

    private static boolean matchesDevice(String codename) {
        String wanted = codename.toLowerCase(Locale.ROOT);
        String device = lower(Build.DEVICE);
        String product = lower(Build.PRODUCT);
        return device.equals(wanted)
                || device.startsWith(wanted)
                || product.startsWith(wanted);
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    /** True only when a compiled exploit is both bundled and enabled for this build. */
    boolean hasExploitProfile() {
        return exploitEnabled && exploitAsset != null && !exploitAsset.isEmpty();
    }
}
