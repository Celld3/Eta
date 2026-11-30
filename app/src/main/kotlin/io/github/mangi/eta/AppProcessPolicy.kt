// CI 故意插入的编译错误（第五轮，最终验证），随后立即撤回
private val __ciIntentionalError5: Int = "notAnInt"

// CI 故意插入的编译错误（第四轮，最终验证），随后立即撤回
private val __ciIntentionalError4: Int = "notAnInt"

package io.github.mangi.eta

internal object AppProcessPolicy {
    fun shouldInitializeFullRuntime(processName: String, packageName: String): Boolean =
        processName == packageName
}
