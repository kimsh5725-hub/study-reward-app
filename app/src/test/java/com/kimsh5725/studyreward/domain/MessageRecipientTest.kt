package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageRecipientTest {

    @Test
    fun legacyOrUnknownRecipientCountsAsBoth() {
        assertEquals(MessageRecipient.BOTH, MessageRecipient.normalize(null))
        assertEquals(MessageRecipient.BOTH, MessageRecipient.normalize(""))
        assertEquals(MessageRecipient.BOTH, MessageRecipient.normalize("grandma"))
        assertEquals(MessageRecipient.MOM, MessageRecipient.normalize("mom"))
        assertEquals(MessageRecipient.DAD, MessageRecipient.normalize("dad"))
        assertEquals(MessageRecipient.BOTH, MessageRecipient.normalize("both"))
    }

    @Test
    fun labelsMatchRecipient() {
        assertEquals("엄마", MessageRecipient.label(MessageRecipient.MOM))
        assertEquals("아빠", MessageRecipient.label(MessageRecipient.DAD))
        assertEquals("엄마·아빠", MessageRecipient.label(MessageRecipient.BOTH))
        assertEquals("엄마·아빠", MessageRecipient.label("unknown"))
    }

    @Test
    fun addressedParentSeesItOtherParentDoesNot() {
        assertTrue(MessageRecipient.visibleTo(MessageRecipient.MOM, "엄마"))
        assertFalse(MessageRecipient.visibleTo(MessageRecipient.MOM, "아빠"))
        assertTrue(MessageRecipient.visibleTo(MessageRecipient.DAD, "아빠"))
        assertFalse(MessageRecipient.visibleTo(MessageRecipient.DAD, "엄마"))
        assertTrue(MessageRecipient.visibleTo(MessageRecipient.BOTH, "엄마"))
        assertTrue(MessageRecipient.visibleTo(MessageRecipient.BOTH, "아빠"))
    }

    @Test
    fun parentWithoutKindSeesEverything() {
        assertTrue(MessageRecipient.visibleTo(MessageRecipient.MOM, null))
        assertTrue(MessageRecipient.visibleTo(MessageRecipient.DAD, null))
        assertTrue(MessageRecipient.visibleTo(MessageRecipient.MOM, ""))
        assertTrue(MessageRecipient.visibleTo(MessageRecipient.DAD, "부모님"))
    }
}
