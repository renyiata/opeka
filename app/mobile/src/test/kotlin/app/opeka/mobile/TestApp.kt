package app.opeka.mobile

import android.app.Application
import androidx.work.testing.WorkManagerTestInitHelper

/** Used by every test, through robolectric.properties. Background work is accepted but never runs by itself. */
class TestApp : Application() {
    override fun onCreate() {
        super.onCreate()
        WorkManagerTestInitHelper.initializeTestWorkManager(this)
    }
}
