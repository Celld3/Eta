// CI 故意插入的编译错误（第三轮），验证失败报告抓日志，随后立即撤回
private val __ciIntentionalError3: Int = "notAnInt"

package io.github.mangi.eta

internal object AppProcessPolicy {
    fun shouldInitializeFullRuntime(processName: String, packageName: String): Boolean =
        processName == packageName
}
