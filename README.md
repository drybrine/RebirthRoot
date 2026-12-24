# <img src="docs/icon.png" width="28" height="28" alt="RebirthRoot app icon"> RebirthRoot

Shizuku-based in-memory Android root front end. This fork of
[xplicit-dev/RebirthRoot](https://github.com/xplicit-dev/RebirthRoot) adds the
Infinix Note 60 5G (X6879) port and keeps the upstream Nothing Phone 2 (Pong)
engines bundled.

Release: **v1.2.3-x6879** (versionCode 21)

## Supported devices

| Device | Android build | Kernel | CVE-2026-143466 | CVE-2026-143204 |
| --- | --- | --- | --- | --- |
| Nothing Phone 2 (Pong) | B4.1-261014-1615 | `5.10.252-android12-9-00029-g6315c5776365-ab15925896` | Bundled | Bundled |
| Infinix Note 60 5G (X6879) | X6879-16.3.0.160SP10 | `6.1.157-android14-11-ga8b0b542991e-ab15601211` | Bundled, default | Bundled |

Both methods are enabled for the Pong and X6879 profiles. The X6879 porting
notes, offsets and validation status are in
[PORTING-X6879.md](PORTING-X6879.md).

## What is in this fork

- **Two exploit methods, selectable in-app**:
  - **CVE-2026-143466** (default): IPv6 `ADDRFORM` TCP UAF with the safe
    no-Oops write and PFN-verified UDS page reclaim. It needs no boot settle
    or CPU-load gate.
  - **CVE-2026-143204**: Use-After-Rebirth TCP UAF. It requires the 120 s
    boot-settle and CPU-load gate.
  The readiness card and step numbering follow the selected method.
- **X6879 6.1 engine support**: both methods were ported to X6879 160SP10.
  Its 143204 engine uses the KCFI-valid `sock_ofree` destructor for Stage B.
  The engine source validates the 6.1 `sock_ofree`, io_uring and fallback
  parameters before running.
- **Upstream Pong engines preserved**: the root
  `app/src/main/assets/pwn_stage` and `pwn_stage_143466` assets are the
  upstream 5.10 Pong binaries. X6879 engines live under
  `app/src/main/assets/profiles/x6879-160sp10/`.
- **Automatic SU-manager handoff**: after `PWN_SUCCESS`, the app automatically
  hands root to the selected SU manager. The manager picker sits in the
  "Choose root manager" card directly below the Exploit method card; there is
  no manual "Assign root" step.
- **Root status and guided flow**: the top card reports root state and offers
  Unroot & Reboot. The steps are Shizuku access, optional 143204 Device
  readiness, and Run the selected method.
- **Inline Root terminal**: available once root is active, with quick commands
  and copyable output.
- **SU-manager picker**: Auto-detect, BakaSU / ReSukiSU, KernelSU,
  KernelSU Next, or a custom installed app. Handoff uses the manager's
  `libksud.so late-load` and `native/rebirth_su.c` `su_compat`.
- **Durable logs**: device info and the selected method are written to the
  log header; the engine log is saved at
  `/data/local/tmp/rebirthroot/last_engine.log`.
- **Failures require a reboot**: a failed attempt leaves kernel state dirty.
  Root is in-memory only and disappears on reboot.

## Install

1. Download `RebirthRoot.apk` from
   [Releases](https://github.com/drybrine/RebirthRoot/releases) and install it.
2. Start Shizuku and allow RebirthRoot access (Step 1).
3. Choose an exploit method under Root status (default:
   **CVE-2026-143466**). 143466 hides the readiness card and starts
   immediately. 143204 shows Device readiness and waits for the 120 s
   boot-settle and CPU-load gate.
4. Choose the SU manager in the "Choose root manager" card below the Exploit
   method card. Auto-detect is the default; custom managers can be selected
   from the installed-app picker.
5. Tap **Exploit** in the Run step. For 143204, if readiness has not passed,
   **Exploit anyway** opens a dialog with the current boot-settle time, CPU
   load and risk. A failed attempt requires a reboot.
6. After `PWN_SUCCESS`, root is handed to the selected manager automatically.
   Open **Root terminal** from the bottom tab for a uid-0 shell.

If no SU manager is selected or detected, root stays available only through
the in-memory root shell until reboot. Shizuku must be running; a reboot
clears root and the late-loaded module.

## Supported exploit methods

- **CVE-2026-143466** (default): IPv6 `ADDRFORM` TCP UAF. A tracefs
  `mm_page_alloc` PFN oracle verifies that a mapped parent page belongs to the
  UDS spray before a child socket is closed. Early-boot calibration uses
  independent socket `memstart` probing plus continuous resprays.
- **CVE-2026-143204**: Use-After-Rebirth TCP UAF. Its race trigger leaves a
  stale request child in the out-of-order queue. The UI enforces the 120 s
  boot-settle wait and checks 1-minute CPU load before enabling the run.

## CVE background and upstream templates

CVE-2026-143204 is one of the Use-After-Rebirth bugs in the Linux TCP/IP stack
reported by Hyunwoo Kim (@v4bel). For 143204, `listen() + shutdown() +
connect()` and `connect() + connect(AF_UNSPEC) + listen()` role transitions
can leave stale request-child state, giving a use-after-free in the
out-of-order queue. Upstream commit `8cc3aef0cb19` records the socket state
when it is unhashed and blocks these transitions.

- Public research and PoC: <https://github.com/V4bel/UAR>
- Report: <https://www.openwall.com/lists/oss-security/2026/12/09/12>
- CVE record: <https://www.cve.org/CVERecord?id=CVE-2026-143204>
- 143466 CVE record: <https://www.cve.org/CVERecord?id=CVE-2026-143466>

The Android exploit files are also published upstream as standalone porting
templates with zeroed kernel parameters:

- [CVE-2026-143204 Android UAR template](https://github.com/xplicit-dev/CVE-2026-143204-UAR-Android)
- [CVE-2026-143466 Android ARM64 template](https://github.com/xplicit-dev/CVE-2026-143466-UAR-Android)

RebirthRoot's `exploit/` directory contains the filled-in parameters for the
X6879 profile; `PORTING-X6879.md` lists the symbol addresses, structure
offsets and 6.1-specific changes.

## Exploit summary

The chain is implemented in:

- `exploit/pwn_stage.c`: X6879 6.1 port of the 143204 race and Stage A/B
  escalation chain. It includes `exploit/uar_ubuntu_race.c`, which retains the
  original copyright header.
- `exploit/uar_143466_lpe.c`: X6879 143466 engine, including PFN verification,
  calibration and the safe Stage B write.
- `exploit/root_payload.c`: uid-0 root shell listener injected by the final
  stage.
- `native/rebirth_su.c` and `SuManagerSupport.java`: SU-manager feature
  configuration and handoff.
- `RebirthUserService.java` and `EngineManager.java`: run the selected engine
  through the Shizuku UserService.

1. **UAR trigger.** The 143204 race frees a request child from the
   out-of-order queue. A dual-lane race and classic-BPF socket filter widen
   the window. On X6879, `net.core.optmem_max` limits the filter, so the port
   uses a smaller filter and repeats attempts until the gate conditions are
   reached.
2. **Stage A: KASLR and credential leak.** The freed order-3 `sk_buff` page is
   reclaimed with pipe buffers to leak `anon_pipe_buf_ops` and the KASLR
   slide, then with an `io_ring_ctx` to leak `sq_creds`. The Shizuku service
   runs as uid 2000 with seccomp disabled, which makes the io_uring reclaim
   available.
3. **Stage B: capability and SELinux write.** The X6879 6.1 engine uses the
   KCFI-valid `sock_ofree` destructor. It performs a direct 32-bit atomic
   subtract at `skb->sk + KP_SOCK_OFREE_SUB_OFF` (`0x148`): target C points at
   `cred.cap_effective - 0x148` with `truesize=0x100`; target D points at
   `selinux_state - 0x148` with `truesize=1`. The bundled Pong 5.10 binary
   retains the upstream Stage B path.
4. **Root shell.** With `CAP_SYS_PTRACE` and permissive SELinux, the engine
   ptrace-injects `root_payload` into `ueventd`. The payload listens on
   `127.0.0.1:14444` and provides uid 0.
5. **Automatic handoff.** After `PWN_SUCCESS`, the app runs the selected
   manager's `libksud.so late-load` for the current KMI and calls
   `rebirth_su feature-set 0 1` to enable `su_compat`. It then runs
   `setenforce 0; getenforce; id` through `su` and updates the SELinux state.

A reboot clears the in-memory root and the late-loaded manager module.

## Build

Build the APK with the checked-in assets:

```sh
./build.sh
```

The C engines need Android NDK 28 and are not built by Gradle:

```sh
ANDROID_NDK_HOME=/path/to/android-ndk-r28c sh exploit/build.sh
cp exploit/root_payload app/src/main/assets/
mkdir -p app/src/main/assets/profiles/x6879-160sp10
cp exploit/pwn_stage app/src/main/assets/profiles/x6879-160sp10/pwn_stage
cp exploit/pwn_stage_143466 app/src/main/assets/profiles/x6879-160sp10/pwn_stage_143466
./build.sh
```

Do not copy the X6879 engine outputs over the root
`app/src/main/assets/pwn_stage` or `pwn_stage_143466` files; those two are the
Pong (Nothing Phone 2) binaries. `exploit/build.sh` prints the same copy
instructions.

The GitHub Actions workflow builds the APK from the committed assets only. It
does not compile the C engines, and release APKs are signed with the debug
keystore.

## X6879 validation status

- The X6879 CVE-2026-143466 method worked on the device owner's phone with
  `v1.2.1-x6879`; device logs and post-root state were not captured.
- X6879 CVE-2026-143204 is bundled but has no recorded hardware validation.
- Automatic SU-manager handoff was added in `v1.2.2-x6879` and has not been
  separately hardware-tested.
- `v1.2.3-x6879` moves the manager picker under the Exploit method card.
- The X6879 kernel has `CONFIG_KASAN=y` and `CONFIG_KASAN_HW_TAGS=y`; a
  failed or partial attempt can leave state dirty, so reboot before retrying.

See [PORTING-X6879.md](PORTING-X6879.md) for the full parameter table and
build/status notes.

## Credits

- [xplicit-dev/RebirthRoot](https://github.com/xplicit-dev/RebirthRoot):
  upstream app, exploit chains and documentation.
- [V4bel/UAR](https://github.com/V4bel/UAR): Hyunwoo Kim (@v4bel),
  CVE-2026-143204 and CVE-2026-143466 research and public PoC.
- [NothingOSS kernel source](https://github.com/NothingOSS/android_kernel_msm-5.10_nothing_sm8475/commit/6315c5776365b6948ed1a2531b0e268c00c16be3):
  Pong kernel and symbol reference.
- [spike0en/nothing_archive](https://github.com/spike0en/nothing_archive):
  boot-image reference.
- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku): runtime.
- [Baka-SU/BakaSU](https://github.com/Baka-SU/BakaSU): SU-manager handoff.

## Disclaimer

For learning and research on devices you own. Rooting may void warranty. Use
at your own risk.
