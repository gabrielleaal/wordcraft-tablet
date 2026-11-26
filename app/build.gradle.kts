import java.util.Properties

plugins {
    id("com.android.application")
}

// The app's name under its icon: "WordCraft", or a personal name from `-PappName=...` or from
// `app.name` in local.properties (not committed).
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.reader(Charsets.UTF_8).use { load(it) }
}
val appName: String = listOf(findProperty("appName") as String?, localProperties.getProperty("app.name"))
    .firstOrNull { !it.isNullOrBlank() } ?: "WordCraft"

android {
    namespace = "com.wordcraft.tablet"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.wordcraft.tablet"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        resValue("string", "app_name", appName)
    }

    buildFeatures {
        resValues = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        // The 58 MB .wasm is read at startup: keeping it uncompressed makes it load faster.
        noCompress += listOf("wasm")
    }
}

dependencies {
    implementation("androidx.activity:activity:1.13.0")
    implementation("androidx.webkit:webkit:1.18.0")
}

/**
 * Copies the WordCraft web build (`../wordcraft/dist/web`, made with `trunk build --release`)
 * into the APK's assets under `web/`.
 */
abstract class CopyWordcraftWeb : DefaultTask() {
    @get:InputDirectory
    abstract val webDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val source = webDir.get().asFile
        if (!source.resolve("index.html").isFile) {
            throw GradleException("WordCraft web build not found in $source. Run `trunk build --release` in wordcraft/apps/wordcraft-web first.")
        }
        val out = outputDir.get().asFile.resolve("web")
        out.deleteRecursively()
        source.walkTopDown()
            .filter { it.isFile && !it.name.startsWith(".") }
            .forEach { file ->
                val target = out.resolve(file.relativeTo(source).path)
                target.parentFile.mkdirs()
                file.copyTo(target, overwrite = true)
            }
    }
}

val copyWordcraftWeb = tasks.register<CopyWordcraftWeb>("copyWordcraftWeb") {
    webDir.set(rootProject.layout.projectDirectory.dir("../wordcraft/dist/web"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyWordcraftWeb, CopyWordcraftWeb::outputDir)
    }
}
