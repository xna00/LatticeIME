// PermissionActivity.kt — 麦克风权限申请（用到再申请）：透明一瞬 Activity，结果回传 VoicePerm。
//   IME（Service）无法直接 requestPermissions，故拉起本页；拒绝后 finish 回键盘，VoicePerm 通知控制器。
package com.xna.lattice.voice

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class PermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            VoicePerm.deliver(true)
            finish()
            return
        }
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        VoicePerm.deliver(grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED)
        finish()
    }
}
