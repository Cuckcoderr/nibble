package dev.readonmob.reader.profile

import org.junit.Assert.assertEquals
import org.junit.Test

class ProfilePagesJvmTest {
    @Test
    fun aSwipeToTheNextWordKeepsThePageUnderIt() {
        val pages = ProfilePages()
        pages.open(ProfilePages.WORDS)
        pages.open(ProfilePages.word("lamp"))
        val number = pages.number
        assertEquals(pages.key, pages.visitOf(ProfilePages.word("lamp")))
        pages.turnTo(ProfilePages.word("quay"))
        assertEquals(ProfilePages.word("quay"), pages.top)
        assertEquals("The scroll places are kept under it", number, pages.number)
        pages.back()
        assertEquals(ProfilePages.WORDS, pages.top)
    }
}
