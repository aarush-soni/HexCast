// Applied from app/build.gradle.kts. Lets the build server set the version
// and keeps release builds unsigned so CI can sign them with a private key
// that is never stored in this repository.
import com.android.build.api.dsl.ApplicationExtension

val hexVersion = (findProperty("hexVersion") as String?) ?: "0.4.0"
val hexCode = ((findProperty("hexCode") as String?) ?: "4").toInt()

extensions.getByType(ApplicationExtension::class.java).apply {
    defaultConfig {
        versionName = hexVersion
        versionCode = hexCode
    }
    buildTypes {
        getByName("release") {
            signingConfig = null
            isDebuggable = false
        }
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}
