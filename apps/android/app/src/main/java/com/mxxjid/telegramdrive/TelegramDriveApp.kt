package com.mxxjid.telegramdrive

import android.app.Application
import com.mxxjid.telegramdrive.di.AppContainer

class TelegramDriveApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
