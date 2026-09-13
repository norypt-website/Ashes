package com.norypt.ashes

import android.app.Application
import com.norypt.ashes.di.AppGraph
import com.norypt.ashes.service.Notifications

class AshesApp : Application() {

    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        Notifications.ensureChannels(this)
        // Give back any space a killed or rebooted wipe left claimed. Runs before a new job can start.
        graph.startupRecovery()
    }
}
