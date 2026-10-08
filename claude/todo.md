# PixelXpert fork -- Todo

## Notes & Conventions

**PUBLIC REPO -- no identifying info anywhere in `claude/`.** Never write real names, account or
GitHub handles, emails, local usernames or home-directory paths, device serials, IMEI/ICCID/phone
numbers, carrier or SIM details, IP addresses, or location. Refer to the repo as "the fork" /
`origin`; the `gh -R` value lives in `CLAUDE.md`. Use relative or placeholder paths (`boot.log`,
`/tmp/...`). Public Android build IDs (e.g. `CP3A.261005.005`) and package names are fine. Scrub
pasted logcat before saving it here. (Older pushed history already leaks some of this -- see
`claude/progress.md` Decisions.)

- **Branch model**: upstream is the community fork `Codecity001/PixelXpert` (switched 2026-10-08;
  the original repo is archived). `canary` = clean upstream mirror, never commit custom work; `patch` = all fork
  work as small logical commits (12 on the Kotlin base: 6 infra + 6 features). Rebase procedure +
  conflict policy: `docs/rebasing-on-upstream.md`.
  New fixes go in as `git commit --fixup=<sha>` so the next rebase folds them.
- **Build**: use the Nix flake (`nix run` -> APK; `nix run .#zip` -> flashable zip). The system
  `java-21-openjdk` is a JRE without `javac`, so bare `./gradlew` fails. [[nix-flake-build]]
  Compile check on the Kotlin base: `nix develop -c ./gradlew -q :app:compileDebugKotlin`.
- **CI**: `forkBuild.yml` on push to `patch` (artifacts only); a manual run on `patch` cuts a
  `canary-<N>` Release and pushes a version-bump commit to `patch` (pull afterwards). `gh` defaults to upstream -- always pass `-R` (value in `CLAUDE.md`).
- **Modpack scope**: a modpack only loads if its target package is in
  `app/src/main/resources/META-INF/xposed/scope.list` (mirror `res/values/xp_module_scope.xml`).
  [[modpack-scope-list-requirement]]
- **Reflection**: `findMethodBestMatch` THROWS on miss (never null) -- null-guards on it are dead
  code. [[xposed-findmethodbestmatch-throws]] On the Kotlin base its `vararg Class<*>` overload is an
  EXACT lookup; pass runtime arguments through the `vararg Any?` overload or `callMethod`
  (`Reflection.kt`). Be defensive against obfuscated SystemUI/quickstep
  internals: `ReflectedClass.ofIfPossible`, best-match lookups, try/catch around hook AND body.
- **Device logs**: logcat main is 256 KiB by default -- boot hook logs rotate out within ~2 min; run `adb logcat -G 16M` (resets on reboot) or read Vector's own `/data/adb/lspd/log/modules_*.log` (module load per process, whole boot). `service.sh` deliberately `killall`s systemui/launcher/dialer ~5 s after boot -- not a crash.
- **Testing**: no in-repo harness; acceptance = green Fork Build CI + an on-device check. Logging:
  `adb logcat -s "PixelXpert Lsposed Module"`; `verboseLogging` toggle adds per-hook traces.
- **Git hygiene**: record `BASE=$(git rev-parse HEAD)` at task start; never rewrite history at/below
  it; confirm before any force-push.
- **Test device** runs A17 QPR3 with a local fork build at versionCode 527 (Java; user app, KSU
  module); nothing from `kotlin-port` is installed yet. PixelXpert must have
  "System Framework" ticked in Vector, or every `@FrameworkModPack` silently never loads. Phone is
  shared with another session -- ask before flash/reboot.

## Phase 10: Upstream Kotlin rewrite sync
Ported 2026-12-05 on local branch `kotlin-port` (= `canary` + 12 commits, each compiles on its own);
NOTHING device-tested yet. Per-commit disposition, rulings, device checklist:
`claude/workstreams/kotlin-report.md`. Task plan: `docs/superpowers/plans/2026-12-05-kotlin-report.md`.
- [x] kotlin-report -- coverage analysis done 2026-12-05: drop flashlight-tile, CallVibrator, settings reorg; port the rest -- `claude/workstreams/kotlin-report.md`
- [x] Re-check `ddbcfb23` installer flow -- still `pm install -r -d`, but failures now print and retry on boot
- [ ] Push the fast-forwarded `canary` to origin -- local fast-forward to `acb7fcba` (canary-543) done 2026-12-05; blocked on user OK
- [x] kotlin-report -- infra/metadata commits carried onto new `canary` (version.properties + module.prop 543, JSONs kept at canary-527, flake SDK 37, updater URLs in `UpdateScreen.kt`, `nix run .` on `-Pchannel=canary-test`)
- [x] kotlin-report -- logging ported centrally (`HookHelper`/`ReflectedClass`, verbose flag synced in `XPrefs.setPackagePrefs`)
- [x] kotlin-report -- FORCE_STOP grant + long-swipe kill fix ported
- [x] kotlin-report -- VoLTE `addCallback` re-send ported (only that; NOT our `mCommandQueue != null` check)
- [x] kotlin-report -- settings homepage entry + Recents force close ported
- [ ] kotlin-report -- device test (ask first; checklist in the workstream), force-push over `patch` (needs explicit yes), cut `canary-544` -- `claude/workstreams/kotlin-report.md`
- [ ] Upstream PR candidates (ask the user first): screen-off kill fix, null-safe `action` in the `checkBroadcastFromSystem` hook, a method-lookup cache in `Reflection.kt` -- `claude/workstreams/kotlin-report.md`
- [ ] Decide whether to hide the in-app updater's Stable channel on the fork: it reads the canary manifest with the button always enabled, so it can offer the older published release as a downgrade (`ui/update/UpdateScreen.kt`)

## Phase 7: A17 QPR3 compatibility
- [ ] qpr3-statusbar -- VoLTE/VoWiFi verified on the Java build via `CommandQueue`; Kotlin port keeps only the `addCallback` re-send, unverified on device -- `claude/workstreams/qpr3-statusbar.md`
- [x] Fix SystemUI crash on pref change (`SBNIC` NPE) -- arrived with upstream `5749e2f1` in the rebase
- [ ] community-fork-sync -- adopted as upstream, pushed 2026-10-08; on-device smoke test pending -- `claude/workstreams/community-fork-sync.md`
- [x] Log + guard the VoLTE/VoWiFi path (`updateVoData`, `mPhoneStatusbarView` null)
- [x] Install a new fork build on the device (`canary-525`, 2026-10-08)
- [x] VoLTE/VoWiFi icons under the Compose status bar -- verified on device 2026-10-08 (local build, fixup `dcc9dccd`)
- [x] App-switch icon (`APP_SWITCH_SLOT`) on the Compose bar -- covered upstream (same `CommandQueue` route); verify on device (kotlin-report checklist)
- [x] Restore the status-bar notification icon limit on QPR3 -- covered upstream (`469b3eea`); verify on device (kotlin-report checklist)

## Phase 9: Release pipeline
- [x] Delete old `fork-v*` tags + releases; disable upstream's 8 workflows in Actions
- [x] Write the `canary-<N>` manual release workflow (`.github/workflows/forkBuild.yml`, actionlint clean)
- [x] release-pipeline -- pushed `patch`, cut `canary-525` (2026-10-08) -- `claude/workstreams/release-pipeline.md`
- [ ] Verify the release end-to-end -- server side DONE for 525 and 526; remaining: KSU manager + in-app updater offer a newer release on device (next chance: `canary-544`)
- [ ] Clean up local leftovers after the release is verified (needs user OK -- deletes branches/refs): branches `patch-scrubbed`, `patch-private`, `backup/patch-pre-codecity-rebase`, `backup/patch-scrubbed-pre-versioning`, `backup/pre-rewrite-s7`; ref `refs/compare/codecity-canary`; the detached scratch worktree under the session scratchpad (`git worktree prune` after its dir is gone). Never `git push --tags` -- 81 local tags are upstream's.

## Phase 4: Custom features (rolling)
- [ ] [BUG] Long-swipe-up kill (`FCLongSwipeEnabled`) force-stops the last app + "App Killed" toast on screen-off from the home screen. Cause: the kill check ran on any event, so the launcher's screen-off `ACTION_CANCEL` (y near 0, inferred) passed the threshold left armed by the previous swipe-home. Fixed in Java (MOVE-only + disarm on UP/CANCEL) and ported to Kotlin (`CustomNavGestures.kt` on `kotlin-port`); NOT yet installed or verified on device. User has the feature OFF meanwhile. Repro: open app, swipe home, press power -> `Force stopping <pkg> ... from pid <launcher>` in logcat.
- [ ] recents-force-close -- ported to Kotlin (`RecentsForceClose.kt` on `kotlin-port`); tile dismiss, row alignment and the custom-tab case unverified on device -- `claude/workstreams/recents-force-close.md`
- [ ] Reboot actions inline in power menu -- `modpacks/systemui/PowerMenu.kt` (`GlobalActionsDialogLite#createActionItems` after-hook); decide replace vs toggle, reuse `advancedPowerMenu` or new toggle, per-action icons. Needs brainstorm.
- [x] Updates tab repoint -- in-app updater reads this fork's `patch/latestCanary.json` for both channels (`UpdateScreen.kt` on the Kotlin base)
- [ ] Bluetooth device battery in status bar (from crDroid) -- new `@SystemUIModPack` `BluetoothBatteryIcon.kt` on the VoLTE-icon pattern in `StatusbarMods.kt`; `BluetoothDevice.getBatteryLevel()` (API 31+, -1 -> hide). Use upstream's `CommandQueue` icon route.
- [ ] QS brightness slider -- now provided by upstream (`QSBrightnessSlider.kt`); just verify on device.
- [ ] Hide launcher bottom search bar (QSB) -- `@LauncherModPack`; likely `com.android.launcher3.qsb.*` / `Hotseat` / `QsbContainerView`; default-OFF `HideLauncherSearchBar` in `ui/screens/nav_prefs.kt`. Feasibility check first.
- [ ] [BUG] Double-tap to wake does nothing -- find the consumer of `doubleTapToWake` (AOD/doze or `PhoneWindowManager`), check A17 signature drift and scope.list. Needs a device.

- [x] [BUG] APK lagged its module metadata by one build -- did NOT recur on `canary-525` (module.prop and bundled APK both 525, checked with `aapt2 dump badging`); reopen if a later build drifts
- [x] [BUG] Dead module updateJson zipUrl -- release workflow now publishes `canary-<N>/PixelXpertFork-canary-<N>.zip` and commits the bumped JSONs back
- [ ] Install-path trap: `customize.sh`/`service.sh` use `pm install -r -d`; a LOWER versionCode fails (upstream's `customize.sh` now prints the output; `service.sh` logs to `$MODDIR/install.log`). Keep versionCode monotonic above the installed build.

## Phase 8: On-device verification backlog
- [x] [BUG] `StatusIconTuner.setIgnoredIcons` NPE (getObjectField on null) on every pref load, canary-525 -- covered upstream (swallowed in `StatusIconTuner.kt`); verify on device. Whether ignored-icons actually hides icons under Compose is untested.
- [ ] [BUG] `GestureNavbarManager` BackPanelController#onMotionEvent hook NPE (getObjectField on null), canary-525, fires on back gestures -- re-check on the Kotlin build
- [x] [BUG] CallVibrator -- FIXED on device 2026-10-08 by ticking System Framework for PixelXpert in Vector (scope was missing `system`); upstream carries the system_server fix, so the fork commit was dropped in the Kotlin port.
- [x] Diagnostic logging (Java build: verbose traces + hook-callback errors seen on device 2026-10-08) -- re-verify the Kotlin port via the kotlin-report checklist. [[diagnostic-logging-system]]
- [ ] Settings homepage entry -- services tile key contains google/microg/gms (Kotlin port: on the kotlin-report checklist).
- [ ] StatusbarGestures (A17 QPR1 Scene rework branches)
- [ ] EasyUnlock (multi-version credential fallbacks)
- [ ] ScreenshotManager / ScreenRecord (param-count / version-branch hooks)
- [ ] MultiStatusbarRows (pre-15beta3 IconManager fallback)
- [ ] ScreenGestures (version detection via null checks / catch blocks)
- [ ] AppCloneEnabler -- redundant with native cloning since A15? verify before removal

## Deferred
- [x] Settings moves (Clock + Battery bar into Appearance, Network statistics into Connectivity, VoLTE force out of `dialer_prefs.xml`) -- moot: the XML pref files are gone; prefs live in `ui/screens/*.kt` + `ui/prefs/PreferenceDefaults.kt` and upstream regrouped settings itself
- [ ] `ScreenOffKeys.kt` stale "QPR1 stable" try/catch TODO -- leave until device-confirmed

## Done
- [x] Phases 1-3: fork tracking + branch strategy, Fork Build CI, repo/README cleanup (CI-green)
- [x] Phase 5: Settings UI reorg into 7 umbrellas -- superseded: dropped in the Kotlin port (upstream regrouped settings) -- `claude/workstreams/settings-reorg.md`
- [x] Phase 6 (code): app-wide leveled diagnostic logging (Java; ported to Kotlin on `kotlin-port`)
- [x] Settings homepage entry placement (`PXSettingsLauncher.java`; ported to `PXSettingsLauncher.kt` on `kotlin-port`) [[settings-homepage-entry-placement]]
- [x] Remove redundant leveled-flashlight tile (`9f29091e`) -- upstream removed it too; dropped in the Kotlin port [[flashlight-leveled-tile-redundant]]
