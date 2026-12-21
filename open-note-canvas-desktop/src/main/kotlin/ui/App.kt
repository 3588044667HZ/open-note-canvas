package ui

import AppController
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

sealed interface Route {
    data object Library : Route
    data class Editor(val canvasId: String, val pageId: String) : Route
}

@Composable
fun OpenNoteApp(controller: AppController) {
    OpenNoteTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            var route by remember { mutableStateOf<Route>(Route.Library) }
            val openEditor: (String, String) -> Unit = { canvasId, pageId ->
                if (controller.findPage(canvasId, pageId) != null) {
                    controller.recordNoteOpened(canvasId, pageId)
                }
                route = Route.Editor(canvasId, pageId)
            }
            LaunchedEffect(Unit) {
                println("Open Note Canvas desktop started")
                println("Open Note Canvas home: ${controller.paths.home.absolutePath}")
            }
            if (!controller.paired) {
                LaunchedEffect(Unit) { route = Route.Library }
                PairScreen(controller)
            } else {
                when (val r = route) {
                    is Route.Library -> LibraryScreen(controller, openEditor)
                    is Route.Editor -> {
                        val exists = controller.findPage(r.canvasId, r.pageId) != null
                        if (!exists) {
                            LaunchedEffect(r.canvasId, r.pageId) { route = Route.Library }
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("This page is no longer available. Returning to the library…", color = MutedText)
                            }
                        } else {
                            EditorScreen(
                                controller = controller,
                                canvasId = r.canvasId,
                                pageId = r.pageId,
                                onBack = { route = Route.Library },
                                onOpenPage = openEditor,
                            )
                        }
                    }
                }
            }
        }
    }
}
