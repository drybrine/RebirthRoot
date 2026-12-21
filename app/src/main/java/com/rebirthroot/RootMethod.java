package com.rebirthroot;

/**
 * The two in-memory root methods supported by this build.
 *
 * The IDs are persisted in SharedPreferences and passed to the Shizuku
 * UserService so it can select the matching executable and environment.
 */
enum RootMethod {
    CVE_2026_143466(
            "cve_2026_143466",
            "CVE-2026-143466",
            "new method — boot settle required",
            "IPv6_ADDRFORM UAF. Safe no-Oops write. Wait for the 120 s boot settle before starting; early boot can break slab reclaim.",
            true),
    CVE_2026_143204(
            "cve_2026_143204",
            "CVE-2026-143204",
            "old method — wait time + load settle required",
            "Use-After-Rebirth UAF. Wait 120 s after boot and wait for CPU load to settle before starting.",
            true);

    static final RootMethod DEFAULT = CVE_2026_143466;
    static final RootMethod[] ALL = values();

    final String id;
    final String shortName;
    final String tagline;
    final String description;
    final boolean requiresBootSettle;

    RootMethod(String id, String shortName, String tagline, String description,
               boolean requiresBootSettle) {
        this.id = id;
        this.shortName = shortName;
        this.tagline = tagline;
        this.description = description;
        this.requiresBootSettle = requiresBootSettle;
    }

    static int indexOf(String id) {
        for (int i = 0; i < ALL.length; i++) {
            if (ALL[i].id.equals(id)) return i;
        }
        return 0;
    }

    static RootMethod fromId(String id) {
        for (RootMethod method : ALL) {
            if (method.id.equals(id)) return method;
        }
        return DEFAULT;
    }
}
