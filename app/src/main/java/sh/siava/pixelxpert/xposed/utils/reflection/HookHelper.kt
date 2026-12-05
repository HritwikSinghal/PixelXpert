package sh.siava.pixelxpert.xposed.utils.reflection

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.HookHandle
import sh.siava.pixelxpert.xposed.XposedGeneration.HookOptions
import sh.siava.pixelxpert.xposed.XposedRuntime
import sh.siava.pixelxpert.xposed.utils.toolkit.Logger
import java.lang.reflect.Constructor
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Adapter between the interceptor-chain API and the callback shape the mod
 * packs use.
 *
 * The `runBefore` flag is what makes the two hook flavours: before, the
 * consumer runs first and may short-circuit `proceed`; after, `proceed` runs
 * first and the consumer sees (and may replace) the result.
 */
object HookHelper {

	// Fork-specific: per-hook-label failure counts for runCallback's log cap.
	private const val MAX_LOGGED_CALLBACK_FAILURES = 3
	private val callbackFailures = ConcurrentHashMap<String, AtomicInteger>()

	@JvmStatic
	fun hookAllConstructors(
		hookClass: Class<*>,
		callback: ReflectedClass.ReflectionConsumer,
		runBefore: Boolean,
		xposedInterface: XposedInterface,
		options: HookOptions,
	): Set<HookHandle> {
		val result = LinkedHashSet<HookHandle>()
		for (constructor in findConstructors(hookClass)) {
			result +=
				hookMethod(
					constructor,
					callback,
					runBefore,
					xposedInterface,
					options.copy(id = idFor(options.id, constructor)),
				)
		}
		return result
	}

	@JvmStatic
	fun hookAllMethods(
		hookClass: Class<*>,
		methodName: String,
		callback: ReflectedClass.ReflectionConsumer,
		runBefore: Boolean,
		xposedInterface: XposedInterface,
		options: HookOptions,
	): Set<HookHandle> {
		val result = LinkedHashSet<HookHandle>()
		val methods = findMethods(hookClass, methodName)
		// Fork-specific: a renamed or removed method is the usual way a feature
		// dies after an OS update, and it otherwise installs nothing silently.
		if (methods.isEmpty()) {
			Logger.logWarn(
				"Hook NOT installed: no method '$methodName' on ${hookClass.name} -- " +
					"target API may have changed",
			)
		}
		for (method in methods) {
			result +=
				hookMethod(
					method,
					callback,
					runBefore,
					xposedInterface,
					options.copy(id = idFor(options.id, method)),
				)
		}
		return result
	}

	@JvmStatic
	@Suppress("UNCHECKED_CAST")
	fun <T> callMethod(obj: Any?, methodName: String, vararg args: Any?): T =
		Reflection.callMethod(obj, methodName, *args) as T

	@JvmStatic
	@Suppress("UNCHECKED_CAST")
	fun <T> getObjectField(obj: Any?, fieldName: String): T = Reflection.getObjectField(obj, fieldName) as T

	@JvmStatic
	fun hookMethod(
		hookMethod: Executable,
		callback: ReflectedClass.ReflectionConsumer,
		runBefore: Boolean,
		xposedInterface: XposedInterface,
		options: HookOptions,
	): HookHandle = XposedRuntime.hook(xposedInterface, hookMethod, options) { chain ->
		// A retired generation must only pass through. The framework keeps
		// old hooks installed until the successor replaces or unhooks
		// them, so this is what stops old pack code running in the gap.
		if (!XposedRuntime.isActive()) return@hook chain.proceed()

		val param =
			RunParam(chain.thisObject, chain.executable, chain.args.toTypedArray())
		val label = options.id ?: "${hookMethod.declaringClass.name}#${hookMethod.name}"

		if (runBefore) {
			runCallback(callback, param, label)
			// A consumer that set a result is declining to proceed.
			if (param.isResultSet) param.result else chain.proceed(param.args)
		} else {
			param.result = chain.proceed(param.args)
			runCallback(callback, param, label)
			param.result
		}
	}

	/**
	 * Fork-specific: a throwable escaping a pack's callback otherwise leaves no
	 * trace of which hook broke. It is logged with the hook's id and rethrown
	 * unchanged, so the framework's exception mode still decides what happens.
	 *
	 * Only the first [MAX_LOGGED_CALLBACK_FAILURES] throws per hook are logged:
	 * the framework already logs every throw, and a callback that fails on each
	 * call (per broadcast, per motion event) would otherwise flood the log and
	 * contend on the logger's lock. Later throws are only counted.
	 */
	private fun runCallback(callback: ReflectedClass.ReflectionConsumer, param: RunParam, label: String) {
		try {
			callback.run(param)
		} catch (t: Throwable) {
			val failures = callbackFailures.getOrPut(label) { AtomicInteger() }.incrementAndGet()
			// The lower bound keeps a counter that wrapped past Int.MAX_VALUE silent.
			if (failures in 1..MAX_LOGGED_CALLBACK_FAILURES) {
				val message = if (failures < MAX_LOGGED_CALLBACK_FAILURES) {
					"Hook callback threw for $label"
				} else {
					"Hook callback threw for $label; further failures of this hook will not be logged"
				}
				Logger.logError(message, t)
			}
			throw t
		}
	}

	private fun idFor(id: String?, target: Executable): String? =
		if (id == null) null else "$id->${HookId.signature(target)}"

	private fun findMethods(clazz: Class<*>, name: String): List<Method> = clazz.declaredMethods.filter { it.name == name }

	private fun findConstructors(clazz: Class<*>): List<Constructor<*>> = clazz.declaredConstructors.toList()

	/**
	 * What a [ReflectedClass.ReflectionConsumer] gets handed.
	 *
	 * [args] is the array handed straight back to `proceed`, so a consumer can
	 * rewrite an argument by mutating it in place.
	 */
	@Suppress("unused")
	class RunParam constructor(
		@JvmField var thisObject: Any?,
		@JvmField var method: Executable,
		@JvmField var args: Array<Any?>,
	) {
		internal var result: Any? = null
		internal var isResultSet = false

		/** Sets the value to return, which for a "before" hook also skips `proceed`. */
		fun setResult(result: Any?) {
			isResultSet = true
			this.result = result
		}

		@Suppress("UNCHECKED_CAST")
		fun <T> getResult(): T = result as T

		@Suppress("UNCHECKED_CAST")
		fun <T> getThisObject(): T = thisObject as T

		@Suppress("UNCHECKED_CAST")
		fun <T> getArg(index: Int): T = args[index] as T
	}
}
