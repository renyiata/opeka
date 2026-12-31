package app.opeka.mobile.data

import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** [other] is set while the user has to choose: the FTP the other device already saved. */
data class FtpState(val watts: Int?, val other: Int? = null, val next: Next = Next.NOTHING) {
    /** What is left to do with the FTP from before database version 5, which had no history. */
    enum class Next { NOTHING, ADD, FORGET }

    companion object {
        /**
         * [old] is the FTP from before database version 5, and [saved] the newest one in User stats. [ready] once
         * everything from the other device is here, or if there is no server. Until then the old one stays in use.
         */
        fun of(old: Int?, saved: Int?, ready: Boolean) = when {
            old == null -> FtpState(saved)
            !ready -> FtpState(old)
            saved == null -> FtpState(old, next = Next.ADD)
            saved == old -> FtpState(old, next = Next.FORGET)
            else -> FtpState(old, other = saved)
        }
    }
}

/** The FTP that applies now. It is one of the user stats, so every change keeps its date. */
class FtpStore(private val settings: Settings, private val dao: SyncDao, private val today: () -> LocalDate = LocalDate::now) {
    private val log = LogStore(dao, today)

    val state: Flow<FtpState> = combine(settings.oldFtpWatts, saved(), dao.watchState()) { old, saved, sync ->
        // The database update cleared the time of the last sync, so there has been a complete one since.
        FtpState.of(old, saved, ready = sync == null || sync.lastSyncAt != null)
    }.distinctUntilChanged()

    private fun saved(): Flow<Int?> = log.entries.map { entries ->
        entries.mapNotNull { it.record as? UserStat }.lastOrNull { it.stat == Stat.FTP }?.value?.toInt()
    }

    suspend fun save(watts: Int) {
        require(watts > 0) { "FTP must be above 0" }
        log.add(UserStat(Stat.FTP.wire, today().toString(), watts.toDouble()))
        // Removed only now, so a stop in between can't lose it.
        settings.forgetOldFtp()
    }

    /** Returns whether something was added. */
    suspend fun settle(state: FtpState): Boolean {
        when (state.next) {
            FtpState.Next.NOTHING -> Unit
            FtpState.Next.ADD -> save(checkNotNull(state.watts))
            FtpState.Next.FORGET -> settings.forgetOldFtp()
        }
        return state.next == FtpState.Next.ADD
    }

    /** The user chose the FTP from the other device. */
    suspend fun useOther() = settings.forgetOldFtp()
}
