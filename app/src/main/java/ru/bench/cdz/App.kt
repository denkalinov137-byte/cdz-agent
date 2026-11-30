// language: Kotlin, file: App.kt, target: Android 11+
package ru.bench.cdz

import android.app.Application

class App : Application() {
    val cfg by lazy { Config(this) }
    val log by lazy { LogStore(this) }
    val engine by lazy { SolverEngine(this, cfg, log) }

    override fun onCreate() {
        super.onCreate()
    }
}
