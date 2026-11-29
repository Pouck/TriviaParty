package com.example.triviaparty.kb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerMatcherTest {
    @Test fun ignoresAccentsSpecialLettersAndHyphens() {
        assertTrue(AnswerMatcher.matches("Oresund", listOf("Pont de l'Øresund").map { "Øresund" }))
        assertTrue(AnswerMatcher.matches("requin baleine", listOf("Requin-baleine")))
        assertTrue(AnswerMatcher.matches("eclipse lunaire", listOf("Éclipse lunaire")))
    }
    @Test fun ignoresLeadingArticleAndApostropheStyle() {
        assertTrue(AnswerMatcher.matches("Quebec", listOf("Le Québec")))
        assertTrue(AnswerMatcher.matches("le piano", listOf("Piano")))
        assertTrue(AnswerMatcher.matches("L'ombre", listOf("L’Ombre")))
        assertTrue(AnswerMatcher.matches("ombre", listOf("L’Ombre")))
    }
    @Test fun stillRejectsDifferentAnswers() {
        assertFalse(AnswerMatcher.matches("Chat", listOf("Chien")))
        assertFalse(AnswerMatcher.matches("", listOf("Chien")))
    }
}
