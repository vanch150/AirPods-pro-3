package me.kavishdevar.librepods.core.devices

/**
 * Tells when the user opens the case. The AirPods report the lid only while they lie in the case, so putting them into
 * an open case looks like opening it: that counts only after the lid was closed over them.
 */
class CaseLid {
    private var closed = true

    /** True when the case has just been opened. */
    @Synchronized
    fun onAdvert(lidClosed: Boolean, budInCase: Boolean): Boolean {
        val opened = closed && budInCase && !lidClosed
        closed = budInCase && lidClosed
        return opened
    }

    /** AirPods in a closed case stop sending. */
    @Synchronized
    fun onSilence(budInCase: Boolean) {
        if (budInCase) closed = true
    }
}
