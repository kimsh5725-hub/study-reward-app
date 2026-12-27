package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationDeepLinkTest {

    @Test
    fun quizResultLinkCarriesSessionId() {
        assertEquals(
            NotificationDeepLink.QuizResult("quiz-1798380609639"),
            NotificationDeepLinks.parse(
                "dapulgo://quiz-result/quiz-1798380609639",
            ),
        )
        assertEquals(
            NotificationDeepLink.QuizResult("challenge-20261227-1"),
            NotificationDeepLinks.parse(
                "dapulgo://quiz-result/challenge-20261227-1",
            ),
        )
    }

    @Test
    fun placeEventLinkCarriesEventId() {
        assertEquals(
            NotificationDeepLink.PlaceEvent("event-1"),
            NotificationDeepLinks.parse("dapulgo://place-event/event-1"),
        )
    }

    @Test
    fun encodedIdIsDecodedOnce() {
        assertEquals(
            NotificationDeepLink.QuizResult("a b+c"),
            NotificationDeepLinks.parse("dapulgo://quiz-result/a%20b+c"),
        )
    }

    @Test
    fun unknownOrMalformedLinksAreIgnored() {
        assertNull(NotificationDeepLinks.parse(null))
        assertNull(NotificationDeepLinks.parse(""))
        assertNull(NotificationDeepLinks.parse("https://quiz-result/x"))
        assertNull(NotificationDeepLinks.parse("dapulgo://quiz-result"))
        assertNull(NotificationDeepLinks.parse("dapulgo://quiz-result/"))
        assertNull(NotificationDeepLinks.parse("dapulgo://quiz-result/a/b"))
        assertNull(NotificationDeepLinks.parse("dapulgo://quiz-result/%2F"))
        assertNull(NotificationDeepLinks.parse("dapulgo://quiz-result/%zz"))
        assertNull(NotificationDeepLinks.parse("dapulgo://unknown/x"))
    }
}
