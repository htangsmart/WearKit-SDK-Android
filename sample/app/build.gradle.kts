import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin)
    alias(libs.plugins.ksp)
}
kotlin {
    jvmToolchain(8)
}

// Keep Kotlin bytecode on Java 8 while running JVM unit tests on JDK 17 (required by AGP 8 / compileSdk 34+ test classpath).
tasks.withType<Test>().configureEach {
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(17))
    })
}

// 从主仓库 secrets/aikit.local.properties 读取调试参数，避免写入会公开的子仓
val aikitLocalProps = loadAikitLocalProperties()

android {
    signingConfigs {
        create("wearkit") {
            storeFile = file("keystore/debug.keystore")
            storePassword = "android"
            keyPassword = "android"
            keyAlias = "androiddebugkey"
        }
    }

    namespace = "com.topstep.wearkit.sample"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.topstep.wearkit.sample"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0.2-${SimpleDateFormat("yyMMddHHmm").format(Date())}"
        multiDexEnabled = true

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "isSupportFitCloud", "true")
        buildConfigField("boolean", "isSupportFlyWear", "true")
        buildConfigField("boolean", "isSupportShenJu", "true")
        buildConfigField("boolean", "isSupportProtoTb", "true")
        buildConfigField("boolean", "isSupportAbMate", "true")
        buildConfigField("String", "AIKIT_CHANNEL", aikitLocalProps.quoted("channel"))
        buildConfigField("String", "AIKIT_MAC_ADDRESS", aikitLocalProps.quoted("macAddress"))
        buildConfigField("String", "AIKIT_CUSTOM_PROMPT", aikitLocalProps.quoted("customPrompt"))

        ksp {
            arg("room.schemaLocation", "$projectDir/schemas")
            arg("room.incremental", "true")
            arg("room.expandProjection", "true")
        }
    }

    flavorDimensions += "size"
    productFlavors {
        create("full") {
            dimension = "size"
            ndk {
                abiFilters += listOf("armeabi-v7a", "arm64-v8a")
            }
        }
        create("lite") {
            dimension = "size"
            versionNameSuffix = "-lite"
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    packaging {
        //解决多个第三库里都包含这个so，导致无法编译的问题
        jniLibs.pickFirsts.add("**/libc++_shared.so")
        jniLibs.pickFirsts.add("**/libonnxruntime.so")
        //解决多个"META-INF/INDEX.LIST"文件的问题
        resources.excludes.add("META-INF/INDEX.LIST")
        //各 Netty 模块都带一份版本属性，键互不冲突，合并后保留
        resources.merges.add("META-INF/io.netty.versions.properties")
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("wearkit")
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("wearkit")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
    configurations.configureEach {
        resolutionStrategy.cacheChangingModulesFor(0, TimeUnit.SECONDS)
        resolutionStrategy.cacheDynamicVersionsFor(0, TimeUnit.SECONDS)
        if (!isDeveloperEnvironment()) {
            // Unify transitive WearKit dependencies from remote IMKit AARs with local project modules.
            resolutionStrategy.dependencySubstitution {
                substitute(module("com.topstep.wearkit:sdk-apis")).using(project(":sdk-apis"))
                substitute(module("com.topstep.wearkit:sdk-base")).using(project(":sdk-base"))
            }
        }
    }
}

// Reduce apk size of lite flavor
extensions.configure<ApplicationAndroidComponentsExtension>("androidComponents") {
    onVariants(selector().withFlavor("size" to "lite")) { variant ->
        variant.packaging.jniLibs.excludes.addAll(
            listOf(
                //sdk-flywear-adapter(Very few devices)
                "**/libpython3.11.so",
                "**/libcrypto1.1.so",
                "**/libsqlite3.so",
                "**/libssl1.1.so",
                "**/libpersimwear.so",
                "**/libffi.so",

                //vlc(Uncommon functions)
                "**/libvlc.so",
                "**/libvlcjni.so",

                //huawei scanplus(Uncommon functions)
                "**/libscannative.so",
            )
        )
    }
}

afterEvaluate {
    android.applicationVariants.configureEach {
        if (buildType.name != "debug") return@configureEach
        val variant = this
        val installTaskName = "install${variant.name.replaceFirstChar { it.uppercaseChar() }}"
        tasks.matching { it.name == installTaskName }.configureEach {
            doLast {
                val flavorName = variant.flavorName ?: "default"
                val oldApkFile = variant.outputs.first().outputFile
                val newApkFile = file(
                    "${layout.buildDirectory.get()}/outputs/apk/${flavorName}/debug/WearKit-sample-${flavorName}-v${variant.versionName}.apk"
                )
                newApkFile.parentFile.mkdirs()
                if (newApkFile.exists()) newApkFile.delete()
                if (oldApkFile.exists()) oldApkFile.copyTo(newApkFile, overwrite = true)
            }
        }
    }
}

dependencies {
    //WearKit Required
    val wearkitVersion = "3.0.3.2-CHAT-SNAPSHOT"
    val wearkitChanging = wearkitVersion.contains("SNAPSHOT")
    if (isDeveloperEnvironment()) {
        //For developer environment, use remote dependencies
        implementation("com.topstep.wearkit:sdk-core:$wearkitVersion") { isChanging = wearkitChanging }
        implementation("com.topstep.wearkit:sdk-flywear-adapter:$wearkitVersion") { isChanging = wearkitChanging }
        implementation("com.topstep.wearkit:sdk-fitcloud-adapter:$wearkitVersion") { isChanging = wearkitChanging }
        implementation("com.topstep.wearkit:sdk-shenju-adapter:$wearkitVersion") { isChanging = wearkitChanging }
        implementation("com.topstep.wearkit:sdk-prototb-adapter:$wearkitVersion") { isChanging = wearkitChanging }
        implementation("com.topstep.wearkit:sdk-abmate-adapter:$wearkitVersion") { isChanging = wearkitChanging }
    } else {
        //For author environment, use local project
        implementation(project(":sdk-core"))
        implementation(project(":sdk-flywear-adapter"))
        implementation(project(":sdk-fitcloud-adapter"))
        implementation(project(":sdk-shenju-adapter"))
        implementation(project(":sdk-prototb-adapter"))
        implementation(project(":sdk-abmate-adapter"))
    }
    implementation(libs.timber)
    implementation(libs.rxjava)
    implementation(libs.rxandroid)
    implementation(libs.rxandroidble)

    //RTSP playback - libVLC（Media3 RTSP 对非标 SDP 容错差，换 libVLC）
    implementation("org.videolan.android:libvlc-all:3.6.0")

    //Base
    implementation(platform(libs.kotlin.coroutines.bom))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-rx3")
    implementation(libs.androidx.core)
    implementation(libs.androidx.appcompat)
    implementation(libs.google.material)
    implementation(libs.androidx.constraint)

    //JetPack-Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    //JetPack-Navigation
    implementation(libs.androidx.navigation.fragment)
    implementation(libs.androidx.navigation.ui)

    //JetPack-multidex
    implementation(libs.androidx.multidex)

    //Moshi
    implementation(libs.moshi)
    ksp(libs.moshi.compiler)

    //permission
    implementation(libs.permissionx)

    //retrofit2
    implementation(libs.retrofit2)
    implementation(libs.retrofit2.moshi)
    implementation(libs.okhttp3.logging)

    //others
    implementation(libs.kilnn.toolkit)
    implementation(libs.mars.xlog)

    //glide
    implementation(libs.glide)
    ksp(libs.glide.compiler)
    implementation(libs.glide.okhttp3)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.espresso.core)

    //JetPack-CameraX
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.extensions)
    implementation(libs.androidx.camera.video)
    implementation(libs.androidx.window)

    //aikit
    val aikitVersion = "1.0.4-UGREEN-SNAPSHOT"
    val aikitChanging = aikitVersion.contains("SNAPSHOT")
    implementation("com.topstep.aikit:aikit-base:$aikitVersion") { isChanging = aikitChanging }
    implementation("com.topstep.aikit:aikit-starburst:$aikitVersion") { isChanging = aikitChanging }
    implementation("com.topstep.aikit:aikit-eyeear:$aikitVersion") { isChanging = aikitChanging }
    implementation("com.topstep.aikit:aikit-mltcloud:$aikitVersion") { isChanging = aikitChanging }
    // Opus decode use for SaveWavForDebug
    implementation("com.topstep.opus:lib-opustool:1.1.0")

    //protobuf
    implementation(libs.protobuf)

    // ProtoTb custom video dial. SDK does not ship FFmpeg .so; see FFmpegExecutor.
    implementation("com.antonkarpenko:ffmpeg-kit-min-gpl:2.1.0")

    implementation(libs.kilnn.wheelview)
    implementation("com.huawei.hms:scanplus:2.12.0.301")

    // IMKit (full flavor only; excluded from lite to avoid APK size bloat)
    val imkitVersion = "2.1.0-SNAPSHOT"
    val imkitChanging = imkitVersion.contains("SNAPSHOT")
    val offlineSttVersion = "2.1.0-SNAPSHOT"
    val offlineSttChanging = offlineSttVersion.contains("SNAPSHOT")
    "fullImplementation"("com.topstep.imkit:whatsapp-client:$imkitVersion") { isChanging = imkitChanging }
    "fullImplementation"("com.topstep.imkit:telegram-client:$imkitVersion") { isChanging = imkitChanging }
    "fullImplementation"("com.topstep.imkit:max-client:$imkitVersion") { isChanging = imkitChanging }
    "fullImplementation"("com.topstep.imkit:offlinestt-zipformer:$offlineSttVersion") { isChanging = offlineSttChanging }
    // Optional multilingual offline STT (large model; enable on demand)
    // "fullImplementation"("com.topstep.imkit:offlinestt-whisper:$offlineSttVersion") { isChanging = offlineSttChanging }
}

fun isDeveloperEnvironment(): Boolean {
    return !project.projectDir.path.toString().contains("android-sdk-wearkit")
}

fun wearkitRootDir(): File? {
    val index = project.projectDir.path.indexOf("android-sdk-wearkit")
    if (index == -1) return null
    return File(project.projectDir.path.take(index + "android-sdk-wearkit".length))
}

fun loadAikitLocalProperties(): Properties {
    val props = Properties()
    val file = wearkitRootDir()?.let { File(it, "secrets/aikit.local.properties") }
    if (file != null && file.exists()) {
        file.inputStream().use { props.load(it) }
    } else {
        logger.warn(
            "AiKit local props not found (expected main-repo secrets/aikit.local.properties). " +
                    "AIKIT_* BuildConfig fields will be empty."
        )
    }
    return props
}

fun Properties.quoted(key: String): String {
    val value = getProperty(key, "")
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
    return "\"$value\""
}