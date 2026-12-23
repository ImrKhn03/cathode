package io.github.imrkhn03.cathode.stick.shell

import android.annotation.SuppressLint
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import io.github.imrkhn03.cathode.stick.core.AssistantPlace
import io.github.imrkhn03.cathode.stick.core.AssistantReport
import io.github.imrkhn03.cathode.stick.core.AssistantState
import io.github.imrkhn03.cathode.stick.core.GAMEPAD_DESCRIPTOR
import io.github.imrkhn03.cathode.stick.core.OpenTask
import io.github.imrkhn03.cathode.stick.core.SHELL_PORT
import io.github.imrkhn03.cathode.stick.core.ShellReply
import io.github.imrkhn03.cathode.stick.core.ShellRequest
import io.github.imrkhn03.cathode.stick.core.ShellWire
import io.github.imrkhn03.cathode.stick.core.assistantBusy
import io.github.imrkhn03.cathode.stick.core.assistantPackage
import io.github.imrkhn03.cathode.stick.core.assistantPlace
import io.github.imrkhn03.cathode.stick.core.gamepadReport
import io.github.imrkhn03.cathode.stick.core.openTasks
import io.github.imrkhn03.cathode.stick.core.panelStrays
import io.github.imrkhn03.cathode.stick.core.tcpOwnerUid
import io.github.imrkhn03.cathode.stick.core.uhidCreate2
import io.github.imrkhn03.cathode.stick.core.uhidDestroy
import io.github.imrkhn03.cathode.stick.core.uhidInput2
import io.github.imrkhn03.cathode.stick.core.youTubeLinkToCatch
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * The privileged shell: started as the shell user by `scripts/shell.sh` over adb, with `app_process` and
 * this APK on the class path. It does the few things only the shell may do, for Cathode's own app id and
 * nobody else.
 */
object ShellMain {
    private val pads = ConcurrentHashMap<Int, FileDescriptor>()
    private val uids = ConcurrentHashMap<String, Int>()
    private val caughtLinks = LinkedBlockingQueue<String>()
    private var startWatcher: StartWatcher? = null
    private val mouse by lazy { MouseInjector() }

    @Volatile
    private var linksWantedUntilMs = 0L
    private lateinit var packageName: String
    private var allowedUid = -1

    @JvmStatic
    fun main(args: Array<String>) {
        packageName = args.firstOrNull() ?: fail("Say which package may use the shell")
        allowedUid = uidOf(packageName) ?: fail("$packageName is not installed")
        val server = try {
            ServerSocket(SHELL_PORT, BACKLOG, InetAddress.getLoopbackAddress())
        } catch (_: IOException) {
            fail("The shell is already running")
        }
        println("Cathode shell running for $packageName (uid $allowedUid)")
        while (true) {
            val client = server.accept()
            thread(name = "cathode-shell-client", isDaemon = true) { serve(client) }
        }
    }

    private fun serve(client: Socket) {
        val opened = mutableSetOf<Int>()
        client.use { socket ->
            if (ownerOf(socket) != allowedUid) return
            val reader = socket.inputStream.bufferedReader()
            val writer = socket.outputStream.bufferedWriter()
            try {
                while (true) {
                    val line = reader.readLine() ?: break
                    val request = ShellWire.request(line)
                    val reply = if (request == null) ShellReply(false, "Not a request") else handle(request, opened)
                    writer.write(ShellWire.encode(reply))
                    writer.newLine()
                    writer.flush()
                }
            } catch (_: IOException) {
            } finally {
                for (slot in opened) closePad(slot)
            }
        }
    }

    private fun handle(request: ShellRequest, opened: MutableSet<Int>): ShellReply = try {
        when (request) {
            ShellRequest.Ping -> ShellReply(true, "uid ${Os.getuid()}")
            is ShellRequest.Panel -> setPanel(request.on)
            is ShellRequest.DisplayMode -> setDisplayMode(request)
            is ShellRequest.AllowCapture ->
                if (request.packageName != packageName) ShellReply(false, "Only Cathode itself") else run(listOf("appops", "set", packageName, "PROJECT_MEDIA", "allow"))
            is ShellRequest.CarryToTv -> carryToTv(request)
            ShellRequest.AssistantApp -> assistantApp()?.let { ShellReply(true, it) } ?: ShellReply(false, NO_ASSISTANT)
            is ShellRequest.Assistant -> showAssistant(request.displayId)
            is ShellRequest.AssistantCheck -> ShellReply(true, checkAssistant(request.taskId).wire())
            is ShellRequest.AssistantDismiss -> dismissAssistant(request.taskId)
            ShellRequest.YouTubeLink -> nextYouTubeLink()
            is ShellRequest.Mouse ->
                if (mouse.play(request)) ShellReply(true) else ShellReply(false, "Android refused the mouse event")
            is ShellRequest.Gamepad -> {
                val pad = pads[request.slot] ?: openPad(request.slot).also { opened += request.slot }
                val packet = uhidInput2(gamepadReport(request.state))
                Os.write(pad, packet, 0, packet.size)
                ShellReply(true)
            }
            is ShellRequest.GamepadClose -> {
                closePad(request.slot)
                opened -= request.slot
                ShellReply(true)
            }
        }
    } catch (e: ErrnoException) {
        ShellReply(false, e.message)
    } catch (e: ReflectiveOperationException) {
        ShellReply(false, "This Android build hides that: ${e.cause?.message ?: e.message}")
    } catch (e: IOException) {
        ShellReply(false, e.message)
    } catch (e: IllegalArgumentException) {
        ShellReply(false, e.message)
    }

    private fun nextYouTubeLink(): ShellReply {
        val now = SystemClock.elapsedRealtime()
        synchronized(caughtLinks) {
            if (startWatcher == null) startWatcher = StartWatcher(::allowStart).also { it.install() }
            if (now > linksWantedUntilMs) caughtLinks.clear()
            linksWantedUntilMs = now + LINK_WAIT_MS + LINKS_WANTED_MS
        }
        return ShellReply(true, caughtLinks.poll(LINK_WAIT_MS, TimeUnit.MILLISECONDS))
    }

    private fun allowStart(startedPackage: String, link: String?): Boolean {
        if (SystemClock.elapsedRealtime() > linksWantedUntilMs) return true
        val caught = youTubeLinkToCatch(startedPackage, link) ?: return true
        caughtLinks.offer(caught)
        return false
    }

    private fun openPad(slot: Int): FileDescriptor {
        require(slot in 1..MAX_PADS) { "Pads are numbered 1 to $MAX_PADS" }
        val fd = Os.open(UHID, OsConstants.O_RDWR or closeOnExec(), 0)
        val create = uhidCreate2("Cathode pad $slot", VENDOR, PRODUCT + slot, GAMEPAD_DESCRIPTOR)
        Os.write(fd, create, 0, create.size)
        pads[slot] = fd
        thread(name = "cathode-pad-$slot", isDaemon = true) { drain(fd) }
        return fd
    }

    /** The kernel queues start and open events for the device; reading them keeps its queue from filling. */
    private fun drain(fd: FileDescriptor) {
        val event = ByteArray(UHID_EVENT_SIZE)
        try {
            while (Os.read(fd, event, 0, event.size) > 0) Unit
        } catch (_: ErrnoException) {
        } catch (_: java.io.InterruptedIOException) {
        }
    }

    private fun closePad(slot: Int) {
        val fd = pads.remove(slot) ?: return
        try {
            Os.write(fd, uhidDestroy(), 0, Int.SIZE_BYTES)
        } catch (_: ErrnoException) {
        }
        try {
            Os.close(fd)
        } catch (_: ErrnoException) {
        }
    }

    /** Replies with the mode Android holds afterwards, since some displays accept a mode and ignore it. */
    private fun setDisplayMode(request: ShellRequest.DisplayMode): ShellReply {
        val id = request.displayId.toString()
        val changed = if (request.width == null || request.height == null || request.refreshRate == null) {
            run(listOf("cmd", "display", "clear-user-preferred-display-mode", id))
        } else {
            run(
                listOf(
                    "cmd", "display", "set-user-preferred-display-mode",
                    request.width.toString(), request.height.toString(), request.refreshRate.toString(), id,
                ),
            )
        }
        if (!changed.ok) return changed
        return ShellReply(true, run(listOf("cmd", "display", "get-user-preferred-display-mode", id)).detail)
    }

    /** SurfaceControl's power mode on the phone's own panel; the monitor keeps its picture. */
    private fun setPanel(on: Boolean): ShellReply {
        val surface = Class.forName("android.view.SurfaceControl")
        val token = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val control = displayControl
            val ids = control.getMethod("getPhysicalDisplayIds").invoke(null) as LongArray
            control.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType).invoke(null, ids.first()) as IBinder
        } else {
            surface.getMethod("getInternalDisplayToken").invoke(null) as IBinder
        }
        surface.getMethod("setDisplayPowerMode", IBinder::class.java, Int::class.javaPrimitiveType)
            .invoke(null, token, if (on) POWER_MODE_NORMAL else POWER_MODE_OFF)
        return ShellReply(true)
    }

    /** Android 14 moved the display tokens into services.jar. Its native library loads once per process. */
    private val displayControl: Class<*> by lazy {
        val factory = Class.forName("com.android.internal.os.ClassLoaderFactory")
        val create = factory.getDeclaredMethod(
            "createClassLoader",
            String::class.java, String::class.java, String::class.java, ClassLoader::class.java,
            Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, String::class.java,
        )
        val loader = create.invoke(null, SERVICES_JAR, null, null, ClassLoader.getSystemClassLoader(), 0, true, null) as ClassLoader
        val control = loader.loadClass("com.android.server.display.DisplayControl")
        @SuppressLint("BlockedPrivateApi") // This runs as the shell user, which the hidden API rules do not bind.
        val load = Runtime::class.java.getDeclaredMethod("loadLibrary0", Class::class.java, String::class.java)
        load.isAccessible = true
        load.invoke(Runtime.getRuntime(), control, "android_servers")
        control
    }

    private fun assistantApp(): String? = assistantPackage(run(listOf("settings", "get", "secure", "assistant")).detail.orEmpty())

    private fun openTasks(): List<OpenTask> = openTasks(run(listOf("am", "stack", "list"), MAX_LISTING).detail.orEmpty())

    /** A phone opens its assistant on its own screen, which is dark here, so the assistant is moved to the TV's. */
    private fun showAssistant(displayId: Int): ShellReply {
        val app = assistantApp() ?: return ShellReply(false, NO_ASSISTANT)
        for (shown in openTasks().filter { it.packageName == app && it.visible }) run(listOf("am", "stack", "remove", shown.id.toString()))
        val pressed = run(listOf("input", "keyevent", "KEYCODE_ASSIST"))
        if (!pressed.ok) return pressed
        repeat(ASSISTANT_LOOKS) {
            Thread.sleep(ASSISTANT_LOOK_MS)
            val open = openTasks()
            when (val place = assistantPlace(open, app, displayId)) {
                AssistantPlace.OnTv -> {
                    val shown = open.first { it.packageName == app && it.visible && it.displayId == displayId }
                    return ShellReply(true, shown.id.toString())
                }
                is AssistantPlace.Elsewhere -> {
                    val moved = run(listOf("am", "display", "move-stack", place.taskId.toString(), displayId.toString()))
                    return if (moved.ok) ShellReply(true, place.taskId.toString()) else moved
                }
                AssistantPlace.NotOpen -> Unit
            }
        }
        return ShellReply(false, "The assistant did not open")
    }

    private fun carryToTv(request: ShellRequest.CarryToTv): ShellReply {
        val strays = panelStrays(openTasks(), request.guardPackage, request.displayId)
        for (stray in strays) run(listOf("am", "display", "move-stack", stray.toString(), request.displayId.toString()))
        return ShellReply(true, strays.size.toString())
    }

    private fun checkAssistant(taskId: Int): AssistantReport {
        val open = openTasks()
        val task = open.firstOrNull { it.id == taskId && it.visible } ?: return AssistantReport(AssistantState.GONE, null)
        val behind = open.firstOrNull { it.visible && it.displayId == task.displayId && it.packageName != task.packageName }
        val audio = run(listOf("dumpsys", "audio"), MAX_LISTING).detail.orEmpty()
        val busy = assistantBusy(audio, task.packageName, uids.getOrPut(task.packageName) { uidOf(task.packageName) ?: NO_UID }.takeIf { it != NO_UID })
        return AssistantReport(if (busy) AssistantState.BUSY else AssistantState.IDLE, behind?.packageName)
    }

    private fun dismissAssistant(taskId: Int): ShellReply {
        val task = openTasks().firstOrNull { it.id == taskId } ?: return ShellReply(true)
        if (task.packageName != assistantApp()) return ShellReply(false, "That is not the assistant")
        return run(listOf("am", "stack", "remove", taskId.toString()))
    }

    private fun run(command: List<String>, limit: Int = MAX_OUTPUT): ShellReply {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val finished = process.waitFor(COMMAND_TIMEOUT_S, TimeUnit.SECONDS)
        val output = process.inputStream.bufferedReader().readText().trim().take(limit)
        if (!finished) process.destroy()
        return ShellReply(finished && process.exitValue() == 0 && !output.contains("Error", ignoreCase = true), output.ifEmpty { null })
    }

    private fun uidOf(packageName: String): Int? {
        val listing = run(listOf("cmd", "package", "list", "packages", "-U", packageName)).detail.orEmpty()
        return listing.lineSequence()
            .firstOrNull { it.startsWith("package:$packageName ") }
            ?.substringAfter("uid:")?.trim()?.split(',', ' ')?.firstOrNull()?.toIntOrNull()
    }

    private fun ownerOf(socket: Socket): Int? = TCP_TABLES.firstNotNullOfOrNull { table ->
        try {
            tcpOwnerUid(File(table).readText(), clientPort = socket.port, serverPort = SHELL_PORT)
        } catch (_: IOException) {
            null
        }
    }

    private fun fail(message: String): Nothing {
        System.err.println(message)
        exitProcess(1)
    }

    private const val BACKLOG = 4
    private val TCP_TABLES = listOf("/proc/net/tcp", "/proc/net/tcp6")
    private const val UHID = "/dev/uhid"
    private const val UHID_EVENT_SIZE = 4380
    private const val MAX_PADS = 4
    private const val VENDOR = 0x1209
    private const val PRODUCT = 0x0C40
    private const val POWER_MODE_OFF = 0
    private const val POWER_MODE_NORMAL = 2
    private const val SERVICES_JAR = "/system/framework/services.jar"
    private const val COMMAND_TIMEOUT_S = 10L
    private const val MAX_OUTPUT = 2_000
    private const val MAX_LISTING = 400_000
    private const val ASSISTANT_LOOKS = 10
    private const val ASSISTANT_LOOK_MS = 300L
    private const val NO_ASSISTANT = "This phone has no assistant"
    private const val NO_UID = -1
    private const val LINK_WAIT_MS = 8_000L

    /** How long after the app last asked a link is still caught, so one is not missed between two asks. */
    private const val LINKS_WANTED_MS = 5_000L
}

/** The flag's value is fixed by Linux; Android only named it in API 27. */
private fun closeOnExec(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) OsConstants.O_CLOEXEC else LINUX_O_CLOEXEC

private const val LINUX_O_CLOEXEC = 0x80000
