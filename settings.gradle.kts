// 工程级 settings：插件仓库 + 依赖仓库（阿里云镜像优先，google/mavenCentral 兜底）
pluginManagement {
    repositories {
        // 阿里云镜像在前
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        // 兜底
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // 阿里云镜像在前
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        // 兜底
        google()
        mavenCentral()
    }
}

rootProject.name = "LLMChat"
include(":app")
