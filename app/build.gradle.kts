// 注意：build script 里 `java` 是 Gradle 的 JavaPluginExtension，会遮蔽 java 包，
// 所以 java.util.Properties 必须走 import。
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    // KSP 替代 kapt(Room 官方支持):构建更快、无 kapt stub 阶段。版本前半段必须与 Kotlin
    // 版本严格匹配(1.9.25)。
    id("com.google.devtools.ksp") version "1.9.25-1.0.20"
}

// ---- 签名 -------------------------------------------------------------------
// 签名密钥不进 git：keystore 文件默认放 %USERPROFILE%\.android\photoroulette.jks，
// 别名/密码写在项目根的 keystore.properties（已 gitignore，storeFile 留空即用默认位置）。
// debug 与 release **共用同一把钥匙**，所以：
//   * 换设备后 adb install -r 原地覆盖升级，Room/DataStore/整理历史不丢；
//   * release 包能直接覆盖安装 debug 包（沿用 install_release.ps1 的旧行为）。
// 密钥文件缺失时不让构建直接失败：只是回退成「release 未签名 / debug 用 SDK 默认 debug key」，
// 并在日志里警告——这样 clone 下来没拷密钥的人也能跑通编译。
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}
// Properties.load 按 ISO-8859-1 解析（Java 规范），值全是 ASCII 所以没问题；中文注释也不会破坏解析。
val signingStoreFile: File = keystoreProps.getProperty("storeFile")
    ?.takeIf { it.isNotBlank() }
    ?.let { rootProject.file(it) }
    ?: File(System.getProperty("user.home"), ".android/photoroulette.jks")
val signingStorePassword = keystoreProps.getProperty("storePassword")
val signingKeyAlias = keystoreProps.getProperty("keyAlias")
val signingKeyPassword = keystoreProps.getProperty("keyPassword")
val hasSigningConfig = signingStoreFile.exists() &&
    !signingStorePassword.isNullOrBlank() &&
    !signingKeyAlias.isNullOrBlank() &&
    !signingKeyPassword.isNullOrBlank()

if (!hasSigningConfig) {
    logger.warn(
        "[PhotoRoulette] 没找到签名密钥（$signingStoreFile 或 keystore.properties 缺失）：" +
            "debug 会用 SDK 默认 debug key、release 产出未签名包。换设备请用 .\\sync_signing.ps1 -Import 导入密钥。"
    )
}

android {
    namespace = "com.einsli.photoroulette"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.einsli.photoroulette"
        minSdk = 33
        targetSdk = 36
        versionCode = 16
        versionName = "1.8"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (hasSigningConfig) {
            create("photoroulette") {
                storeFile = signingStoreFile
                storePassword = signingStorePassword
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPassword
            }
        }
    }
    buildTypes {
        // debug / release 同签名（见文件顶部），所以 release 能原地覆盖 debug，反之亦然。
        getByName("debug") {
            if (hasSigningConfig) signingConfig = signingConfigs.getByName("photoroulette")
        }
        getByName("release") {
            if (hasSigningConfig) signingConfig = signingConfigs.getByName("photoroulette")
            isMinifyEnabled = false
        }
    }
    // MigrationTestHelper 从 androidTest assets 里读导出的 schema(app/schemas 已作为 assets
    // 根,路径 = 数据库类全名/版本号.json),没有这个 sourceSet 迁移测试找不到 6.json/7.json。
    sourceSets {
        getByName("androidTest") { assets.srcDir("$projectDir/schemas") }
    }
    buildFeatures { compose = true; buildConfig = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.15" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

// Room schema 导出:每次版本变更生成 app/schemas/<数据库类全名>/<version>.json,随迁移测试
// 一起进 git(exportSchema=true 见 PhotoDatabase)。这是防「漏写迁移静默清库」的地基。
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-video:2.7.0")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.datastore:datastore-preferences:1.1.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
    // 迁移测试(见 androidTest/.../MigrationTest.kt):room-testing 提供 MigrationTestHelper,
    // ext:junit + runner 提供 AndroidJUnit4 运行器。
    androidTestImplementation("androidx.room:room-testing:2.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:runner:1.5.2")
}
