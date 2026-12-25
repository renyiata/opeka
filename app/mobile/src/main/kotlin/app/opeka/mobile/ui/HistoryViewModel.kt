package app.opeka.mobile.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import app.opeka.mobile.data.RideAnswers
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.RideDetail
import app.opeka.mobile.data.RideStore
import app.opeka.mobile.sync.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

class HistoryViewModel(app: Application) : AndroidViewModel(app) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = RideStore(RideDatabase.get(app).rides())

    fun detail(rideId: String): Flow<RideDetail?> = store.detail(rideId).flowOn(Dispatchers.Default)

    fun answer(rideId: String, answers: RideAnswers, shown: RideAnswers) = change { store.answer(rideId, answers, shown) }

    fun delete(rideId: String) = change { store.delete(rideId) }

    private fun change(action: suspend () -> Unit) {
        scope.launch {
            action()
            SyncWorker.soon(getApplication())
        }
    }

    override fun onCleared() = scope.cancel()
}
