# PixelXpert fork -- Progress
> Last updated: 2026-12-05 | Session: 12

## Current state
Objective: carry a small set of custom features and Android-version fixes on top of upstream
`Codecity001/PixelXpert` (community fork with the A17 fixes; the original repo is archived), and
publish signed `canary-<N>` releases.

Upstream rewrote the app in Kotlin + Compose (libxposed API 102, `canary-543`). Local `canary` is
fast-forwarded to upstream `acb7fcba` (canary-543) but NOT pushed to origin. Local branch
`kotlin-port` = `canary` + 12 commits (6 infra, then 6 features re-ported to Kotlin); every commit
compiles on its own (`:app:compileDebugKotlin`). NOTHING in it has been installed or tested on the
phone yet. `patch` is untouched and still the published Java branch (tip `962b608f`, release
`canary-527`); `backup/patch-pre-kotlin` points at that tip. Detail: `claude/workstreams/kotlin-report.md`.
Upstream's workflows stay DISABLED in Actions. CI pushes a version commit to `patch` on every
release -- pull before working.

Version files on `kotlin-port`: `version.properties` and `module.prop` say 543; the three update JSONs
deliberately stay at `canary-527` (last published fork release) until the next release run rewrites
them (rule in `docs/rebasing-on-upstream.md`).

Device: runs a LOCAL Java build (versionCode 527 from `nix run .`, same code as release `canary-527`).
PixelXpert needs "System Framework" ticked in Vector; with it CallVibrator and Recents force-stop
work. The phone is SHARED with another session -- ask before flash/reboot/app restarts. After
`adb install`, restart SystemUI AFTER the install completes or the old hooks stay loaded.

Verified on the Java build 2026-10-08: VoLTE/VoWiFi icons on the Compose status bar (via
`CommandQueue`, see qpr3-statusbar); no StatusIconTuner NPE after a SystemUI restart. Never verified:
Recents tile dismiss + Force close row alignment; KSU/in-app updater offering a new release.
Local build numbering: on `kotlin-port`, `nix run .` passes `-Pchannel=canary-test`, so it built the
APK at versionCode 543 with no version-file change; a local build no longer collides with the next
release's versionCode (544).

| Phase | Status | Progress |
|-------|--------|----------|
| 1-3: Fork tracking, Build CI, Repo cleanup | Done | 3/3 |
| 4: Custom features (rolling) | In progress | -- |
| 5: Settings UI reorg | Superseded (upstream regrouped settings; dropped in the Kotlin port) | -- |
| 6: Diagnostic logging | Done on Java (device-verified); Kotlin port compiled, not device-tested | -- |
| 7: A17 QPR3 compatibility | In progress (VoLTE re-send ported; icon limit + app-switch covered upstream, verify on device) | -- |
| 8: On-device verification backlog | In progress | -- |
| 9: Release pipeline | Done except on-device updater check | 4/5 |
| 10: Upstream Kotlin rewrite sync | Ported locally; device test, `canary` push, force-push, `canary-544` open | 7/11 |

Workstreams in flight:
- kotlin-report -- ported on local `kotlin-port` (12 commits, each compiles); awaiting device test, `canary` push and the force-push over `patch` -- `claude/workstreams/kotlin-report.md`
- release-pipeline -- canary-525..527 released; KSU/in-app updater on-device check left (next chance: `canary-544`) -- `claude/workstreams/release-pipeline.md`
- qpr3-statusbar -- Java fix verified on device; Kotlin port keeps only the `addCallback` re-send; app-switch icon + icon limit now upstream, verify on device -- `claude/workstreams/qpr3-statusbar.md`
- recents-force-close -- ported to `RecentsForceClose.kt` with bug-hunt fixes; tile dismiss + row alignment still unverified on device -- `claude/workstreams/recents-force-close.md`
- community-fork-sync -- upstream adopted; rebase procedure in `docs/rebasing-on-upstream.md` -- `claude/workstreams/community-fork-sync.md`

## Next actions
1. Device test of `kotlin-port` (phone is shared: ask first) -- checklist in
   `claude/workstreams/kotlin-report.md`.
2. Push `canary` to origin (needs user OK).
3. Replace `patch` with `kotlin-port`: force-push with lease on `962b608f` (needs explicit user yes),
   then cut `canary-544` (manual workflow run) and pull the version commit; check KSU + the in-app
   updater offer it.
4. Upstream PR candidates (ask the user first) -- list in `claude/workstreams/kotlin-report.md`.
5. Decide whether to hide the in-app updater's Stable channel on the fork (it can offer the older
   published release as a downgrade; `ui/update/UpdateScreen.kt`).
6. Remaining canary-525 NPE: `GestureNavbarManager` BackPanelController#onMotionEvent hook (re-check
   after the switch; the Java hook is gone).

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
  the feature commits; docs + tracker updated. Nothing device-tested.
