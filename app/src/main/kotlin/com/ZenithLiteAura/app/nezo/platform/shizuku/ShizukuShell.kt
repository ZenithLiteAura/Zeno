package com.ZenithLiteAura.app.nezo.platform.shizuku

import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import android.util.Log
import com.ZenithLiteAura.app.nezo.platform.PlatformLog
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * 以 **Shizuku shell 身份** 起子进程的统一入口（剪贴板 Exec 监听、logcat 采集共用）。
 *
 * 两条路径（Android 17 上反射可能被限制，所以留 AIDL 兜底）：
 * 1. 反射 `Shizuku.newProcess(String[], String[], String)`（13.x 是 private static，Nexio 同款）；
 * 2. 直接走 AIDL：`IShizukuService.newProcess(...)` → [IRemoteProcess]（shizuku-aidl 依赖已编译进 APK）。
 *
 * 返回的 [java.lang.Process] 可正常 `getInputStream()/getErrorStream()/destroy()`。
 */
internal object ShizukuShell {

    private const val TAG = "NezoShizuku"

    /** 是否有 Shizuku 且已授权（能起 shell 进程） */
    fun canRun(): Boolean = runCatching {
        Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /** `sh -c "<command>"` 起进程 */
    fun startShellCommand(command: String): java.lang.Process? =
        newProcess(arrayOf("sh", "-c", command))

    fun newProcess(args: Array<String>): java.lang.Process? {
        newProcessByReflection(args)?.let { return it }
        return newProcessByAidl(args)
    }

    // ── 路径 1：反射 rikka.shizuku.Shizuku.newProcess ─────────────────────

    private fun newProcessByReflection(args: Array<String>): java.lang.Process? {
        runCatching {
            val method = Shizuku::class.java.getMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            )
            val started = method.invoke(null, args, null, null) as? java.lang.Process
            if (started != null) {
                PlatformLog.info("Shizuku.newProcess（public）调用成功")
                return started
            }
        }.onFailure {
            Log.i(TAG, "newProcess(public) 不可用：${it.javaClass.simpleName}: ${it.message}")
        }

        runCatching {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            )
            method.isAccessible = true
            val started = method.invoke(null, args, null, null) as? java.lang.Process
            if (started != null) {
                PlatformLog.info("Shizuku.newProcess（private 反射）调用成功")
                return started
            }
        }.onFailure {
            Log.w(TAG, "newProcess(private) 反射失败：${it.javaClass.simpleName}: ${it.message}")
        }

        return null
    }

    // ── 路径 2：AIDL IShizukuService.newProcess ──────────────────────────

    private fun newProcessByAidl(args: Array<String>): java.lang.Process? = runCatching {
        val binder = Shizuku.getBinder() ?: return@runCatching null
        val service = IShizukuService.Stub.asInterface(binder) ?: return@runCatching null
        val remote = service.newProcess(args, null, null)
        RemoteProcessAdapter(remote)
    }.onFailure {
        PlatformLog.warn("Shizuku AIDL newProcess 失败：${it.javaClass.simpleName}: ${it.message}")
        Log.w(TAG, "AIDL newProcess 失败", it)
    }.getOrNull()
}

/** 把 [IRemoteProcess] 包成 Java 的 [java.lang.Process]，方便按行读 stdout */
private class RemoteProcessAdapter(private val remote: IRemoteProcess) : java.lang.Process() {

    private val input: InputStream by lazy {
        runCatching { ParcelFileDescriptor.AutoCloseInputStream(remote.inputStream) }
            .getOrDefault(ByteArrayInputStream(ByteArray(0)))
    }

    private val output: OutputStream by lazy {
        runCatching { ParcelFileDescriptor.AutoCloseOutputStream(remote.outputStream) }
            .getOrDefault(java.io.ByteArrayOutputStream())
    }

    private val error: InputStream by lazy {
        runCatching { ParcelFileDescriptor.AutoCloseInputStream(remote.errorStream) }
            .getOrDefault(ByteArrayInputStream(ByteArray(0)))
    }

    override fun getInputStream(): InputStream = input

    override fun getOutputStream(): OutputStream = output

    override fun getErrorStream(): InputStream = error

    override fun waitFor(): Int = runCatching { remote.waitFor() }.getOrDefault(-1)

    override fun exitValue(): Int = runCatching { remote.exitValue() }.getOrDefault(-1)

    override fun destroy() {
        runCatching { remote.destroy() }
    }

    override fun isAlive(): Boolean = runCatching { remote.alive() }.getOrDefault(false)
}