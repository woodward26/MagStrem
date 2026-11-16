import java.io.ByteArrayOutputStream
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.magstrem.android.library)
    alias(libs.plugins.magstrem.android.compose)
}

android {
    namespace = "com.magstrem.core.mpv"
    defaultConfig { consumerProguardFiles("consumer-rules.pro") }
}

/*
 * libmpv for Android (dev.jdtech.mpv:libmpv) brings its own FFmpeg 8 build as libavcodec.so, libavutil.so, ...
 * The app already ships a different FFmpeg under the same names (NextLib, for the standard player), and
 * Android loads one library per name, so the two cannot sit side by side as published.
 *
 * At build time the AAR's libraries are copied with mpv's FFmpeg renamed to names of exactly the same length
 * (libavcodec.so -> libmvcodec.so, libswscale.so -> libmwscale.so, ...), and every reference to them inside
 * the copied libraries rewritten in place. Same length means no section moves: the files keep their 16 KB
 * page alignment. The Java/Kotlin wrapper loads only libmpv.so and libplayer.so, whose dependencies the
 * system linker then resolves by the new names.
 */
val mpvAar: Configuration = configurations.create("mpvAar") { isTransitive = false }

dependencies {
    mpvAar(libs.libmpv) { artifact { type = "aar" } }
}

abstract class PrepareMpv : DefaultTask() {
    @get:InputFiles abstract val aar: ConfigurableFileCollection
    @get:Input abstract val abis: ListProperty<String>
    @get:OutputDirectory abstract val jniOut: DirectoryProperty
    @get:OutputFile abstract val classesOut: RegularFileProperty

    @TaskAction fun run() {
        val renames = linkedMapOf(
            "libavcodec.so" to "libmvcodec.so",
            "libavformat.so" to "libmvformat.so",
            "libavfilter.so" to "libmvfilter.so",
            "libavdevice.so" to "libmvdevice.so",
            "libavutil.so" to "libmvutil.so",
            "libswresample.so" to "libmwresample.so",
            "libswscale.so" to "libmwscale.so",
        )
        renames.forEach { (a, b) -> check(a.length == b.length) { "rename must keep the length: $a -> $b" } }
        val out = jniOut.get().asFile.apply { deleteRecursively(); mkdirs() }
        ZipFile(aar.singleFile).use { zip ->
            zip.getEntry("classes.jar").let { e -> zip.getInputStream(e).use { classesOut.get().asFile.outputStream().use { o -> it.copyTo(o) } } }
            for (e in zip.entries().asSequence()) {
                val parts = e.name.split('/')
                if (parts.size != 3 || parts[0] != "jni" || parts[1] !in abis.get() || !parts[2].endsWith(".so")) continue
                var bytes = zip.getInputStream(e).use { it.readBytes() }
                // Only whole, NUL-terminated names (as the dynamic string table stores them) are rewritten.
                for ((from, to) in renames) bytes = replaceAll(bytes, (from + "\u0000").toByteArray(), (to + "\u0000").toByteArray())
                val name = renames[parts[2]] ?: parts[2]
                File(out, "${parts[1]}/$name").apply { parentFile.mkdirs() }.writeBytes(bytes)
            }
        }
        // Nothing of mpv's FFmpeg may still be asked for by its old name.
        out.walkTopDown().filter { it.isFile }.forEach { f ->
            val b = f.readBytes()
            for (from in renames.keys) check(indexOf(b, (from + "\u0000").toByteArray(), 0) < 0) { "${f.name} still references $from" }
        }
    }

    private fun indexOf(hay: ByteArray, needle: ByteArray, from: Int): Int {
        outer@ for (i in from..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun replaceAll(src: ByteArray, from: ByteArray, to: ByteArray): ByteArray {
        val b = src.copyOf()
        var i = indexOf(b, from, 0)
        while (i >= 0) { to.copyInto(b, i); i = indexOf(b, from, i + to.size) }
        return b
    }
}

val prepareMpv = tasks.register<PrepareMpv>("prepareMpv") {
    aar.from(mpvAar)
    abis.set(listOf("arm64-v8a", "armeabi-v7a"))
    jniOut.set(layout.buildDirectory.dir("mpv/jniLibs"))
    classesOut.set(layout.buildDirectory.file("mpv/libmpv-classes.jar"))
}

androidComponents {
    onVariants { variant -> variant.sources.jniLibs?.addGeneratedSourceDirectory(prepareMpv, PrepareMpv::jniOut) }
}

dependencies {
    api(files(prepareMpv.flatMap { it.classesOut }))
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.kotlinx.coroutines.test)
}
