package com.teaching.magnetplayer

import android.app.Application
import com.teaching.magnetplayer.data.AppDatabase
import com.teaching.magnetplayer.data.SettingsRepository
import com.teaching.magnetplayer.data.TaskController
import com.teaching.magnetplayer.data.TaskRepository
import com.teaching.magnetplayer.engine.EngineHolder

class AppContainer(private val app: Application) {

    val engineHolder: EngineHolder by lazy { EngineHolder(app) }

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(app) }

    private val db: AppDatabase by lazy { AppDatabase.create(app) }

    val repository: TaskRepository by lazy {
        TaskRepository(db.taskDao(), db.taskFileDao(), db.historyDao())
    }

    val controller: TaskController by lazy {
        TaskController(app, engineHolder, repository, settingsRepository)
    }
}
