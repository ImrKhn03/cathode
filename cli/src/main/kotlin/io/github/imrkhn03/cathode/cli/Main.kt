package io.github.imrkhn03.cathode.cli

import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.imrkhn03.cathode.protocol.Event
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import io.github.imrkhn03.cathode.pairing.LinkException
import io.github.imrkhn03.cathode.pairing.PairedKey
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.DEFAULT_PORT
import io.github.imrkhn03.cathode.protocol.EditAction
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.remote.client.RemoteClient
import io.github.imrkhn03.cathode.remote.client.RemoteSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import kotlin.system.exitProcess

private const val USAGE = """cathode <host[:port]> <command>

  pair                 pair with the TV; type the code it shows
  status               what the TV is doing
  apps                 installed apps
  key <NAME>...        ${"$"}KEYS; several are sent back to back
  hold <NAME>          a long press
  text <words>         type into the focused field
  edit <ACTION>        BACKSPACE, ENTER or CLEAR
  launch <package>     open an app
  power <ACTION>       STANDBY, WAKE or TOGGLE
  watch                print events until interrupted

The pairing key is kept in ~/.cathode/<host>.key, readable by you only."""

fun main(args: Array<String>) {
    if (args.size < 2) fail(USAGE.replace("\$KEYS", RemoteKey.entries.joinToString(", ")))
    val host = args[0].substringBefore(':')
    val port = args[0].substringAfter(':', "").toIntOrNull() ?: DEFAULT_PORT
    val keyFile = File(System.getProperty("user.home"), ".cathode/$host-$port.key")
    val code = try {
        runBlocking { RemoteClient().use { run(it, host, port, keyFile, args.drop(1)) } }
    } catch (e: LinkException) {
        fail("The TV refused: ${e.failure}")
    } catch (e: IOException) {
        fail(e.message ?: "Connection failed")
    }
    exitProcess(code)
}

private suspend fun run(client: RemoteClient, host: String, port: Int, keyFile: File, args: List<String>): Int =
    coroutineScope {
        val session = when (args[0]) {
            "pair" -> client.pairAndConnect(this, host, port, "cathode-cli", ::askCode) { save(keyFile, it) }
            else -> client.connect(this, host, port, load(keyFile) ?: fail("Not paired. Run: cathode $host:$port pair"))
        }
        try {
            perform(this, session, args)
        } finally {
            session.close()
        }
    }

private suspend fun perform(scope: CoroutineScope, session: RemoteSession, args: List<String>): Int {
    if (args[0] == "key" && args.size > 2) {
        val keys = args.drop(1).map { name -> choice<RemoteKey>(listOf("key", name)) }
        return keys.sumOf { key -> perform(scope, session, listOf("key", key.name)) }.coerceAtMost(1)
    }
    if (args[0] == "stream") return stream(scope, session, args)
    if (args[0] == "mic") return mic(scope, session, File(args.getOrNull(1) ?: fail("Which packet file?")))
    val command = when (args[0]) {
        "pair" -> Command.GetStatus
        "status" -> Command.GetStatus
        "apps" -> Command.ListApps
        "key" -> Command.Key(choice<RemoteKey>(args))
        "hold" -> Command.Key(choice<RemoteKey>(args), long = true)
        "move" -> Command.Pointer(number(args, 1), number(args, 2))
        "click" -> Command.Click(long = args.getOrNull(1) == "long")
        "scroll" -> Command.Scroll(number(args, 1), number(args, 2))
        "tap" -> Command.TapAt(number(args, 1), number(args, 2))
        "swipe" -> Command.SwipeAt(number(args, 1), number(args, 2), number(args, 3), number(args, 4))
        "preview" -> Command.Preview(args.getOrNull(2)?.toIntOrNull() ?: 640)
        "playing" -> Command.GetNowPlaying
        "seek" -> Command.SeekBy(number(args, 1).toLong() * 1000)
        "open" -> Command.Open(args.getOrNull(1) ?: fail("Which link?"), args.getOrNull(2), args.getOrNull(3))
        "call" -> Command.Call(
            feature = args.getOrNull(1) ?: fail("Which feature?"),
            action = args.getOrNull(2) ?: fail("Which action?"),
            args = args.getOrNull(3)?.let { Json.parseToJsonElement(it).jsonObject } ?: JsonObject(emptyMap()),
        )
        "text" -> Command.Text(args.drop(1).joinToString(" "))
        "edit" -> Command.Edit(choice<EditAction>(args))
        "launch" -> Command.Launch(args.getOrNull(1) ?: fail("Which package?"))
        "power" -> Command.Power(choice<PowerAction>(args))
        "watch" -> {
            session.events.collect { println(it) }
            return 0
        }
        else -> fail("Unknown command ${args[0]}")
    }
    return when (val reply = session.request(command)) {
        Reply.Ok -> 0.also { println("ok") }
        is Reply.Error -> 1.also { System.err.println("${reply.code}: ${reply.message}") }
        is Reply.Apps -> 0.also { reply.apps.forEach { println("${it.category}\t${it.packageName}\t${it.label}") } }
        is Reply.Icon -> 0.also { println(reply.pngBase64) }
        is Reply.Status -> 0.also { println(reply.status) }
        is Reply.Playing -> 0.also { println(reply.nowPlaying) }
        is Reply.Art -> 0.also { println("${reply.artId} ${reply.jpegBase64.length} base64 chars") }
        is Reply.Data -> 0.also { println(reply.data) }
        is Reply.Frame -> 0.also {
            val file = File(args.getOrNull(1) ?: fail("Which file to save to?"))
            file.writeBytes(Base64.getDecoder().decode(reply.jpegBase64))
            println("${reply.width}x${reply.height} saved to $file")
        }
    }
}

private inline fun <reified T : Enum<T>> choice(args: List<String>): T {
    val name = args.getOrNull(1)?.uppercase()
    return enumValues<T>().firstOrNull { it.name == name }
        ?: fail("Expected one of ${enumValues<T>().joinToString(", ")}")
}

private fun number(args: List<String>, index: Int): Float =
    args.getOrNull(index)?.toFloatOrNull() ?: fail("Expected a number as argument $index")

private fun askCode(): String {
    print("Code shown on the TV: ")
    System.out.flush()
    return readlnOrNull()?.trim() ?: fail("No code entered")
}

private fun save(file: File, paired: PairedKey) {
    file.parentFile.mkdirs()
    file.writeText(paired.deviceId + "\n" + Base64.getEncoder().encodeToString(paired.key) + "\n")
    Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
}

private fun load(file: File): PairedKey? {
    if (!file.exists()) return null
    val (id, key) = file.readLines().takeIf { it.size >= 2 } ?: return null
    return PairedKey(id, Base64.getDecoder().decode(key))
}

private fun fail(message: String): Nothing {
    System.err.println(message)
    exitProcess(2)
}

/**
 * `stream FEATURE ACTION [JSON] SECONDS`: calls the action, then stays connected and counts that feature's
 * events by their `t` field, with the loudest and quietest `level` seen, before calling `ACTION` with
 * `.start` swapped for `.stop` if there is one.
 */
private suspend fun stream(scope: CoroutineScope, session: RemoteSession, args: List<String>): Int {
    val feature = args.getOrNull(1) ?: fail("Which feature?")
    val action = args.getOrNull(2) ?: fail("Which action?")
    val seconds = args.last().toLongOrNull() ?: fail("For how many seconds?")
    val body = args.getOrNull(3)?.takeIf { args.size > 4 }?.let { Json.parseToJsonElement(it).jsonObject } ?: JsonObject(emptyMap())
    val counts = sortedMapOf<String, Int>()
    var loudest = Float.NEGATIVE_INFINITY
    var quietest = Float.POSITIVE_INFINITY
    var bytes = 0L
    val watching = scope.launch {
        session.events.collect { event ->
            if (event !is Event.Feature || event.feature != feature) return@collect
            val data = event.data as? JsonObject ?: return@collect
            val type = (data["t"] as? JsonPrimitive)?.content ?: "?"
            counts[type] = (counts[type] ?: 0) + 1
            if (data.containsKey("setup")) counts["with setup"] = (counts["with setup"] ?: 0) + 1
            (data["level"] as? JsonPrimitive)?.floatOrNull?.let {
                loudest = maxOf(loudest, it)
                quietest = minOf(quietest, it)
            }
            (data["data"] as? JsonPrimitive)?.content?.let { bytes += Base64.getDecoder().decode(it).size }
        }
    }
    val reply = session.request(Command.Call(feature, action, body))
    println("reply: $reply")
    if (reply is Reply.Error) {
        watching.cancel()
        return 1
    }
    delay(seconds * 1_000)
    watching.cancel()
    println("events: $counts")
    if (loudest > Float.NEGATIVE_INFINITY) println("level dB: quietest $quietest, loudest $loudest")
    println("payload bytes: $bytes")
    if (action.endsWith(".start")) println("stop: ${session.request(Command.Call(feature, action.removeSuffix(".start") + ".stop", JsonObject(emptyMap())))}")
    return 0
}

/**
 * `mic FILE`: sings into karaoke from a JSON file of `setup` and base64 Opus `packets`, one every 20 ms,
 * then stops. Packets go out on time without waiting for replies, as a singing phone must.
 */
private suspend fun mic(scope: CoroutineScope, session: RemoteSession, file: File): Int {
    val recording = Json.parseToJsonElement(file.readText()).jsonObject
    val setup = recording["setup"] as? JsonPrimitive ?: fail("The file has no setup")
    val packets = (recording["packets"] as? JsonArray ?: fail("The file has no packets")).map { (it as JsonPrimitive).content }
    println("start: ${session.request(Command.Call("listen", "karaoke.start", JsonObject(emptyMap())))}")
    println("setup: ${session.request(Command.Call("listen", "karaoke.mic", JsonObject(mapOf("setup" to setup))))}")
    val started = System.nanoTime()
    val replies = packets.mapIndexed { index, packet ->
        val due = started + index * PACKET_NANOS
        delay(((due - System.nanoTime()) / 1_000_000).coerceAtLeast(0))
        scope.async(start = CoroutineStart.UNDISPATCHED) {
            session.request(Command.Call("listen", "karaoke.mic", JsonObject(mapOf("data" to JsonPrimitive(packet)))))
        }
    }
    val sentMs = (System.nanoTime() - started) / 1_000_000
    val taken = replies.awaitAll().count { it !is Reply.Error }
    println("packets taken: $taken of ${packets.size}, sent over $sentMs ms")
    println("stop: ${session.request(Command.Call("listen", "karaoke.stop", JsonObject(emptyMap())))}")
    return if (taken == packets.size) 0 else 1
}

private const val PACKET_NANOS = 20_000_000L
