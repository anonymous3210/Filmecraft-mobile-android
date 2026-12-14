package io.github.artcraftandroid.filmcraft

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import io.github.artcraftandroid.filmcraft.ui.AppRoot
import io.github.artcraftandroid.filmcraft.ui.AppViewModel
import io.github.artcraftandroid.filmcraft.ui.FilmcraftTheme
import io.github.artcraftandroid.filmcraft.ui.NewProject
import io.github.artcraftandroid.filmcraft.ui.PickRequest
import io.github.artcraftandroid.filmcraft.ui.Screen
import io.github.artcraftandroid.filmcraft.ui.editor.PickKind
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** Physical keyboard: map the press to the original's shortcut string. */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val ed = vm.editor
        if (ed != null && event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val key = when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_SPACE -> "Space"
                android.view.KeyEvent.KEYCODE_DEL -> "Backspace"
                android.view.KeyEvent.KEYCODE_FORWARD_DEL -> "Delete"
                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> "Left"
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> "Right"
                android.view.KeyEvent.KEYCODE_DPAD_UP -> "Up"
                android.view.KeyEvent.KEYCODE_DPAD_DOWN -> "Down"
                android.view.KeyEvent.KEYCODE_MOVE_HOME -> "Home"
                android.view.KeyEvent.KEYCODE_MOVE_END -> "End"
                in android.view.KeyEvent.KEYCODE_F1..android.view.KeyEvent.KEYCODE_F12 -> "F${event.keyCode - android.view.KeyEvent.KEYCODE_F1 + 1}"
                in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9 -> "${event.keyCode - android.view.KeyEvent.KEYCODE_0}"
                in android.view.KeyEvent.KEYCODE_A..android.view.KeyEvent.KEYCODE_Z -> ('A' + (event.keyCode - android.view.KeyEvent.KEYCODE_A)).toString()
                else -> null
            }
            if (key != null) {
                val mods = buildString {
                    if (event.isCtrlPressed || event.isMetaPressed) append("Cmd+")
                    if (event.isAltPressed) append("Alt+")
                    if (event.isShiftPressed && key.length == 1 && key[0].isLetter()) { /* letter already upper */ }
                    else if (event.isShiftPressed) append("Shift+")
                }
                // don't steal plain typing when a panel field may be focused,
                // unless capturing or the key has modifiers / is a transport key
                val plain = mods.isEmpty()
                val transport = key in setOf("Space", "Left", "Right", "Up", "Down", "Home", "End")
                if (ed.captureKeys != null || !plain || transport || ed.panel == null) {
                    if (ed.onPhysicalKeys(mods + key)) return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private val vm: AppViewModel by viewModels()
    private var pending: PickRequest? = null
    private var pendingCreate: io.github.artcraftandroid.filmcraft.ui.CreateRequest? = null
    private var micGranted: (() -> Unit)? = null

    private val pickVisual = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(100)) { deliver(it) }
    private val pickOneVisual = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { deliver(listOfNotNull(it)) }
    private val openDocuments = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { deliver(it) }
    private val openTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // keep access to the chosen folder for the Media Browser
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            deliver(listOf(uri))
        } else deliver(emptyList())
    }
    private val createDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val r = pendingCreate
        pendingCreate = null
        r?.onCreated(uri)
    }
    private val mic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val run = micGranted
        micGranted = null
        if (ok) run?.invoke() else vm.tell("FilmCraft needs the microphone to record a voice-over. You can allow it in Settings.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // always dark: light bar icons, the screens paint their own bands
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false
        setContent { FilmcraftTheme { AppRoot(vm) } }
        lifecycleScope.launch { for (r in vm.pickRequests) launchPicker(r) }
        lifecycleScope.launch {
            for (r in vm.createRequests) {
                pendingCreate = r
                launchSafely { createDocument.launch(r.name) }
            }
        }
        lifecycleScope.launch { for (r in vm.micRequests) askMicrophone(r) }
        lifecycleScope.launch {
            for ((uri, mime) in vm.shareRequests) {
                val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                launchSafely { startActivity(Intent.createChooser(send, null)) }
            }
        }
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onStop() {
        super.onStop()
        vm.editor?.stop()
        vm.editor?.let { ed -> lifecycleScope.launch { ed.save() } }
    }

    private fun launchSafely(block: () -> Unit) {
        try {
            block()
        } catch (_: ActivityNotFoundException) {
            vm.tell("No app on this phone can do that.")
        } catch (_: SecurityException) {
            vm.tell("FilmCraft isn't allowed to do that.")
        }
    }

    private fun launchPicker(r: PickRequest) {
        pending = r
        launchSafely {
            when (r.kind) {
                PickKind.PhotosAndVideos -> pickVisual.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                PickKind.ReplaceVisual -> pickOneVisual.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                PickKind.ExtractAudioVideo -> pickOneVisual.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                PickKind.FilesVisual -> openDocuments.launch(arrayOf("image/*", "video/*"))
                PickKind.FilesAudio -> openDocuments.launch(arrayOf("audio/*"))
                PickKind.CaptionFile -> openDocuments.launch(arrayOf("*/*"))
                PickKind.LutFile -> openDocuments.launch(arrayOf("*/*"))
                PickKind.AnyFile -> openDocuments.launch(arrayOf("*/*"))
                PickKind.FolderTree -> openTree.launch(null)
            }
        }
    }

    private fun deliver(uris: List<Uri>) {
        val r = pending ?: return
        pending = null
        r.onPicked(uris)
    }

    private fun askMicrophone(onGranted: () -> Unit) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            onGranted()
            return
        }
        micGranted = onGranted
        mic.launch(Manifest.permission.RECORD_AUDIO)
    }

    /** Videos and pictures other apps open with or share to FilmCraft: a new project from them. */
    private fun handle(intent: Intent?) {
        val uris: List<Uri> = when (intent?.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        if (uris.isEmpty()) return
        vm.openShared(uris)
    }

    @Suppress("unused")
    private fun home() = vm.show(Screen.Home)

    @Suppress("unused")
    private val unused = NewProject.Blank
}
