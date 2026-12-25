# Infinix Note 60 5G (X6879) port

Fork of xplicit-dev/RebirthRoot for the exact X6879 firmware kernel
`6.1.157-android14-11-ga8b0b542991e-ab15601211` (X6879-16.3.0.160SP10).

## Enabled method

- **CVE-2026-143466** (`IPV6_ADDRFORM` Use-After-Rebirth) — the only bundled
  method. Source: `exploit/uar_143466_lpe.c`; target parameters:
  `exploit/kernel_params_143466.h`; asset:
  `app/src/main/assets/profiles/x6879-160sp10/pwn_stage_143466`.
- The old CVE-2026-143204 method, its sources (`exploit/pwn_stage.c`,
  `exploit/uar_ubuntu_race.c`, `exploit/kernel_params.h`), its assets
  (`pwn_stage`), and the in-app method selector were removed.
- The root `app/src/main/assets/pwn_stage_143466` file is the upstream Nothing
  Phone 2 (Pong) binary, not an X6879 build. `app/src/main/assets/socket_holder`
  is the shared root-owned fd holder.

## Vulnerability check

The stock X6879 kernel is built from `a8b0b542991e` (2026-06-09). The upstream
fix `31c5ea8a3296` ("ipv6: Remove IPV6_ADDRFORM", 2026-09-07) removes the
`IPV6_ADDRFORM` handler; the X6879 source tree still has `case IPV6_ADDRFORM`
in `net/ipv6/ipv6_sockglue.c` and `CONFIG_IPV6=y`, so the CVE-2026-143466
chain applies.

## X6879 static parameters

Link-time addresses come from the **stock** kernel image kallsyms
(`vmlinux-to-elf` on the stock Image, base `0xffffffc008000000`); struct
offsets come from the exact-config vmlinux BTF/DWARF.

| Item | Value |
| --- | --- |
| Kernel release | `6.1.157-android14-11-ga8b0b542991e-ab15601211` |
| `prepare_creds` / callsite | `0xffffffc0080e50b0` / `+0x24` |
| `init_task` | `0xffffffc00a01f640` |
| `sock_rfree` / `__sock_wfree` | `0xffffffc008d25614` / `0xffffffc008d252d4` |
| `sock_ofree` (KCFI-valid destructor) | `0xffffffc008d25a14`; atomic-sub offset `0x148` |
| `selinux_state` | `0xffffffc00a25b820` |
| `cred` offsets / size | uid 4, gid 8, euid 20, egid 24, fsuid 28, fsgid 32, cap_prm 48, cap_eff 56; size 176 |
| `task_struct` | tasks 1360, tasks.prev 1368, cred 2104 |
| `tcp6_sock` | size 2520, `ipv6_pinfo` at 2368 (pinfo size 152) |
| `ipv6_pinfo` | acl 96, opt 112, pktoptions 120, rxpmtu 128 |
| TCPv6 slab | request 2520, SLUB stride 2560, order-3 slab, 12 objects per 32 KiB slab |
| `KP_BASE_MASK` | `0x7fff` (order-3 slab mask) |
| UDS reclaim payload | linear header 16000 (`SKB_MAX_ALLOC`), order-3 frag 32768 |
| `KP_UDS_GFP` | `0x5428c0` (`GFP_NOWAIT\|IO\|FS\|NOWARN\|COMP\|HARDWALL\|ACCOUNT`) |
| VA layout | `PAGE_OFFSET = 0xffffff8000000000`, `memstart` align 1 GiB |
| KASLR | 2 MiB aligned, max accepted slide `0x3000000000` |
| trace event IDs | `kmem_cache_alloc=257`, `mm_page_alloc=263`, `inet_sock_set_state=981` |

The engine also reads the three tracefs event `id` files at startup and
overrides the static IDs if they differ.

### 6.1-specific adaptations

- **`sock_ofree` safe writes**: 6.1 accounts socket memory through
  `proto->per_cpu_fw_alloc` and adds `TPIDR_EL1`; the 5.10 fake-proto path does
  not write `cred`. The safe write uses the KCFI-valid `sock_ofree` destructor,
  which performs a direct 32-bit atomic subtract at `skb->sk + 0x148`. C targets
  `cred.cap_effective` (`truesize=0x100` → low capability bits 8..31 include
  `CAP_SYS_PTRACE`); D targets `selinux_state` (`truesize=1`).
- **`mm_page_alloc` raw record**: 6.1 stores `gfp_flags` as an 8-byte
  `unsigned long` at record offset `+28` after a 4-byte hole; migratetype is
  at `+36`. The parser was corrected for X6879.
- **`cred_jar` request size**: 176 (not 168).
- **KCFI**: function pointers hold direct addresses; `sock_ofree`'s preceding
  typeid word matches the `skb->destructor` call site (`0x50ad483a`).
- **SLUB order**: `tcp6_sock` 2520-byte request → 2560 stride; with
  `slub_max_order=3` and 12 objects per slab, order-3 matches the UDS frag
  order.

The legacy oops/anchor path (non-safe mode) remains in the binary for
reference only. The app always sets `UAR466_SAFE_WAIT_MAP=1`, selecting the
PFN-oracle chain.

## Root-owned socket holder

The X6879 engine writes its PID to
`/data/local/tmp/rebirthroot/pwn_stage.pid` as soon as the kernel parameters
are validated, before the exploit starts. After a successful root, the app's
**Keep root alive** card starts the shared `socket_holder` asset with that PID
through the active root transport (su or the in-memory root shell). The holder:

1. opens the engine PID with `pidfd_open`;
2. duplicates every `/proc/<pid>/fd/*` descriptor with `pidfd_getfd`;
3. double-forks and detaches from the root shell, keeping the duplicated
   trigger-socket descriptors alive as uid 0;
4. lowers `oom_score_adj` to `-1000` and writes
   `/data/local/tmp/rebirthroot/socket_holder.active`;
5. pauses forever until reboot.

The app polls `socket_holder.active` and changes the card to **Root-owned
holder active**. Stopping Shizuku or turning off USB debugging while the
holder is active no longer closes the stale trigger sockets. Reboot remains
the clean way to clear the root session and holder.

## Build

```sh
ANDROID_NDK_HOME=/path/to/android-ndk-r28c sh exploit/build.sh
cp exploit/root_payload app/src/main/assets/
cp exploit/socket_holder app/src/main/assets/
mkdir -p app/src/main/assets/profiles/x6879-160sp10
cp exploit/pwn_stage_143466 app/src/main/assets/profiles/x6879-160sp10/pwn_stage_143466
./gradlew :app:assembleRelease
```

Do not overwrite `app/src/main/assets/pwn_stage_143466`; that root asset is the
Pong (Nothing Phone 2) binary.

APK: `app/build/outputs/apk/release/app-release.apk`
(version `v1.2.4-x6879`, versionCode 22, debug signed).

## Runtime

- Use Shizuku (uid 2000 shell context). The 143466 engine requires tracefs
  mounted at `/sys/kernel/tracing` with writable `kmem/rss_stat/trigger` and
  readable/writable event control; the app sets `UAR466_SAFE_WAIT_MAP=1` and
  `UAR466_PAYLOAD_PATH`.
- 143466 has **no boot-settle wait and no CPU-load gate**; the app starts it
  as soon as Shizuku is connected, no leftover process is running, and the
  device profile matches.
- On a successful exploit the app **automatically assigns root to the selected
  SU manager**; the manager picker (Auto-detect / BakaSU / KernelSU /
  KernelSU Next / custom app) remains in the Root manager card and the manual
  "Assign root" button/step was removed.
- The Keep root alive card appears after root and starts the root-owned socket
  holder before Shizuku or USB debugging is turned off.
- `UAR466_ORACLE_DRY=1` stops after the oracle calibration/diagnostics without
  the write stages.
- A failed attempt leaves kernel state dirty; reboot before retrying. Root is
  in-memory only.

## Status

Validated on an X6879 phone: the `v1.2.1-x6879` APK's CVE-2026-143466 method
worked for the device owner. Device logs and post-root state were not captured
for this note. Automatic SU-manager handoff was added in `v1.2.2-x6879` and has
not been separately hardware-tested yet; `v1.2.3-x6879` redesigned the UI with
Material 3. `v1.2.4-x6879` removes the old 143204 method and adds the
root-owned socket holder. The X6879 engine was rebuilt with the PID marker;
the holder flow was ported from upstream's verified Pong feature but has not
been separately hardware-tested on X6879 yet. The kernel has `CONFIG_KASAN=y`
/ `CONFIG_KASAN_HW_TAGS=y`; a failed/partial run can still leave state dirty,
so reboot before retrying.
