package sh.siava.pixelxpert.xposed.modpacks.settings

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.content.res.ResourcesCompat
import io.github.libxposed.api.XposedModuleInterface
import sh.siava.pixelxpert.BuildConfig
import sh.siava.pixelxpert.R
import sh.siava.pixelxpert.xposed.XPLauncher
import sh.siava.pixelxpert.xposed.XPrefs.Xprefs
import sh.siava.pixelxpert.xposed.XposedModPack
import sh.siava.pixelxpert.xposed.annotations.SettingsModPack
import sh.siava.pixelxpert.xposed.utils.reflection.ReflectedClass
import sh.siava.pixelxpert.xposed.utils.reflection.Reflection.callMethod
import sh.siava.pixelxpert.xposed.utils.reflection.Reflection.setObjectField
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.Locale

/**
 * Adds the module's entry to the Settings homepage: a preference that opens
 * the module app when tapped, either in the Google services tile's card on the
 * new-style homepage (its own top category when that tile is missing) or
 * straight onto the top-level screen on the old one, with the alternate
 * launcher icon when A16's expressive theme is active.
 *
 * `PXInSettings` stays a static switch (the injected preference reads it from
 * the hook, and the original kept one copy for the whole process), while the
 * "new vs old homepage" and "expressive theme" discoveries are per-instance
 * exactly as before.
 */
@Suppress("RedundantThrows")
@SettingsModPack
class PXSettingsLauncher(context: Context) : XposedModPack(context) {

	private companion object {
		@JvmStatic
		private var PXInSettings = true

		// Fork-specific: the constants below place the homepage entry in the services tile's
		// card and dedupe it across adapter rebuilds; see the onCreateAdapter hook.

		/** Tags our injected entry so a later onCreateAdapter can find and replace it. */
		private const val PX_TOP_LEVEL_KEY = "pixelxpert_top_level"

		/** Tags the fallback category, which a rebuild must remove along with the entry. */
		private const val PX_TOP_LEVEL_CATEGORY_KEY = "pixelxpert_top_level_category"

		/**
		 * Mirror of androidx.preference.Preference.DEFAULT_ORDER. Inlined rather than
		 * reflected: it is a stable public API constant, compared on every insert.
		 */
		private const val PREFERENCE_DEFAULT_ORDER = Int.MAX_VALUE

		/**
		 * Exact homepage keys (case-insensitive) of the stock "Google services" tile, tried
		 * first so we latch onto that tile deterministically rather than the first key that
		 * merely contains a token. "top_level_google" is Pixel Settings' key; the others
		 * cover microG variants that replace it.
		 */
		private val SERVICES_TILE_KEY_EXACT = arrayOf("top_level_google", "top_level_microg", "top_level_gms")

		/**
		 * Fallback tokens, used only when no exact key matched and compared against whole
		 * '_'-delimited key segments rather than raw substrings. A bare "gms" token is left
		 * out on purpose: it latched onto unrelated tiles (first DFS hit wins) and inherited
		 * their card and order.
		 */
		private val SERVICES_TILE_KEY_TOKENS = arrayOf("google", "microg")
	}

	private var mNewSettings = true

	private var mExpressiveTheme = false

	// Fork-specific: state for the homepage entry dedup in the onCreateAdapter hook.
	private var mPreferenceGroupClass: Class<*>? = null

	/**
	 * The screen we last injected into. Key-based dedup is the primary guard, but it
	 * cannot run when the PreferenceGroup class fails to resolve (minified or renamed
	 * Settings); this still stops a second insert into the same screen on a repeated
	 * onCreateAdapter (config change, dual-pane re-layout).
	 */
	private var mInjectedScreen: Any? = null

	override fun onPreferenceUpdated(vararg key: String?) {
		PXInSettings = Xprefs.getBoolean("PXInSettings", true)
	}

	override fun onPackageLoaded(PRParam: XposedModuleInterface.PackageReadyParam) {
		val HomepagePreferenceClass = ReflectedClass.of("com.android.settings.widget.HomepagePreference")
		val TopLevelSettingsClass = ReflectedClass.of("com.android.settings.homepage.TopLevelSettings")
		val OnPreferenceClickListenerInterface = ReflectedClass.of(
			"androidx.preference.Preference\$OnPreferenceClickListener",
		)

		val PreferenceCategoryClass = ReflectedClass.ofIfPossible("androidx.preference.PreferenceCategory")
		val PreferenceManagerClass = ReflectedClass.ofIfPossible("androidx.preference.PreferenceManager")
		mPreferenceGroupClass = ReflectedClass.ofIfPossible("androidx.preference.PreferenceGroup").clazz

		try { // A16 expressive theme needs a different icon of PX
			val SettingsThemeHelperClass = ReflectedClass.of("com.android.settingslib.widget.SettingsThemeHelper")
			mExpressiveTheme = SettingsThemeHelperClass.callStaticMethod("isExpressiveTheme", mContext) as Boolean
		} catch (ignored: Throwable) {
		}

		TopLevelSettingsClass
			.after("getPreferenceScreenResId")
			.run { param ->
				@SuppressLint("DiscouragedApi")
				val oldResName = mContext.resources.getIdentifier("top_level_settings", "xml", mContext.packageName)

				if (param.getResult<Any?>()!!.equals(oldResName)) {
					mNewSettings = false
				}
			}

		TopLevelSettingsClass
			.before("onCreateAdapter")
			.run { param ->
				if (PXInSettings) {
					val preferenceScreen = param.args[0] ?: return@run

					// Fork-specific: onCreateAdapter can fire more than once (config changes, adapter
					// rebuilds, tablet/foldable dual-pane re-layout), and PreferenceGroup.addPreference
					// does not dedupe by key (it only logs a warning), so a plain re-insert shows a
					// second tile. Detach any earlier entry with our key first so this insert is the
					// only copy.
					val removedEntry = removePreferenceByKey(preferenceScreen, PX_TOP_LEVEL_KEY)
					// Detaching only the entry would leave the fallback category behind, empty, once per
					// rebuild that took the fallback path. Both removals must run, so no short-circuit.
					val removedCategory = removePreferenceByKey(preferenceScreen, PX_TOP_LEVEL_CATEGORY_KEY)
					val removedExisting = removedEntry || removedCategory

					// Without the PreferenceGroup class the key search above is a no-op, so fall back
					// to remembering which screen instance we already injected into.
					if (!removedExisting && mPreferenceGroupClass == null && mInjectedScreen === preferenceScreen) {
						return@run
					}

					val PXPreference = HomepagePreferenceClass.clazz!!.getConstructor(Context::class.java).newInstance(mContext)

					callMethod(PXPreference, "setKey", PX_TOP_LEVEL_KEY)
					callMethod(
						PXPreference,
						"setIcon",
						ResourcesCompat.getDrawable(
							XPLauncher.moduleResources!!,
							if (mExpressiveTheme) {
								R.mipmap.ic_launcher
							} else {
								R.drawable.ic_notification_foreground
							},
							mContext.theme,
						),
					)
					callMethod(PXPreference, "setTitle", XPLauncher.moduleResources!!.getString(R.string.app_name))

					val onClickListener = Proxy.newProxyInstance(
						OnPreferenceClickListenerInterface.clazz!!.classLoader,
						arrayOf(OnPreferenceClickListenerInterface.clazz),
						PXClickListener(),
					)

					setObjectField(PXPreference, "mOnClickListener", onClickListener)

					if (mNewSettings) {
						callMethod(PXPreference, "setSummary", XPLauncher.moduleResources!!.getString(R.string.xposed_desc))

						// Fork-specific: join the card of the top services tile (Google services, or
						// microG when it replaces it) instead of a separate block at the bottom. Cards
						// form by adjacency within a PreferenceGroup, so reusing that tile's parent and
						// following its order keeps us inside its card. The lookup and the placement are
						// each guarded: an exception escaping this before-hook breaks the Settings
						// homepage, so a failure falls through to the top-of-list category below instead.
						var servicesTile: Any? = null
						var servicesParent: Any? = null
						try {
							servicesTile = findServicesTile(preferenceScreen)
							servicesParent = servicesTile?.let { callMethod(it, "getParent") }
						} catch (t: Throwable) {
							logVerbose("PXSettingsLauncher: services tile lookup failed", t)
						}

						var placedNextToServices = false
						if (servicesParent != null) {
							try {
								// Many top-level tiles keep DEFAULT_ORDER, for which PreferenceGroup
								// assigns a sequential order at add time. Copying it would stamp us with
								// MAX_VALUE too and leave our relative order undefined, so follow only an
								// explicitly set order; otherwise stay at DEFAULT_ORDER and be appended
								// right after the tile's siblings.
								val servicesOrder = callMethod(servicesTile, "getOrder") as Int
								if (servicesOrder != PREFERENCE_DEFAULT_ORDER) {
									callMethod(PXPreference, "setOrder", servicesOrder + 1)
								}
								callMethod(servicesParent, "addPreference", PXPreference)
								placedNextToServices = true
							} catch (t: Throwable) {
								logVerbose("PXSettingsLauncher: placing next to the services tile failed", t)
							}
						}

						if (!placedNextToServices) {
							// No services tile (not loaded yet, unrecognized key) or placing beside it
							// threw: pin our own block to the very top instead. Guarded like the steps
							// above, since a throw here would escape the before-hook.
							try {
								val categoryClazz = PreferenceCategoryClass.clazz
								val managerClazz = PreferenceManagerClass.clazz

								if (categoryClazz != null && managerClazz != null) {
									val PXPreferenceCategory = categoryClazz.getConstructor(
										Context::class.java,
									).newInstance(mContext)

									callMethod(PXPreferenceCategory, "setKey", PX_TOP_LEVEL_CATEGORY_KEY)
									setObjectField(
										PXPreferenceCategory,
										"mPreferenceManager",
										managerClazz.getConstructor(Context::class.java).newInstance(mContext),
									)
									callMethod(PXPreferenceCategory, "setOrder", -1000)

									@SuppressLint("DiscouragedApi")
									val layoutID = mContext.resources.getIdentifier(
										"settingslib_preference_category_no_title",
										"layout",
										mContext.packageName,
									)

									if (layoutID != 0) {
										callMethod(PXPreferenceCategory, "setLayoutResource", layoutID)
									}

									callMethod(PXPreferenceCategory, "addPreference", PXPreference)

									callMethod(preferenceScreen, "addPreference", PXPreferenceCategory)
								} else {
									// Last resort: add straight to the screen, high in the order, so the
									// entry still appears.
									logWarn("PXSettingsLauncher: PreferenceCategory or PreferenceManager unresolved")
									callMethod(PXPreference, "setOrder", -1000)
									callMethod(preferenceScreen, "addPreference", PXPreference)
								}
							} catch (t: Throwable) {
								logWarn("PXSettingsLauncher: fallback placement failed", t)
							}
						}
					} else {
						callMethod(PXPreference, "setOrder", 9999)
						callMethod(param.args[0], "addPreference", PXPreference)
					}

					// Lets the fallback guard above recognize a repeated onCreateAdapter on this screen.
					mInjectedScreen = preferenceScreen
				}
			}
	}

	// Fork-specific: helpers for the homepage entry placement and dedup above.

	/**
	 * Finds the top services tile to sit beside. Exact keys go first so an unrelated tile
	 * whose key merely embeds a token cannot win; whole-segment token matching is the
	 * fallback.
	 */
	private fun findServicesTile(screen: Any): Any? =
		findPreferenceByExactKey(screen, *SERVICES_TILE_KEY_EXACT)
			?: findPreferenceByKeyToken(screen, *SERVICES_TILE_KEY_TOKENS)

	private fun findPreferenceByExactKey(group: Any, vararg keys: String): Any? =
		findPreferenceMatching(group) { lowerKey -> lowerKey in keys }

	/**
	 * Matches [tokens] against whole '_'-delimited key segments, so "google_settings"
	 * matches "google" while "my_googleads_x" does not.
	 */
	private fun findPreferenceByKeyToken(group: Any, vararg tokens: String): Any? =
		findPreferenceMatching(group) { lowerKey -> lowerKey.split("_").any { it in tokens } }

	/** Matches [key] case-insensitively, since the search lower-cases every key it visits. */
	private fun findPreferenceByKey(group: Any, key: String): Any? =
		findPreferenceMatching(group) { lowerKey -> key == lowerKey || key.lowercase(Locale.ROOT) == lowerKey }

	/**
	 * Depth-first search for the first preference whose lower-cased key satisfies
	 * [matches]. Returns null when nothing matches, [group] is not a PreferenceGroup, or
	 * that class did not resolve. Reflection failures (NoSuchMethodError or NPE on a
	 * minified or renamed Settings) become null so callers take their fallback instead of
	 * the exception escaping the before-hook.
	 */
	private fun findPreferenceMatching(group: Any, matches: (String) -> Boolean): Any? {
		val groupClass = mPreferenceGroupClass
		if (groupClass == null || !groupClass.isInstance(group)) {
			return null
		}

		try {
			val count = safeInt(callMethod(group, "getPreferenceCount"))
			for (i in 0 until count) {
				val pref = callMethod(group, "getPreference", i) ?: continue

				val key = callMethod(pref, "getKey")
				if (key != null && matches(key.toString().lowercase(Locale.ROOT))) {
					return pref
				}

				if (groupClass.isInstance(pref)) {
					findPreferenceMatching(pref, matches)?.let { return it }
				}
			}
		} catch (t: Throwable) {
			logWarn("PXSettingsLauncher: findPreference reflection failed", t)
			return null
		}

		return null
	}

	/**
	 * Detaches every preference keyed [key] from its parent anywhere under [screen];
	 * addPreference does not dedupe by key, so removing the prior copy is what prevents a
	 * duplicate tile. Returns true if at least one was removed. Best-effort: a reflection
	 * failure ends the search instead of escaping the hook.
	 */
	private fun removePreferenceByKey(screen: Any, key: String): Boolean {
		var removedAny = false
		// Earlier buggy inserts may have left more than one stale copy, so search again until
		// none remain. A removal that reports false ends the loop: the same copy would be found
		// again forever, hanging the Settings main thread.
		while (true) {
			val existing = findPreferenceByKey(screen, key) ?: break
			try {
				val parent = callMethod(existing, "getParent") ?: break
				if (callMethod(parent, "removePreference", existing) != true) break
				removedAny = true
			} catch (t: Throwable) {
				logWarn("PXSettingsLauncher: removePreferenceByKey failed", t)
				break
			}
		}
		return removedAny
	}

	/** A null or non-Int result (renamed or absent getPreferenceCount) reads as an empty group. */
	private fun safeInt(value: Any?): Int = value as? Int ?: 0

	inner class PXClickListener : InvocationHandler {
		/**
		 * @noinspection SuspiciousInvocationHandlerImplementation
		 */
		override fun invoke(proxy: Any?, method: Method?, args: Array<out Any>?): Any? {
			val intent = mContext.packageManager.getLaunchIntentForPackage(BuildConfig.APPLICATION_ID)
			mContext.startActivity(intent)

			return true
		}
	}
}
