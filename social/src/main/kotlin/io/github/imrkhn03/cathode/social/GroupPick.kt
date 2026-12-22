package io.github.imrkhn03.cathode.social

import kotlinx.serialization.Serializable

@Serializable
data class PickTitle(val id: String, val title: String, val uri: String, val art: String? = null)

fun interface SuggestionSource {
    suspend fun suggestions(hint: String?, count: Int): List<PickTitle>
}

sealed interface PickOutcome {
    data class Match(val title: PickTitle) : PickOutcome

    /** The list ran out without a match, so the title with the most yes votes won. */
    data class MostLiked(val title: PickTitle, val yes: Int) : PickOutcome

    data object NoMatch : PickOutcome

    data object Abandoned : PickOutcome
}

val PickOutcome.winner: PickTitle?
    get() = when (this) {
        is PickOutcome.Match -> title
        is PickOutcome.MostLiked -> title
        PickOutcome.NoMatch, PickOutcome.Abandoned -> null
    }

/**
 * Everyone present swipes yes or no through the same titles. Only the people present count, so a title
 * can win the moment the last holdout leaves, and someone who joins late has to agree too.
 */
data class GroupPick(
    val titles: List<PickTitle>,
    val members: Map<String, String> = emptyMap(),
    val votes: Map<String, Map<String, Boolean>> = emptyMap(),
) {
    init {
        require(titles.isNotEmpty()) { "A group pick needs titles" }
    }

    fun join(deviceId: String, name: String): GroupPick = copy(members = members + (deviceId to name))

    fun leave(deviceId: String): GroupPick = copy(members = members - deviceId, votes = votes - deviceId)

    fun vote(deviceId: String, titleId: String, yes: Boolean): GroupPick =
        copy(votes = votes + (deviceId to (votes[deviceId].orEmpty() + (titleId to yes))))

    fun deck(deviceId: String): List<PickTitle> = titles.filterNot { it.id in votes[deviceId].orEmpty() }

    fun outcome(): PickOutcome? {
        if (members.isEmpty()) return PickOutcome.Abandoned
        titles.firstOrNull { yesVotes(it) == members.size }?.let { return PickOutcome.Match(it) }
        if (members.keys.any { deck(it).isNotEmpty() }) return null
        val liked = titles.maxBy { yesVotes(it) }
        val yes = yesVotes(liked)
        return if (yes == 0) PickOutcome.NoMatch else PickOutcome.MostLiked(liked, yes)
    }

    private fun yesVotes(title: PickTitle): Int = members.keys.count { votes[it]?.get(title.id) == true }
}
