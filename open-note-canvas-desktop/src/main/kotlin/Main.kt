import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import ui.OpenNoteApp
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    if (args.contains("--selftest")) {
        val code = runSelftest(args)
        exitProcess(code)
    }
    if (args.contains("--smoke-ui")) {
        val code = runUiSmoke(args)
        exitProcess(code)
    }
    val paths = AppPaths(AppPaths.defaultHome())
    application {
        val controller = remember { AppController(paths) }
        Window(
            onCloseRequest = {
                controller.close()
                exitApplication()
            },
            title = "Open Note Canvas",
            state = rememberWindowState(width = 1440.dp, height = 900.dp),
        ) {
            OpenNoteApp(controller)
        }
    }
}
