package com.lonng.carmusic.playback

// long 2026-09-06: 系统媒体控件、蓝牙和可信伴生设备需要跨进程连接锁屏播放;普通第三方应用不能借此操控播放队列(参考 biu 项目 ControllerTrustPolicy)。
class ControllerTrustPolicy(
    private val applicationPackage: String,
    private val applicationUid: Int,
) {
    fun isAllowed(
        controllerPackage: String,
        controllerUid: Int,
        isSystemTrusted: Boolean,
    ): Boolean {
        return isSystemTrusted ||
            (controllerPackage == applicationPackage && controllerUid == applicationUid)
    }
}
