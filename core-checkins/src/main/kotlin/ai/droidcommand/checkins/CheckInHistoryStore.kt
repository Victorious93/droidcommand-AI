package ai.droidcommand.checkins

interface CheckInHistoryStore {
    fun list(): List<CheckInNote>

    fun get(id: String): CheckInNote?

    fun add(note: CheckInNote)

    fun forCheckIn(checkInId: String): List<CheckInNote> = list().filter { it.checkInId == checkInId }
}

class InMemoryCheckInHistoryStore : CheckInHistoryStore {
    private val lock = Any()
    private val items = ArrayList<CheckInNote>()

    override fun list(): List<CheckInNote> = synchronized(lock) { items.toList() }

    override fun get(id: String): CheckInNote? = synchronized(lock) { items.firstOrNull { it.id == id } }

    override fun add(note: CheckInNote) {
        synchronized(lock) {
            items.add(0, note)
            while (items.size > CheckInLimits.MAX_HISTORY) items.removeAt(items.lastIndex)
        }
    }
}
