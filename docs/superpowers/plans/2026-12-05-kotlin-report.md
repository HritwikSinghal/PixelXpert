# Kotlin Re-port Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Rebuild the fork's `patch` branch on upstream's Kotlin + Compose rewrite (`canary-543`), carrying the infra commits and re-porting only the fork features upstream does not already cover.

**Architecture:** A new branch `kotlin-port` is cut from the fast-forwarded `canary`. A scripted `rebase -i` carries the 6 infra/metadata commits (fixups folded, Java feature commits and CI version commits dropped). Each remaining feature is then re-written in Kotlin as one commit on upstream's own extension points (`HookHelper.hookMethod`, `ReflectedClass`, `@LauncherModPack`, `SwitchPref` screens). `patch` is replaced by `kotlin-port` only after a device test and an explicit force-push confirmation.

**Tech Stack:** Kotlin 2.2.21, AGP 9.1.0, Gradle 9.3.1, Jetpack Compose 1.12.1, libxposed API 102 (`io.github.libxposed:api:102.0.0`), KSP `:modPackProcessor`, compileSdk/minSdk/targetSdk 37, Nix flake (JDK 21).

**Spec:** `claude/workstreams/kotlin-report.md` (per-commit disposition, upstream `file:line` targets, traps). Read it first. The Java originals are read with `git show <sha>` (SHAs below); `backup/patch-pre-kotlin` keeps them reachable after the force-push.

## Global Constraints

- All output ASCII only. The repo is public: no names, emails, handles, serials, or home paths in commits or `claude/`.
- A local hook blocks Bash commands containing the word "claude": stage tracker files with `git add -u` / `git add -A` after checking `git status`, and keep the word out of commit messages.
- zsh: write git refs as `"${U}:path"`, never `$U:path` (`$U:a...` is a zsh path modifier).
- Shell variables do not persist between tool calls: prefix each command that uses `$OLD`/`$MB`/`$UP` with the assignment line from "Fixed references", or use the literal SHAs.
- `canary` is only ever fast-forwarded to `upstream/canary`. Fork work never lands there.
- Force-push of `patch`, `git reset --hard`, and branch deletion need the user's explicit "yes" in the same turn, stated in the DESTRUCTIVE ACTION format. Push with `--force-with-lease=refs/heads/patch:$OLD`.
- The test phone is shared with another session: ask before any `adb install`, reboot, or app/SystemUI restart.
- Fork-only divergence in upstream files carries a `// Fork-specific:` comment saying why.
- Hooks use upstream's DSL (`ReflectedClass.ofIfPossible(...)`, `.before/.after(name).run { param -> }`) and `sh.siava.pixelxpert.xposed.utils.reflection.Reflection.*`; never `de.robv.android.xposed.XposedHelpers`.
- Kotlin follows upstream's `.editorconfig` (tabs, ktlint style from `7be90211`).
- There is no in-repo test harness. Per-task acceptance = the task's checks + `nix develop -c ./gradlew -q :app:compileDebugKotlin` exits 0 at that commit. Device checks are collected in Task 8.
- New pref keys and defaults: `verboseLogging` = `false`, `RecentsForceCloseEnabled` = `false`.

## Fixed references (as of 2026-12-05)

```sh
OLD=962b608f23b40bc4c580555f80e7e011554b6224   # patch tip at analysis (lease + rollback point)
MB=60268ff972de7a3b9ea0280b86aae26276956bcb    # old canary = merge base
UP=acb7fcbad02ab7f1c490194978c085567748ab19    # upstream/canary analysed (canary-543)
```

Java originals: logging `22e853f3`, FORCE_STOP grant `cbac8782`, long-swipe fix `962b608f`, VoLTE `fb6da46c` + `dcc9dccd`, homepage entry `b4e9f9ea`, Recents force close `60b4daac` + `b3c2da1d` (final file: `git show "${OLD}:app/src/main/java/sh/siava/pixelxpert/xposed/modpacks/launcher/RecentsForceClose.java"`).
Dropped (upstream covers them): flashlight tile `818d7f46`, CallVibrator `b71695aa`, settings reorg `953928df` (drop pending user OK). The Task 1 rebase script drops all three. If the user wants the reorg nesting kept, add a task after Task 6 that rebuilds it on `header_preferences.kt` + `Routes.kt` (~150 lines; see the spec).

## Review Focus

1. Verbose logging OFF on a normal boot: the module log shows no per-hook traces, and class-miss/method-miss WARNs stay a short list. If a boot shows more than ~20 class-miss WARNs from `ofIfPossible` probes, downgrade that one log to verbose. (Task 2, checked in Task 8)
2. Screen off from the home screen right after swiping an app home does not force-stop that app. A KILL_APP action mapped to a left/right/two-finger swipe-up still kills. (Task 4, checked in Task 8)
3. On QPR3 after a SystemUI restart with VoLTE/VoWiFi icons enabled, exactly one icon per enabled slot is drawn, with no duplicate `__external` icon. (Task 5, checked in Task 8)
4. When the fork's update manifest is unreachable, the in-app updater and `UpdateWorker` never fall back to an upstream manifest, whose builds are signed with a different key. (Task 1)
5. Recents "Force close" stops only the selected task's package for that task's user, and its tile is dismissed. It never targets the launcher, PixelXpert itself, or another user's app. (Task 7, checked in Task 8)

---

### Task 0: Prep -- save state, sync the mirror

**Files:** none modified (branch/ref operations only)

- [x] **Step 1: Clean tree and current patch**

Run: `git status --short` -- expected: empty, or only tracker/plan files. Commit those first as `git commit --fixup=<docs-commit-sha>` on `patch` (user OK).
Run: `git fetch upstream && git fetch origin && git switch patch && git merge --ff-only origin/patch`.
If `git rev-parse patch` != `$OLD`, set `OLD` to the new tip. If `upstream/canary` != `$UP`, list `git log --oneline $UP..upstream/canary` and re-check any commit touching a file in the spec table before continuing.

- [x] **Step 2: Backup ref (non-destructive)**

Run: `git branch backup/patch-pre-kotlin "$OLD"`

- [ ] **Step 3: Fast-forward the mirror (user OK to push)** -- local fast-forward done 2026-12-05; push to origin NOT done

All upstream workflows are already `disabled_manually` in the fork's Actions (checked 2026-12-05; re-check with `gh workflow list -R HritwikSinghal/PixelXpert --all`; only "Fork Build" may be active).
Run: `git switch canary && git merge --ff-only upstream/canary && git push origin canary && git switch patch`
Expected: `git rev-parse canary` == `git rev-parse upstream/canary`.

### Task 1: Carry the infra/metadata commits onto the new canary

**Files:**
- Modify (conflict resolution): `app/build.gradle.kts:57-58,71`, `buildSrc/src/main/kotlin/BuildUtils.kt:15`, `gradle.properties`, `gradle/libs.versions.toml`, `MagiskModBase/module.prop`, `MagiskModuleUpdate_Full.json`, `MagiskModuleUpdate_Xposed.json`, `latestCanary.json`, `version.properties`, `README.md`
- Modify: `app/src/main/java/sh/siava/pixelxpert/ui/update/UpdateScreen.kt:77-80,629-630`
- Modify: `flake.nix:16-21`
- Delete: `app/src/main/java/sh/siava/pixelxpert/ui/fragments/UpdateFragment.java` (modify/delete conflict)

**Interfaces:**
- Produces: branch `kotlin-port` = `canary` + 6 commits with the old subjects: `chore: untrack IDE/build cruft`, `build: point versioning and signing at this fork`, `build(nix): add flake for reproducible APK and zip builds`, `ci: fork build workflow with canary-<N> releases`, `fork: point module metadata, README and updater at this fork`, `docs: fork maintenance notes and project tracker`.

- [x] **Step 1: Branch and run the scripted rebase**

```sh
git switch -c kotlin-port "$OLD"
SEQ=$(mktemp)
cat >"$SEQ" <<'EOF'
#!/bin/sh
# Keep only the infra/metadata commits and their fixups; drop the Java feature commits and CI version commits.
awk '
  /^(pick|fixup|squash) / {
    subj = $0; sub(/^[a-z]+ [0-9a-f]+ (# )?/, "", subj)
    while (subj ~ /^(fixup|squash|amend)! /) sub(/^[a-z]+! /, "", subj)
    if (subj !~ /^(chore: untrack IDE|build: point versioning|build\(nix\): add flake|ci: fork build workflow|fork: point module metadata|docs: fork maintenance notes)/) sub(/^[a-z]+/, "drop")
  }
  { print }' "$1" > "$1.new" && mv "$1.new" "$1"
EOF
chmod +x "$SEQ"
GIT_SEQUENCE_EDITOR="$SEQ" git rebase -i --autosquash canary
```

- [x] **Step 2: Resolve conflicts with these exact outcomes**, then `git add` + `git rebase --continue` each time:
  - `chore`: pytorch `.so` files already deleted upstream. If flagged, `git rm` them.
  - `build`: start from upstream's version of all four files, then re-apply:
    - `app/build.gradle.kts:57`: `catch (e: Exception) { logger.warn("Release keystore not loaded (${e.message}); release build will fall back to debug signing.") }`
    - remove `signingConfig = releaseSigning` from the `debug {}` block (`:71`), leaving the two-line `// Fork-specific:` comment from `0b9a4f52`.
    - `BuildUtils.kt:15`: zip URL owner -> `HritwikSinghal`, with the `// Fork-specific:` comment.
    - `gradle.properties`: keep upstream's new lines; set `-Xmx2048M` in both jvmargs; add `org.gradle.build-cache=true`.
    - `libs.versions.toml`: upstream unchanged. Drop our hunk: the PyTorch pin is dead (`787c58db`), and downgrading material/swiperefresh under Compose risks API breaks.
  - `fork: metadata`:
    - `README.md`: ours.
    - `module.prop` and the three JSONs: our names and URLs (fork repo, branch `patch`).
    - `version.properties`: `CANARY_VERSION_CODE=543`, `CANARY_VERSION_NAME=canary-543`. `module.prop`: `version=canary-543`, `versionCode=543`.
    - The three update JSONs keep the LAST FORK RELEASE values (`canary-527`/`527`, URLs to the existing fork release). Reason: until the next release run restamps them, a 543 entry would make KSU offer `releases/download/canary-543/...`, which 404s on the fork.
    - `UpdateFragment.java`: `git rm`.
  - `docs`: ours.

- [x] **Step 3: Updater repoint (amend into the metadata commit)**

In `UpdateScreen.kt`, set both `STABLE_UPDATES_URL` and `CANARY_UPDATES_URL` (`:77-80`) to `https://raw.githubusercontent.com/HritwikSinghal/PixelXpert/patch/latestCanary.json` with a `// Fork-specific:` comment (the fork publishes canary only). Delete the two upstream `main`/`master` fallback URLs in `fetchUpdateInfo` (`:629-630`), so the stable list is `listOf(STABLE_UPDATES_URL)`. Leave `PrefActions.kt:22` ("GitHubRepo") unchanged.
Commit as `git commit --fixup=<metadata-commit-sha>`, then `git rebase --autosquash canary`.

- [x] **Step 4: Flake SDK 37 (amend into the flake commit)**

In `flake.nix`: `platformVersions = [ "36" "37.0" ];`, `buildToolsVersions = [ "36.0.0" "37.0.0" ];`. Keep `aapt2BuildTools = "36.0.0"`. Update the comment to "compileSdk/minSdk/targetSdk are all 37". Both versions exist in the pinned nixpkgs (checked 2026-12-05).
Optional, in the same fixup: change the `nix run .` APK build (`flake.nix:121`) to pass `-Pchannel=canary-test`, so local builds keep versionCode 543 and stop colliding with releases. Keep it only if, after `nix run .`, `git diff --stat` shows no version-file change and `aapt2 dump badging app/build/outputs/apk/release/PixelXpert.apk | grep versionCode` shows `543`.
Commit as `git commit --fixup=<flake-commit-sha>`, then `git rebase --autosquash canary`.

- [x] **Step 5: Verify**

Run: `git log --oneline canary..HEAD`. Expected: exactly the 6 subjects above, in that order.
Run: `git grep -n "Codecity001" HEAD -- app/src/main/java/sh/siava/pixelxpert/ui/update buildSrc MagiskModBase/module.prop latestCanary.json MagiskModuleUpdate_Full.json MagiskModuleUpdate_Xposed.json`. Expected: no output (Review Focus 4).
Run: `git diff "$OLD" HEAD -- .github/workflows/forkBuild.yml CLAUDE.md docs/`. Expected: empty.
Run: `nix develop -c ./gradlew -q :app:compileDebugKotlin`. Expected: exit 0. Then `nix run .` once. Expected: APK built.

### Task 2: Leveled diagnostic logging with a verbose toggle

**Files:**
- Modify: `app/src/main/java/sh/siava/pixelxpert/xposed/utils/toolkit/Logger.kt` (companion)
- Modify: `app/src/main/java/sh/siava/pixelxpert/xposed/utils/reflection/HookHelper.kt:43-100`
- Modify: `app/src/main/java/sh/siava/pixelxpert/xposed/utils/reflection/ReflectedClass.kt:154,185,225-245`
- Modify: `app/src/main/java/sh/siava/pixelxpert/xposed/XPrefs.kt:91-102`
- Modify: `app/src/main/java/sh/siava/pixelxpert/xposed/XPLauncher.kt:358-379`
- Modify: `app/src/main/java/sh/siava/pixelxpert/ui/screens/misc_prefs.kt`, `app/src/main/java/sh/siava/pixelxpert/ui/prefs/PreferenceDefaults.kt`, `app/src/main/res/values/strings.xml`

**Interfaces:**
- Consumes: `XposedRuntime.log(priority: Int, text: String, throwable: Throwable? = null)` (`XposedRuntime.kt:137`); `HookCaller(className, methodName, line)` (`HookId.kt:16`).
- Produces (all `@JvmStatic` in `Logger.Companion`; later tasks call them):
  - `@Volatile var isVerbose: Boolean` (default `false`)
  - `fun logError(text: String, t: Throwable? = null)`, `fun logWarn(text: String, t: Throwable? = null)`, `fun logInfo(text: String, t: Throwable? = null)`
  - `fun logVerbose(text: String, t: Throwable? = null)` -- a no-op unless `isVerbose`.
  - Existing `log(...)` keeps its signature and behavior.

- [x] **Step 1: `Logger.kt`**: add the members above. Each emits through `XposedRuntime.log` at `Log.ERROR`/`WARN`/`INFO`/`VERBOSE`. No level-prefix workaround: API 102 passes the priority through.
- [x] **Step 2: `HookHelper.kt`**
  - In `hookAllMethods`, when `findMethods(...)` is empty: `Logger.logWarn("Hook NOT installed: no method '$methodName' on ${hookClass.name} -- target API may have changed")`.
  - In `hookMethod`, route both `callback.run(param)` calls through `private fun runCallback(callback: ReflectedClass.ReflectionConsumer, param: RunParam, label: String)`. It catches `Throwable`, calls `Logger.logError("Hook callback threw for $label", t)` and RETHROWS, keeping upstream's control flow. `label` = `options.id ?: "${hookMethod.declaringClass.name}#${hookMethod.name}"`.
  - Do not wrap `chain.proceed`.
- [x] **Step 3: `ReflectedClass.kt`**
  - In `runBefore`/`runAfter`, replace `val target = clazz ?: return emptySet()` with a branch that first logs `Logger.logWarn("Hook skipped: class not resolved for '${methodName ?: "<init>"}' from ${caller.className}#${caller.methodName}:${caller.line}")`.
  - In `maybeLogHook`, change the guard to `if (!log && !FLAG_DEBUG_HOOKS && !Logger.isVerbose) return`, emit through `Logger.logVerbose`, and take the location from `caller` instead of `Thread.currentThread().stackTrace[2]`.
- [x] **Step 4: `XPrefs.loadEverything`**: after `setPackagePrefs(packageName)`, set `Logger.isVerbose = Xprefs.getBoolean("verboseLogging", false)` (`Xprefs` is the `lateinit var Xprefs: ExtendedRemotePreferences` at `XPrefs.kt:41`), then `Logger.logVerbose("pref update: ${key.firstOrNull() ?: "<all>"}")`.
- [x] **Step 5: `XPLauncher.loadModPack`**
  - Replace the swallowed `catch (ignored: Throwable) {}` around the first `onPreferenceUpdated()` with `catch (t: Throwable) { Logger.logError("onPreferenceUpdated failed in ${thisClass.name}", t) }`.
  - After `runningMods.add(modInstance)`, add `Logger.logVerbose("Loaded modpack ${thisClass.simpleName}")`.
- [x] **Step 6: UI**
  - `misc_prefs.kt`: append `Category(title = R.string.diagnostics_category_title, ignore = true, children = listOf(SwitchPref(key = "verboseLogging", title = R.string.verbose_logging_title, summary = R.string.verbose_logging_summary, default = "false")))` as the last node.
  - `PreferenceDefaults.kt`: add `"verboseLogging" to "false"` in sorted position.
  - `strings.xml`: add `diagnostics_category_title`, `verbose_logging_title` and `verbose_logging_summary`, text copied verbatim from `git show 22e853f3 -- app/src/main/res/values/strings.xml`.
- [x] **Step 7: Verify**
  - Run: `git grep -n verboseLogging -- app/src/main`. Expected: hits in `XPrefs.kt`, `misc_prefs.kt`, `PreferenceDefaults.kt`.
  - Run: `nix develop -c ./gradlew -q :app:compileDebugKotlin`. Expected: exit 0.
  - Out of scope, by decision: the fork's 8 per-modpack WARN call sites. They cannot be centralized, and the callback catch covers those that fired inside hooks.
- [x] **Step 8: Commit**: `feat(logging): leveled diagnostic logging with a verbose toggle`

### Task 3: Grant the launcher FORCE_STOP in system_server

**Files:**
- Modify: `app/src/main/java/sh/siava/pixelxpert/xposed/modpacks/android/PackageManager.kt:94-112` (+ the KDoc line about the grant)

**Interfaces:**
- Consumes: `Constants.LAUNCHER_PACKAGE`; `Logger.logVerbose` (Task 2).
- Produces: nothing used by later code. Task 7's force-stop relies on this grant at runtime.

- [x] **Step 1: Implement**
  - Add `private var launcherAppId = -1` and `private fun getLauncherAppId(context: Context?): Int`. It caches `UserHandle.getAppId(context.packageManager.getPackageUid(Constants.LAUNCHER_PACKAGE, 0))`, returns -1 on any `Throwable`, and retries on the next call while -1.
  - In the `checkCallingPermission` before-hook:
    - Return early unless `param.args[0] == "android.permission.FORCE_STOP_PACKAGES"`.
    - Read `getObjectField(param.thisObject, "mContext") as Context?` and resolve the launcher appId.
    - Grant (`param.setResult(PERMISSION_GRANTED)`) only when it is not -1 and equals `UserHandle.getAppId(Binder.getCallingUid())`.
    - Log once via `logVerbose`, with both appIds.
  - This replaces upstream's `mInternal.getPackageNameByPid(...)` lookup, which fails on A17 (`cbac8782` message). Mark it `// Fork-specific:`.
- [x] **Step 2: Verify**: `nix develop -c ./gradlew -q :app:compileDebugKotlin` -> exit 0. `git grep -n getPackageNameByPid -- app/src/main` -> no hit.
- [x] **Step 3: Commit**: `fix(launcher): grant the launcher FORCE_STOP in system_server`

### Task 4: Long-swipe kill must not fire on screen-off

**Files:**
- Modify: `app/src/main/java/sh/siava/pixelxpert/xposed/modpacks/launcher/CustomNavGestures.kt:133-138,192-197,~226`

- [x] **Step 1: Implement** (three edits; line numbers as of `$UP`)
  - In the `ACTION_CANCEL` early-return block, `FCHandled = false` -> `FCHandled = true`. A cancel disarms; only `ACTION_DOWN` (`FCHandled = false`, ~`:144`) arms.
  - Add `action == MotionEvent.ACTION_MOVE &&` to the kill condition (`FCAllowed && FCLongSwipeEnabled && ...`).
  - After the `if (action == MotionEvent.ACTION_UP && swipeType != SWIPE_NONE) { ... }` block closes, add `if (action == MotionEvent.ACTION_UP) { FCHandled = true; currentFocusedTask = null }`. It sits after the side-swipe `runAction` so a mapped KILL_APP still sees `currentFocusedTask` (Review Focus 2).
  - Carry the "why" comments from `962b608f`.
- [x] **Step 2: Verify**: `nix develop -c ./gradlew -q :app:compileDebugKotlin` -> exit 0.
- [x] **Step 3: Commit**: `fix(CustomNavGestures): don't kill the last app on screen-off`. Afterwards, offer the same patch upstream as a PR (outward-facing: ask the user first).

### Task 5: Re-send VoLTE/VoWiFi icons when the Compose bar subscribes

**Files:**
- Modify: `app/src/main/java/sh/siava/pixelxpert/xposed/modpacks/systemui/StatusbarMods.kt` (after the `CommandQueueClass.afterConstruction()` hook, ~`:932-939`; constant in the companion)

**Interfaces:**
- Consumes: local `CommandQueueClass` (`:885`), `isLegacyStatusBar`, `mCommandQueue`, `VolteIconEnabled`, `VowifiIconEnabled`, `updateVoData(force: Boolean)` (`:2524`), `runOnMainThread(action: () -> Unit)` (`:2556`), `Logger.logVerbose`/`log`.

- [x] **Step 1: Implement**
  - Add companion `private const val EXTERNAL_ICON_REPOSITORY_CLASS = "com.android.systemui.statusbar.systemstatusicons.data.repository.ExternalSystemStatusIconRepository"`.
  - Add `CommandQueueClass.after("addCallback").run { param -> ... }`. It returns early when `isLegacyStatusBar`, or when `param.args[0]?.javaClass?.name?.startsWith(EXTERNAL_ICON_REPOSITORY_CLASS) != true`.
  - Otherwise it sets `mCommandQueue = param.thisObject`, calls `logVerbose(...)`, and, if either icon is enabled, runs `runOnMainThread { try { updateVoData(true) } catch (t: Throwable) { log("StatusbarMods: failed to re-send VoLTE/VoWiFi icons", t) } }`.
  - Comment the why: the repository is a callbackFlow, so icons sent before it subscribed are lost.
  - Do NOT port `setSBIconSlot`'s `mCommandQueue != null` routing or the `type`/`shape` fields from `fb6da46c`/`dcc9dccd`: upstream sets `mCommandQueue` on legacy bars too, so that would reintroduce the duplicate icon fixed in `5b7159d2` (Review Focus 3). The app-switch icon re-send stays out unless Task 8 finds it missing after a SystemUI restart.
- [x] **Step 2: Verify**: `nix develop -c ./gradlew -q :app:compileDebugKotlin` -> exit 0.
- [x] **Step 3: Commit**: `fix(statusbar): re-send VoLTE/VoWiFi icons when the Compose bar subscribes`

### Task 6: Settings homepage entry in the top services block

**Files:**
- Modify: `app/src/main/java/sh/siava/pixelxpert/xposed/modpacks/settings/PXSettingsLauncher.kt:104-134` (the `if (mNewSettings)` branch) + new private helpers in the same class

**Interfaces:**
- Consumes: `Logger.logWarn`/`logVerbose` (Task 2); behavior and constant values from `git show b4e9f9ea` (`PXSettingsLauncher.java`).
- Produces (private to the class):
  - constants `PX_TOP_LEVEL_KEY = "pixelxpert_top_level"`, `SERVICES_TILE_KEY_EXACT` (values verbatim from the Java), `SERVICES_TILE_KEY_TOKENS = arrayOf("google", "microg")`, `PREFERENCE_DEFAULT_ORDER = Int.MAX_VALUE`
  - `findServicesTile(screen: Any): Any?`, `findPreferenceByExactKey(group: Any, vararg keys: String): Any?`, `findPreferenceByKeyToken(group: Any, vararg tokens: String): Any?`, `findPreferenceByKey(group: Any, key: String): Any?`, `findPreferenceMatching(group: Any, matches: (String) -> Boolean): Any?`, `removePreferenceByKey(screen: Any, key: String): Boolean`, `safeInt(value: Any?): Int`

- [x] **Step 1: Implement**: port the Java `mNewSettings` branch and helpers onto the Kotlin class.
  - Dedup by `PX_TOP_LEVEL_KEY`, then insert next to the services tile, with the Java's fallback order when no tile matches.
  - Replace `clazz!!` in this branch with null-safe early returns that call `logWarn`.
  - Leave the old-settings `else` branch as upstream has it.
- [x] **Step 2: Verify**: `nix develop -c ./gradlew -q :app:compileDebugKotlin` -> exit 0. `git grep -n "setOrder\", 9999" -- app/src/main/java/sh/siava/pixelxpert/xposed/modpacks/settings` -> only the `else` branch.
- [x] **Step 3: Commit**: `feat(settings): place the homepage entry in the top services block`

### Task 7: Force close in the Recents task menu

**Files:**
- Create: `app/src/main/java/sh/siava/pixelxpert/xposed/modpacks/launcher/RecentsForceClose.kt`
- Modify: `app/src/main/java/sh/siava/pixelxpert/ui/screens/nav_prefs.kt` (Launcher category, after `RecentClearAllReposition` at `:36`), `app/src/main/java/sh/siava/pixelxpert/ui/prefs/PreferenceDefaults.kt`, `app/src/main/res/values/strings.xml`

**Interfaces:**
- Consumes: `@LauncherModPack` (KSP auto-registers it; no manual list), `XposedModPack(context)`, `Xprefs.getBoolean`, `XPLauncher.moduleResources!!` (nullable now; see `ClearAllButtonMod.kt:149`), `Reflection.*`, `Logger.logWarn`/`logVerbose` (Task 2). At runtime it needs Task 3's grant.
- Produces: `class RecentsForceClose(context: Context) : XposedModPack(context)`, pref key `RecentsForceCloseEnabled`.

- [x] **Step 1: Translate the class** from the final Java (`$OLD` path above, 807 lines, ~30 private helpers: `hookTaskMenu`, `injectForceCloseRow`, `buildRow`, `resolveTask`, `onForceCloseClicked`, `dismissTaskTile`, `tryDismiss`, ...). Keep the structure and the per-attempt try/catch.
  - Exact-match trap: `Reflection.findMethodBestMatch(Class, String, vararg Class<*>)` (`Reflection.kt:129`) is an EXACT lookup. Passing a concrete `TaskView` subclass misses `dismissTaskView(TaskView, boolean)`. In `tryDismiss` and every lookup that takes runtime argument classes, use the `vararg args: Any?` overload (`Reflection.kt:139`) or `callMethod`.
- [x] **Step 2: Pref + strings**
  - `nav_prefs.kt`: add `SwitchPref(key = "RecentsForceCloseEnabled", title = R.string.recents_force_close_title, default = "false", summaryOn = R.string.general_on, summaryOff = R.string.general_off)` right after the `RecentClearAllReposition` node.
  - `PreferenceDefaults.kt`: add `"RecentsForceCloseEnabled" to "false"`.
  - `strings.xml`: add `recents_force_close_title`, `recents_force_close_label` and `recents_force_close_failed`, verbatim from `git show 60b4daac -- app/src/main/res/values/strings.xml`.
  - The old `misc_prefs.xml` entry is gone. Do not add one to `misc_prefs.kt`.
- [x] **Step 3: Verify**
  - Run: `git grep -n "XposedHelpers" -- app/src/main/java/sh/siava/pixelxpert/xposed/modpacks/launcher/RecentsForceClose.kt`. Expected: no hit.
  - Run: `nix develop -c ./gradlew -q :app:compileDebugKotlin`. Expected: exit 0.
  - Run: `nix develop -c ./gradlew -q :app:kspDebugKotlin && grep -rn RecentsForceClose app/build/generated/ksp`. Expected: listed in the generated `ModPacks`.
- [x] **Step 4: Commit**: `feat(launcher): Force close in the Recents task menu`

### Task 8: Whole-branch verification, device test, ship

**Files:**
- Modify: `docs/rebasing-on-upstream.md` (shape list, compile command, no submodules, version rule for the JSONs)
- Modify: tracker files (`todo.md`, `progress.md`, `workstreams/kotlin-report.md`, `workstreams/qpr3-statusbar.md`, `workstreams/recents-force-close.md`)

- [x] **Step 1: Update the rebasing doc** (fixup of the docs commit)
  - Shape = the 6 infra commits plus Tasks 2-7 in order.
  - Compile check = `nix develop -c ./gradlew -q :app:compileDebugKotlin`.
  - Remove `git submodule update --init`: upstream has no `.gitmodules`.
  - Version rule: the update JSONs keep the last fork release until the release run restamps them.
  - Conflict policy: Kotlin paths; prefs live in `ui/screens/*.kt` + `PreferenceDefaults.kt`.
- [x] **Step 2: Every commit compiles**

```sh
for c in $(git rev-list --reverse canary..HEAD); do
  git checkout -q "$c" && nix develop -c ./gradlew -q :app:compileDebugKotlin >/dev/null 2>&1 \
    && echo "ok   $(git log --oneline -1)" || echo "FAIL $(git log --oneline -1)"
done; git switch -q kotlin-port
```
Expected: 12 `ok` lines, no `FAIL`.

- [x] **Step 3: Config sanity**: `git diff canary HEAD -- version.properties buildSrc app/build.gradle.kts app/PXTasks.gradle.kts gradle.properties MagiskModBase/module.prop`. Expected: only the fork hunks from Task 1.
- [x] **Step 4: Fresh review**: dispatch a reviewer with this plan, the spec and `git diff canary..kotlin-port`, which is the branch under review (e.g. the `evaluator` agent or `/code-review`). Fix findings as `fixup!` commits.
- [ ] **Step 5: Device test (ask the user first; the phone is shared)**
  - Build with `nix run .`. Install with `adb install -r`, then restart SystemUI and the launcher AFTER the install completes. "System Framework" must stay ticked in Vector.
  - Check each item; record results in `workstreams/kotlin-report.md`:
    - Review Focus 1-3 and 5.
    - `HomeStatusBarIconBlockListBinder` absent: if VoLTE icons draw on QPR3, it is.
    - The QPR3 notification icon limit works (upstream `469b3eea`).
    - Verbose ON shows per-hook traces.
    - Homepage entry sits in the services block.
    - Recents Force close kills and dismisses.
- [ ] **Step 6: Force-push (DESTRUCTIVE: explicit user yes required)**: state the range (`$MB..$OLD` replaced by `canary..kotlin-port`) and the backup ref, then `git push --force-with-lease=refs/heads/patch:"$OLD" origin kotlin-port:patch`. Then point local `patch` at the new history with `git switch patch && git reset --hard kotlin-port`. That reset is a second DESTRUCTIVE confirmation; `backup/patch-pre-kotlin` keeps the old tip.
- [ ] **Step 7: CI + release**: watch the "Fork Build" run (`gh run list -R HritwikSinghal/PixelXpert --workflow forkBuild.yml -L 1`). Expected: success. Cut `canary-544` only when the user asks: `gh workflow run forkBuild.yml -R HritwikSinghal/PixelXpert --ref patch`, then `git pull --ff-only`.
- [ ] **Step 8: Tracker**
  - Mark the Phase 10 items done in `todo.md`.
  - Close the upstream-covered items in Phases 7/8: app-switch icon, icon limit, StatusIconTuner NPE.
  - Rewrite `progress.md` Current state.
  - Set the workstream `status: done`.
