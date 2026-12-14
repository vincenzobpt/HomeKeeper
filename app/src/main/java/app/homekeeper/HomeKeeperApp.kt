package app.homekeeper

import android.app.Application

class HomeKeeperApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Privileged.init(this)
    }
}
