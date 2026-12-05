package sh.siava.pixelxpert.xposed.utils.toolkit

import android.util.Log
import sh.siava.pixelxpert.xposed.XposedRuntime

/**
 * Single logging funnel for everything on the Xposed side.
 *
 * Lines go through the libxposed `XposedInterface.log` handle, which is the
 * only sink available to a module targeting API 102. Before the framework has
 * attached an interface, or while a retired generation is being torn down, it
 * falls back to logcat instead of losing the message.
 *
 * Members are `static` and
 * [sh.siava.pixelxpert.xposed.XposedModPack] *extends* this class, so call
 * sites across the mod packs read as a bare `log(...)`.
 */
open class Logger {

	companion object {
		@JvmField
		var TAG: String = "PixelXpert"

		/**
		 * Gate for [logVerbose] and the per-hook install traces, synced from the
		 * `verboseLogging` pref by [sh.siava.pixelxpert.xposed.XPrefs.setPackagePrefs].
		 *
		 * Fork-specific: volatile because the pref load and change paths write it
		 * while hooks read it on whichever thread they fire on.
		 */
		@JvmStatic
		@Volatile
		var isVerbose: Boolean = false

		/**
		 * Logs [text], and [t] when given, to the framework log.
		 *
		 * [text] is skipped when blank so [log]'s `t`-only form emits a single
		 * stack-trace entry rather than an empty line beside it.
		 */
		@JvmStatic
		@Synchronized
		@JvmOverloads
		fun log(text: String, t: Throwable? = null) {
			if (t == null) {
				XposedRuntime.log(Log.INFO, text)
			} else {
				XposedRuntime.log(Log.ERROR, text, t)
			}
		}

		@JvmStatic
		@Synchronized
		fun log(t: Throwable) {
			log("", t)
		}

		// Fork-specific: explicit levels, because [log] picks INFO or ERROR from
		// whether a throwable is attached, which cannot express "hook not
		// installed" (WARN) or opt-in tracing (VERBOSE) in a user's logcat.

		/** A feature or hook failed in a way that breaks it. Always emitted. */
		@JvmStatic
		@Synchronized
		@JvmOverloads
		fun logError(text: String, t: Throwable? = null) {
			XposedRuntime.log(Log.ERROR, text, t)
		}

		/** A hook did not install, or a feature was skipped or left on defaults. Always emitted. */
		@JvmStatic
		@Synchronized
		@JvmOverloads
		fun logWarn(text: String, t: Throwable? = null) {
			XposedRuntime.log(Log.WARN, text, t)
		}

		/** Coarse lifecycle information. Always emitted. */
		@JvmStatic
		@Synchronized
		@JvmOverloads
		fun logInfo(text: String, t: Throwable? = null) {
			XposedRuntime.log(Log.INFO, text, t)
		}

		/** Fine-grained tracing; a no-op unless [isVerbose]. */
		@JvmStatic
		@Synchronized
		@JvmOverloads
		fun logVerbose(text: String, t: Throwable? = null) {
			if (!isVerbose) return
			XposedRuntime.log(Log.VERBOSE, text, t)
		}
	}
}
