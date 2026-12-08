plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.chaquopy)
}

android {
    namespace = "com.ZenithLiteAura.app.nezo"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.ZenithLiteAura.app.nezo"
        minSdk = 26
        targetSdk = 37
        versionCode = 29
        versionName = "3.0"

        // Chaquopy（内嵌 Python，跑 yt-dlp）要求显式声明 ABI
        ndk {
            // Chaquopy 的 Python 3.12 只提供 arm64-v8a / x86_64
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        // 鏈粨搴撹嚜甯︾鍚嶆枃浠讹細debug / release 鍚岀鍚嶏紝渚夸簬 adb install -r 瑕嗙洊瀹夎
        create("clipnest") {
            storeFile = rootProject.file("clipnest-release.jks")
            storePassword = "clipnest123"
            keyAlias = "clipnest"
            keyPassword = "clipnest123"
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("clipnest")
            isMinifyEnabled = false
            isShrinkResources = false
        }
        debug {
            signingConfig = signingConfigs.getByName("clipnest")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        // Shizuku UserService 鐨?AIDL 闇€瑕佹樉寮忔墦寮€锛圓GP 8+ 榛樿鍏抽棴锛?
        aidl = true
    }

    // 鏈満 AGP 9.2.1 鐨?lintVitalAnalyzeRelease 浼氬唴閮ㄥ穿婧冿紙AsyncExecutionService 涓?null锛屼笌椤圭洰浠ｇ爜鏃犲叧锛夛紝
    // 鍙戝竷鏋勫缓涓嶈窇 lint vital锛涢渶瑕?lint 鏃跺崟鐙?`gradlew :app:lintDebug`銆?
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/DEPENDENCIES"
            excludes += "/META-INF/LICENSE"
            excludes += "/META-INF/LICENSE.txt"
        }
    }

}


dependencies {
    implementation(project(":core"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    // 灏忕背椋庢牸缁勪欢搴擄紙涓?NexioSchedule 鍚屾簮锛?
    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.icons)
    implementation(libs.miuix.blur)
    implementation(libs.materialKolor.utilities)

    implementation(libs.gson)

    // Shizuku锛氱湡路鍚庡彴鍓创鏉跨洃鍚紙UserService 璺戝湪 shell 杩涚▼锛?
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.shizuku.aidl)

    debugImplementation(libs.androidx.compose.ui.tooling)

    // 绾?JVM 鍗曟祴锛堜笅杞藉伐鍏风被绛夛級
    testImplementation("junit:junit:4.13.2")
}


// Chaquopy：内嵌 Python 3.12 运行时，用于跑纯 Python 的 yt-dlp
chaquopy {
    defaultConfig {
        version = "3.12"
        // yt-dlp 只用标准库 + 纯 Python 代码，无需额外 pip 包
        pip {
        }
    }
}









