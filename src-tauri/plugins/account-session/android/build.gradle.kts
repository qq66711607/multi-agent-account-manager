import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.gradle.process.ExecOperations

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

abstract class BuildSingBox @Inject constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectory: DirectoryProperty

    @get:Input
    abstract val ndkHome: Property<String>

    @get:Input
    abstract val androidAbis: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun build() {
        execOperations.exec {
            commandLine("bash", sourceDirectory.file("build.sh").get().asFile, "android", outputDirectory.get().asFile)
            if (ndkHome.get().isNotEmpty()) environment("NDK_HOME", ndkHome.get())
            if (androidAbis.get().isNotEmpty()) environment("SINGBOX_ANDROID_ABIS", androidAbis.get())
        }
    }
}

android {
    namespace = "com.ldjx.accountmanager.session"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
    }

    androidResources {
        noCompress += "apk"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

}

androidComponents.onVariants { variant ->
    val task = tasks.register<BuildSingBox>("build${variant.name.replaceFirstChar { it.uppercaseChar() }}SingBox") {
        sourceDirectory.set(layout.projectDirectory.dir("../../../mobile-sing-box"))
        ndkHome.set(providers.environmentVariable("NDK_HOME").orElse(
            providers.environmentVariable("ANDROID_NDK_HOME"),
        ).orElse(providers.environmentVariable("ANDROID_NDK_ROOT")).orElse(""))
        androidAbis.set(providers.environmentVariable("SINGBOX_ANDROID_ABIS").orElse(""))
    }
    variant.sources.jniLibs?.addGeneratedSourceDirectory(task, BuildSingBox::outputDirectory)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.webkit:webkit:1.18.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation(project(":tauri-android"))
    // Fork-only: in-app WebView kernel upgrade (Huawei HarmonyOS 4.2)
    implementation("io.github.jonanorman.android.webviewup:core:0.1.0")
}

// Fork-only (qq66711607): fetch the pinned Google WebView 133 kernel APK
// into assets at build time and verify its sha256. The kernel is never
// downloaded at runtime and never committed to git (241MB binary).
abstract class FetchWebViewKernel @Inject constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun fetch() {
        val out = outputFile.get().asFile
        val expectedSha256 =
            "6e61b4190a9ee01945a10c4fd09b9623d3097eb304873eaed74d7bb65c16d43c"
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { b -> "%02x".format(b) }
        }
        if (out.exists() && sha256(out) == expectedSha256) {
            logger.lifecycle("WebView kernel asset already present and verified: $out")
            return
        }
        out.parentFile.mkdirs()
        val url = "https://github.com/JonaNorman/WebViewPackage/releases/download/" +
            "google/133.0.6943.138_min26_arm32%2B64.apk"
        execOperations.exec {
            commandLine("curl", "-fL", "--retry", "3", "-o", out.absolutePath, url)
        }
        val actual = sha256(out)
        check(actual == expectedSha256) {
            "WebView kernel sha256 mismatch: expected $expectedSha256 got $actual"
        }
        logger.lifecycle("WebView kernel asset verified: $out")
    }
}

val fetchWebViewKernel = tasks.register<FetchWebViewKernel>("fetchWebViewKernel") {
    outputFile.set(
        layout.projectDirectory.file(
            "src/main/assets/webview-133.0.6943.138-arm32_64.apk"
        )
    )
}

tasks.named("preBuild") {
    dependsOn(fetchWebViewKernel)
}
