package sh.siava.pixelxpert.xposed.modpacks.android

import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Handler
import android.os.Looper
import io.github.libxposed.api.XposedModuleInterface
import sh.siava.pixelxpert.BuildConfig
import sh.siava.pixelxpert.Constants
import sh.siava.pixelxpert.xposed.XPrefs.Xprefs
import sh.siava.pixelxpert.xposed.XposedModPack
import sh.siava.pixelxpert.xposed.annotations.FrameworkModPack
import sh.siava.pixelxpert.xposed.utils.reflection.ReflectedClass
import sh.siava.pixelxpert.xposed.utils.reflection.Reflection.callMethod
import sh.siava.pixelxpert.xposed.utils.reflection.Reflection.getObjectField

/**
 * Patches the package manager's signature and downgrade checks behind two
 * preferences, `PM_AllowMismatchedSignature` and `PM_AllowDowngrade`, so
 * mismatched-signature updates and version downgrades can slip through for
 * testing. The hooks sit on the four framework call sites that decide those
 * questions - `PackageManagerServiceUtils.checkDowngrade` / `verifySignatures`,
 * `SigningDetails.checkCapability` and `InstallPackageHelper.doesSignatureMatchForPermissions`
 * - and are gated entirely on the two cached flags rather than re-reading the
 * preferences per call.
 *
 * Because leaving either bypass armed is a security hole, the preference
 * handler schedules a one-shot `Timer` that writes both keys back to `false`
 * five minutes after they were switched on; an empty key list (the "load
 * everything" pass) resets them immediately instead. The same pack also keeps
 * the module's own broadcasts out of `ActivityManagerService.checkBroadcastFromSystem`
 * by recognising the `BuildConfig.APPLICATION_ID + ".ACTION"` prefix, and hands
 * the launcher the `FORCE_STOP_PACKAGES` permission it needs to force-stop apps,
 * recognising the launcher by the calling uid's app-id.
 */
@FrameworkModPack
class PackageManager(context: Context) : XposedModPack(context) {

	companion object {
		private const val AUTO_DISABLE_MINUTES = 5
		private const val ALLOW_SIGNATURE_PREF = "PM_AllowMismatchedSignature"
		private const val ALLOW_DOWNGRADE_PREF = "PM_AllowDowngrade"

		const val PERMISSION = 4
		private const val PERMISSION_GRANTED = 0

		// Fork-specific: UserHandle.PER_USER_RANGE, the uid block size per Android user, so
		// app-id = uid % PER_USER_RANGE. This is exactly what the hidden UserHandle.getAppId(int)
		// computes; inlined since that method is not in the public SDK and won't compile against it.
		private const val PER_USER_RANGE = 100000

		private var PM_AllowMismatchedSignature = false
		private var PM_AllowDowngrade = false
	}

	// Fork-specific: launcher app-id cache for the FORCE_STOP_PACKAGES grant; -1 until resolved, so a
	// failed lookup is retried on the next check. Binder threads race on these two fields without a
	// lock because a lost update only costs a repeated lookup or log line.
	@Volatile
	private var launcherAppId = -1

	@Volatile
	private var forceStopGrantLogged = false

	/**
	 * Resolves and caches the launcher's app-id from [context]'s package manager. Callers pass
	 * ActivityManagerService's own `mContext` (always valid in system_server) rather than this
	 * pack's context, which is unreliable in the framework scope. Returns -1 when the lookup fails,
	 * in which case the FORCE_STOP_PACKAGES grant is skipped rather than granted blindly.
	 */
	private fun getLauncherAppId(context: Context?): Int {
		if (launcherAppId == -1 && context != null) {
			// This runs on the caller's binder thread, so look up as system_server: a launcher running as
			// a secondary user would otherwise be refused this user-0 query and the grant would drop.
			val token = Binder.clearCallingIdentity()
			try {
				launcherAppId = context.packageManager.getPackageUid(Constants.LAUNCHER_PACKAGE, 0) % PER_USER_RANGE
			} catch (ignored: Throwable) {
			} finally {
				Binder.restoreCallingIdentity(token)
			}
		}
		return launcherAppId
	}

	override fun onPreferenceUpdated(vararg key: String?) {
		PM_AllowMismatchedSignature = Xprefs.getBoolean(ALLOW_SIGNATURE_PREF, false)
		PM_AllowDowngrade = Xprefs.getBoolean(ALLOW_DOWNGRADE_PREF, false)

		if (PM_AllowDowngrade || PM_AllowMismatchedSignature) {
			if (key.isEmpty()) {
				disablePMMods()
			} else if (key[0].equals(ALLOW_SIGNATURE_PREF) || key[0].equals(ALLOW_DOWNGRADE_PREF)) {
				Handler(Looper.getMainLooper()).postDelayed(
					{ disablePMMods() },
					AUTO_DISABLE_MINUTES * 60000L,
				)
			}
		}
	}

	private fun disablePMMods() {
		Xprefs.edit()
			.putBoolean(ALLOW_SIGNATURE_PREF, false)
			.putBoolean(ALLOW_DOWNGRADE_PREF, false)
			.apply()
	}

	override fun onPackageLoaded(PRParam: XposedModuleInterface.PackageReadyParam) {
		try {
			val InstallPackageHelperClass = ReflectedClass.of("com.android.server.pm.InstallPackageHelper")
			val PackageManagerServiceUtilsClass = ReflectedClass.of("com.android.server.pm.PackageManagerServiceUtils")
			val SigningDetailsClass = ReflectedClass.of("android.content.pm.SigningDetails")

			try {
				val ActivityManagerServiceClass = ReflectedClass.of("com.android.server.am.ActivityManagerService")

				ActivityManagerServiceClass
					.before("checkBroadcastFromSystem")
					.run { param ->
						val action = (param.args[0] as Intent).action

						//noinspection DataFlowIssue
						if (action!!.startsWith(BuildConfig.APPLICATION_ID + ".ACTION")) {
							param.setResult(null)
						}
					}

				// Fork-specific: match the launcher by calling app-id instead of upstream's calling-pid to
				// package-name lookup through ActivityManagerInternal (mInternal), which no longer resolves
				// the launcher on A17, so the grant silently dropped and the launcher's force-stop features
				// failed with a SecurityException. The calling uid's app-id is stable across versions and users.
				ActivityManagerServiceClass
					.before("checkCallingPermission")
					.run { param ->
						try {
							// Runs on every permission check in system_server: leave everything else untouched.
							if ("android.permission.FORCE_STOP_PACKAGES" != param.args[0]) return@run

							val amsContext = getObjectField(param.thisObject, "mContext") as Context?
							val appId = getLauncherAppId(amsContext)
							val callingAppId = Binder.getCallingUid() % PER_USER_RANGE

							// Flip the guard only while verbose is on, so enabling it later still logs once.
							if (!forceStopGrantLogged && isVerbose) {
								forceStopGrantLogged = true
								logVerbose(
									"PackageManager: FORCE_STOP check seen -- launcherAppId=$appId " +
										"callingAppId=$callingAppId amsContext=${amsContext != null}",
								)
							}

							if (appId != -1 && callingAppId == appId) {
								param.setResult(PERMISSION_GRANTED)
							}
						} catch (ignored: Throwable) {
						}
					}
			} catch (ignored: Throwable) {
			}

			PackageManagerServiceUtilsClass
				.before("checkDowngrade")
				.run { param ->
					if (PM_AllowDowngrade) {
						param.setResult(null)
					}
				}

			SigningDetailsClass
				.before("checkCapability")
				.run { param ->
					if (PM_AllowMismatchedSignature && !param.args[1]!!.equals(PERMISSION)) {
						param.setResult(true)
					}
				}

			PackageManagerServiceUtilsClass
				.before("verifySignatures")
				.run { param ->
					try {
						if (PM_AllowMismatchedSignature &&
							callMethod(
								callMethod(param.args[0], "getSigningDetails"),
								"getSignatures",
							) != null
						) {
							param.setResult(true)
						}
					} catch (ignored: Throwable) {
					}
				}

			InstallPackageHelperClass
				.before("doesSignatureMatchForPermissions")
				.run { param ->
					try {
						if (PM_AllowMismatchedSignature &&
							callMethod(param.args[1], "getPackageName") == param.args[0] &&
							(callMethod(param.args[1], "getBaseApkPath") as String).startsWith("/data")
						) {
							param.setResult(true)
						}
					} catch (ignored: Throwable) {
					}
				}
		} catch (ignored: Throwable) {
		}
	}
}
