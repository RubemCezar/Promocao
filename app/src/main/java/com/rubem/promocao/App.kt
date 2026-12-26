package com.rubem.promocao

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Checagem.criarCanal(this)
        Checagem.agendar(this)
    }
}
