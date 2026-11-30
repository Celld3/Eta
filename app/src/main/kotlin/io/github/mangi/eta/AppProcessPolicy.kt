// CI 故意插入的编译错误，验证失败报告，随后立即撤回
private val __ciIntentionalError: Int = "notAnInt"

package io.github.mangi.eta

internal object AppProcessPolicy {
    fun shouldInitializeFullRuntime(processName: String, packageName: String): Boolean =
        processName == packageName
}
