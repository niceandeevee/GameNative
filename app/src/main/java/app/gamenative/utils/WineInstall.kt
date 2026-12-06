package app.gamenative.utils

import android.content.Context
import com.winlator.container.Container
import com.winlator.contents.ContentsManager
import com.winlator.core.WineInfo
import com.winlator.xenvironment.ImageFs
import java.io.File

object WineInstall {
    /** The install tree of the container's Wine/Proton build. */
    fun dir(context: Context, container: Container): File {
        val contentsManager = ContentsManager(context).also { it.syncContents() }
        val path = WineInfo.fromIdentifier(context, contentsManager, container.wineVersion).path
        return if (!path.isNullOrEmpty()) File(path) else File(ImageFs.find(context).rootDir, "opt/wine")
    }
}
