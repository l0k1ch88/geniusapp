plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val BACKSLASH = 0x5C
val QUOTE = 0x22

/** Quotes [value] as a Java string literal for buildConfigField. */
fun javaStringLiteral(value: String): String = buildString {
    append(Char(QUOTE))
    for (c in value) {
        // javac turns unicode escapes into characters before it reads the literal, so backslash and quote
        // get a plain backslash escape and control characters an octal escape; non-ASCII becomes a unicode escape.
        val bs = Char(BACKSLASH)
        when {
            c.code == BACKSLASH || c.code == QUOTE -> append(bs).append(c)
            c.code < 0x20 || c.code == 0x7F -> append(bs).append("%03o".format(c.code))
            c.code > 0x7F -> append(bs).append("u%04x".format(c.code))
            else -> append(c)
        }
    }
    append('"')
}

android {
    namespace = "app.versecards"
    // Compose 1.13 (BOM 2026.11.01) requires compiling against API 37.1 or newer.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.versecards"
        minSdk = 29
        targetSdk = 37
        versionCode = 3
        versionName = "1.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Alignment server base URL (HTTPS). Empty hides tier-2 alignment. Set with -Pversecards.alignUrl=...
        val alignUrl = providers.gradleProperty("versecards.alignUrl").orElse("").get()
        buildConfigField("String", "ALIGN_BASE_URL", javaStringLiteral(alignUrl))
        // User-Agent sent to LRCLIB (decision D5, T-007).
        buildConfigField(
            "String",
            "LRCLIB_USER_AGENT",
            javaStringLiteral("VerseCards/$versionName (+https://www.tiktok.com/@l0k1.music)"),
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.documentfile)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.media3.transformer)
    implementation(libs.androidx.media3.effect)
    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.media3.exoplayer)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}
