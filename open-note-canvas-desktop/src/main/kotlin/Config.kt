import com.opennote.canvas.core.CanvasJson
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class DesktopConfig(
    val serverUrl: String = "http://127.0.0.1:5000",
    val token: String = "",
    val deviceId: String = "",
    val deviceName: String = "",
)

class ConfigStore(val file: File) {
    fun load(): DesktopConfig {
        if (!file.exists()) return DesktopConfig(deviceName = defaultDeviceName())
        return runCatching {
            CanvasJson.decodeFromString(DesktopConfig.serializer(), file.readText(Charsets.UTF_8))
        }.getOrElse { DesktopConfig(deviceName = defaultDeviceName()) }
    }

    fun save(config: DesktopConfig) {
        file.parentFile?.mkdirs()
        file.writeText(CanvasJson.encodeToString(DesktopConfig.serializer(), config), Charsets.UTF_8)
    }

    fun clearToken(config: DesktopConfig): DesktopConfig {
        val next = config.copy(token = "")
        save(next)
        return next
    }

    companion object {
        fun defaultDeviceName(): String {
            val host = runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull().orEmpty()
            return if (host.isBlank()) "Desktop" else "Desktop ($host)"
        }
    }
}

class AppPaths(val home: File) {
    val configFile = File(home, "desktop-config.json")
    val dbFile = File(home, "desktop.db")
    val assetsDir = File(home, "assets")
    val pdfPagesFile = File(home, "pdf-pages.json")
    val activityFile = File(home, "recent.json")
    val tmpDir = File(home, "tmp")
    val libraryCacheDir = File(home, "library-cache")

    fun ensure() {
        home.mkdirs()
        assetsDir.mkdirs()
        tmpDir.mkdirs()
        libraryCacheDir.mkdirs()
    }

    fun assetFile(sha: String): File = File(assetsDir, sha)

    companion object {
        fun defaultHome(): File {
            val override = System.getenv("OPEN_NOTE_CANVAS_HOME")
            if (!override.isNullOrBlank()) return File(override)
            return File(System.getProperty("user.home"), ".open-note-canvas")
        }
    }
}

fun nowIsoUtc(): String =
    java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString()
