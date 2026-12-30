package cc.machado.audioblackbox.service

/** Service-owned gate: destruction must never wait for an in-flight memory measurement. */
internal class AutomaticMemoryLifetime {
    private val managerLock = Any()
    @Volatile var closed = false
        private set

    fun <T> withManagerLock(action: () -> T): T = synchronized(managerLock) { action() }

    fun close() {
        closed = true
    }
}
