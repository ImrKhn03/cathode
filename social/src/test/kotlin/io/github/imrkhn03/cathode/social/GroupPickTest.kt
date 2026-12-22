package io.github.imrkhn03.cathode.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GroupPickTest {
    private val heat = PickTitle("heat", "Heat", "https://tv.example/heat")
    private val up = PickTitle("up", "Up", "https://tv.example/up")
    private val alien = PickTitle("alien", "Alien", "https://tv.example/alien")
    private val pick = GroupPick(listOf(heat, up, alien)).join("a", "Asha").join("b", "Ben")

    private fun GroupPick.votes(deviceId: String, vararg yes: Pair<PickTitle, Boolean>): GroupPick =
        yes.fold(this) { pick, (title, liked) -> pick.vote(deviceId, title.id, liked) }

    @Test
    fun `nothing is decided while someone still has titles to swipe`() {
        assertNull(pick.outcome())
        assertNull(pick.votes("a", heat to true, up to true, alien to true).outcome())
    }

    @Test
    fun `the first title everyone present says yes to wins`() {
        val undecided = pick.votes("a", heat to false, up to true).votes("b", heat to true)
        assertNull(undecided.outcome())
        assertEquals(PickOutcome.Match(up), undecided.votes("b", up to true).outcome())
    }

    @Test
    fun `someone who joins late gets the whole list and has to agree before a title wins`() {
        val late = pick.votes("a", heat to true).join("c", "Cy")
        assertEquals(listOf(heat, up, alien), late.deck("c"))
        val othersAgree = late.votes("b", heat to true)
        assertNull(othersAgree.outcome())
        assertEquals(PickOutcome.Match(heat), othersAgree.votes("c", heat to true).outcome())
    }

    @Test
    fun `when the last holdout leaves, the title the others agreed on wins`() {
        val split = pick.votes("a", heat to true).votes("b", heat to false)
        assertNull(split.outcome())
        assertEquals(PickOutcome.Match(heat), split.leave("b").outcome())
    }

    @Test
    fun `when a leaver makes two titles unanimous the one earlier in the list wins`() {
        val three = pick.join("c", "Cy")
            .votes("a", up to true, heat to true)
            .votes("b", up to true, heat to true)
        assertNull(three.outcome())
        assertEquals(PickOutcome.Match(heat), three.leave("c").outcome())
    }

    @Test
    fun `when the list runs out the title with the most yes votes wins`() {
        val done = pick.join("c", "Cy")
            .votes("a", heat to true, up to true, alien to false)
            .votes("b", heat to false, up to true, alien to false)
            .votes("c", heat to false, up to false, alien to true)
        assertEquals(PickOutcome.MostLiked(up, yes = 2), done.outcome())
    }

    @Test
    fun `a tie on yes votes goes to the title earlier in the list`() {
        val done = pick
            .votes("a", heat to false, up to true, alien to false)
            .votes("b", heat to false, up to false, alien to true)
        assertEquals(PickOutcome.MostLiked(up, yes = 1), done.outcome())
    }

    @Test
    fun `when everyone refuses everything nothing wins`() {
        val done = pick
            .votes("a", heat to false, up to false, alien to false)
            .votes("b", heat to false, up to false, alien to false)
        assertEquals(PickOutcome.NoMatch, done.outcome())
    }

    @Test
    fun `the votes of someone who left stop counting`() {
        val three = pick.join("c", "Cy")
            .votes("a", heat to true, up to false, alien to false)
            .votes("b", heat to false, up to true, alien to false)
            .votes("c", heat to false, up to true)
        assertNull(three.outcome())
        assertEquals(PickOutcome.MostLiked(heat, yes = 1), three.leave("c").outcome())
    }

    @Test
    fun `a pick everyone has left is abandoned`() {
        assertEquals(PickOutcome.Abandoned, pick.leave("a").leave("b").outcome())
    }

    @Test
    fun `a deck is the titles not swiped yet, in list order`() {
        assertEquals(listOf(heat, alien), pick.votes("a", up to false).deck("a"))
        assertEquals(listOf(heat, up, alien), pick.votes("a", up to false).deck("b"))
    }

    @Test
    fun `swiping the same title again replaces the earlier answer`() {
        val changed = pick.votes("a", heat to false, heat to true).votes("b", heat to true)
        assertEquals(PickOutcome.Match(heat), changed.outcome())
    }
}
