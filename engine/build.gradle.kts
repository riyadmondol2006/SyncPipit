plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}
android {
    namespace = "com.riyadm.syncpipit.engine"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

/** Without the engine library the app builds fine and then fails on the first connection, so stop early instead. */
abstract class CheckNativeLibraries : DefaultTask() {
    @get:Internal
    abstract val folder: DirectoryProperty

    @get:Input
    abstract val abis: ListProperty<String>

    /** Debug builds run on one device; a release has to carry every ABI the app is packaged for. */
    @get:Input
    abstract val all: Property<Boolean>

    @TaskAction
    fun check() {
        val missing = abis.get().filterNot { folder.file("$it/libsyncpipit.so").get().asFile.isFile }
        if (missing.isEmpty() || (!all.get() && missing.size < abis.get().size)) return
        throw GradleException(
            "The transfer engine is not built for ${missing.joinToString()} (${folder.get().asFile}/<abi>/libsyncpipit.so). " +
                "Run: engine/build-native.sh ${missing.joinToString(" ")}",
        )
    }
}

androidComponents.onVariants { variant ->
    val name = variant.name.replaceFirstChar(Char::uppercase)
    val check = tasks.register<CheckNativeLibraries>("check${name}NativeLibraries") {
        folder = layout.projectDirectory.dir("src/main/jniLibs")
        abis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        all = variant.buildType == "release"
    }
    tasks.configureEach { if (this.name == "merge${name}JniLibFolders") dependsOn(check) }
}

dependencies {
    api(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.coroutines.android)
    implementation(libs.okhttp)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.junit4)
    testImplementation(libs.coroutines.test)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.coroutines.test)
    androidTestImplementation(libs.okhttp.mockwebserver)
}
