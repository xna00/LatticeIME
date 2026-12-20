// App.kt — 应用入口：进程启动时最先执行（早于任何 Activity/Service 组件创建），每进程只调一次。
//   清理更新缓存 APK（cacheDir/updates/）：安装新版本 → 系统结束旧进程、启动新进程 → 本方法清掉
//   上次安装/下载残留的安装包。时机 = 进程启动（应用启动），比 IME service onCreate 更准（不受
//   service 同进程重建影响，只清一次）。误删「已下载待安装」的 APK 无妨：UpdateManager.start()
//   启动即检查，发现新版本会自动重新下载。
package com.xna.lattice

import android.app.Application
import com.xna.lattice.update.UpdateManager

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        UpdateManager.cleanCache(this)
    }
}
