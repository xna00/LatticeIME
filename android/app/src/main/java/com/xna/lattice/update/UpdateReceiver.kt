// UpdateReceiver.kt — 更新通知动作（安装/稍后提醒/忽略此版本）接收器：转调 UpdateManager。
package com.xna.lattice.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_INSTALL -> UpdateManager.install(context)
            ACTION_LATER -> UpdateManager.snooze(context)
            ACTION_IGNORE -> UpdateManager.ignore(context)
        }
    }

    companion object {
        const val ACTION_INSTALL = "com.xna.lattice.UPDATE_INSTALL"
        const val ACTION_LATER = "com.xna.lattice.UPDATE_LATER"
        const val ACTION_IGNORE = "com.xna.lattice.UPDATE_IGNORE"
    }
}
