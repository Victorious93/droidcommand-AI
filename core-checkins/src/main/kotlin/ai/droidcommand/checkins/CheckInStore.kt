package ai.droidcommand.checkins

interface CheckInStore {
    fun list(): List<CheckIn>

    fun get(id: String): CheckIn?

    fun save(checkIn: CheckIn)

    fun delete(id: String): Boolean
}

class InMemoryCheckInStore : CheckInStore {
    private val lock = Any()
    private val items = linkedMapOf<String, CheckIn>()

    override fun list(): List<CheckIn> = synchronized(lock) { items.values.toList() }

    override fun get(id: String): CheckIn? = synchronized(lock) { items[id] }

    override fun save(checkIn: CheckIn) {
        synchronized(lock) { items[checkIn.id] = checkIn }
    }

    override fun delete(id: String): Boolean = synchronized(lock) { items.remove(id) != null }
}
