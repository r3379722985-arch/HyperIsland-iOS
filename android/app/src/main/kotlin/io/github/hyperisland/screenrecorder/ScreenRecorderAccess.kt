package io.github.hyperisland.screenrecorder

/**
 * 录屏控制服务的调用方判定（纯逻辑，便于单测）。
 *
 * 服务必须 exported（录屏进程、安全中心都在别的进程里绑定），所以鉴权靠
 * Messenger 的 sendingUid：系统填的真实 UID，调用方伪造不了。
 * - 内部协议（录屏进程上报状态/接收指令）：只认自身与小米录屏应用；
 * - 跨应用 API：自身、录屏应用、安全中心放行，其余应用必须持有 signature 级权限
 *   （即与本模块同签名），普通第三方应用声明了权限也拿不到。
 */
internal object ScreenRecorderAccess {

    const val SECURITY_CENTER_PACKAGE = "com.miui.securitycenter"

    fun isAllowedInternal(uid: Int, ownUid: Int, packages: Collection<String>): Boolean {
        if (uid <= 0) return false
        if (uid == ownUid) return true
        return ScreenRecorderContract.TARGET_PACKAGE in packages
    }

    fun isAllowedApi(
        uid: Int,
        ownUid: Int,
        packages: Collection<String>,
        hasSignaturePermission: Boolean,
    ): Boolean {
        if (isAllowedInternal(uid, ownUid, packages)) return true
        if (uid <= 0) return false
        if (SECURITY_CENTER_PACKAGE in packages) return true
        return hasSignaturePermission
    }
}
