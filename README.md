# <img src="docs/icon.png" width="28" height="28" alt="RebirthRoot app icon"> RebirthRoot

Shizuku-based in-memory Android root front end. This fork of
[xplicit-dev/RebirthRoot](https://github.com/xplicit-dev/RebirthRoot) adds the
Infinix Note 60 5G (X6879) port, keeps the upstream Nothing Phone 2 (Pong)
engine bundled, and ships the upstream root-owned socket-holder safety feature.

Release: **v1.2.4-x6879** (versionCode 22)

## Supported devices

| Device | Android build | Kernel | CVE-2026-143466 |
| --- | --- | --- | --- |
| Nothing Phone 2 (Pong) | B4.1-261014-1615 | `5.10.252-android12-9-00029-g6315c5776365-ab15925896` | Bundled |
| Infinix Note 60 5G (X6879) | X6879-16.3.0.160SP10 | `6.1.157-android14-11-ga8b0b542991e-ab15601211` | Bundled |

CVE-2026-143466 is the only bundled method; the old CVE-2026-143204 method,
its engine sources/assets, and the in-app method selector were removed. The
X6879 porting notes, offsets, and validation status are in
[PORTING-X6879.md](PORTING-X6879.md).

## What is in this fork

- **CVE-2026-143466 only**: IPv6 `ADDRFORM` TCP UAF with the safe no-Oops
  write and PFN-verified UDS page reclaim. It needs no boot-settle wait and no
  CPU-load gate.
- **Keep root alive (socket holder)**: after a successful root, a card on Home
  can move the engine's open trigger-socket file descriptors into a detached
  uid 0 holder. Stopping Shizuku or turning off USB debugging then no longer
  closes the stale trigger sockets and panics the phone. The holder lasts
  until reboot; it is a lifetime safety feature, not an unroot.
- **X6879 6.1 engine support**: `app/src/main/assets/profiles/x6879-160sp10/pwn_stage_143466`
  is the rebuilt X6879 engine. It writes its PID to
  `/data/local/tmp/rebirthroot/pwn_stage.pid` so the socket holder can find
  the open trigger-socket descriptors.
- **Upstream Pong engine preserved**: the root
  `app/src/main/assets/pwn_stage_143466` asset is the upstream 5.10 Pong
  binary. `app/src/main/assets/socket_holder` is the shared detached holder.
- **Automatic SU-manager handoff**: after `PWN_SUCCESS`, the app automatically
  hands root to the selected SU manager from the Root manager card. The
  manager picker offers Auto-detect, BakaSU / ReSukiSU, KernelSU, KernelSU
  Next, or a custom installed app.
- **Material 3 UI and guided flow**: Shizuku access, then Run CVE-2026-143466.
  The top card reports root state and offers Unroot & Reboot.
- **Inline Root terminal**: available once root is active, with quick commands
  and copyable output.
- **Durable logs**: device info is written to the log header; the engine log
  is saved at `/data/local/tmp/rebirthroot/last_engine.log`.
- **Failures require a reboot**: a failed attempt leaves kernel state dirty.
  Root is in-memory only and disappears on reboot.

## Install and use

1. Download the APK from
   [Releases](https://github.com/drybrine/RebirthRoot/releases) or the latest
   GitHub Actions artifact and install it.
2. Start Shizuku and allow RebirthRoot access (Step 1).
3. Choose the SU manager in the **Root manager** card if Auto-detect is not
   what you want.
4. Tap **Exploit** in the Run step. A failed attempt requires a reboot.
5. After `PWN_SUCCESS`, root is handed to the selected manager automatically.
   Open **Root terminal** from the bottom tab for a uid-0 shell.
6. Before stopping Shizuku or turning off USB debugging while root is active,
   tap **Move the open trigger sockets to a root-owned holder** in the
   **Keep root alive** card. Wait for **Root-owned holder active**.

If no SU manager is selected or detected, root stays available only through
the in-memory root shell until reboot. A reboot clears root, the late-loaded
module, and the socket holder.

## CVE-2026-143466

CVE-2026-143466 is an `IPV6_ADDRFORM` Use-After-Rebirth issue in the Linux
IPv6 socket code, part of the Use-After-Rebirth research by Hyunwoo Kim
(@v4bel).

- CVE record: <https://www.cve.org/CVERecord?id=CVE-2026-143466>
- Research and public PoC: <https://github.com/V4bel/UAR>
- Android ARM64 porting template (zeroed kernel parameters):
  <https://github.com/xplicit-dev/CVE-2026-143466-UAR-Android>

The X6879 engine's filled-in parameters, symbol addresses, structure offsets,
and 6.1-specific adaptations are documented in
[PORTING-X6879.md](PORTING-X6879.md).

## Exploit summary

The chain is implemented in:

- `exploit/uar_143466_lpe.c` — X6879 143466 engine, including PFN
  verification, early-boot `memstart` calibration, capability/SELinux writes,
  and the safe ptrace root handoff.
- `exploit/kernel_params_143466.h` — X6879 160SP10 kernel addresses and
  offsets.
- `exploit/root_payload.c` — uid-0 root shell listener injected by the final
  stage.
- `exploit/socket_holder.c` — root-only fd holder. It opens the engine PID,
  duplicates the engine's `/proc/<pid>/fd` descriptors via `pidfd_getfd`,
  detaches as a session leader, lowers its OOM score, writes
  `/data/local/tmp/rebirthroot/socket_holder.active`, and sleeps until reboot.
- `native/rebirth_su.c` and `SuManagerSupport.java` — SU-manager feature
  configuration and handoff.
- `RebirthUserService.java` and `EngineManager.java` — run the engine through
  the Shizuku UserService, poll logs/markers, and expose the engine PID.

1. **Trigger.** The engine uses `IPV6_ADDRFORM` to create stale TCP child
   sockets and pairs the race with a UDS reclaim.
2. **PFN-verified reclaim and calibration.** A tracefs `mm_page_alloc` PFN
   oracle verifies that a mapped parent page belongs to the UDS spray before
   any child socket is closed. `memstart` is derived independently from
   socket-based probing, with a UDS fallback during early boot.
3. **Capability and SELinux writes.** The safe chain uses the KCFI-valid
   `sock_ofree` destructor to perform 32-bit atomic subtracts against
   `cred.cap_effective` (setting low capability bits including
   `CAP_SYS_PTRACE`) and `selinux_state.enforcing`.
4. **Root shell.** With `CAP_SYS_PTRACE` and permissive SELinux, the engine
   ptrace-injects `root_payload` into `ueventd`. The payload listens on
   `127.0.0.1:14444` and provides uid 0. The engine then stays alive for the
   socket holder and records its PID in
   `/data/local/tmp/rebirthroot/pwn_stage.pid`.
5. **Automatic handoff.** After `PWN_SUCCESS`, the app runs the selected
   manager's `libksud.so late-load` for the current KMI and calls
   `rebirth_su feature-set 0 1` to enable `su_compat`. It then runs
   `setenforce 0; getenforce; id` through `su` and updates the SELinux state.
6. **Socket holder (optional, after root).** The app starts `socket_holder`
   with the engine PID through the active root transport. The holder
   duplicates the engine's open descriptors and stays alive as uid 0 so
   Shizuku or ADB going away cannot drop the last reference to the trigger
   sockets. The app polls `socket_holder.active` and updates the card. A
   reboot is still the clean way to clear root.

## Build

Build the APK with the checked-in assets:

```sh
./build.sh
```

The C engines need Android NDK 28 and are not built by Gradle:

```sh
ANDROID_NDK_HOME=/path/to/android-ndk-r28c sh exploit/build.sh
cp exploit/root_payload app/src/main/assets/
cp exploit/socket_holder app/src/main/assets/
mkdir -p app/src/main/assets/profiles/x6879-160sp10
cp exploit/pwn_stage_143466 app/src/main/assets/profiles/x6879-160sp10/pwn_stage_143466
./build.sh
```

Do not copy the X6879 engine output over the root
`app/src/main/assets/pwn_stage_143466` file; that one is the Pong (Nothing
Phone 2) binary. `exploit/build.sh` prints the same copy instructions.

The GitHub Actions workflow builds the APK from the committed assets only. It
does not compile the C engines, and release APKs are signed with the debug
keystore.

## X6879 validation status

- The X6879 CVE-2026-143466 method worked on the device owner's phone with
  `v1.2.1-x6879`; device logs and post-root state were not captured.
- Automatic SU-manager handoff was added in `v1.2.2-x6879` and has not been
  separately hardware-tested.
- `v1.2.3-x6879` redesigned the UI with Material 3.
- `v1.2.4-x6879` removes the old CVE-2026-143204 method and adds the
  root-owned socket holder. The X6879 engine was rebuilt with the PID marker;
  the holder flow was ported from upstream's verified Pong feature but has
  not been separately hardware-tested on X6879 yet.
- The X6879 kernel has `CONFIG_KASAN=y` and `CONFIG_KASAN_HW_TAGS=y`; a
  failed or partial attempt can leave state dirty, so reboot before retrying.

See [PORTING-X6879.md](PORTING-X6879.md) for the full parameter table and
build/status notes.

## Credits

- [xplicit-dev/RebirthRoot](https://github.com/xplicit-dev/RebirthRoot):
  upstream app, socket-holder feature, exploit chains, and documentation.
- [V4bel/UAR](https://github.com/V4bel/UAR): Hyunwoo Kim (@v4bel),
  CVE-2026-143466 research and public PoC.
- [NothingOSS kernel source](https://github.com/NothingOSS/android_kernel_msm-5.10_nothing_sm8475/commit/6315c5776365b6948ed1a2531b0e268c00c16be3):
  Pong kernel and symbol reference.
- [spike0en/nothing_archive](https://github.com/spike0en/nothing_archive):
  boot-image reference.
- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku): runtime.
- [Baka-SU/BakaSU](https://github.com/Baka-SU/BakaSU): SU-manager handoff.

## Disclaimer

For learning and research on devices you own. Rooting may void warranty. Use
at your own risk.
