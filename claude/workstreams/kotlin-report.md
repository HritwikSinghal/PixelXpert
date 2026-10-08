---
name: kotlin-report
description: Re-port the fork onto upstream's Kotlin + Compose rewrite (libxposed API 102, canary-543) -- which patch commits to drop vs port to Kotlin, rebase/sync of canary, per-feature port plan with upstream file:line targets, kotlin-port branch device test checklist, force-push over patch, canary-544
status: shipped as canary-544 (device-verified); follow-ups open
---

# Re-port `patch` onto upstream's Kotlin rewrite

TL;DR -- upstream `canary` is 114 commits ahead of ours (checked 2026-12-05, upstream at
`canary-543`, ours at 527). `dc503b28` rewrote the app in Kotlin + Compose and `1f58617d` moved to
libxposed API 102; upstream now has 0 Java files, `compileSdk`/`minSdk` = 37, and no preference XML
(screens are `ui/screens/*.kt`). Every fork feature commit edits a deleted Java file, so a plain
`git rebase` only works for the infra/metadata commits; features are re-ported. Three drop outright.
Status 2026-12-05: ported on local `kotlin-port` (12 commits, each compiles); NOTHING installed or
tested on the phone yet -- see Execution log.

## Per-commit disposition (fork commit -> action)

Line refs are into `upstream/canary` as of 2026-12-05.

| Fork commit | Upstream state | Action | Size |
|---|---|---|---|
| `chore: untrack IDE/build cruft` | `.idea` etc unchanged; pytorch `.so` already deleted upstream | rebase | 0 |
| `build: point versioning and signing at this fork` | `BuildUtils.kt:15` still hardcodes upstream zip URL; `app/build.gradle.kts:65,71` signs debug with release key | re-apply both hunks + `gradle.properties`; drop the pytorch-pin comment (PyTorch removed in `787c58db`) | small |
| `build(nix): add flake` | flake has platforms 35/36 only | add `"37.0"` platform + `37.0.0` build-tools (both in the pinned nixpkgs 2026-05-29) | 2 lines |
| `ci: fork build workflow` | zip/APK names unchanged (`PXTasks.gradle.kts:65-68`) | rebase as-is | 0 |
| `fork: point module metadata, README and updater` | `UpdateFragment.java` gone | repoint `UpdateScreen.kt:77-80` to `patch/latestCanary.json`, delete upstream fallbacks `:629-630` (else a failed fetch offers upstream builds signed with a different key); `UpdateWorker.kt:64` follows. Version rule -> 543 | ~5 |
| `docs: fork maintenance notes` | fork-only | rebase; update `docs/rebasing-on-upstream.md` for Kotlin paths + the compile check (`compileDebugJavaWithJavac` -> Kotlin task) | -- |
| `feat(settings): homepage entry in services block` | still a no-title category at order 9999 (`PXSettingsLauncher.kt:104-134`), `clazz!!`, no guards | port | ~150-180 |
| `feat: remove leveled flashlight tile` | removed upstream in `dc503b28`; `HighBrightnessFlashlightTile.kt` is a different feature | DROP | 0 |
| `feat(launcher): Force close in Recents` (+fixup) | absent | port to `RecentsForceClose.kt` (`@LauncherModPack`, KSP-registered); `SwitchPref` in `nav_prefs.kt` after `RecentClearAllReposition` + `PreferenceDefaults.kt` | ~500 |
| `feat(settings): 7 umbrella categories` | superseded by `be88d93d` (12 tiles in 5 groups, `header_preferences.kt:16-141`; Theming/Icon Packs deleted) | DROP | 0 |
| `fix: load CallVibrator in system_server` | covered: `CallVibrator.kt:27` `@FrameworkModPack` (`25fb55ac`) | DROP | 0 |
| `feat(logging): leveled logging + verbose toggle` | absent: only INFO/ERROR (`Logger.kt:33-38`), silent hook misses (`HookHelper.kt:53`, `ReflectedClass.kt:154,185`) | port centrally -- single choke point `HookHelper.hookMethod` (`:82-100`); see below | ~70 |
| `fix(launcher): grant launcher FORCE_STOP` | still the A17-broken `getPackageNameByPid` check (`PackageManager.kt:94-112`) | port (launcher appId via `getPackageUid`) | ~25 |
| `fix(statusbar): VoLTE/VoWiFi on Compose bar` (+fixup) | mostly covered: `setSBIcon`/`removeSBIconSlot` (`StatusbarMods.kt:2564-2598`) use `CommandQueue` when `!isLegacyStatusBar` (`:820-823`) | port only the `addCallback` re-send (icons sent before the repository subscribes are lost) | ~15 |
| `fix(CustomNavGestures): screen-off kill` | partial: CANCEL early-returns (`CustomNavGestures.kt:133-138`) but RE-ARMS (`FCHandled = false`); kill check `:192-197` has no MOVE gate; no disarm on UP | `:134` -> `FCHandled = true`; add `action == ACTION_MOVE &&` at `:192`; disarm on UP after `:225`; offer upstream as a PR | ~5 |

## Traps found during the analysis

- VoLTE: do NOT port our `setSBIconSlot` "use CommandQueue if `mCommandQueue != null`" check --
  upstream sets `mCommandQueue` on legacy bars too, so it would reintroduce the duplicate
  `__external` icon `5b7159d2` fixed. Device check: `HomeStatusBarIconBlockListBinder` must be absent
  on QPR3, or upstream takes the legacy route.
- Recents force close: upstream `findMethodBestMatch(Class, String, vararg Class<*>)` is now an EXACT
  lookup (`Reflection.kt:129-130`); passing a concrete TaskView subclass misses `dismissTaskView`.
  Use the `vararg args: Any?` overload (`Reflection.kt:139`) or `callMethod`; keep per-attempt
  try/catch. None of our launcher hook targets (TaskMenuView, populateAndLayoutMenu, ...) appear
  upstream, so they need a device check. `XPLauncher.moduleResources` is nullable now.
- Logging: upstream's Hook Auditor (`ui/debug/HookAuditScreen.kt` -> `modpacks/allApps/HookAuditor.kt`)
  is an on-demand reflection checklist for SystemUI/framework/launcher only; it never sees real hook
  installs or callback exceptions, so it complements our warnings rather than replacing them.
  `HookId.kt:55` ids (`pxn:<pack#method:line>-><class>#<sig>`) are ready-made log context. A
  class-miss WARN in `ofIfPossible` may be noisy -- log those at VERBOSE.
- Logging port targets: `Logger.kt` companion (levels + flag), `HookHelper.kt:92,97` (wrap only
  `callback.run`, not `chain.proceed`), `HookHelper.kt:53` (method miss), `ReflectedClass.kt:154,185`
  (class miss), `:233` (gate `maybeLogHook`), `XPrefs.loadEverything` `:91-102`, `XPLauncher.kt:362-364`
  (stop swallowing `onPreferenceUpdated`), toggle in `ui/screens/misc_prefs.kt`.
- Packaging: take upstream. `customize.sh:112` still `pm install -r -d` but now prints the output and
  retries on boot, so a lower-versionCode failure is no longer silent.
- Local builds: upstream's `-Pchannel=canary-test` (`f4adf218`) keeps versionCode unchanged (no +1),
  name `canary-<N+1>-test` -- adopted for `nix run .` (see Execution log).
- Crowdin workflows are deleted upstream (`33d3278c`); `makeCanaryRelease` still triggers on pushes
  to `canary` and must stay disabled in the fork's Actions.

## Also resolved upstream (open tracker items)

- App-switch icon routes through the same `setSBIcon` (`StatusbarMods.kt:357,730`).
- QPR3 notification icon limit: `469b3eea` (+ AOD in `ce1e6de1`/`094ddc01`) -- needs device check.
- `StatusIconTuner.setIgnoredIcons` NPE: swallowed by `catch (ignored: Throwable)` (`StatusIconTuner.kt:110`).

## Implementation plan

Task-by-task plan (exact files, signatures, commands, review focus, verification):
`docs/superpowers/plans/2026-12-05-kotlin-report.md` (checkboxes ticked through Task 8 Step 4).

## Open decisions

- Upstream reports/PRs (ask the user first): the install-path hardening (ask the user how to
  offer it); the
  `XPLauncher` Application-exists race; the IMS capability callback for VoLTE/VoWiFi; `ScreenOffKeys`
  (`SystemUtils.isTorchOnInternal`) reading prefs on a binder thread under the caller's identity
  (SecurityException when shell/adb is the caller); null-safe `action` in the
  `checkBroadcastFromSystem` hook (`modpacks/android/PackageManager.kt`); `buildCanary` zip ordering
  (`app/PXTasks.gradle.kts`, `createZip` only `mustRunAfter` the APK step); the screen-off kill fix
  (first confirm it reproduces on unpatched upstream, which already early-returns on CANCEL); a
  method-lookup cache in `Reflection.kt`.
- In-app updater: its Stable channel reads the canary manifest and its button is always enabled, so
  it can offer an older build as a downgrade (`ui/update/UpdateScreen.kt`). Hide Stable on the fork,
  or leave it?

## Execution log

2026-12-05 (session 12). "Compiles" = `:app:compileDebugKotlin` exit 0 at that commit, off-device.
Nothing below has been installed or tested on the phone.

- Task 0: `backup/patch-pre-kotlin` -> `962b608f` (old Java tip, release canary-527); local `canary`
  fast-forwarded to upstream `acb7fcba` (canary-543), NOT pushed. `patch` untouched.
- Task 1: 6 infra commits carried onto `canary`. `version.properties` + `module.prop` at 543; the
  three update JSONs deliberately kept at canary-527 (a 543 entry would point KSU and the updater at
  a fork release that does not exist). `nix run .` built the APK at versionCode 543 with no
  version-file change, so the flake now passes `-Pchannel=canary-test`.
- Tasks 2-7: one commit each, in plan order; dropped as covered upstream: flashlight tile removal,
  CallVibrator system_server fix, settings reorg. Every one of the 12 commits compiles on its own.
- Task 8 Steps 1-4: rebasing doc updated; per-commit compile loop clean; four bug hunts run.

Rulings that differ from the plan:
- Verbose flag synced in `XPrefs.setPackagePrefs`, not only `loadEverything`: upstream loads the mod
  packs before the first preference fan-out, so a flag set in `loadEverything` would miss every
  hook-install trace.
- `ReflectedClass.maybeLogHook` emits through `Logger.log` when `log` or `FLAG_DEBUG_HOOKS` is set,
  `logVerbose` otherwise (the plan's text would have silenced explicit `log = true` hooks).
- A failed first `onPreferenceUpdated` logs at WARN (as the Java did), not ERROR.
- FORCE_STOP grant: app id = `uid % 100000` (`UserHandle.getAppId` is hidden API); the one-shot
  verbose trace only marks itself done while verbose is on.
- The VoLTE port is only the `addCallback` re-send (upstream already routes icons through
  `CommandQueue`).
- Homepage entry: the old-Settings branch keeps upstream's order.
- The screen-off kill fix carries no `// Fork-specific:` marker: it is meant for an upstream PR.

Bug-hunt fixes (folded into the feature commits):
- logging: the hook-callback error log is limited to the first 3 failures per hook (a hook that
  throws on every call would otherwise flood the log);
- FORCE_STOP grant: the launcher uid lookup runs with system_server's own binder identity (a
  secondary-user launcher could otherwise fail the lookup and lose the grant);
- settings entry: the fallback category gets its own key and is removed on rebuild (it was left
  behind empty); fallback placement guarded;
- Recents Force close: package read from the task's base intent first, `topActivity` only as a
  fallback (it could stop a foreign package hosted in the task, e.g. a custom tab); refuses to stop
  the launcher or the module app; a successful hook attach is logged at INFO.

Device checklist (phone is shared: ask first; record results here):
- [ ] verbose OFF: no per-hook traces; count the "Hook skipped"/"Hook NOT installed" WARN lines on a
  normal boot (downgrade the class-miss line to verbose if there are more than ~20).
- [ ] verbose ON: per-hook traces appear in the Vector module log (if VERBOSE-priority lines are
  dropped by the log sink, emit them at INFO).
- [ ] screen off from home right after swiping an app home does not kill it; a KILL_APP side swipe
  still kills.
- [ ] QPR3: exactly one VoLTE/VoWiFi icon per enabled slot after a SystemUI restart, no duplicate.
  If no icon draws, upstream's icon builder leaves `StatusBarIcon.type/shape` null (port
  `setEnumFieldIfPresent` from old commit `dcc9dccd`). App-switch icon after a SystemUI restart.
- [ ] QPR3 notification icon limit (upstream `469b3eea`).
- [ ] Settings homepage entry sits in the Google services card; no empty block at the top.
- [ ] Recents Force close kills the selected app only (also try an app showing a custom tab),
  dismisses the tile, menu closes; works through the launcher grant (`mContext` field on A17 AMS).

### Device test and release (2026-12-05)

- Pushed `canary` (canary-543) and force-pushed the port over `patch`; released `canary-544`
  (CI run succeeded; zip + APK; manifests stamped 544); flashed with `ksud module install`.
- Verified on device: SystemUI packs load at boot; VoLTE/VoWiFi icon at boot; Recents Force close
  (row, alignment, kill, tile dismiss); Settings entry next to Google services; verbose logging
  with per-hook caller location. Not verified: screen-off kill fix (feature off on the device),
  in-app updater install on KSU, QPR3 notification icon limit.
- Bug 1 (found on device, fixed in `fix(xposed): initialize when the Application already exists`):
  Vector dispatches `onPackageReady` several times per process, some on background threads. When
  the first one lands after the main thread created the Application, the `newApplication` hook
  never fires and NO pack loads (SystemUI looked stock until restarted). Evidence: SystemUI logged
  only the two hook-install lines; a thread dump showed no PixelXpert frames. Fix: initialize from
  `ActivityThread.currentApplication()` on the main thread.
- Bug 2 (fixed in the status-bar commit): IMS registered ~10 s after the icon re-send at boot, and
  upstream re-checks only on `ServiceState` changes, so the icon stayed off until a Wi-Fi toggle.
  Fix: an `ImsMmTelManager.CapabilityCallback` (via the public `ImsManager.getImsMmTelManager`;
  `createForSubscriptionId` is a system API) bound to the default voice subscription.
- Added: `waitForXprefsLoad` now logs its first failure plus a heartbeat; class-miss
  "Hook skipped" moved to verbose (SystemUI logged 23 at boot, over the ~20 rule).
- Install-path hardening (fork commit `fix(update): read the install path from private storage`):
  the module zip path now comes from the app's private storage, read once, and every root-shell
  path is quoted. Offering it upstream: ask the user how.
- Traps learned: KSU refuses all module installs while a metamodule has a staged update (reboot
  first); `buildCanary` can zip the previous APK (rerun `:app:createZip`); a worktree without
  `ReleaseKey.properties` builds debug-signed APKs (CorePatch on the device hides the mismatch);
  `!` shell commands run in the session's current directory, which may be a worktree.
