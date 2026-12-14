package com.baigao.countdown

import android.app.Application

/** eink flavor 在此挂上黑白皮肤；主版 flavor 中 EinkSkin.install() 是空操作。 */
class CountdownApp : Application() {
    override fun onCreate() {
        super.onCreate()
        EinkSkin.install(this)
    }
}
