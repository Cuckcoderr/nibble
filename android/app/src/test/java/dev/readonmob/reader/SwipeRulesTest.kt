package dev.readonmob.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeRulesTest {
    @Test
    fun farEnoughOrFastEnoughGoesOn() {
        assertTrue(SwipeRules.goesOn(distance = -130f, speed = 0f, size = 390f))
        assertTrue("A flick", SwipeRules.goesOn(distance = -20f, speed = -500f, size = 390f))
        assertFalse("Too short", SwipeRules.goesOn(distance = -90f, speed = -100f, size = 390f))
        assertFalse("Thrown back", SwipeRules.goesOn(distance = -200f, speed = 500f, size = 390f))
        assertFalse("No movement", SwipeRules.goesOn(distance = 0f, speed = 900f, size = 390f))
        assertFalse("Not laid out yet", SwipeRules.goesOn(distance = 50f, speed = 0f, size = 0f))
    }

    @Test
    fun theNextViewComesFromTheReadingSide() {
        assertEquals(1, SwipeRules.step(-10f, rtl = false))
        assertEquals(-1, SwipeRules.step(10f, rtl = false))
        assertEquals(-1, SwipeRules.step(-10f, rtl = true))
        assertEquals(1, SwipeRules.step(10f, rtl = true))
    }

    @Test
    fun theFiveTabsStandInTheOrderOfTheBarAndEndAtBothSides() {
        assertEquals(AppDestination.NOTES, AppDestination.LIBRARY.beside(1))
        assertEquals(AppDestination.SEARCH, AppDestination.PROFILE.beside(-1))
        assertNull(AppDestination.LIBRARY.beside(-1))
        assertNull(AppDestination.PROFILE.beside(1))
    }
}
