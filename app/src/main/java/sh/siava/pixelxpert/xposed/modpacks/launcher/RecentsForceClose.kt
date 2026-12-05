package sh.siava.pixelxpert.xposed.modpacks.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import io.github.libxposed.api.XposedModuleInterface
import sh.siava.pixelxpert.BuildConfig
import sh.siava.pixelxpert.R
import sh.siava.pixelxpert.xposed.XPLauncher
import sh.siava.pixelxpert.xposed.XPrefs.Xprefs
import sh.siava.pixelxpert.xposed.XposedModPack
import sh.siava.pixelxpert.xposed.annotations.LauncherModPack
import sh.siava.pixelxpert.xposed.utils.reflection.ReflectedClass
import sh.siava.pixelxpert.xposed.utils.reflection.Reflection.callMethod
import sh.siava.pixelxpert.xposed.utils.reflection.Reflection.findMethodBestMatch
import sh.siava.pixelxpert.xposed.utils.reflection.Reflection.getObjectField
import java.lang.reflect.Field

/**
 * Adds an opt-in "Force close" row to the Android Recents (Overview) task menu.
 *
 * This mod is intentionally defensive: every quickstep class/field/method lookup is
 * null-guarded and every injection/click path is wrapped in try/catch(Throwable) so that a
 * launcher update that shifts internals can, at worst, omit the row -- it can never crash the
 * launcher.
 */
@LauncherModPack
class RecentsForceClose(context: Context) : XposedModPack(context) {
	// quickstep internals are obfuscated; resolved once lazily by type and cached.
	private var mTaskViewFieldName: String? = null

	override fun onPreferenceUpdated(vararg key: String?) {
		enabled = Xprefs.getBoolean("RecentsForceCloseEnabled", false)
	}

	override fun onPackageLoaded(PRParam: XposedModuleInterface.PackageReadyParam) {
		// The task menu is one of two quickstep classes depending on launcher version/form factor, and
		// BOTH can be present in the dex at once: the older full-width TaskMenuView often lingers beside
		// TaskMenuViewWithArrow (the arrow/bubble menu that actually renders on modern Pixels). So hook
		// each independently instead of picking one -- whichever class is shown will fire, and the other
		// hook is a harmless no-op. The injected-row dedupe guard prevents any double injection.
		//
		// Each class also builds its option rows via a different method, so for each we try the known
		// candidates in order and attach to the FIRST that exists (its hook-handle set is non-empty),
		// which both avoids hooking two methods on the same class and pinpoints launcher shifts in-log.
		hookTaskMenu(
			"com.android.quickstep.views.TaskMenuView",
			"populateAndLayoutMenu",
			"addMenuOptions",
		)
		hookTaskMenu(
			"com.android.quickstep.views.TaskMenuViewWithArrow",
			"addMenuOptions",
			"populateAndShowForTask",
			"populateAndLayoutMenu",
		)
	}

	/**
	 * Resolves [className] (no-op if absent on this launcher) and hooks the first of
	 * [candidateMethods] that exists, running [injectForceCloseRow] after it so our row is
	 * appended once the native option rows are laid out. Logs which method attached (and the handle
	 * count) -- or a warning when none matched -- so the on-device log pinpoints a launcher shift.
	 */
	private fun hookTaskMenu(className: String, vararg candidateMethods: String) {
		val menuClass = ReflectedClass.ofIfPossible(className)
		val clazz = menuClass.clazz
		if (clazz == null) {
			logVerbose("${javaClass.simpleName}: menu class not present, skipping: $className")
			return
		}

		for (method in candidateMethods) {
			try {
				// Probe with the lookup HookHelper hooks (declared methods by name): hooking an absent
				// candidate makes it warn "Hook NOT installed" for what is only an expected miss here.
				if (clazz.declaredMethods.none { it.name == method }) continue

				val hooks = menuClass
					.after(method)
					.run { param -> injectForceCloseRow(param.thisObject) }
					.size
				if (hooks > 0) {
					log("${javaClass.simpleName}: hooked $className#$method ($hooks method(s))")
					return
				}
			} catch (t: Throwable) {
				logWarn("${javaClass.simpleName}: hook attempt failed for $className#$method", t)
			}
		}

		logWarn(
			"${javaClass.simpleName}: no known population method matched on $className" +
				"; Force close row will not appear there",
		)
	}

	/**
	 * Clones an existing native option row for styling, relabels it "Force close" and wires the
	 * force-stop click action, then appends it to the bottom of the option container.
	 */
	private fun injectForceCloseRow(menuView: Any?) {
		if (!enabled) return

		try {
			if (menuView !is ViewGroup) return

			// Locate the container that holds the native option rows. The menu view itself is a
			// ViewGroup; the options live in a child group with >0 children.
			val optionsContainer = findOptionsContainer(menuView)
			if (optionsContainer.childCount == 0) return

			// populateAndLayoutMenu can fire more than once on the same live menu (orientation/insets
			// change, split-screen). Skip if our row is already present to avoid duplicate rows.
			if (hasInjectedRow(optionsContainer)) return

			// Gate injection on the task being resolvable so we never add a dead row, but resolve the
			// task lazily at click time (below) so a reused menu/row never acts on a stale task.
			// Log (don't silently return) when it can't be resolved: a launcher refactor of the
			// task-holding internals is the most likely cause of a missing row, so make it visible.
			if (resolveTask(menuView) == null) {
				logWarn(
					"${javaClass.simpleName}: task unresolved on ${menuView.javaClass.name}" +
						"; Force close row skipped (launcher internals may have shifted)",
				)
				return
			}

			// Clone an existing row for native styling (background via constant state, like
			// NotificationExpander). We build a fresh, simple row laid out like the template.
			val template = optionsContainer.getChildAt(optionsContainer.childCount - 1)
			val row = buildRow(template, optionsContainer) ?: return

			row.tag = ROW_TAG

			row.setOnClickListener { onForceCloseClicked(menuView) }

			optionsContainer.addView(row)
		} catch (t: Throwable) {
			// Never let a launcher-internals shift crash the menu: worst case the row is absent.
			logWarn("${javaClass.simpleName}: failed to inject Force close row", t)
		}
	}

	/**
	 * Finds the ViewGroup that holds the option rows: the descendant group with the most direct
	 * children, searched recursively. TaskMenuView keeps its rows in a direct child, but the arrow
	 * menu (TaskMenuViewWithArrow) nests them deeper in `mOptionLayout`, so a one-level scan would
	 * miss it. Falls back to the menu view itself when no richer group is found.
	 */
	private fun findOptionsContainer(menuView: ViewGroup): ViewGroup = findRichestGroup(menuView, null) ?: menuView

	/** Recursively returns the descendant ViewGroup with the greatest direct child count. */
	private fun findRichestGroup(group: ViewGroup, best: ViewGroup?): ViewGroup? {
		var result = best
		for (i in 0 until group.childCount) {
			val child = group.getChildAt(i)
			if (child is ViewGroup) {
				if (result == null || child.childCount > result.childCount) {
					result = child
				}
				result = findRichestGroup(child, result)
			}
		}
		return result
	}

	/** Returns true if a previously-injected Force close row (carrying [ROW_TAG]) is present. */
	private fun hasInjectedRow(optionsContainer: ViewGroup): Boolean {
		for (i in 0 until optionsContainer.childCount) {
			if (ROW_TAG == optionsContainer.getChildAt(i).tag) return true
		}
		return false
	}

	/**
	 * Builds a "Force close" row styled after the supplied template row.
	 *
	 * Preferred path: re-inflate the EXACT layout the native option rows were inflated from (via
	 * [View.getSourceLayoutResId], API 29+) and set only our label + icon onto it. The row
	 * then inherits the launcher's own height, padding, margins, icon sizing, typography and
	 * background, so it is visually indistinguishable from a native entry across launcher versions.
	 * Fallback (template wasn't inflated / pre-29): manually mirror the template's styling.
	 */
	private fun buildRow(template: View, parent: ViewGroup): View? {
		try {
			// Nullable since the Kotlin port: without the module's resources there is no label to show,
			// so skip the row instead of crashing the launcher.
			val res = XPLauncher.moduleResources
			if (res == null) {
				logWarn("${javaClass.simpleName}: module resources unavailable; Force close row skipped")
				return null
			}

			// Short button label ("Force close"); recents_force_close_title is the settings subtitle.
			val label: CharSequence = res.getString(R.string.recents_force_close_label)
			// Plain X (ic_cross) matches the native "Clear" glyph; ic_close is a circled X that
			// stands out against the launcher's line icons.
			val icon: Drawable? = ResourcesCompat.getDrawable(res, R.drawable.ic_cross, mContext.theme)

			// Best fidelity: clone the native row's own layout and just relabel it.
			val nativeClone = inflateFromTemplate(template, parent)
			if (nativeClone != null) {
				applyLabelAndIcon(nativeClone, label, icon)
				return nativeClone
			}

			// If the template is itself a row group with a label/icon, mirror it for native fidelity.
			if (template is ViewGroup) {
				val row = LinearLayout(mContext)
				row.orientation = LinearLayout.HORIZONTAL
				row.gravity = Gravity.CENTER_VERTICAL

				val templateParams = template.layoutParams
				if (templateParams != null) {
					row.layoutParams = ViewGroup.LayoutParams(templateParams.width, templateParams.height)
				}

				val pl = template.paddingLeft
				val pt = template.paddingTop
				val pr = template.paddingRight
				val pb = template.paddingBottom
				row.setPadding(pl, pt, pr, pb)

				try {
					val bgState = template.background?.constantState
					if (bgState != null) {
						row.background = bgState.newDrawable()
					}
				} catch (_: Throwable) {
				}

				// Mirror icon + text sizing/colors from the template's children if present.
				val templateText = findFirstTextView(template)
				val templateIcon = findFirstImageView(template)

				val iconView = ImageView(mContext)
				iconView.setImageDrawable(icon)
				if (templateIcon != null) {
					try {
						iconView.setColorFilter(templateText?.currentTextColor ?: Color.WHITE)
					} catch (_: Throwable) {
					}
					val iconParams = templateIcon.layoutParams
					if (iconParams != null) {
						iconView.layoutParams = ViewGroup.LayoutParams(iconParams.width, iconParams.height)
					}
				}
				row.addView(iconView)

				val textView = TextView(mContext)
				textView.text = label
				if (templateText != null) {
					try {
						textView.setTextColor(templateText.currentTextColor)
						textView.setTextSize(TypedValue.COMPLEX_UNIT_PX, templateText.textSize)
						textView.typeface = templateText.typeface
					} catch (_: Throwable) {
					}
					val textParams = LinearLayout.LayoutParams(
						ViewGroup.LayoutParams.WRAP_CONTENT,
						ViewGroup.LayoutParams.WRAP_CONTENT,
					)
					textParams.marginStart = template.paddingLeft
					textView.layoutParams = textParams
				}
				row.addView(textView)

				return row
			}

			// Template is not a group (unusual): fall back to a simple text row.
			val textView = TextView(mContext)
			textView.text = label
			if (template is TextView) {
				try {
					textView.setTextColor(template.currentTextColor)
					textView.setTextSize(TypedValue.COMPLEX_UNIT_PX, template.textSize)
				} catch (_: Throwable) {
				}
			}
			try {
				val bgState = template.background?.constantState
				if (bgState != null) {
					textView.background = bgState.newDrawable()
				}
			} catch (_: Throwable) {
			}
			textView.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
			return textView
		} catch (t: Throwable) {
			logWarn("${javaClass.simpleName}: failed to build Force close row", t)
			return null
		}
	}

	/**
	 * Re-inflates the layout the [template] row was itself inflated from, so our row is an
	 * exact structural copy of a native option row. Inflated with [parent] (attachToRoot=false)
	 * so it adopts the native row LayoutParams (incl. margins). Returns null when the source layout id
	 * is unavailable (template not inflated, or pre-API-29), letting the caller fall back to manual styling.
	 */
	private fun inflateFromTemplate(template: View, parent: ViewGroup): View? {
		try {
			val layoutId = template.sourceLayoutResId
			if (layoutId == 0 || layoutId == View.NO_ID) return null
			val row = LayoutInflater.from(template.context).inflate(layoutId, parent, false)
			// inflate(...,false) applies the XML's own width/gravity, but the launcher gives its live
			// rows different params (e.g. match_parent) -- without copying them our row renders centered
			// instead of left-aligned. Clone the template's actual LayoutParams onto our row.
			copyLayoutParams(template, row)
			return row
		} catch (t: Throwable) {
			logWarn("${javaClass.simpleName}: native row re-inflation failed; using manual styling", t)
			return null
		}
	}

	/** Clones [template]'s live LayoutParams (width/height/margins/gravity) onto [row]. */
	private fun copyLayoutParams(template: View, row: View) {
		try {
			val lp = template.layoutParams
			if (lp is LinearLayout.LayoutParams) {
				row.layoutParams = LinearLayout.LayoutParams(lp)
			} else if (lp is FrameLayout.LayoutParams) {
				row.layoutParams = FrameLayout.LayoutParams(lp)
			} else if (lp is ViewGroup.MarginLayoutParams) {
				row.layoutParams = ViewGroup.MarginLayoutParams(lp)
			} else if (lp != null) {
				row.layoutParams = ViewGroup.LayoutParams(lp)
			}
		} catch (_: Throwable) {
		}
	}

	/**
	 * Sets our label + icon onto a freshly cloned native row without disturbing its native styling.
	 * Handles both row shapes: a separate icon [ImageView], or (DeepShortcut-style) the icon
	 * carried as a start compound drawable on the label [TextView]. The icon is tinted to the
	 * row's text color so it follows the launcher theme.
	 */
	private fun applyLabelAndIcon(row: View, label: CharSequence, icon: Drawable?) {
		val labelView: TextView? = when (row) {
			is TextView -> row
			is ViewGroup -> findFirstTextView(row)
			else -> null
		}
		if (labelView != null) labelView.text = label

		if (icon != null && labelView != null) {
			try {
				icon.setTint(labelView.currentTextColor)
			} catch (_: Throwable) {
			}
		}

		val iconView = if (row is ViewGroup) findFirstImageView(row) else null
		if (iconView != null) {
			iconView.setImageDrawable(icon)
			return
		}

		// A17 launcher (907) rows: the icon slot is a plain View (id/icon) whose glyph is its background.
		// Without this, the fallback below draws the icon inside the label, leaving the icon column
		// empty and shifting our row's icon + text right of the native ones.
		val iconSlot = findLauncherIdView(row, "icon")
		if (iconSlot != null && icon != null) {
			iconSlot.background = icon
			return
		}

		// No dedicated icon view: the native row draws its glyph as a start compound drawable. Match
		// the existing compound drawable's bounds when present so our icon is sized exactly like native.
		if (labelView != null && icon != null) {
			val existing = labelView.compoundDrawablesRelative
			val sample: Drawable? = if (existing.isNotEmpty()) existing[0] else null
			if (sample != null && sample.bounds.width() > 0) {
				icon.bounds = sample.bounds
				labelView.setCompoundDrawablesRelative(icon, null, null, null)
			} else {
				labelView.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
			}
		}
	}

	/** Finds a descendant of [row] by the launcher's own id name, or null when absent. */
	private fun findLauncherIdView(row: View, idName: String): View? = try {
		val id = row.resources.getIdentifier(idName, "id", row.context.packageName)
		if (id == 0) null else row.findViewById<View>(id)
	} catch (_: Throwable) {
		null
	}

	private fun findFirstTextView(group: ViewGroup): TextView? {
		for (i in 0 until group.childCount) {
			val child = group.getChildAt(i)
			if (child is TextView) return child
			if (child is ViewGroup) {
				val nested = findFirstTextView(child)
				if (nested != null) return nested
			}
		}
		return null
	}

	private fun findFirstImageView(group: ViewGroup): ImageView? {
		for (i in 0 until group.childCount) {
			val child = group.getChildAt(i)
			if (child is ImageView) return child
			if (child is ViewGroup) {
				val nested = findFirstImageView(child)
				if (nested != null) return nested
			}
		}
		return null
	}

	/**
	 * Resolves the `Task` associated with this menu instance.
	 *
	 * The menu holds a reference to its `TaskView` in a field whose name is obfuscated, so
	 * we locate it by type (the field-scan precedent from CustomNavGestures.saveFocusedTask), then
	 * pull the `Task` off the `TaskView`.
	 */
	private fun resolveTask(menuView: Any): Any? {
		try {
			// Current launcher (A16+/A17): the menu exposes no-arg getTaskContainer()/getTaskView(), and
			// the Task model lives on TaskContainer#getTask(). TaskView is now multi-task and no longer has
			// getTask() -- so for the FromTaskView case (getTaskContainer() == null) reach the container via
			// TaskView#getFirstTaskContainer(). All by-name and best-effort, so absent on older builds is a
			// harmless null that falls through to the legacy paths below.
			var container = tryInvokeNoArg(menuView, "getTaskContainer")
			if (container == null) {
				val tv = tryInvokeNoArg(menuView, "getTaskView")
				if (tv != null) container = tryInvokeNoArg(tv, "getFirstTaskContainer")
			}
			if (container != null) {
				val task = tryInvokeNoArg(container, "getTask")
				if (isTask(task)) return task
			}

			// Legacy TaskMenuView path: a direct TaskView field whose getTask()/typed ".Task" field gives the task.
			val taskView = findTaskView(menuView)
			if (taskView != null) {
				var task = tryInvokeNoArg(taskView, "getTask")
				if (isTask(task)) return task
				task = findFieldValueByTypeName(taskView, ".Task")
				if (isTask(task)) return task
			}

			// Legacy arrow-menu path: TaskMenuViewWithArrow holds no direct TaskView field -- the task sits
			// behind a TaskContainer/TaskIdAttributeContainer holder that exposes getTask().
			val holder = findTaskHolder(menuView)
			if (holder != null) {
				val task = tryInvokeNoArg(holder, "getTask")
				if (isTask(task)) return task
			}
		} catch (t: Throwable) {
			logWarn("${javaClass.simpleName}: failed to resolve task", t)
		}
		return null
	}

	/** Invokes a no-arg method by name, returning its result or null on any failure (incl. absence). */
	private fun tryInvokeNoArg(target: Any, methodName: String): Any? = try {
		// callMethod throws NoSuchMethodError (never returns null) when absent -> caught here.
		callMethod(target, methodName)
	} catch (_: Throwable) {
		null
	}

	/** True if [o] looks like a recents `Task` model object (class name ends in ".Task"). */
	private fun isTask(o: Any?): Boolean = o != null && o.javaClass.name.endsWith(".Task")

	/**
	 * True if [o] is a quickstep `TaskView` (or a subclass such as GroupedTaskView), checked
	 * up the class hierarchy by simple/qualified name since the type is version-specific.
	 */
	private fun isTaskView(o: Any?): Boolean {
		if (o !is View) return false
		var c: Class<*>? = o.javaClass
		while (c != null && c != Any::class.java) {
			if (c.simpleName == "TaskView" || c.name.endsWith(".TaskView")) return true
			c = c.superclass
		}
		return false
	}

	/**
	 * Finds an object held by the menu that exposes a no-arg `getTask()` -- the arrow menu's
	 * TaskContainer/TaskIdAttributeContainer. Located by capability (has getTask) rather than by type
	 * name, since the holder type is obfuscated/version-specific.
	 */
	private fun findTaskHolder(menuView: Any): Any? {
		try {
			var c: Class<*>? = menuView.javaClass
			while (c != null && c != Any::class.java) {
				for (f in c.declaredFields) {
					f.isAccessible = true
					val value = f.get(menuView)
					if (value == null || value === menuView) continue
					if (isTask(tryInvokeNoArg(value, "getTask"))) return value
				}
				c = c.superclass
			}
		} catch (_: Throwable) {
		}
		return null
	}

	/** Finds the TaskView held by the menu instance, locating the field by type name. */
	private fun findTaskView(menuView: Any): Any? {
		try {
			// Current launcher: the menu exposes a no-arg getTaskView() directly (TaskMenuView on A16+/A17
			// reaches it through its TaskTarget field). Prefer it; null/absent on older builds falls through.
			val direct = tryInvokeNoArg(menuView, "getTaskView")
			if (isTaskView(direct)) return direct

			val cachedFieldName = mTaskViewFieldName
			if (cachedFieldName != null) {
				val f = findField(menuView.javaClass, cachedFieldName)
				if (f != null) {
					f.isAccessible = true
					return f.get(menuView)
				}
			}

			var c: Class<*>? = menuView.javaClass
			while (c != null && c != Any::class.java) {
				for (f in c.declaredFields) {
					if (f.type.name.endsWith(".TaskView") || f.type.simpleName == "TaskView") {
						f.isAccessible = true
						val value = f.get(menuView)
						if (value != null) {
							mTaskViewFieldName = f.name
							return value
						}
					}
				}
				c = c.superclass
			}

			// Arrow-menu fallback: no direct TaskView field, but the TaskContainer holder yields one.
			val holder = findTaskHolder(menuView)
			if (holder != null) {
				val taskView = tryInvokeNoArg(holder, "getTaskView")
				if (taskView != null) return taskView
			}
		} catch (_: Throwable) {
		}
		return null
	}

	private fun findFieldValueByTypeName(owner: Any, typeNameSuffix: String): Any? {
		try {
			var c: Class<*>? = owner.javaClass
			while (c != null && c != Any::class.java) {
				for (f in c.declaredFields) {
					if (f.type.name.endsWith(typeNameSuffix)) {
						f.isAccessible = true
						val value = f.get(owner)
						if (value != null) return value
					}
				}
				c = c.superclass
			}
		} catch (_: Throwable) {
		}
		return null
	}

	private fun findField(clazz: Class<*>, name: String): Field? {
		var c: Class<*>? = clazz
		while (c != null && c != Any::class.java) {
			try {
				return c.getDeclaredField(name)
			} catch (_: Throwable) {
			}
			c = c.superclass
		}
		return null
	}

	/**
	 * Force-stops the package (best effort; system/persistent apps may be denied), dismisses the
	 * task's Recents tile, closes the menu, and shows a Toast.
	 */
	private fun onForceCloseClicked(menuView: Any) {
		// Resolve the task fresh at click time (not at injection time) so a menu/row reused for a
		// different task never force-stops a stale/wrong app.
		val task = resolveTask(menuView)
		if (task == null) {
			closeMenu(menuView)
			return
		}

		// Null-check package + user before invoking: a missing package/userId (e.g. an unresolved or
		// work-profile task) would otherwise break overload resolution or NPE.
		val packageName = extractPackageName(task)
		val userId = extractUserId(task)
		if (packageName.isNullOrEmpty() || userId == null) {
			closeMenu(menuView)
			return
		}

		// Stopping the launcher hosting this menu would tear Recents down mid-action, and stopping the
		// module app would kill the root proxy service and preference provider the hooks depend on,
		// so neither is ever a target.
		if (packageName == mContext.packageName || packageName == BuildConfig.APPLICATION_ID) {
			logWarn("${javaClass.simpleName}: refusing to force-stop protected package $packageName")
			closeMenu(menuView)
			return
		}

		// Track whether the force-stop call actually returned without throwing: the OS may refuse
		// persistent/system/denied apps (SecurityException), and we must not claim success then.
		var forceStopped = false
		try {
			callMethod(
				mContext.getSystemService(Context.ACTIVITY_SERVICE),
				"forceStopPackageAsUser",
				packageName,
				userId,
			)
			forceStopped = true
		} catch (t: Throwable) {
			logWarn("${javaClass.simpleName}: force-stop failed for $packageName", t)
		}

		// Only dismiss the tile when the app was actually stopped; a no-op leaves the tile in place.
		if (forceStopped) {
			try {
				dismissTaskTile(menuView)
			} catch (t: Throwable) {
				logWarn("${javaClass.simpleName}: tile dismiss failed", t)
			}
		}

		// Close the menu regardless of outcome so the UI does not get stuck open.
		closeMenu(menuView)

		// Confirm only on a real force-stop; surface a distinct message on failure (no positive
		// feedback for a no-op).
		try {
			val msg = if (forceStopped) {
				R.string.recents_force_close_label
			} else {
				R.string.recents_force_close_failed
			}
			val res = XPLauncher.moduleResources
			if (res == null) {
				logWarn("${javaClass.simpleName}: module resources unavailable; result toast skipped")
			} else {
				Toast.makeText(mContext, res.getString(msg), Toast.LENGTH_SHORT).show()
			}
		} catch (_: Throwable) {
		}
	}

	/**
	 * Extracts the task's package name, covering both task models seen across launchers: the
	 * systemui shared `Task` model, where the task's own base activity lives behind
	 * `key.baseIntent.getComponent()`, and, as the fallback, a direct ComponentName field
	 * (RecentTaskInfo-style `realActivity`/`topActivity`). Returns null if no source resolves.
	 */
	private fun extractPackageName(task: Any): String? {
		// Base intent first: topActivity is whatever sits on top of the task, which can be another
		// package hosted in it (custom tab, permission dialog, picker), not the app the tile shows.
		val key = getFieldQuietly(task, "key")
		if (key != null) {
			val baseIntent = getFieldQuietly(key, "baseIntent")
			if (baseIntent is Intent) {
				val component = baseIntent.component
				if (component != null) return component.packageName
			}
		}

		for (field in arrayOf("realActivity", "topActivity", "origActivity", "baseActivity")) {
			val value = getFieldQuietly(task, field)
			if (value is ComponentName) return value.packageName
		}
		return null
	}

	/**
	 * Extracts the task's user id as a boxed int suitable for `forceStopPackageAsUser`, trying a
	 * direct `userId` field first and then the systemui `Task` model's `key.userId`.
	 * Returns null if neither resolves (caller then skips the force-stop rather than guessing a user).
	 */
	private fun extractUserId(task: Any): Any? {
		val userId = getFieldQuietly(task, "userId")
		if (userId != null) return userId

		val key = getFieldQuietly(task, "key")
		if (key != null) return getFieldQuietly(key, "userId")
		return null
	}

	/** Reads an object field, returning null instead of throwing when the field is absent. */
	private fun getFieldQuietly(owner: Any, fieldName: String): Any? = try {
		getObjectField(owner, fieldName)
	} catch (_: Throwable) {
		null
	}

	/**
	 * Closes the task menu. Tries the boolean-arg `close(boolean)` first, then the no-arg
	 * `close()`.
	 *
	 * Each lookup is wrapped in its own try/catch because a missed lookup throws
	 * `NoSuchMethodError` (it never returns null) -- without per-attempt guards the throw would
	 * skip the remaining fallbacks entirely.
	 */
	private fun closeMenu(menuView: Any) {
		try {
			findMethodBestMatch(menuView.javaClass, "close", Boolean::class.java).invoke(menuView, true)
			return
		} catch (_: Throwable) {
		}

		try {
			// No args -> resolves the no-arg close() overload.
			callMethod(menuView, "close")
		} catch (_: Throwable) {
		}
	}

	/**
	 * Dismisses this task's Recents tile. Reaches RecentsView (the precedent is ClearAllButtonMod's
	 * dismissAllTasks hook) via the menu's TaskView, then calls a single-task dismiss.
	 */
	private fun dismissTaskTile(menuView: Any) {
		val taskView = findTaskView(menuView) ?: return

		// Preferred path: a RecentsView single-task dismiss, which animates the tile away like a swipe.
		// Each overload is tried on its own (tryDismiss) because a missed lookup throws
		// NoSuchMethodError; a shared try/catch would skip later fallbacks.
		val RecentsViewClass = ReflectedClass.ofIfPossible("com.android.quickstep.views.RecentsView")
		val recentsView = findRecentsView(taskView, RecentsViewClass)
		val rv = RecentsViewClass.clazz
		if (recentsView != null && rv != null) {
			// A17 (launcher 907) dropped the removeTask flag and renamed the TaskView overload to
			// dismissTaskView(TaskView, animate); older launchers have dismissTask(TaskView, animate, removeTask).
			if (tryDismiss(rv, recentsView, "dismissTaskView", taskView, true)) return
			if (tryDismiss(rv, recentsView, "dismissTaskView", taskView, true, true)) return
			if (tryDismiss(rv, recentsView, "dismissTask", taskView, true, true)) return

			// Last RecentsView resort: the by-id overload dismissTask(int taskId, animate).
			val task = resolveTask(menuView)
			val key = if (task == null) null else getFieldQuietly(task, "key")
			val taskId = if (key == null) null else getFieldQuietly(key, "id")
			if (taskId is Int && tryDismiss(rv, recentsView, "dismissTask", taskId, true)) return
		}

		// Fall back to a TaskView-level dismiss if the RecentsView path is unavailable.
		try {
			callMethod(taskView, "dismiss")
		} catch (t: Throwable) {
			logWarn("${javaClass.simpleName}: tile dismiss failed", t)
		}
	}

	/**
	 * Invokes `recentsViewClass#methodName(args)` on [recentsView] if a matching overload
	 * exists. Returns false on a miss instead of throwing, so callers can chain launcher-version
	 * fallbacks (the lookup throws `NoSuchMethodError` when absent).
	 *
	 * The lookup matches by runtime assignability (the `vararg args: Any?` overload of
	 * findMethodBestMatch): the live task view is a TaskView subclass (e.g. GroupedTaskView), which an
	 * exact parameter-type lookup would never match against `dismissTaskView(TaskView, boolean)`.
	 */
	private fun tryDismiss(
		recentsViewClass: Class<*>,
		recentsView: Any,
		methodName: String,
		vararg args: Any?,
	): Boolean {
		try {
			findMethodBestMatch(recentsViewClass, methodName, *args).invoke(recentsView, *args)
			return true
		} catch (_: NoSuchMethodError) {
			return false
		} catch (t: Throwable) {
			// The overload exists but threw: log it so a launcher behaviour change is visible, then let
			// the caller try the next fallback.
			logWarn("${javaClass.simpleName}: $methodName failed", t)
			return false
		}
	}

	/** Walks up the view hierarchy from the TaskView to find the enclosing RecentsView. */
	private fun findRecentsView(taskView: Any, recentsViewClass: ReflectedClass): Any? {
		try {
			val clazz = recentsViewClass.clazz
			if (clazz == null || taskView !is View) return null
			var v: View? = taskView
			var depth = 0
			while (depth < 20 && v != null) {
				if (clazz.isInstance(v)) return v
				v = v.parent as? View ?: break
				depth++
			}
		} catch (_: Throwable) {
		}
		return null
	}

	companion object {
		private var enabled = false

		// Stable marker placed on our injected row so a repeated populate (orientation/insets change,
		// split-screen) can detect and skip an already-present row instead of appending a duplicate.
		private const val ROW_TAG = "PixelXpert_RecentsForceCloseRow"
	}
}
