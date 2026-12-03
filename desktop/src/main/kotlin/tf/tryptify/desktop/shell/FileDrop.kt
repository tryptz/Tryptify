package tf.tryptify.desktop.shell

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File

/** What Explorer hands over when files are dragged in. */
object DroppedFiles {
    fun holdsFiles(dragged: Transferable): Boolean = dragged.isDataFlavorSupported(DataFlavor.javaFileListFlavor)

    fun of(dropped: Transferable): List<File> = runCatching {
        if (!holdsFiles(dropped)) return@runCatching emptyList()
        (dropped.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>).orEmpty().filterIsInstance<File>()
    }.getOrDefault(emptyList())
}

/** Files and folders dropped anywhere on this are handed to [onFiles]. Text or a link dragged in is not ours. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
fun Modifier.filesDropped(onFiles: (List<File>) -> Unit): Modifier = composed {
    val latest by rememberUpdatedState(onFiles)
    val target = remember {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val files = DroppedFiles.of(event.awtTransferable)
                if (files.isEmpty()) return false
                latest(files)
                return true
            }
        }
    }
    dragAndDropTarget(
        shouldStartDragAndDrop = { event -> runCatching { DroppedFiles.holdsFiles(event.awtTransferable) }.getOrDefault(false) },
        target = target,
    )
}
