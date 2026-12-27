package app.gamenative.battlenet

import android.content.Context
import android.os.SystemClock
import app.gamenative.R
import app.gamenative.utils.CustomGameScanner
import app.gamenative.utils.Net
import app.gamenative.utils.WineProcessSnapshotHelper
import com.winlator.container.Container
import com.winlator.winhandler.WinHandler
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import okhttp3.Request
import timber.log.Timber

/** Turns "play this Battle.net game" into a launch of the container Battle.net is installed in. */
object BattleNetLaunch {
    enum class Mode {
        /** Starts the game through the launcher, or shows its install page when it isn't installed. */
        PLAY,

        /** Starts the game's own program, which has its own sign-in. */
        DIRECT,

        /** Shows the game's page in the launcher: install, update, repair, uninstall. */
        GAME_PAGE,
    }

    /** @param execArgs see [parse]; null starts what the container is set to (the launcher's setup) */
    data class Plan(val hostAppId: String, val execArgs: String?)

    /** What the container starts instead of its own program, and its arguments. */
    data class Command(val exe: String, val args: String)

    private const val EXE_KEY = "battlenet-exe="

    /** Installers are about 5 MB; anything tiny is an error page. */
    private const val MIN_SETUP_BYTES = 1_000_000L
    private const val SETUP_URL =
        "https://downloader.battle.net/download/getInstallerForGame?os=win&gameProgram=BATTLENET_APP&version=Live"

    /** Updates can take the launcher long before it is ready; past this the player has it open for something else. */
    private const val WATCH_LIMIT_MS = 30 * 60_000L

    private val requested = ConcurrentHashMap<String, Mode>()

    /** How the next launch of [appId] starts it; without this it is [Mode.PLAY]. */
    fun request(appId: String, mode: Mode) {
        requested[appId] = mode
    }

    /**
     * Blocking. Finds the container and the command for [appId]; without Battle.net on the phone it downloads the
     * setup, which then is what starts.
     */
    fun plan(context: Context, appId: String, onDownload: (Float) -> Unit): Plan {
        val mode = requested.remove(appId) ?: Mode.PLAY
        val host = BattleNetHost.find(context) ?: return Plan(downloadSetup(context, onDownload), null)
        // The launcher may have been installed from a file that is gone; the launch checks for a program.
        if (CustomGameScanner.getLaunchExecutable(host).isBlank()) {
            host.executablePath = BattleNetHost.LAUNCHER
            host.saveData()
        }
        BattleNetSettings.closeLauncherInGame(host)
        val command = command(host, BattleNetLibrary.game(context, appId), mode)
        Timber.tag("BattleNet").i("$appId ($mode) in ${host.id}: $command")
        return Plan(host.id, format(command))
    }

    internal fun command(host: Container, game: BattleNetGame?, mode: Mode): Command {
        if (game == null || game.product.id == BattleNetCatalog.LAUNCHER_ID) return Command(BattleNetHost.LAUNCHER, "")
        if (mode == Mode.DIRECT) {
            directExe(game)?.let { return Command(it, "-launch") }
        }
        val args = if (mode == Mode.GAME_PAGE || !game.isInstalled) {
            "--game=${game.product.uid}"
        } else {
            // ProcessHelper.splitCommand keeps this as one argument, and the launcher gets it with its quotes
            "--exec=\"launch ${game.product.code}\""
        }
        return Command(BattleNetHost.LAUNCHER, args)
    }

    /** Windows path of the program that runs [game] without the launcher, null when there is none. */
    fun directExe(game: BattleNetGame): String? {
        val dir = game.installDir ?: return null
        return game.product.directExes.firstNotNullOfOrNull { relative ->
            BattleNetHost.resolve(dir, relative)?.takeIf { it.isFile }?.let { exe ->
                (game.installPath.trimEnd('/', '\\') + "/" + exe.relativeTo(dir).path).replace('/', '\\')
            }
        }
    }

    /** The program goes with the arguments, so a restart of the game screen starts the same thing. */
    internal fun format(command: Command): String = "$EXE_KEY\"${command.exe}\" ${command.args}".trimEnd()

    fun parse(execArgs: String?): Command? {
        if (execArgs == null || !execArgs.startsWith("$EXE_KEY\"")) return null
        val rest = execArgs.removePrefix("$EXE_KEY\"")
        val exe = rest.substringBefore('"', "")
        return if (exe.isEmpty()) null else Command(exe, rest.substringAfter('"').trim())
    }

    /** Whether a window of the launcher's container is a game's, by its class: Wine names it after the program. */
    fun isGameWindow(windowClass: String): Boolean {
        val exe = windowClass.substringBefore('\u0000').lowercase()
        return exe.endsWith(".exe") && exe !in NOT_GAMES && !exe.startsWith("battle.net")
    }

    private val NOT_GAMES = setOf("agent.exe", "explorer.exe", "winhandler.exe", "wfm.exe", "blizzarderror.exe", "blizzardbrowser.exe")

    /** True for arguments that name a program, which only [plan] may write: links and other apps send arguments too. */
    fun isCommand(execArgs: String): Boolean = execArgs.contains(EXE_KEY, ignoreCase = true)

    /** The command in [execArgs] when it is one [container] may run: the launcher in it, or a game that starts without it. */
    fun commandFor(container: Container, execArgs: String?): Command? = parse(execArgs)?.takeIf { command ->
        val exe = command.exe.replace('\\', '/')
        BattleNetHost.isHost(container) && (
            command.exe == BattleNetHost.LAUNCHER ||
                BattleNetCatalog.products.any { product -> product.directExes.any { exe.endsWith("/$it", ignoreCase = true) } }
            )
    }

    /** [command]'s arguments behind the ones set for the launcher in the container, minus requests of its own there. */
    fun arguments(container: Container, command: Command): String {
        val own = container.execArgs.takeIf { command.exe == BattleNetHost.LAUNCHER }.orEmpty()
        return "${own.replace(REQUEST, "").trim()} ${command.args}".trim()
    }

    private val REQUEST = Regex("--(exec|game)=(\"[^\"]*\"|\\S+)")

    private fun downloadSetup(context: Context, onProgress: (Float) -> Unit): String {
        val folder = File(CustomGameScanner.importRootPath, "Battle.net")
        val setup = File(folder, BattleNetHost.SETUP_EXE)
        // one the player put there may be named "Battle.net-Setup (1).exe"; two would leave open which one starts
        val hasSetup = folder.listFiles().orEmpty().any { BattleNetHost.isSetup(it.name) && isWindowsProgram(it) }
        if (!hasSetup) {
            if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Could not create ${folder.path}")
            val temp = File(folder, "${BattleNetHost.SETUP_EXE}.part")
            try {
                Net.http.newBuilder().callTimeout(10, TimeUnit.MINUTES).build()
                    .newCall(Request.Builder().url(SETUP_URL).build()).execute().use { response ->
                        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                        val total = response.body.contentLength()
                        temp.outputStream().use { output ->
                            response.body.byteStream().use { input ->
                                val buffer = ByteArray(1 shl 16)
                                var done = 0L
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    output.write(buffer, 0, count)
                                    done += count
                                    if (total > 0) onProgress(done.toFloat() / total)
                                }
                            }
                        }
                    }
                if (!isWindowsProgram(temp)) throw IOException("The download is not a Windows program")
                if (!temp.renameTo(setup)) throw IOException("Could not save ${setup.path}")
            } finally {
                temp.delete()
            }
            CustomGameScanner.invalidateCache()
        }
        return CustomGameScanner.createLibraryItemFromFolder(folder.absolutePath)?.appId
            ?: throw IOException(context.getString(R.string.custom_game_folder_add_failed))
    }

    internal fun isWindowsProgram(file: File): Boolean = file.length() >= MIN_SETUP_BYTES &&
        file.inputStream().use { it.read() == 'M'.code && it.read() == 'Z'.code }

    /**
     * When the launcher is told what to start.
     *
     * It gets the request with its own start, but drops it when it still has to sign in or update itself. So it is
     * asked again once it has been up for a while, until the game runs.
     */
    internal class Retry {
        private var seenSince = -1L
        private var readySince = -1L
        private var asked = 0

        /** @return true when the launcher should be asked again now */
        fun update(now: Long, launcherProcesses: Int, gameRunning: Boolean): Boolean {
            if (gameRunning) asked = DELAYS.size
            if (launcherProcesses == 0) {
                seenSince = -1
                readySince = -1
                return false
            }
            if (seenSince < 0) seenSince = now
            if (readySince < 0 && launcherProcesses < READY_PROCESSES && now - seenSince < SEEN_LONG_MS) return false
            if (readySince < 0) readySince = now
            if (isDone || now - readySince < DELAYS[asked]) return false
            asked++
            return true
        }

        val isDone: Boolean get() = asked >= DELAYS.size

        private companion object {
            /** The launcher is a main process plus its browser processes. */
            const val READY_PROCESSES = 5

            /** Ready by then with fewer processes too. */
            const val SEEN_LONG_MS = 60_000L
            val DELAYS = longArrayOf(30_000, 90_000, 180_000)
        }
    }

    private val watch = AtomicReference<Thread?>()

    /** WinHandler's messages hold 64 bytes, too few for the launcher's path: it starts this file instead. */
    private const val RETRY_FILE = "bnetplay.cmd"

    fun startWatch(container: Container, winHandler: WinHandler, command: Command) {
        stopWatch()
        if (!command.args.startsWith("--exec=")) return
        val thread = thread(name = "battlenet-launch", start = false, isDaemon = true) {
            try {
                watchLauncher(container, winHandler, command)
            } catch (_: InterruptedException) {
                // the session ended
            } catch (e: IOException) {
                Timber.tag("BattleNet").w(e, "Can't ask the launcher again")
            }
        }
        watch.set(thread)
        thread.start()
    }

    private fun watchLauncher(container: Container, winHandler: WinHandler, command: Command) {
        val prefix = BattleNetHost.winePrefix(container)
        // Any game counts: the player may have picked another one in the launcher meanwhile.
        val programs = BattleNetProductDb.read(File(prefix, BattleNetProductDb.PATH))
            .mapNotNull { BattleNetHost.toFile(container, it.installPath) }
            .flatMapTo(HashSet(), ::programsIn)
        if (programs.isEmpty()) return // no way to tell whether it runs
        File(prefix, "drive_c/windows/$RETRY_FILE").writeText("@start \"\" \"${command.exe}\" ${command.args}\r\n")
        val started = SystemClock.elapsedRealtime()
        val retry = Retry()
        while (!retry.isDone && SystemClock.elapsedRealtime() - started < WATCH_LIMIT_MS) {
            Thread.sleep(5_000)
            val names = WineProcessSnapshotHelper.readFromProc().map { it.name.lowercase() }
            val launcher = names.count { it == "battle.net.exe" }
            val running = names.any { it in programs }
            if (retry.update(SystemClock.elapsedRealtime(), launcher, running)) {
                Timber.tag("BattleNet").i("No game runs yet ($launcher launcher processes), asking again: ${command.args}")
                winHandler.exec("cmd.exe /c C:\\windows\\$RETRY_FILE")
            }
        }
    }

    fun stopWatch() {
        watch.getAndSet(null)?.interrupt()
    }

    /** Lower-case names of the programs in a game's folder: running processes are known by name only. */
    internal fun programsIn(dir: File): Set<String> = dir.walkTopDown().maxDepth(3)
        .filter { it.isFile && it.extension.equals("exe", ignoreCase = true) }
        .map { it.name.lowercase() }
        .filter { it != "battle.net.exe" && it != "agent.exe" }
        .toSet()
}
