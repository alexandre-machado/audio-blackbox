package cc.machado.audioblackbox.audio

/** The warning describes actual expired audio, and clears only after stable headroom. */
internal class AutomaticCutWarning {
    private var visible = false
    private var stableSinceMs: Long? = null

    fun recordCut(lostAudioBytes: Int) {
        if (lostAudioBytes > 0) {
            visible = true
            stableSinceMs = null
        }
    }

    fun update(nowMs: Long, headroomBlocks: Int, currentBlocks: Int, forcePressure: Boolean): Boolean {
        if (!visible) return false
        if (!forcePressure && headroomBlocks > currentBlocks + AutomaticMemoryPolicy.CUT_HYSTERESIS_BLOCKS) {
            val stable = stableSinceMs ?: nowMs.also { stableSinceMs = it }
            if (nowMs - stable >= AutomaticMemoryPolicy.WARNING_STABLE_MS) visible = false
        } else stableSinceMs = null
        return visible
    }
}
