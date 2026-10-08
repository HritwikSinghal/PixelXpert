# PixelXpert fork -- Progress
> Last updated: 2026-12-05 | Session: 12

## Current state
Objective: carry a small set of custom features and Android-version fixes on top of upstream
`Codecity001/PixelXpert` (community fork with the A17 fixes; the original repo is archived), and
publish signed `canary-<N>` releases.

The fork now runs on upstream's Kotlin + Compose rewrite (libxposed API 102). `patch` = upstream
`canary` (`acb7fcba`, canary-543, pushed to origin) + 13 fork commits (6 infra, 7 features/fixes; list
and per-commit notes in `claude/workstreams/kotlin-report.md`) + later fixes on top. Released
`canary-544` (2026-12-05), flashed through KSU and device-verified. The old Java history is kept on
local `backup/patch-pre-kotlin`. Upstream's workflows stay DISABLED in Actions. CI pushes a version
commit to `patch` on every release -- pull before working.

Device: runs release `canary-544` (module + APK, flashed via `ksud module install`). PixelXpert needs
"System Framework" ticked in Vector. CorePatch is installed as an Xposed module, so APK signature
mismatches do not block installs on this phone (do not rely on that elsewhere). The phone is SHARED
with another session -- ask before flash/reboot/app restarts. KSU refuses every module install while a
metamodule (`hybrid_mount`) has a staged update ("Metamodule installation blocked"): reboot first.

Verified on canary-544 (2026-12-05): SystemUI loads its packs at boot; VoLTE/VoWiFi icon appears at
boot without a Wi-Fi toggle; Recents Force close (row present, aligned, kills, tile dismissed);
Settings homepage entry next to Google services; verbose logging shows per-hook traces with caller.
Never verified: in-app updater install on KSU (risk: `customize.sh` replaces the APK of the app running
the install, `ModuleInstaller.kt` -- first test is `canary-545`); screen-off kill fix (long-swipe kill is
off on the device). Local builds: `nix run .` uses `-Pchannel=canary-test` (versionCode unchanged).
Local zip trap: `buildCanary` can zip the PREVIOUS build's APK; run `./gradlew :app:createZip
-Pchannel=<ch>` again afterwards (detail in `docs/rebasing-on-upstream.md`).

| Phase | Status | Progress |
|-------|--------|----------|
| 1-3: Fork tracking, Build CI, Repo cleanup | Done | 3/3 |
| 4: Custom features (rolling) | In progress | -- |
| 5: Settings UI reorg | Superseded (upstream regrouped settings; dropped in the Kotlin port) | -- |
| 6: Diagnostic logging | Done; Kotlin port device-verified on canary-544 | -- |
| 7: A17 QPR3 compatibility | VoLTE/VoWiFi done (IMS capability callback); icon limit: verify on device | -- |
| 8: On-device verification backlog | In progress | -- |
| 9: Release pipeline | Done except in-app updater install on KSU | 4/5 |
| 10: Upstream Kotlin rewrite sync | Done (canary-544 released + verified) | 11/11 |

Workstreams in flight:
- kotlin-report -- port shipped as canary-544; open follow-ups (upstream PRs, updater on KSU) -- `claude/workstreams/kotlin-report.md`
- release-pipeline -- canary-544 released; in-app updater install on KSU still untested (next: canary-545) -- `claude/workstreams/release-pipeline.md`
- qpr3-statusbar -- VoLTE/VoWiFi verified at boot on canary-544; icon limit unverified -- `claude/workstreams/qpr3-statusbar.md`
- recents-force-close -- verified on canary-544 (kills, tile dismissed, row aligned) -- `claude/workstreams/recents-force-close.md`
- community-fork-sync -- upstream adopted; rebase procedure in `docs/rebasing-on-upstream.md` -- `claude/workstreams/community-fork-sync.md`

## Next actions
1. In-app update on KSU: when the next release is out, install it from the Updates tab and watch
   logcat; if the install dies mid-way, move the APK install out of `customize.sh`'s flash-time path.
2. Upstream reports/PRs (ask the user first): the install-path hardening (ask the user how to offer
   it); `ScreenOffKeys`/`SystemUtils.isTorchOnInternal` read prefs under the
   binder caller's identity (SecurityException when adb is the caller); `checkBroadcastFromSystem`
   hook NPEs on null-action broadcasts; `XPLauncher` newApplication race; IMS capability callback;
   `buildCanary` zip ordering; screen-off kill fix (confirm it reproduces on unpatched upstream).
3. Verify on device: QPR3 notification icon limit (log shows `setMaxIconsAmount` missing on
   `NotificationIconContainer`; the QPR3 path is meant to be covered by other hooks); screen-off kill
   fix with long-swipe kill enabled.
4. Decide whether to hide the in-app updater's Stable channel on the fork (it reads the canary
   manifest and can offer an older build as a downgrade; `ui/update/UpdateScreen.kt`).
5. `CLAUDE.md` still lists deleted crowdin workflows (edit blocked by the protect hook; needs the
   user's OK).

## Decisions (durable)
- Branch model + upstream sync: rebase `patch` onto `canary` with the policy in
  `docs/rebasing-on-upstream.md` (code -> upstream + our hunks; fork metadata/CI/docs -> ours).
- Git hygiene: only fork commits ABOVE the upstream merge-base are ever rewritten; canary/upstream
  history is untouchable; force-push needs explicit confirmation.
- 2026-10-08: `patch` is kept as minimal logical commits (one per concern) so upstream rebases stay
  cheap; fixes land as `fixup!` commits and fold at the next rebase.
- 2026-10-08: tracker restructured to `todo.md` + `progress.md` + `workstreams/`; `tasks.md` folded
  into `workstreams/settings-reorg.md` and `todo.md`; `handoff.md` retired (superseded by the tracker).
- 2026-10-08: the repo is public -- no identifying info in `claude/` (rule at the top of `todo.md`).
  Known leak NOT yet fixed: older pushed revisions of the tracker contain a device serial and a local
  home path. Removing them needs a history rewrite + force-push; deferred to an explicit decision.

- 2026-10-08: switched upstream to the community fork `Codecity001/PixelXpert` and rebased our
  commits onto its `canary` (141 commits ahead of the archived original, already carrying A17 QPR
  fixes incl. the SBNIC crash fix). Rejected: cherry-picking selected commits (would leave us
  re-porting their A17 fixes indefinitely). Conflict policy: versioning/metadata/forkBuild -> ours;
  code -> theirs + our log hunks; packaging -> theirs (user app, matches how the device installs it);
  their CI workflows kept alongside ours but must stay disabled in our Actions.
- 2026-10-08: during that rebase, scrubbed the device serial and a local home path from our own
  commits (`git filter-repo --replace-text`, range canary..patch only). Old SHAs may stay fetchable
  on GitHub by hash until garbage-collected; older leaking commits outside `patch` are untouched.

- 2026-10-08: versioning now FOLLOWS UPSTREAM (buildSrc, version.properties, PXTasks,
  app/build.gradle.kts) to keep rebases cheap; our typed-VersionInfo rewrite was removed from history.
  Kept fork-only: release URL in `BuildUtils.kt` (upstream hardcodes its repo), debug builds signed
  with the debug key, forkBuild/flake reading upstream's outputs. Accepted trade-off: upstream's
  `buildCanary` chains `finalizedBy` with no ordering and stamps the APK version at configuration
  time; if "APK lags metadata by one build" recurs, fix it UPSTREAM rather than diverging.

- 2026-10-08: pushed the rewritten history (force-push of `patch`, approved) after scrubbing the
  remaining personal info; deleted all `fork-v5.1.1-*` tags + releases (approved). Upstream
  workflows disabled in Actions. In-app updater repointed at this fork's `patch/latestCanary.json`
  for both channels (fork publishes canary only).
- 2026-10-08: release model = manual `workflow_dispatch` on `patch` cuts `canary-<N>`; CI commits the
  bumped version files back to `patch` (needed so Magisk/KSU + the in-app updater see updates).
  Rejected: tag-triggered releases (the version is only known after the CI bump).
- 2026-12-05: re-port, not rebase, onto upstream's Kotlin rewrite (every fork feature commit edited
  a deleted Java file). Infra commits carried by a scripted rebase; 6 features re-ported as one
  commit each. Dropped as covered upstream: flashlight tile removal, CallVibrator system_server fix,
  the settings reorg into 7 umbrellas (upstream regrouped settings itself; the old commits stay
  reachable from `backup/patch-pre-kotlin`). Version rule: after a rebase onto a higher upstream,
  ONLY `version.properties` and `module.prop` take the higher number; the three update JSONs keep
  the last published fork release until the next release run, else KSU and the in-app updater offer
  a zip URL that 404s on the fork.

## Session log
- Sessions 1-8 (to 2026-06-21): fork setup, CI, repo cleanup, force-close, settings reorg, logging.
  Detail in `git log -p claude/progress.md` and the workstream files.
- Session 9 (2026-10-08): diagnosed the A17 QPR3 status bar breakage on-device; adopted
  Codecity001/PixelXpert as upstream, moved versioning to upstream's, scrubbed personal info from
  history, force-pushed, wrote the canary-<N> release workflow, cut `canary-525`/`canary-526`, found
  the missing Vector `system` scope, recomposed `patch` 41 -> 14 commits, wrote the rebasing doc.
- Session 10 (2026-10-08): flashed canary-526; routed VoLTE/VoWiFi via CommandQueue external icons --
  verified on device (local build). Released canary-527.
- Sessions 11-12 (2026-12-05): analyzed upstream's Kotlin rewrite (kotlin-report) and planned the
  port; fast-forwarded local `canary` to canary-543 (not pushed); built `kotlin-port` (6 infra
  carried, 6 features re-ported, 3 dropped); every commit compiles; four bug hunts, fixes folded into
  the feature commits; docs + tracker updated.
- Session 12, continued (2026-12-05): pushed `canary`, force-pushed the port over `patch`; device test
  found (a) SystemUI packs not loading on some boots (`onPackageReady` after the Application existed)
  and (b) VoLTE icon missing at boot (IMS registers ~10 s after the re-send) -- both fixed and
  verified; released and flashed canary-544; install path now read from private storage.
