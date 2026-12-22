package io.github.imrkhn03.cathode.remote.client

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.EditAction

/**
 * The commands that turn what the TV field holds from [before] into [after], assuming the TV's cursor is
 * at the end. Typing appends, deleting sends one backspace per character on screen (an emoji is one, not
 * two), and a rewrite from the first character clears the field instead of backspacing through it.
 */
fun typingCommands(before: String, after: String): List<Command> {
    if (before == after) return emptyList()
    var shared = before.commonPrefixWith(after).length
    if (shared > 0 && before[shared - 1].isHighSurrogate()) shared--
    val removed = before.substring(shared)
    val added = after.substring(shared)
    val erase = when {
        removed.isEmpty() -> emptyList()
        shared == 0 -> listOf(Command.Edit(EditAction.CLEAR))
        else -> List(removed.codePointCount(0, removed.length)) { Command.Edit(EditAction.BACKSPACE) }
    }
    return if (added.isEmpty()) erase else erase + Command.Text(added)
}
