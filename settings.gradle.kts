pluginManagement {
    // 热修复插桩插件（com.taotao.hotfix）以源码形式放在 build-logic 里，includeBuild 引入。
    includeBuild("build-logic")
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_PROJECT)
    repositories {
        google()
        mavenCentral()
        // Cactus 1.1.3-beta13 只发布到已下线的 JCenter，中央仓库没有制品；
        // 阿里云 public 是 JCenter 的只读镜像，仅用于解析该依赖。
        maven { url = uri("https://maven.aliyun.com/repository/public") }
    }
}

rootProject.name = "tide-engine-mobile"

include(":shared")
include(":nativeBridge")
include(":hotupdate")
include(":androidApp")
