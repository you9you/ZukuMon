package com.github.you9you.zukumon.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

enum class ShizukuStatus {
    Checking,
    NotInstalled,   // 没装 Shizuku
    NotRunning,     // 装了但没激活
    OldServer,      // 服务端协议 < v11，不支持
    NoPermission,   // 待授权
    DeniedForever,  // 用户勾了「不再询问」
    Ready,
}

/**
 * Shizuku 状态机 + UserService 生命周期 + RPC 通道。
 * 监听器全部回调到主线程；bindUserService 仅在已授权后调用。
 */
class ShizukuBridge(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())

    private val _status = MutableStateFlow(ShizukuStatus.Checking)
    val status: StateFlow<ShizukuStatus> = _status

    private val _service = MutableStateFlow<IBinder?>(null)
    val service: StateFlow<IBinder?> = _service

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, ProcService::class.java.name)
    ).daemon(false).tag("procmon").version(1)
        // Sui 强制要求非空（Shizuku 可空），不设则 bindUserService 抛 NPE
        .processNameSuffix("procmon")

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            Log.d(TAG, "user service connected: $name")
            _service.value = binder
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.d(TAG, "user service disconnected")
            _service.value = null
        }
    }

    private val binderReceived = Shizuku.OnBinderReceivedListener {
        refresh()
        bindServiceIfNeeded()
    }

    private val binderDead = Shizuku.OnBinderDeadListener {
        _service.value = null
        refresh()
    }

    private val permResult = Shizuku.OnRequestPermissionResultListener { _, result ->
        if (result == PackageManager.PERMISSION_GRANTED) bindServiceIfNeeded()
        refresh()
    }

    init {
        Shizuku.addBinderReceivedListenerSticky(binderReceived, mainHandler)
        Shizuku.addBinderDeadListener(binderDead, mainHandler)
        Shizuku.addRequestPermissionResultListener(permResult, mainHandler)
        refresh()
    }

    fun requestPermission() {
        runCatching { Shizuku.requestPermission(PERM_REQ) }
    }

    fun refresh() {
        _status.value = when {
            !Shizuku.pingBinder() ->
                if (isShizukuInstalled()) ShizukuStatus.NotRunning else ShizukuStatus.NotInstalled

            Shizuku.isPreV11() -> ShizukuStatus.OldServer

            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED ->
                if (Shizuku.shouldShowRequestPermissionRationale()) ShizukuStatus.DeniedForever
                else ShizukuStatus.NoPermission

            else -> ShizukuStatus.Ready
        }
        Log.d(TAG, "status=${_status.value} uid=${runCatching { Shizuku.getUid() }.getOrDefault(-1)} " +
            "ver=${runCatching { Shizuku.getVersion() }.getOrDefault(-1)}")
        if (_status.value == ShizukuStatus.Ready) bindServiceIfNeeded()
    }

    /** 详情/杀进程/快照的统一入口，IO 线程执行 */
    suspend fun rpc(cmd: String, timeoutMs: Long = 10_000): String = withContext(Dispatchers.IO) {
        val binder = _service.value ?: throw IllegalStateException("user service not bound")
        withTimeout(timeoutMs) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeString(cmd)
                if (!binder.transact(ProcService.RPC_TX, data, reply, 0))
                    throw IllegalStateException("transact failed")
                reply.readString().orEmpty()
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    /** 解绑并杀掉远程进程；ViewModel onCleared 时调用 */
    fun destroy() {
        Shizuku.removeBinderReceivedListener(binderReceived)
        Shizuku.removeBinderDeadListener(binderDead)
        Shizuku.removeRequestPermissionResultListener(permResult)
        _service.value?.let { b ->
            runCatching {
                val data = Parcel.obtain()
                b.transact(ProcService.DESTROY_TX, data, null, IBinder.FLAG_ONEWAY)
                data.recycle()
            }
        }
        runCatching { Shizuku.unbindUserService(userServiceArgs, connection, true) }
        _service.value = null
        _status.value = ShizukuStatus.Checking
    }

    private fun bindServiceIfNeeded() {
        if (_service.value != null) return
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return
        runCatching { Shizuku.bindUserService(userServiceArgs, connection) }
            .onFailure { Log.w(TAG, "bindUserService failed", it) }
    }

    private fun isShizukuInstalled(): Boolean = runCatching {
        context.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
        true
    }.getOrDefault(false)

    companion object {
        const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
        private const val PERM_REQ = 1001
        private const val TAG = "ZukuMon"
    }
}
