package com.gursoft.vidcat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.gursoft.vidcat.editor.EditorState
import com.gursoft.vidcat.engine.AudioCache
import com.gursoft.vidcat.engine.FrameProvider
import com.gursoft.vidcat.engine.ProjectStore
import com.gursoft.vidcat.model.FormatPreset
import com.gursoft.vidcat.model.Project
import com.gursoft.vidcat.platform.Platform
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.gursoft.vidcat.ui.EditorScreen
import com.gursoft.vidcat.ui.Paywall
import com.gursoft.vidcat.ui.ProjectsScreen
import com.gursoft.vidcat.ui.VidCatTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock

/**
 * Entry point shared by Android and iOS.
 * @param backHandler wires the system back gesture (Android passes androidx.activity's BackHandler).
 */
@Composable
fun App(platform: Platform, backHandler: @Composable (enabled: Boolean, onBack: () -> Unit) -> Unit = { _, _ -> }) {
    remember {
        I18n.turkish = platform.languageCode.lowercase().startsWith("tr")
        Pro.start(platform)
        0
    }

    VidCatTheme {
        val scope = rememberCoroutineScope()
        val store = remember { ProjectStore(platform) }
        val frames = remember { FrameProvider(platform, scope) }
        val audio = remember { AudioCache(platform, scope) }
        var projects by remember { mutableStateOf(store.list()) }
        var editor by remember { mutableStateOf<EditorState?>(null) }
        var pendingSave by remember { mutableStateOf<Project?>(null) }

        // Autosave shortly after the last edit.
        LaunchedEffect(pendingSave) {
            val p = pendingSave ?: return@LaunchedEffect
            delay(700)
            withContext(Dispatchers.Default) { store.save(p.copy(updatedAt = Clock.System.now().toEpochMilliseconds())) }
        }

        fun open(p: Project) {
            editor = EditorState(p) { changed -> pendingSave = changed }
        }

        fun closeEditor() {
            val e = editor ?: return
            e.playing = false
            val p = e.project.copy(updatedAt = Clock.System.now().toEpochMilliseconds())
            pendingSave = null
            store.save(p)
            projects = store.list()
            editor = null
        }

        backHandler(editor != null) { closeEditor() }
        backHandler(Pro.paywallOpen) { if (!Pro.busy) Pro.paywallOpen = false }

        Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = editor,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
            label = "screens",
        ) { current ->
            if (current == null) {
                ProjectsScreen(
                    projects = projects,
                    frames = frames,
                    onOpen = ::open,
                    onCreate = { preset: FormatPreset ->
                        val now = Clock.System.now().toEpochMilliseconds()
                        val p = Project(
                            id = now, name = t("Proje ${projects.size + 1}", "Project ${projects.size + 1}"),
                            updatedAt = now, format = preset, width = preset.width, height = preset.height,
                        )
                        store.save(p)
                        projects = store.list()
                        open(p)
                    },
                    onDuplicate = { p ->
                        val now = Clock.System.now().toEpochMilliseconds()
                        store.save(p.copy(id = now, name = p.name + t(" kopya", " copy"), updatedAt = now))
                        projects = store.list()
                    },
                    onDelete = { p ->
                        store.delete(p)
                        projects = store.list()
                        scope.launch { frames.clear() }
                    },
                )
            } else {
                EditorScreen(current, platform, frames, audio, onBack = ::closeEditor)
            }
        }
        if (Pro.paywallOpen) Paywall(platform)
        }
    }
}
