package com.wtx.aiagent

import android.app.Application
import com.wtx.aiagent.data.Store

class AgentApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
    }
}
