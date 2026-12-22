# Infinix Note 60 5G (X6879) port

Fork of xplicit-dev/RebirthRoot for the exact X6879 firmware kernel
`6.1.157-android14-11-ga8b0b542991e-ab15601211` (X6879-16.3.0.160SP10).

## Enabled method

- **CVE-2026-143204** (`Use-After-Rebirth` TCP OOO-queue UAF) — enabled.
- **CVE-2026-143466** — disabled for this profile: the app does not ship an
  X6879 kernel profile for the 143466 engine yet. The selector still shows it;
  the app reports "Method unavailable" if it is selected.

The stock X6879 kernel is vulnerable to both fixes (source commit
`a8b0b542991e`, 2026-06-09; upstream fixes landed in September 2026). The
X6879 profile uses the 143204 chain because it is fully parameterised in the
upstream porting template and does not need tracefs event IDs.

## Target-specific values

`exploit/kernel_params.h` is filled from the **stock** `boot.img` kallsyms
(reconstructed with `vmlinux-to-elf`, base `0xffffffc008000000`) and from the
exact-config kernel BTF/DWARF:

| Item | Value |
| --- | --- |
| Kernel release | `6.1.157-android14-11-ga8b0b542991e-ab15601211` |
| `sock_rfree` | `0xffffffc008d25614` |
| `__sock_wfree` | `0xffffffc008d252d4` |
| `io_rsrc_put_work` | `0xffffffc0086c891c` |
| `io_fallback_req_func` | `0xffffffc009003584` |
| `selinux_state` | `0xffffffc00a25b820` |
| `anon_pipe_buf_ops` | `0xffffffc00910b6d0` |
| `fair_sched_class` | `0xffffffc0095d11e8` |
| `sock_ofree` | `0xffffffc008d25a14` (KCFI typeid matches destructor) |
| `task_struct` cred/sched offsets | cred 2104, sched_class 832 |
| `io_ring_ctx` | rings 16, sqes 120, sq_creds 408, sq_data 416, rsrc_put_work.func 856, fallback_work.func 1080 |
| `sk_buff` | destructor 96, cloned 126, end 212, head 216, truesize 232, users 236, fclone_ref 496 |

The kernel uses **KCFI** (`CONFIG_CFI_CLANG=y`, `CONFIG_LTO_NONE=y`), not a
ThinLTO CFI jump table; the destructor/function-pointer fields therefore hold
the direct function addresses listed above. `pwn_stage.c` was adjusted to
validate `fallback_work.work.func` against `io_fallback_req_func` instead of
the Pong-only `work1 + 8` CFI-table adjacency check. For the 6.1 memory
accounting changes, Stage B now uses the KCFI-valid `sock_ofree` destructor
instead of `sock_rfree`/`__sock_wfree`: `sock_ofree` performs a direct 32-bit
atomic subtract at `skb->sk + 0x148`, so C targets `cred->cap_effective` and D
targets `selinux_state.enforcing`.

## Build

```sh
ANDROID_NDK_HOME=/path/to/android-ndk-r28c sh exploit/build.sh
cp exploit/pwn_stage exploit/root_payload app/src/main/assets/
./gradlew :app:assembleRelease
```

APK: `app/build/outputs/apk/release/app-release.apk`
(version `v1.2-x6879`, versionCode 18, debug signed).

## Runtime

- Use Shizuku; the engine runs as uid 2000 with seccomp disabled and reads
  `/proc/slabinfo`.
- Select **CVE-2026-143204**. Wait for the 120 s boot-settle + low CPU-load
  gate before running.
- A failed attempt can leave kernel state behind; reboot before retrying.
- Root is in-memory only.

## Status

Static port only — **not tested on an X6879 phone yet**. The kernel is
`CONFIG_KASAN=y` / `CONFIG_KASAN_HW_TAGS=y`; if the runtime KASAN is active,
the UAF primitive may report or panic. First run on hardware is experimental.
