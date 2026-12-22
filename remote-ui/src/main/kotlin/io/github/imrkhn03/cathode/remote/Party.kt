package io.github.imrkhn03.cathode.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.remote.client.PartyUpdate
import io.github.imrkhn03.cathode.remote.client.PickCard
import io.github.imrkhn03.cathode.remote.client.PickState
import io.github.imrkhn03.cathode.remote.client.QueueState
import io.github.imrkhn03.cathode.remote.client.QuizState
import io.github.imrkhn03.cathode.remote.client.partyUpdate
import io.github.imrkhn03.cathode.remote.client.typedLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private enum class Game(val title: String) { PICK("Pick"), QUEUE("Queue"), QUIZ("Quiz") }

/** What this phone knows of the three party games, kept current from the TV's answers and announcements. */
private class PartyBoard(private val tv: Tv, private val scope: CoroutineScope, private val onBuzzedFirst: () -> Unit) {
    var pick by mutableStateOf<PickState?>(null)
    var deck by mutableStateOf<List<PickCard>?>(null)
    var queue by mutableStateOf<QueueState?>(null)
    var quiz by mutableStateOf<QuizState?>(null)

    fun take(update: PartyUpdate?) {
        when (update) {
            is PartyUpdate.Pick -> {
                pick = update.state
                if (update.state.deck != null) deck = update.state.deck
                if (!update.state.open) deck = null
            }
            is PartyUpdate.Deck -> deck = update.cards
            is PartyUpdate.Queue -> queue = update.state
            is PartyUpdate.Quiz -> quiz = update.state
            PartyUpdate.BuzzedFirst -> onBuzzedFirst()
            null -> Unit
        }
    }

    fun act(action: String, vararg args: Pair<String, Any?>) {
        scope.launch { tv.call("party", action, *args)?.let { take(partyUpdate(it)) } }
    }

    suspend fun load() {
        for (action in listOf("pick.state", "queue.list", "quiz.state")) tv.read("party", action)?.let { take(partyUpdate(it)) }
    }
}

@Composable
internal fun Party(tv: Tv, guest: Boolean) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var game by rememberSaveable { mutableStateOf(Game.PICK) }
    val board = remember(tv) {
        PartyBoard(tv, scope) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            tv.say("You buzzed first")
        }
    }
    LaunchedEffect(board) {
        board.load()
        tv.controller.featureEvents.collect { event -> if (event.feature == "party") board.take(partyUpdate(event.data)) }
    }

    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Game.entries.forEachIndexed { index, entry ->
            SegmentedButton(
                selected = game == entry,
                onClick = { game = entry },
                shape = SegmentedButtonDefaults.itemShape(index, Game.entries.size),
                icon = {},
            ) { Text(entry.title) }
        }
    }
    when (game) {
        Game.PICK -> Pick(board, guest)
        Game.QUEUE -> Queue(board, tv, guest)
        Game.QUIZ -> Quiz(board, tv, guest)
    }
}

@Composable
private fun Pick(board: PartyBoard, guest: Boolean) {
    var hint by rememberSaveable { mutableStateOf("") }
    val pick = board.pick
    val deck = board.deck
    when {
        pick == null || (!pick.open && pick.outcome == null) || pick.outcome == "cancelled" -> {
            Notice("Everyone swipes through the same few titles on their own phone. The first one you all like starts playing.")
            if (guest) {
                Notice("Waiting for the host to start a pick.")
            } else {
                OutlinedTextField(
                    value = hint,
                    onValueChange = { hint = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("In the mood for… (optional)") },
                )
                Button(onClick = { board.act("pick.start", "hint" to hint.trim().ifEmpty { null }) }) { Text("Start a pick") }
            }
        }
        !pick.open -> {
            val winner = pick.winner
            Surface(color = CathodeColors.GlassRaised, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        when (pick.outcome) {
                            "match" -> "Everyone liked"
                            "most_liked" -> "The most liked was"
                            "abandoned" -> "Everyone left"
                            else -> "Nobody agreed"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (winner != null) Text(winner.title, style = MaterialTheme.typography.headlineMedium, color = CathodeColors.Phosphor)
                }
            }
            if (!guest) Button(onClick = { board.act("pick.start") }) { Text("Pick again") }
        }
        deck == null -> {
            Notice("A pick is running.")
            Button(onClick = { board.act("pick.join") }) { Text("Join in") }
        }
        deck.isEmpty() -> {
            Notice(if (pick.waitingOn.isEmpty()) "All votes are in." else "You are done. Waiting on ${pick.waitingOn.joinToString()}.")
            TextButton(onClick = { board.act("pick.leave") }) { Text("Leave the pick") }
        }
        else -> {
            val card = deck.first()
            Surface(color = CathodeColors.GlassRaised, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().height(220.dp)) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.Center) {
                    Text("${deck.size} to go", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(card.title, style = MaterialTheme.typography.headlineMedium)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { board.act("pick.vote", "title" to card.id, "yes" to false) }, modifier = Modifier.weight(1f).height(56.dp)) { Text("Not tonight") }
                Button(onClick = { board.act("pick.vote", "title" to card.id, "yes" to true) }, modifier = Modifier.weight(1f).height(56.dp)) { Text("Yes") }
            }
            if (!guest) TextButton(onClick = { board.act("pick.cancel") }) { Text("Cancel the pick") }
        }
    }
}

@Composable
private fun Queue(board: PartyBoard, tv: Tv, guest: Boolean) {
    var link by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(board) { board.act("queue.join") }

    OutlinedTextField(
        value = link,
        onValueChange = { link = it },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text("Paste a video link") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
    )
    OutlinedTextField(
        value = title,
        onValueChange = { title = it },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text("What is it? (optional)") },
    )
    Button(
        enabled = link.isNotBlank(),
        onClick = {
            val web = typedLink(link)
            if (web == null) {
                tv.say("Only web links can be queued")
            } else {
                board.act("queue.add", "link" to web, "title" to title.trim().ifEmpty { web.substringAfter("://").substringBefore('/') })
                link = ""
                title = ""
            }
        },
    ) { Text("Add to the queue") }

    val queue = board.queue ?: return
    SectionTitle("Playing")
    val current = queue.current
    if (current == null) {
        Notice("Nothing yet. The first link added starts playing.")
    } else {
        EntryRow(current.title, "Added by ${current.byName}", onClick = {})
        OutlinedButton(onClick = { board.act("queue.voteSkip") }) {
            Text(if (queue.skipVotesNeeded > 0) "Vote to skip · ${queue.skipVotes} of ${queue.skipVotesNeeded}" else "Vote to skip")
        }
    }
    if (queue.upcoming.isNotEmpty()) SectionTitle("Up next")
    for (item in queue.upcoming) {
        val mine = item.by == tv.deviceId
        EntryRow(item.title, "Added by ${if (mine) "you" else item.byName}", onClick = {}) {
            if (mine || !guest) {
                TextButton(onClick = { board.act(if (mine) "queue.withdraw" else "queue.remove", "id" to item.id) }) { Text("Remove") }
            }
        }
    }
}

@Composable
private fun Quiz(board: PartyBoard, tv: Tv, guest: Boolean) {
    var topic by rememberSaveable { mutableStateOf("") }
    val quiz = board.quiz
    val joined = quiz?.standings?.any { it.id == tv.deviceId } == true
    when (quiz?.phase) {
        null, "none", "finished" -> {
            if (quiz?.phase == "finished") Standings(quiz, tv.deviceId, "Final scores")
            if (guest) {
                Notice("Waiting for the host to start a quiz.")
            } else {
                OutlinedTextField(
                    value = topic,
                    onValueChange = { topic = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Topic (optional)") },
                )
                Button(onClick = { board.act("quiz.start", "topic" to topic.trim().ifEmpty { null }) }) { Text("Start a quiz") }
            }
        }
        else -> {
            Text(
                listOfNotNull(quiz.topic, "Question ${quiz.number} of ${quiz.of}".takeIf { quiz.phase != "lobby" }).joinToString(" · ").ifEmpty { "Quiz night" },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!joined) {
                Button(onClick = { board.act("quiz.join") }) { Text("Join the quiz") }
            } else {
                when (quiz.phase) {
                    "lobby" -> Notice("You are in. The question appears on the TV when the host starts.")
                    "open" -> {
                        quiz.question?.let { Text(it, style = MaterialTheme.typography.titleLarge) }
                        val locked = tv.deviceId in quiz.lockedOut
                        Button(
                            onClick = { board.act("quiz.buzz") },
                            enabled = !locked,
                            modifier = Modifier.fillMaxWidth().height(140.dp),
                            shape = RoundedCornerShape(28.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = CathodeColors.Red, contentColor = CathodeColors.Ivory),
                        ) { Text(if (locked) "Locked out" else "BUZZ", style = MaterialTheme.typography.displaySmall) }
                    }
                    "answering" -> {
                        quiz.question?.let { Text(it, style = MaterialTheme.typography.titleLarge) }
                        if (quiz.answering?.id == tv.deviceId) {
                            quiz.choices.forEachIndexed { index, choice ->
                                Button(onClick = { board.act("quiz.answer", "choice" to index) }, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text(choice) }
                            }
                        } else {
                            Notice("${quiz.answering?.name ?: "Someone"} buzzed first and is answering.")
                        }
                    }
                    "revealed" -> {
                        quiz.question?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                        quiz.answer?.let { quiz.choices.getOrNull(it) }?.let {
                            Text(it, style = MaterialTheme.typography.headlineSmall, color = CathodeColors.Phosphor, textAlign = TextAlign.Start)
                        }
                    }
                }
            }
            Standings(quiz, tv.deviceId, "Scores")
            if (!guest) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (quiz.phase == "lobby" || quiz.phase == "revealed") {
                        Button(onClick = { board.act("quiz.next") }) { Text(if (quiz.phase == "lobby") "First question" else "Next question") }
                    }
                    OutlinedButton(onClick = { board.act("quiz.end") }) { Text("End the quiz") }
                }
            }
        }
    }
}

@Composable
private fun Standings(quiz: QuizState, me: String, title: String) {
    if (quiz.standings.isEmpty()) return
    SectionTitle(title)
    for (row in quiz.standings) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${row.rank}.  ${row.name}" + if (row.id == me) " (you)" else "", color = if (row.id == me) CathodeColors.Phosphor else MaterialTheme.colorScheme.onSurface)
            Text("${row.score}", style = MaterialTheme.typography.titleMedium)
        }
    }
}
