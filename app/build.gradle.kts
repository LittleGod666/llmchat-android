// app 模块构建脚本：compileSdk/targetSdk 36、minSdk 31，KSP 导出 Room schema
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.example.llmchat"
    compileSdk = 36
    // T6 集成：本机已装 build-tools 34/36/36.1，钉住 36.0.0 避免 AGP 默认 35.0.0 触发下载
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.example.llmchat"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    // T6 集成：source/target 1.8——AGP 的 JdkImageTransform 只为 Java 9+ 源码构建 jdk image，
    // 而其内部拉起 javac.exe 被沙箱拒绝（CreateProcess error=5）；降到 1.8 规避该 transform，
    // 全部业务代码是 Kotlin + 生成代码，1.8 字节码满足所有依赖。
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    kotlinOptions {
        jvmTarget = "1.8"
    }

    buildFeatures {
        compose = true
    }
}

// Room schema 导出到 app/schemas（契约 §0/§2）
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // AndroidX 基础
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)

    // Compose（BOM 统一版本）
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui.tooling.preview)

    // 生命周期
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // 导航
    implementation(libs.androidx.navigation.compose)

    // Hilt 依赖注入
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    // Room 数据库
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // DataStore 设置存储
    implementation(libs.androidx.datastore.preferences)

    // 加密（API Key，T2 使用）
    implementation(libs.androidx.security.crypto)

    // 网络（SSE 流式，不用 Retrofit）
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)

    // Kotlin 序列化 + 协程
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    // 单元测试
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
