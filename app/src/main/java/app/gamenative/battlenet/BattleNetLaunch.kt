package app.gamenative.battlenet

import android.content.Context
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
        private var readySince = -1L
        private var asked = 0

        /** @return true when the launcher should be asked again now */
        fun update(now: Long, launcherProcesses: Int, gameRunning: Boolean): Boolean {
            if (gameRunning) asked = DELAYS.size
            if (launcherProcesses < READY_PROCESSES) {
                readySince = -1
                return false
            }
            if (readySince < 0) readySince = now
            if (isDone || now - readySince < DELAYS[asked]) return false
            asked++
            return true
        }

        val isDone: Boolean get() = asked >= DELAYS.size

        private companion object {
            /** The launcher is a main process plus its browser processes. */
            const val READY_PROCESSES = 5
            val DELAYS = longArrayOf(30_000, 90_000, 180_000)
        }
    }

    private val watch = AtomicReference<Thread?>()

    /** WinHandler's messages hold 64 bytes, too few for the launcher's path: it starts this file instead. */
    private const val RETRY_FILE = "bnetplay.cmd"

    fun startWatch(container: Container, winHandler: WinHandler, command: Command) {
        stopWatch()
        if (!command.args.startsWith("--exec=")) return
        val code = command.args.substringAfter("launch ").trimEnd('"')
        val programs = BattleNetProductDb.read(File(BattleNetHost.winePrefix(container), BattleNetProductDb.PATH))
            .firstOrNull { (BattleNetCatalog.find(it.productCode, it.uid)?.code ?: it.productCode.uppercase()) == code }
            ?.let { BattleNetHost.toFile(container, it.installPath) }
            ?.let(::programsIn).orEmpty()
        if (programs.isEmpty()) return // no way to tell whether it runs
        val script = File(BattleNetHost.winePrefix(container), "drive_c/windows/$RETRY_FILE")
        try {
            script.writeText("@start \"\" \"${command.exe}\" ${command.args}\r\n")
        } catch (e: IOException) {
            Timber.tag("BattleNet").w(e, "Could not write $RETRY_FILE")
            return
        }
        val thread = thread(name = "battlenet-launch", start = false, isDaemon = true) {
            val retry = Retry()
            try {
                while (!retry.isDone) {
                    Thread.sleep(5_000)
                    val names = WineProcessSnapshotHelper.readFromProc().map { it.name.lowercase() }
                    val launcher = names.count { it == "battle.net.exe" }
                    val running = names.any { it in programs }
                    if (retry.update(android.os.SystemClock.elapsedRealtime(), launcher, running)) {
                        Timber.tag("BattleNet").i("$code isn't running yet, asking the launcher again")
                        winHandler.exec("cmd.exe /c C:\\windows\\$RETRY_FILE")
                    }
                }
            } catch (_: InterruptedException) {
                // the session ended
            }
        }
        watch.set(thread)
        thread.start()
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
