// Void OpenHealth: openScale's LogManager, backed by the app's own logging.
package com.health.openscale.core.utils

import org.slf4j.LoggerFactory

object LogManager {
    private fun log(tag: String?) = LoggerFactory.getLogger("openScale." + (tag ?: "?"))
    fun d(tag: String?, msg: String) = log(tag).debug(msg)
    fun i(tag: String?, msg: String) = log(tag).info(msg)
    fun w(tag: String?, msg: String, t: Throwable? = null) = log(tag).warn(msg, t)
    fun e(tag: String?, msg: String, t: Throwable? = null) = log(tag).error(msg, t)
    fun v(tag: String?, msg: String) = log(tag).trace(msg)
}
