package id.pedede

import android.app.Application

class PedeApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
