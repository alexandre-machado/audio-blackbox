package cc.machado.audioblackbox.notice

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class NoticeType {
    MEMORY_CUT,
    SWITCH_FAILED,
    ENCODER_FAILED,
    PARTIAL_FILE,
    SAVE_FAILED,
    LIVE_FAILED,
    ERROR_LOG,
}

data class NoticeEntry(
    val type: NoticeType,
    val atMillis: Long,
    val unseen: Boolean,
    /** Volatile detail is never written to disk; persistence contains only type and time. */
    val detail: String? = null,
)

data class NoticeSnapshot(
    val entries: List<NoticeEntry> = emptyList(),
    val pendingBanner: NoticeEntry? = null,
    val lastShownAt: Map<NoticeType, Long> = emptyMap(),
) {
    val hasUnseen: Boolean get() = entries.any { it.unseen }
}

data class StoredNotices(
    val entries: Map<NoticeType, Long> = emptyMap(),
    val unseenAt: Map<NoticeType, Long> = emptyMap(),
    val pendingBanner: Pair<NoticeType, Long>? = null,
    val lastShownAt: Map<NoticeType, Long> = emptyMap(),
)

interface NoticePersistence {
    fun load(): StoredNotices
    fun save(value: StoredNotices)
}

/** Single process owner of notice state. Every mutation is serialized and submitted to storage before it is
 * published, so a tab change or Activity recreation cannot replay an already shown banner. */
class NoticeCenter(
    private val persistence: NoticePersistence,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val _state = MutableStateFlow(fromStored(persistence.load()))
    val state: StateFlow<NoticeSnapshot> = _state.asStateFlow()

    fun post(type: NoticeType, detail: String? = null): NoticeEntry = synchronized(lock) {
        val now = clock().coerceAtLeast((_state.value.entries.firstOrNull { it.type == type }?.atMillis
            ?: Long.MIN_VALUE) + 1L)
        val entry = NoticeEntry(type, now, unseen = true, detail = detail)
        val current = _state.value
        val inCooldown = type != NoticeType.SAVE_FAILED && type != NoticeType.LIVE_FAILED &&
            current.lastShownAt[type]?.let { now >= it && now - it < 60_000L } == true
        val specific = setOf(NoticeType.SAVE_FAILED, NoticeType.LIVE_FAILED,
            NoticeType.ENCODER_FAILED)
        val specificPending = current.pendingBanner?.type in specific
        val specificUnseen = current.entries.any { it.type in specific && it.unseen }
        val specificRecentlyShown = specific.any { kind ->
            current.lastShownAt[kind]?.let { now >= it && now - it < 10_000L } == true
        }
        val genericBlocked = type == NoticeType.ERROR_LOG &&
            (specificPending || specificUnseen || specificRecentlyShown)
        publish(NoticeSnapshot(
            entries = (current.entries.filterNot { it.type == type } + entry)
                .sortedByDescending { it.atMillis },
            pendingBanner = when {
                inCooldown && type in specific -> current.pendingBanner?.takeUnless {
                    it.type == NoticeType.ERROR_LOG
                }
                inCooldown || genericBlocked -> current.pendingBanner
                else -> entry
            },
            lastShownAt = current.lastShownAt,
        ))
        entry
    }

    /** Claims the newest banner exactly once, including one posted while the app was off screen. */
    fun claimBanner(): NoticeEntry? = synchronized(lock) {
        val pending = _state.value.pendingBanner ?: return@synchronized null
        val current = _state.value.entries.firstOrNull {
            it.type == pending.type && it.atMillis == pending.atMillis
        }
        publish(_state.value.copy(pendingBanner = null,
            lastShownAt = _state.value.lastShownAt + (pending.type to clock())))
        current
    }

    /** The card, rather than a tab tap, is the read receipt. */
    fun markCardVisible() = synchronized(lock) {
        if (!_state.value.hasUnseen && _state.value.pendingBanner == null) return@synchronized
        publish(_state.value.copy(
            entries = _state.value.entries.map { it.copy(unseen = false) },
            pendingBanner = null,
        ))
    }

    fun acknowledge(type: NoticeType) = synchronized(lock) {
        if (_state.value.entries.none { it.type == type }) return@synchronized
        publish(_state.value.copy(
            entries = _state.value.entries.filterNot { it.type == type },
            pendingBanner = _state.value.pendingBanner?.takeUnless { it.type == type },
        ))
    }

    /** Reconcile the durable error log without treating pre-existing entries as a new alert. */
    fun syncErrorLog(hasEntries: Boolean) = synchronized(lock) {
        val present = _state.value.entries.any { it.type == NoticeType.ERROR_LOG }
        if (hasEntries == present) return@synchronized
        if (hasEntries) {
            val entry = NoticeEntry(NoticeType.ERROR_LOG, clock(), unseen = false)
            publish(_state.value.copy(entries = (_state.value.entries + entry)
                .sortedByDescending { it.atMillis }))
        } else acknowledge(NoticeType.ERROR_LOG)
    }

    private fun publish(next: NoticeSnapshot) {
        persistence.save(StoredNotices(
            entries = next.entries.associate { it.type to it.atMillis },
            unseenAt = next.entries.filter { it.unseen }.associate { it.type to it.atMillis },
            pendingBanner = next.pendingBanner?.let { it.type to it.atMillis },
            lastShownAt = next.lastShownAt,
        ))
        _state.value = next
    }

    private fun fromStored(stored: StoredNotices): NoticeSnapshot {
        val entries = stored.entries.map { (type, at) ->
            NoticeEntry(type, at, unseen = stored.unseenAt[type] == at)
        }.sortedByDescending { it.atMillis }
        val pending = stored.pendingBanner?.let { (type, at) ->
            entries.firstOrNull { it.type == type && it.atMillis == at }
        }
        return NoticeSnapshot(entries, pending, stored.lastShownAt)
    }
}

internal class SharedPrefsNoticePersistence(context: Context) : NoticePersistence {
    private val prefs = context.applicationContext.getSharedPreferences("cockpit_notices", Context.MODE_PRIVATE)

    override fun load(): StoredNotices {
        return try { readStored() } catch (_: ClassCastException) {
            prefs.edit().clear().commit()
            StoredNotices()
        }
    }

    private fun readStored(): StoredNotices {
        val entries = NoticeType.entries.mapNotNull { type ->
            val key = "item_${type.name}"
            if (prefs.contains(key)) type to prefs.getLong(key, 0L) else null
        }.toMap()
        val unseen = NoticeType.entries.mapNotNull { type ->
            val key = "unseen_${type.name}"
            if (prefs.contains(key)) type to prefs.getLong(key, 0L) else null
        }.toMap()
        val pendingType = prefs.getString("banner_type", null)?.let { raw ->
            NoticeType.entries.firstOrNull { it.name == raw }
        }
        val pending = pendingType?.let { it to prefs.getLong("banner_at", 0L) }
        val lastShown = NoticeType.entries.mapNotNull { type ->
            val key = "shown_${type.name}"
            if (prefs.contains(key)) type to prefs.getLong(key, 0L) else null
        }.toMap()
        return StoredNotices(entries, unseen, pending, lastShown)
    }

    override fun save(value: StoredNotices) {
        prefs.edit().clear().apply {
            value.entries.forEach { (type, at) -> putLong("item_${type.name}", at) }
            value.unseenAt.forEach { (type, at) -> putLong("unseen_${type.name}", at) }
            value.lastShownAt.forEach { (type, at) -> putLong("shown_${type.name}", at) }
            value.pendingBanner?.let { (type, at) ->
                putString("banner_type", type.name)
                putLong("banner_at", at)
            }
        }.commit()
    }
}

object AppNotices {
    @Volatile private var instance: NoticeCenter? = null

    fun initialize(context: Context): NoticeCenter = synchronized(this) {
        instance ?: NoticeCenter(SharedPrefsNoticePersistence(context)).also { instance = it }
    }

    fun current(): NoticeCenter? = instance

    fun post(type: NoticeType, detail: String? = null) {
        instance?.post(type, detail)
    }
}
