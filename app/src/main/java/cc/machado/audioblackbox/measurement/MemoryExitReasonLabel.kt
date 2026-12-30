package cc.machado.audioblackbox.measurement

import android.app.ApplicationExitInfo

/** Android 14+ process exit reasons shown by the in-app memory measurement log. */
internal object MemoryExitReasonLabel {
    fun label(reason: Int, portuguese: Boolean): String? = when (reason) {
        ApplicationExitInfo.REASON_FREEZER -> if (portuguese) "congelamento" else "freezer"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE ->
            if (portuguese) "mudança no estado do pacote" else "package state change"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED ->
            if (portuguese) "pacote atualizado" else "package updated"
        else -> null
    }
}
