package com.example.triviaparty

import com.example.triviaparty.model.AnswerGrading
import com.example.triviaparty.model.AnswerMatch
import com.example.triviaparty.model.AnswerMatch.*
import com.example.triviaparty.model.Question
import org.junit.Assert.assertEquals
import org.junit.Test

class AnswerGradingTest {
    private fun grade(typed: String, vararg accepted: String) = AnswerGrading.match(typed, accepted.toList())

    @Test fun caseAccentsHyphensAndArticlesAreClearMatches() {
        assertEquals(CLEAR_MATCH, grade("PARIS", "Paris"))
        assertEquals(CLEAR_MATCH, grade("  brasilia ", "Brasília"))
        assertEquals(CLEAR_MATCH, grade("la tour eiffel", "Tour Eiffel"))
        assertEquals(CLEAR_MATCH, grade("Saint Denis", "Saint-Denis"))
        assertEquals(CLEAR_MATCH, grade("l'Oresund", "Øresund"))
    }

    @Test fun ordinalsAndRomanNumeralsAreInterchangeable() {
        for (typed in listOf("François 1er", "francois 1", "François premier", "francois 1 er", "François Ier", "François I"))
            assertEquals(typed, CLEAR_MATCH, grade(typed, "François 1er"))
        assertEquals(CLEAR_MATCH, grade("Louis 14", "Louis XIV"))
        assertEquals(CLEAR_MATCH, grade("Louis XIV", "Louis 14"))
        assertEquals(CLEAR_MISS, grade("Louis XIII", "Louis XIV"))
        assertEquals(CLEAR_MISS, grade("François 2", "François 1er"))
    }

    @Test fun anyAcceptedAnswerCounts() {
        assertEquals(CLEAR_MATCH, grade("Londres", "London", "Londres"))
    }

    @Test fun smallTyposAreForgiven() {
        assertEquals(CLEAR_MATCH, grade("Pariss", "Paris"))
        assertEquals(CLEAR_MATCH, grade("Pairs", "Paris"))             // two letters swapped
        assertEquals(CLEAR_MATCH, grade("Lisbone", "Lisbonne"))
        assertEquals(CLEAR_MATCH, grade("Constantinopel", "Constantinople"))
        assertEquals(CLEAR_MATCH, grade("Dostoievksi", "Dostoïevski"))
    }

    @Test fun theFamilyNameAloneIsEnoughForAPerson() {
        assertEquals(CLEAR_MATCH, grade("Einstein", "Albert Einstein"))
        assertEquals(CLEAR_MATCH, grade("einstien", "Albert Einstein"))
        assertEquals(CLEAR_MATCH, grade("Sartre", "Jean-Paul Sartre"))
        assertEquals(CLEAR_MATCH, grade("Hugo", "Victor Hugo"))
        assertEquals(NEAR_MISS, grade("Albert", "Albert Einstein"))    // a first name is not enough
        assertEquals(NEAR_MISS, grade("Paris", "Notre-Dame de Paris"))  // a title is not a name: others vote
    }

    @Test fun linkWordsAndTheHeadOfALongAnswerAreForgiven() {
        assertEquals(CLEAR_MATCH, grade("hydre", "Hydre de Lerne"))
        assertEquals(CLEAR_MATCH, grade("Colonne de Trajan", "Colonne Trajane"))
        assertEquals(CLEAR_MATCH, grade("Colonne Trajan", "Colonne de Trajan"))
        assertEquals(CLEAR_MISS, grade("Madrid", "Hydre de Lerne"))
        assertEquals(CLEAR_MISS, grade("de", "Hydre de Lerne"))
    }

    @Test fun shortAnswersAllowNoTypo() {
        assertEquals(CLEAR_MISS, grade("Rome", "Rime"))
        assertEquals(CLEAR_MISS, grade("Nice", "Nuit"))
    }

    @Test fun partOfANameIsANearMiss() {
        assertEquals(NEAR_MISS, grade("Albert", "Albert Einstein"))
        assertEquals(NEAR_MISS, grade("Albert Einstein", "Einstein"))
        assertEquals(NEAR_MISS, grade("Tour", "La Tour Eiffel"))
    }

    @Test fun fillerWordsAloneNeverCount() {
        assertEquals(CLEAR_MISS, grade("de la", "Duc de la Rochefoucauld"))
        assertEquals(CLEAR_MISS, grade("of", "Lord of the Rings"))
    }

    @Test fun partialWordsAreNotMatches() {
        assertEquals(CLEAR_MISS, grade("Ein", "Albert Einstein"))
        assertEquals(CLEAR_MISS, grade("Pari", "Paris Hilton Hotel"))
    }

    @Test fun numbersMustBeExact() {
        assertEquals(CLEAR_MATCH, grade("1914", "1914"))
        assertEquals(CLEAR_MISS, grade("1915", "1914"))
        assertEquals(CLEAR_MISS, grade("1914", "14 juillet 1914"))
        assertEquals(CLEAR_MISS, grade("Apollo 12", "Apollo 11"))
    }

    @Test fun blankAndWrongAnswersAreClearMisses() {
        assertEquals(CLEAR_MISS, grade("", "Paris"))
        assertEquals(CLEAR_MISS, grade("   ", "Paris"))
        assertEquals(CLEAR_MISS, grade("Madrid", "Paris"))
        assertEquals(CLEAR_MISS, grade("Paris"))
    }

    @Test fun onlyTypedQuestionsAreGraded() {
        val text = Question.TextAnswer("t", "Test", "Capitale ?", acceptableAnswers = listOf("Paris"))
        val choice = Question.MultipleChoice("m", "Test", "Capitale ?", options = listOf("Paris", "Rome"), correctOptionIndex = 0)
        assertEquals(CLEAR_MATCH, AnswerGrading.match(text, "paris"))
        assertEquals(CLEAR_MATCH, AnswerGrading.match(text, "Pariss"))
        assertEquals(AnswerMatch.CLEAR_MISS, AnswerGrading.match(choice, "Paris"))
    }
}
