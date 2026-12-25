package app.opeka.core.ride

/** Keeps a ride in memory. While [failing], every call throws, like a full disk. */
class FakeRideLog : RideLog {
    var failing = false
    var ride: NewRide? = null
        private set
    var end: RideEnd? = null
        private set
    val updates = mutableListOf<RideUpdate>()

    val samples get() = updates.mapNotNull { it.sample }
    val events get() = updates.flatMap { it.events }

    override suspend fun start(ride: NewRide) {
        failIfAsked()
        check(this.ride == null) { "The ride was started twice" }
        this.ride = ride
    }

    override suspend fun save(rideId: String, update: RideUpdate) {
        failIfAsked()
        check(rideId == ride?.id && end == null) { "Saved outside the ride" }
        updates += update
    }

    override suspend fun finish(rideId: String, end: RideEnd) {
        failIfAsked()
        check(rideId == ride?.id && this.end == null) { "Finished outside the ride" }
        this.end = end
    }

    /** What the app would find if it had stopped right after update number [index]. */
    fun resumePointAfter(index: Int): ResumePoint {
        val ride = checkNotNull(ride)
        val saved = updates.take(index + 1)
        val last = saved.mapNotNull { it.sample }.lastOrNull()
        return ResumePoint(
            ride.id, ride.workout, ride.ftpWatts, ride.startedAtUnixMs,
            saved.last().snapshot, last?.seq, last?.tMs ?: 0,
        )
    }

    /** A log that already holds the ride as it was after update number [index]. */
    fun copyUpTo(index: Int) = FakeRideLog().also {
        it.ride = ride
        it.updates += updates.take(index + 1)
    }

    private fun failIfAsked() {
        if (failing) throw IllegalStateException("The disk is full")
    }
}
