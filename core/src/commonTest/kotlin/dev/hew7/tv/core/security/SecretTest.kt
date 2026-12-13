package dev.hew7.tv.core.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SecretTest {

    @Test
    fun printingNeverShowsTheValue() {
        val secret = Secret("hunter2")
        assertEquals(Secret.MASK, secret.toString())
        assertEquals("password=${Secret.MASK}", "password=$secret")
        assertFalse(listOf(secret).toString().contains("hunter2"))
    }

    @Test
    fun revealReturnsTheValue() {
        assertEquals("hunter2", Secret("hunter2").reveal())
    }

    @Test
    fun equalityComparesValues() {
        assertTrue(Secret("abc") == Secret("abc"))
        assertFalse(Secret("abc") == Secret("abd"))
        assertFalse(Secret("abc") == Secret("abcd"))
        assertFalse(Secret("") == Secret("a"))
        assertTrue(Secret("") == Secret(""))
    }
}
