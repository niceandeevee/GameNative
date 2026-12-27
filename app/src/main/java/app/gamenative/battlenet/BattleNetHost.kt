package app.gamenative.battlenet

import android.content.Context
import app.gamenative.data.GameSource
import com.winlator.container.Container
import com.winlator.container.ContainerManager
import java.io.File
import timber.log.Timber

/** The custom game container Battle.net is installed in. All Battle.net games run in it. */
object BattleNetHost {
    const val LAUNCHER = "C:\\Program Files (x86)\\Battle.net\\Battle.net.exe"
    const val SETUP_EXE = "Battle.net-Setup.exe"

    /** Installs and updates games; stays for a while after the launcher closed. */
    const val UPDATER = "Agent.exe"

    private const val LAUNCHER_FILE = "drive_c/Program Files (x86)/Battle.net/Battle.net.exe"

    fun winePrefix(container: Container): File = File(container.rootDir, ".wine")

    fun hasLauncher(container: Container): Boolean = File(winePrefix(container), LAUNCHER_FILE).isFile

    fun isHost(container: Container): Boolean =
        container.id.startsWith("${GameSource.CUSTOM_GAME.name}_") && hasLauncher(container)

    fun find(context: Context): Container? = pick(ContainerManager(context).containers)

    /** With more than one Battle.net, the one used last. */
    internal fun pick(containers: List<Container>): Container? = containers
        .filter(::isHost)
        .maxByOrNull { File(winePrefix(it), BattleNetProductDb.PATH).lastModified() }

    fun isSetup(exe: String): Boolean =
        exe.startsWith("Battle.net-Setup", ignoreCase = true) && exe.endsWith(".exe", ignoreCase = true)

    /** After its setup ran, the setup's entry starts the installed launcher instead of the setup again. */
    fun startLauncherInsteadOfSetup(container: Container) {
        val exe = container.executablePath.orEmpty().substringAfterLast('\\').substringAfterLast('/')
        if (!isSetup(exe) || !hasLauncher(container)) return
        Timber.tag("BattleNet").i("Battle.net is installed in ${container.id}: starting the launcher from now on")
        container.executablePath = LAUNCHER
        container.saveData()
    }

    /** Where a Windows path of [container] is on the phone, whatever the case of its letters; null when it isn't there. */
    fun toFile(container: Container, windowsPath: String): File? {
        val path = windowsPath.replace('\\', '/')
        if (path.length < 2 || path[1] != ':') return null
        val letter = path[0].uppercaseChar()
        val root = if (letter == 'C') {
            File(winePrefix(container), "drive_c")
        } else {
            Container.drivesIterator(container.drives).firstNotNullOfOrNull { drive ->
                drive[1].takeIf { drive[0].equals(letter.toString(), ignoreCase = true) }
            }?.let(::File) ?: return null
        }
        return resolve(root, path.drop(2))
    }

    fun resolve(root: File, relative: String): File? {
        var file = root
        for (name in relative.split('/').filter { it.isNotEmpty() }) {
            if (name == "..") return null
            val exact = File(file, name)
            file = when {
                exact.exists() -> exact
                else -> file.listFiles()?.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return null
            }
        }
        return file.takeIf { it.exists() }
    }
}
