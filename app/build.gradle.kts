plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val releaseStoreFile = System.getenv("ETA_RELEASE_STORE_FILE")
val releaseStorePassword = System.getenv("ETA_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = System.getenv("ETA_RELEASE_KEY_ALIAS")
val releaseKeyPassword = System.getenv("ETA_RELEASE_KEY_PASSWORD")
val hasReleaseSigning = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() }

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

// CI 对非发版构建传入提交号，按 SemVer 构建元数据追加为 +<sha>，不影响版本先后；本地与发版构建不传
val buildMetadata = providers.gradleProperty("eta.buildMetadata").orNull?.takeIf { it.isNotBlank() }
require(buildMetadata == null || buildMetadata.matches(Regex("[0-9A-Za-z.-]+"))) {
    "eta.buildMetadata 只能包含字母、数字、点和连字符"
}
// 提交号不再写进 versionName：versionName 会进入 AndroidManifest，一旦随提交变化，
// manifest 合并、R8、资源打包等下游任务的缓存键就全部失效，CI 每次只能全量重跑。
// 这里把提交号留到输出文件名上，manifest 与 versionName 保持稳定，缓存才跨提交复用。
val buildFileSuffix = buildMetadata?.let { "+$it" }.orEmpty()

android {
    namespace = "io.github.mangi.eta"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "io.github.celld3.eta"
        minSdk = 34
        targetSdk = 37
        // versionCode 规则：yyyyMMdd + 两位当日序号（01 起），发版时随 versionName 一起手动递增。
        versionCode = 2026112501
        versionName = "4.0.0"

        ndk {
            // 同时过滤本地与依赖 AAR 的原生库，确保 APK 仅包含 ARM64。
            abiFilters += "arm64-v8a"
        }

        // 本地离线识别的开关。打开后设置页才出现「本地识别」这一项。
        buildConfigField("boolean", "LOCAL_ASR_ENABLED", "true")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(requireNotNull(releaseStoreFile))
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            // 版本名带构建类型标记，设置页与 APK 文件名据此区分 Debug 包
            versionNameSuffix = "-debug"
            isMinifyEnabled = false
            isPseudoLocalesEnabled = true
        }
        release {
            versionNameSuffix = ""
            signingConfig = signingConfigs.findByName("release")
            // R8 全程序分析单次要 140s 以上，比其余所有任务加起来还贵。日常 main 构建
            // 只需要能装能跑的包，混淆那几个 MB 的体积收益不值得这个时间，CI 日常构建
            // 传 -Peta.minifyRelease=false 关掉；发版标签保持默认 true，正式包依旧混淆。
            val minifyRelease =
                (findProperty("eta.minifyRelease") ?: "true").toString().toBoolean()
            isMinifyEnabled = minifyRelease
            // 资源压缩的后期步骤（convertShrunkResourcesToBinaryRelease）在 R8 输出变化时
            // 要近 100s 重跑，而日常 CI 构建并不需要那几个 MB 的体积收益。默认关闭，
            // 发版时用 -Peta.shrinkResources=true 打开。AGP 不允许在没有 R8 时压缩资源。
            isShrinkResources = minifyRelease &&
                (findProperty("eta.shrinkResources") ?: "false").toString().toBoolean()
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_25
        targetCompatibility = JavaVersion.VERSION_25
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    androidResources {
        localeFilters += listOf("en", "b+zh+Hans", "b+zh+Hant")
    }

    packaging {
        dex {
            useLegacyPackaging = true
        }
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += setOf("**/libproot_exec.so", "**/libproot_loader.so", "**/libeta_pty.so")
            // 本地识别的 AAR 只带 arm64-v8a 一份，其余 ABI 已在 app/libs 里裁掉；
            // 这里再挡一次，避免将来换回完整 AAR 时把另外三份带进 APK。
            excludes += setOf("lib/armeabi-v7a/**", "lib/x86/**", "lib/x86_64/**")
        }
        resources {
            // 合并 Xposed 模块声明，避免 release 裁剪后模块入口失效
            merges += "META-INF/xposed/*"
            // 仅排除会引发打包冲突的签名/版本元数据，避免误伤 Compose 资源
            excludes += "META-INF/*.kotlin_module"
            excludes += "META-INF/INDEX.LIST"
            excludes += "META-INF/io.netty.versions.properties"
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
        // versionCode 采用日期编码，已发布值只能递增；上限 2100000000 足够覆盖到 2099 年。
        disable += "HighAppVersionCode"
        // 默认连测试源码一起分析。lintAnalyzeDebugUnitTest 实测要 176s，比被测代码
        // 本身的分析还慢；测试代码不进 APK，这里的告警对产物没有影响。
        // 默认跳过，需要时用 -Peta.lintCheckTestSources=true 打开。
        checkTestSources =
            (findProperty("eta.lintCheckTestSources") ?: "false").toString().toBoolean()
        checkDependencies = false
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric 在高版本 JDK 下需要访问内部 API，参数只作用于测试 JVM。
        unitTests.all {
            // 单元测试默认只在单个 fork 里串行跑，CI 的 4 核基本闲置。326 个测试类，
            // 实测 testDebugUnitTest 独占 283s。按核数并行，CI 通过 TEST_MAX_FORK 传入。
            it.maxParallelForks = (System.getenv("TEST_MAX_FORK")
                ?: Runtime.getRuntime().availableProcessors().coerceAtMost(4).toString()).toInt()
            it.jvmArgs(
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.net=ALL-UNNAMED",
                "--add-opens=java.base/java.security=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
                "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
                "--enable-native-access=ALL-UNNAMED",
            )
        }
    }
}

androidComponents {
    onVariants { variant ->
        // 文件名 = versionName + 构建元数据：versionName 保持稳定以复用缓存，
        // 提交号只体现在这里，相邻构建的产物依旧不会互相覆盖
        variant.outputs.forEach { output ->
            output.outputFileName.set(output.versionName.map { "Eta-v$it$buildFileSuffix.apk" })
        }
    }
}

// lintDebug 会为 main、unitTest、androidTest 各建一份分析分片，其中 unitTest 与
// androidTest 的分片要把主源码再扫一遍，实测多花近 120s，而它们只影响测试代码的告警。
// 主源码由 lintAnalyzeDebug 覆盖，这里默认关掉两个测试分片；需要时传
// -Peta.lintCheckTestSources=true 打开。
val lintCheckTestSources =
    (findProperty("eta.lintCheckTestSources") ?: "false").toString().toBoolean()
tasks.matching {
    it.name.matches(Regex("lintAnalyze(\\w+)?(UnitTest|AndroidTest)"))
}.configureEach {
    enabled = lintCheckTestSources
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs.nio)
    implementation(libs.jsoup)
    implementation(libs.commons.compress)
    implementation(libs.xz)
    // 本地离线识别：sherpa-onnx 2.0.1，onnxruntime 已静态链接进 libsherpa-onnx-jni.so，
    // AAR 已裁掉非 arm64 的原生库。模型不打进 APK，按需下载。
    implementation(files("libs/sherpa-onnx-arm64-2.0.1.aar"))
    compileOnly(libs.libxposed.api)
    // UI 侧 RemotePreferences 写入桥：通过 XposedService 将配置提交到 LSPosed 数据库；
    // Hook 侧用 XposedInterface.getRemotePreferences 读取当前进程持有的配置缓存。
    implementation(libs.libxposed.service)
    implementation(libs.dexkit)
    constraints {
        // 锁定窗口尺寸与 AndroidX 核心组件版本，避免依赖传递版本漂移。
        implementation(libs.androidx.compose.window.size)
        implementation(libs.androidx.core.ktx)
    }
    implementation(libs.miuix.ui)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.glass)
    implementation(libs.miuix.glass.icons)
    implementation(libs.miuix.material)
    implementation(libs.miuix.nav)
    implementation(libs.miuix.preference)
    implementation(libs.material.icons.extended)
    implementation(libs.androidx.navigationevent)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.activity.compose)
    // 只使用 GFM 解析器；聊天渲染层由 ui/markdown 自建，按块冻结并接入逐字显现。
    implementation(libs.intellij.markdown)
    implementation(libs.ratex.android)
    implementation(libs.hidden.api.bypass)

    // DataStore：Provider / Model 结构化 JSON 与当前选中 ID 等键值
    implementation(libs.datastore.preferences)
    implementation(libs.androidx.work.runtime)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // OkHttp：替代 HttpURLConnection，支持 SSE
    implementation(libs.okhttp)
    implementation(libs.nimbus.jose.jwt)
    implementation(libs.okhttp.sse)

    // Kotlinx Serialization：Provider 设置与运行时配置 JSON
    implementation(libs.kotlinx.serialization.json)

    // Coroutines：显式引入，避免依赖传递版本不确定
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.room.testing)
    testImplementation(libs.robolectric)
}
