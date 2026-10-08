# Rebasing `patch` onto upstream

TL;DR -- sync `canary` from upstream, then rebase `patch` onto it with fixups folded in and the CI
"Version update" commits dropped. Resolve conflicts with the policy table below; a feature whose file
upstream rewrote is re-ported, not merged. Re-stamp the version files once (only `version.properties`
and `module.prop` move; the update manifests keep the last published fork release), compile every
commit, then force-push after the user confirms. The result should be the same 12 logical commits on
the new upstream tip.

Written for an agent working in a fresh context. All commands run from the repo root. Remotes:
`origin` = the fork, `upstream` = `Codecity001/PixelXpert`. Always pass `-R HritwikSinghal/PixelXpert`
to `gh`, because it defaults to a non-origin remote.

## Rules that never bend

- `canary` is a clean mirror of `upstream/canary`. Never commit fork work there, and only ever
  fast-forward it.
- Only rewrite commits in `canary..patch`. Anything at or below `canary` belongs to upstream.
- A force-push of `patch` and a reset of local `patch` are destructive. State the exact range, wait
  for the user's explicit yes, and push with `--force-with-lease` pinned to the SHA you started from.
- Interactive editors are unavailable. Drive `rebase -i` only through `GIT_SEQUENCE_EDITOR`, as in
  step 3.
- The repo is public. Never write personal identifiers (names, emails, serials, home paths) into
  commits or `claude/`.

## Shape of `patch`

Each concern is one commit, in dependency order: 6 infra commits, then 8 feature/fix commits. Kotlin
paths are relative to `app/src/main/java/sh/siava/pixelxpert/`.

1. `chore: untrack IDE/build cruft` (`.gitignore`, the formerly tracked `.idea/` files and a design
   `.psd`)
2. `build: point versioning and signing at this fork` (`buildSrc/src/main/kotlin/BuildUtils.kt`
   release URL, `app/build.gradle.kts` debug signing, `gradle.properties`)
3. `build(nix): add flake for reproducible APK and zip builds` (`flake.nix`, `flake.lock`, the
   `.gitignore` Nix block, `gradlew` executable bit)
4. `ci: fork build workflow with canary-<N> releases` (`.github/workflows/forkBuild.yml`,
   `.github/dependabot.yml`)
5. `fork: point module metadata, README and updater at this fork` (`MagiskModBase/module.prop`,
   `MagiskModuleUpdate_{Full,Xposed}.json`, `latestCanary.json`, `README.md`,
   `ui/update/UpdateScreen.kt`)
6. `docs: fork maintenance notes and project tracker` (`CLAUDE.md`, `claude/`, `docs/`)
7. `feat(logging): leveled diagnostic logging with a verbose toggle` (`xposed/utils/toolkit/Logger.kt`,
   `xposed/utils/reflection/{HookHelper,ReflectedClass}.kt`, `xposed/{XPrefs,XPLauncher}.kt`, the
   `verboseLogging` toggle in `ui/screens/misc_prefs.kt`)
8. `fix(launcher): grant the launcher FORCE_STOP in system_server`
   (`xposed/modpacks/android/PackageManager.kt`)
9. `fix(CustomNavGestures): don't kill the last app on screen-off`
   (`xposed/modpacks/launcher/CustomNavGestures.kt`)
10. `fix(statusbar): re-send VoLTE/VoWiFi icons when the Compose bar subscribes`
    (`xposed/modpacks/systemui/StatusbarMods.kt`; also the IMS `CapabilityCallback` that re-checks
    the icons when IMS registers after boot)
11. `feat(settings): place the homepage entry in the top services block`
    (`xposed/modpacks/settings/PXSettingsLauncher.kt`)
12. `feat(launcher): Force close in the Recents task menu` (new
    `xposed/modpacks/launcher/RecentsForceClose.kt`, the `RecentsForceCloseEnabled` toggle in
    `ui/screens/nav_prefs.kt`)
13. `fix(xposed): initialize when the Application already exists` (`xposed/XPLauncher.kt`
    `installPackageHooks`)
14. `fix(update): read the install path from private storage` (`MainActivity.kt`,
    `util/ModuleInstaller.kt`, `ui/update/UpdateScreen.kt` `notifyInstall`)

The order matters: commits 8 and 10-12 call the `Logger.logWarn`/`logVerbose`/`isVerbose` members
that commit 7 adds; 7 and 12 both append to `ui/prefs/PreferenceDefaults.kt` and
`app/src/main/res/values/strings.xml`; 12 relies at runtime on 8's grant (no compile coupling).

Between rewrites, follow-up fixes land as `fixup! <subject>` commits (`git commit --fixup=<sha>`),
and every release adds a CI commit `Version update: canary-<N>`. The rebase below folds both away.

## Procedure

```sh
# 0. Clean start
git status --short                       # must be empty
git fetch upstream && git fetch origin
git switch patch && git merge --ff-only origin/patch   # CI pushes version commits to patch
OLD=$(git rev-parse refs/heads/patch)    # record this; it is the lease and the rollback point
MB=$(git merge-base "$OLD" canary)       # the old base, before the mirror moves

# 1. Sync the mirror (fast-forward only)
git switch canary && git merge --ff-only upstream/canary && git push origin canary
git switch patch

# 2. Preview the conflict surface: upstream changes to files our commits also touch
git diff --stat "$MB" canary -- $(git diff --name-only "$MB" "$OLD")

# 3. Rebase: fold fixups, drop CI version commits (git >= 2.45 writes "pick <sha> # <subject>")
GIT_SEQUENCE_EDITOR="sed -i -E '/^pick [0-9a-f]+ (# )?Version update: /s/^pick/drop/'" \
  git rebase -i --autosquash canary
#    On each conflict: resolve per the table below, `git add`, then `git rebase --continue`.
#    A commit that edits a file upstream deleted or rewrote: stop and read
#    "When upstream rewrites a file a feature commit patches" before resolving anything.

# 4. Re-stamp the version files once, as a fixup of the metadata commit (see the version rule below)
META=$(git log --format=%H --grep='^fork: point module metadata' canary..HEAD)
git checkout "$OLD" -- latestCanary.json MagiskModuleUpdate_Full.json MagiskModuleUpdate_Xposed.json
#    Then set CANARY_VERSION_CODE/CANARY_VERSION_NAME in version.properties and version/versionCode
#    in MagiskModBase/module.prop per the version rule, and (skip if nothing changed):
git add version.properties MagiskModBase/module.prop
git commit --fixup="$META" && git rebase --autosquash canary
```

## Conflict policy

| Files | Take | Why |
|---|---|---|
| Kotlin code (`app/src/main/java/`), `res/` | upstream's fix, then re-apply our hunk on top (usually a `Logger` call, a null guard, or our feature block) | Upstream carries the Android-version fixes; ours are small additions. If upstream rewrote the file, see the section below. |
| Preference screens `ui/screens/*.kt`, `ui/prefs/PreferenceDefaults.kt`, `res/values/strings.xml` | upstream, then re-add our entries (`git diff canary "$OLD" -- <file>` lists them) | Ours are additions only (`verboseLogging`, `RecentsForceCloseEnabled` and their strings); keep the keys unchanged so installed settings carry over. |
| `values-*/strings.xml` (translations) | upstream, unchanged | The fork does not touch translations. |
| `buildSrc/.../BuildUtils.kt`, `app/build.gradle.kts`, `gradle.properties` | upstream, then re-apply the fork hunks (release URL owner and debug signing, marked "Fork-specific"; the jvmargs heap and `org.gradle.build-cache` lines) | Versioning deliberately follows upstream so these stay small. |
| `ui/update/UpdateScreen.kt` | upstream, then re-apply ours: both channel URLs point at the fork's `patch/latestCanary.json`, and no upstream fallback URL | A fallback to upstream's manifest would offer builds signed with a different key. |
| `module.prop`, `MagiskModuleUpdate_*.json`, `latestCanary.json`, `README.md` | ours for names and URLs (`HritwikSinghal/PixelXpert`, branch `patch`), the version rule for version fields | These point the module, the updater and KSU at the fork. |
| `version.properties` | the version rule | -- |
| `.github/workflows/forkBuild.yml`, `.github/dependabot.yml`, `flake.nix`, `flake.lock`, `CLAUDE.md`, `claude/`, `docs/` | ours | Fork-only files; upstream does not have them. |
| Upstream's own workflows (`makeCanaryRelease`, `makeStableRelease`, `makeCanaryTestPackage`, `*PackageTestBuild`) | upstream, unchanged | Kept in the tree but DISABLED in the fork's Actions settings. |
| `MagiskModBase/customize.sh`, `service.sh` (packaging) | upstream | We use upstream's user-app packaging unchanged. |

New mod packs need no registration hunk: the class carries its target's annotation from
`xposed/annotations/` (`@LauncherModPack`, `@SystemUIModPack`, `@FrameworkModPack`, ...) and the
`:modPackProcessor` KSP processor generates the `ModPacks` table that `XPLauncher` walks. The target
package must also be listed in `app/src/main/resources/META-INF/xposed/scope.list`, or the pack never
loads.

Version rule -- the version files deliberately disagree after a rebase onto a higher upstream:

- `version.properties` (`CANARY_VERSION_CODE`, `CANARY_VERSION_NAME`) and `MagiskModBase/module.prop`
  (`version`, `versionCode`) take the higher of the fork's (`git show "${OLD}:version.properties"`)
  and upstream's (`git show canary:version.properties`). The release run builds
  `CANARY_VERSION_CODE + 1`, and the module's `pm install -r -d` (`MagiskModBase/customize.sh`) fails
  on a versionCode lower than the installed one.
- `latestCanary.json`, `MagiskModuleUpdate_Full.json` and `MagiskModuleUpdate_Xposed.json` stay
  exactly as in `$OLD`: they describe the LAST PUBLISHED fork release. Magisk/KernelSU read
  `MagiskModuleUpdate_Xposed.json` (`module.prop`'s `updateJson`) and the in-app updater reads
  `latestCanary.json`, both from `patch` as soon as it is pushed, and offer `zipUrl` =
  `releases/download/canary-<N>/PixelXpertFork-canary-<N>.zip`. A number the fork has not released
  yet points at a missing asset (HTTP 404). The next release run (`forkBuild.yml`, manual) rewrites
  all five files together and commits them back.

Do not make the five files agree by hand.

## When upstream rewrites a file a feature commit patches

Signs: a modify/delete conflict (our commit edits a file upstream deleted, e.g. a `.java` file that
became `.kt`), or conflict markers across most of a file. Rules learned from the Java -> Kotlin port
(upstream `canary-543`):

- Check coverage first. If upstream now does what the commit does, drop the commit and record the
  drop in the tracker. That port dropped the flashlight-tile removal, the CallVibrator system_server
  fix and the settings reorg.
- Do not resolve the conflict. Carry the commits that still apply, mark the others `drop` in the
  rebase todo (the filter script in Task 1 of `docs/superpowers/plans/2026-12-05-kotlin-report.md`
  keeps only listed subjects), then re-port each dropped feature as one new commit on top, in the
  shape-list order and with its old subject. `range-diff` will show a re-ported commit as rewritten;
  compare its behavior with the old commit by reading.
- Read the old version instead of merging it: `git show <sha>` for the commit's intent and hunks,
  `git show "${OLD}:<path>"` for the whole final file. Port the behavior onto upstream's extension
  points (the `ReflectedClass` hook DSL, `xposed/utils/reflection/Reflection.kt`, the mod-pack
  annotations) rather than transliterating the old helper calls. Keep a `backup/...` branch on `$OLD`
  so the originals stay reachable after the force-push.
- Where a port would have to guess a SystemUI, Launcher3 or system_server class or method name, keep
  the old version's names and put the item on the device checklist.
- Lookups in `Reflection.kt`: `findMethodBestMatch(clazz, name, vararg Class<*>)` delegates to
  `findMethodExact`, an EXACT lookup -- parameter types must equal the declaration's (the method may
  sit on a superclass or interface, but a subclass parameter type still misses). The
  `findMethodBestMatch(clazz, name, vararg Any?)` overload and `callMethod`/`callStaticMethod` match
  runtime argument values: exact class first, then assignable, primitives boxed. A Java best-match
  call that passed values or concrete subclasses (e.g. a `TaskView` subclass for
  `dismissTaskView(TaskView, boolean)`) ports to the `Any?` overload or `callMethod`. Kotlin binds the
  `Class` overload only when every trailing argument is a non-null `Class`; a `Class<*>?` such as
  `Int::class.javaPrimitiveType` falls through to the `Any?` overload and misses. Both throw on a
  miss, never return null.
- Mod packs load before the first preference fan-out. `XPLauncher` runs `XPrefs.setPackagePrefs`, then
  `loadModPacks` (per pack: `onPreferenceUpdated()`, then `onPackageLoaded()`, where hooks install),
  then `XPrefs.onContentProviderLoaded()`, which runs the first `XPrefs.loadEverything`. State that
  must be right while hooks install (the verbose flag) belongs in `XPrefs.setPackagePrefs`: it runs
  before `loadModPacks` on the first load and on the hot-reload path, and again on every fan-out.
- Local test builds: `nix run .` runs `:app:assembleRelease -Pchannel=canary-test`, so the APK keeps
  versionCode = `CANARY_VERSION_CODE` (no +1, name `canary-<N+1>-test`) and no version file is
  written; it never collides with the next release. `nix run .#zip` (`buildCanary -Pchannel=canary`)
  bumps and stamps the five version files like a release: restore them before committing.

## Verify before pushing

```sh
# a. Same feature content: the fork's diff vs the new base should change only where upstream did.
git range-diff "$MB".."$OLD" canary..HEAD      # carried commits map 1:1 (fixups/version commits vanish)

# b. Config files the build READS -- a silent bad merge once broke versioning with no conflict.
#    Expected: only the fork hunks, plus module.prop's version lines when the version rule moved them.
git diff canary HEAD -- version.properties buildSrc app/build.gradle.kts app/PXTasks.gradle.kts \
  gradle.properties MagiskModBase/module.prop
#    Expected: empty (the manifests still describe the last published release).
git diff "$OLD" HEAD -- latestCanary.json MagiskModuleUpdate_Full.json MagiskModuleUpdate_Xposed.json

# c. Every commit compiles on its own. Commits before the flake commit have no flake.nix and a
#    non-executable gradlew, so run the loop inside the tip's dev shell and call `sh ./gradlew`.
nix develop -c bash -c '
for c in $(git rev-list --reverse canary..HEAD); do
  git checkout -q "$c"
  sh ./gradlew -q :app:compileDebugKotlin >/dev/null 2>&1 \
    && echo "ok   $(git log --oneline -1)" || echo "FAIL $(git log --oneline -1)"
  # A build may stamp these; never carry that into the next checkout.
  git checkout -q -- version.properties MagiskModBase/module.prop latestCanary.json \
    MagiskModuleUpdate_Full.json MagiskModuleUpdate_Xposed.json
done'
git switch -q patch
```

Expected: one `ok` line per commit (14 today), no `FAIL`. Re-run after any fixup.

Then, after the user explicitly confirms the force-push:

```sh
git push --force-with-lease=refs/heads/patch:"$OLD" origin patch
```

The push triggers a "Fork Build" run. Cut a release only when asked:
`gh workflow run forkBuild.yml -R HritwikSinghal/PixelXpert --ref patch`, then
`git pull --ff-only` for the version commit it pushes back.

## Traps

- A local hook blocks Bash commands containing the word "claude". Read and edit the tracker files and
  `CLAUDE.md` with the editor tools, stage them with `git add -u` or `git add -A` after checking
  `git status --short`, and keep the word out of commit messages.
- Shell variables do not survive between separate tool calls: repeat the assignment lines from step 0
  (or use the literal SHAs) in every command that uses `$OLD`/`$MB`.
- zsh: write `"${OLD}:path"`, never `$OLD:path` (zsh reads `:a`, `:h`, ... after a variable as a
  modifier).
- If a rebase goes wrong mid-way: `git rebase --abort` restores `patch` to `$OLD`. Nothing is lost
  until the force-push.
- If the history has drifted into many small commits that `--autosquash` cannot fold, recompose it:
  build the new branch in a worktree off `canary` by replaying `git diff c^ c -- <paths>` through
  `git apply -3 --index` per group, then check the tree hash equals the old tip. `git apply` can
  silently skip a binary deletion, so add an explicit `git rm --cached` for those.
- `buildCanary` can package the PREVIOUS build's APK: `createZip` only `mustRunAfter` the APK step,
  and the APK is renamed into `app/build/outputs/apk/release/PixelXpert.apk` afterwards. For a local
  test zip run `./gradlew buildCanary -Pchannel=canary-test` and then `./gradlew :app:createZip
  -Pchannel=canary-test`, and check the APK inside the zip (`unzip -p <zip> PixelXpert.apk`). CI
  starts from a clean checkout, and its release zips have been correct.
- A worktree has no `ReleaseKey.properties` (it is git-ignored), so its release builds fall back to
  debug signing. Copy the file into the worktree before building anything meant for the phone.
- KernelSU refuses every module install ("Metamodule installation blocked") while a metamodule
  (`hybrid_mount` on the test phone) has a staged update. Reboot, then flash.

## After a rebase: device checks

Compiling proves little about hooks. On the phone (shared: ask before installs and reboots), flash
the zip with `ksud module install`, reboot, and capture `adb logcat -v threadtime -s PixelXpert:V
VectorLifecycle:V VectorModuleManager:V` to a file from boot (the default buffer rotates within
minutes). Then check:
- every hooked process logs `Loading PixelXpert version` soon after `Loaded generation` (a process
  that logs only its first hook lines did not load its packs);
- no `E PixelXpert` lines; the count of `Hook NOT installed` WARNs, read as the list of hooks that
  upstream or Android drift broke;
- VoLTE/VoWiFi icons at boot without a Wi-Fi toggle; Recents Force close; the Settings entry.
