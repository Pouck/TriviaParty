package com.example.triviaparty.kb

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.random.Random

class QuestionGeneratorTest {
    private val assets = File("src/main/assets/kb-seed")
    private val rules by lazy { PhrasingRules.parse(File(assets, "phrasing.json").readText(Charsets.UTF_8)) }
    private val kb by lazy { KnowledgeBase.fromSeed { File(assets, it).readText(Charsets.UTF_8) } }
    private val generator by lazy { QuestionGenerator(kb, Phraser(rules, kb::sharesName) { kb.entitiesById[it] }) }

    private fun small(entities: List<KbEntity>, facts: List<KbFact>): Pair<KnowledgeBase, QuestionGenerator> {
        val base = KnowledgeBase(emptyList(), entities, facts, emptyList(), emptyList())
        return base to QuestionGenerator(base, Phraser(rules) { base.entitiesById[it] })
    }

    @Test
    fun seedGeneratesQuestionsInBothDirectionsWithoutDuplicatesInOptions() {
        val all = generator.generateAll(Random(1))
        assertTrue("generated ${all.size}", all.size > 300)
        assertEquals(all.size, all.map { it.id }.distinct().size)
        assertTrue(all.any { it.direction == PhrasedQuestion.DIRECTION_TARGET })
        assertTrue(all.any { it.direction == PhrasedQuestion.DIRECTION_SUBJECT })
        all.filter { it.isMultipleChoice }.forEach { q ->
            assertEquals(q.id, 4, q.options.size)
            assertEquals(q.id, 4, q.options.map { it.lowercase() }.distinct().size)
            assertEquals(q.id, q.answer, q.options[q.correctIndex!!])
        }
    }

    @Test
    fun noWrongOptionIsLinkedToTheAnswerOrTheAskedEntity() {
        val offenders = mutableListOf<String>()
        generator.generateAll(Random(2)).filter { it.fact != null && it.isMultipleChoice && !it.angle.endsWith("(intrus)") && it.direction != PhrasedQuestion.DIRECTION_DATE }.forEach { q ->
            val askingTarget = q.direction != PhrasedQuestion.DIRECTION_SUBJECT
            val asked = if (askingTarget) q.fact!!.subjectId else q.fact!!.targetId!!
            val answerId = if (askingTarget) q.fact!!.targetId!! else q.fact!!.subjectId
            val linked = kb.linkedEntityIds(asked) + kb.linkedEntityIds(answerId) + asked + answerId
            q.options.forEachIndexed { i, text ->
                if (i != q.correctIndex && kb.entities.any { it.displayName == text && it.id in linked }) offenders += "${q.id}: $text"
            }
        }
        assertTrue(offenders.take(5).toString(), offenders.isEmpty())
    }

    @Test
    fun datesAreAskedAsYearFromTheNineteenthCenturyAndAsCenturyBefore() {
        val dates = generator.generateAll(Random(3)).filter { it.direction == PhrasedQuestion.DIRECTION_DATE }.associateBy { it.id }
        assertTrue(dates.size > 50)
        val modern = dates.getValue("gen:date:event.date:canadian-confederation:year")
        assertEquals("1867", modern.answer)
        assertEquals(4, modern.options.distinct().size)
        assertTrue(modern.options.all { it.toInt() in 1..2026 })
        // Art and buildings are never asked as an exact year: famous works get their decade.
        assertEquals("Années 1930", dates.getValue("gen:date:artwork.creation:guernica:decade").answer)
        assertTrue(dates.keys.none { it.startsWith("gen:date:artwork.creation") && it.endsWith(":year") })
        assertTrue(dates.keys.none { it.startsWith("gen:date:design.competition") })
        // Approximate and ancient dates only ever give the century, in both writings.
        val old = dates.getValue("gen:date:artwork.creation:girl-with-a-pearl-earring:century")
        assertEquals("XVIIe siècle", old.answer)
        assertTrue(old.prompt.startsWith("De quel siècle date"))
        assertTrue(old.acceptableAnswers.containsAll(listOf("XVIIe", "17e siècle")))
        assertTrue(dates.keys.none { it.endsWith(":year") && dates.getValue(it).answer.toInt() < 1800 && dates.getValue(it).answer.toInt() !in setOf(476, 800, 1066, 1453, 1492, 1515, 1789) })
        // A date range is never asked as one exact year; from 1800 on it is a decade, if it fits in one.
        assertTrue("gen:date:artwork.creation:the-kiss-klimt:year" !in dates)
        val decades = dates.values.filter { it.id.endsWith(":decade") }
        assertTrue(decades.isNotEmpty())
        assertTrue(decades.all { it.answer.startsWith("Années 1") && it.options.distinct().size == 4 && it.prompt.contains("décennie") })
    }

    @Test
    fun disambiguationSuffixesNeverAppearInAnswersOrOptions() {
        val all = generator.generateAll(Random(4))
        // "Original (Français)" (works) and "Français (Original)" (characters) are two names, not a disambiguation suffix.
        val translated = kb.entities.filter { !it.originalTitle.isNullOrBlank() }.flatMap { listOf("${it.originalTitle} (${it.displayName})", "${it.displayName} (${it.originalTitle})") }.toSet()
        val leaks = all.flatMap { q -> (q.options + q.answer).filter { Regex("""\([^)]*\)$""").containsMatchIn(it) && !it.contains("attribué") && it !in translated }.map { "${q.id}: $it" } }
        assertTrue(leaks.take(5).toString(), leaks.isEmpty())
        val venus = all.filter { it.fact != null }.first { it.fact!!.subjectId == "the-birth-of-venus-by-sandro-botticelli" || it.fact!!.targetId == "the-birth-of-venus-by-sandro-botticelli" }
        assertTrue(venus.acceptableAnswers.any { it == "La Naissance de Vénus" } || venus.answer != "La Naissance de Vénus (Botticelli)")
    }

    @Test
    fun ambiguousTitleIsAskedOnlyWithTheImageShown() {
        val all = generator.generateAll(Random(6))
        val venusAsks = all.filter { it.fact != null }.filter { it.fact!!.subjectId == "the-birth-of-venus-by-sandro-botticelli" && it.fact!!.predicate == "created_by" }
        // No question puts the ambiguous title in the prompt...
        assertTrue(venusAsks.none { it.direction == PhrasedQuestion.DIRECTION_TARGET })
        // ...but the image variant exists, names no title, and carries the image to show.
        val image = venusAsks.single { it.direction == PhrasedQuestion.DIRECTION_TARGET_IMAGE }
        assertEquals("Qui a peint ce tableau ?", image.prompt)
        assertNotNull(image.imagePath)
        assertFalse(image.prompt.contains("Vénus"))
        assertEquals("Sandro Botticelli", image.answer)
        // Questions that show their title never carry an image requirement.
        assertTrue(all.filter { it.direction == PhrasedQuestion.DIRECTION_TARGET || it.direction == PhrasedQuestion.DIRECTION_SUBJECT }.all { it.imagePath == null })
    }

    @Test
    fun imageQuestionsNeverNameTheWorkAndTitleQuestionsAreFlagged() {
        val all = generator.generateAll(Random(8))
        val images = all.filter { it.direction == PhrasedQuestion.DIRECTION_TARGET_IMAGE }
        assertTrue(images.isNotEmpty())
        images.forEach { assertFalse(it.id, it.showsSubjectTitle) }
        // Asking with the title shown is flagged so the game never pairs it with that work's image.
        val titled = all.filter { it.direction == PhrasedQuestion.DIRECTION_TARGET && it.fact!!.predicate == "created_by" }
        assertTrue(titled.isNotEmpty())
        titled.forEach { assertTrue(it.id, it.showsSubjectTitle) }
    }

    @Test
    fun oneSubjectIsAvailableFromSeveralAngles() {
        // The pool must keep every angle (title asked, image asked, "what is this?"); choosing among
        // them is the sampler's job. Check a well-known painting that is not ambiguous.
        val all = generator.generateAll(Random(10))
        val bySubject = all.flatMap { q -> q.subjectIds.map { it to q } }.groupBy({ it.first }, { it.second })
        val rich = bySubject.filter { (_, qs) ->
            val d = qs.map { it.direction }.toSet()
            PhrasedQuestion.DIRECTION_TARGET in d && PhrasedQuestion.DIRECTION_TARGET_IMAGE in d && PhrasedQuestion.DIRECTION_IDENTIFY in d
        }
        assertTrue("subjects with title + image + identify angles: ${rich.size}", rich.size >= 5)
        rich.values.forEach { qs -> assertEquals(qs.map { it.id }.size, qs.map { it.id }.distinct().size) }
    }

    @Test
    fun identificationQuestionsShowTheImageAndNeverNameTheWorkInThePrompt() {
        val identify = generator.generateAll(Random(11)).filter { it.direction == PhrasedQuestion.DIRECTION_IDENTIFY }
        assertTrue("identify questions: ${identify.size}", identify.size > 100)
        identify.forEach { q ->
            assertNotNull(q.id, q.imagePath)
            val entity = kb.entitiesById.getValue(q.subjectIds.single())
            assertFalse(q.id, q.prompt.lowercase().contains(entity.displayName.lowercase()))
            if (q.isMultipleChoice) assertEquals(q.answer, q.options[q.correctIndex!!])
        }
    }

    @Test
    fun creatorOptionsForACharacterAreOtherCharacterCreatorsNotPainters() {
        val phraser = Phraser(rules) { kb.entitiesById[it] }
        val characterCreators = kb.facts.filter { f ->
            f.predicate == "created_by" && f.targetId != null &&
                kb.entitiesById[f.subjectId]?.let { phraser.effectiveType(it) } == "fictional-character"
        }.mapNotNull { kb.entitiesById[it.targetId!!]?.displayName }.toSet()
        val questions = generator.generateAll(Random(12)).filter { q ->
            q.isMultipleChoice && q.fact != null && q.fact.predicate == "created_by" && q.answersNeeded == 1 &&
                q.direction != PhrasedQuestion.DIRECTION_SUBJECT &&
                kb.entitiesById[q.fact!!.subjectId]?.let { phraser.effectiveType(it) } == "fictional-character"
        }
        assertTrue(questions.size > 20)
        val clean = questions.count { q -> q.options.all { it in characterCreators } }
        assertTrue("$clean of ${questions.size} have only character creators", clean >= questions.size * 0.9)
    }

    @Test
    fun foreignWorkIsFramedWithOriginalAndFrenchAndAcceptsEither() {
        val entities = listOf(
            KbEntity("w", "film", "Orig Film", labelFr = "Film Français", originalTitle = "Orig Film", originalLanguage = "en"),
            KbEntity("p", "person", "Dir Ector"),
            KbEntity("w2", "film", "Other Film"), KbEntity("w3", "film", "Third Film"),
            KbEntity("w4", "film", "Fourth Film"), KbEntity("w5", "film", "Fifth Film"),
            KbEntity("p2", "person", "Per Two"), KbEntity("p3", "person", "Per Three"), KbEntity("p4", "person", "Per Four")
        )
        val (base, gen) = small(entities, listOf(KbFact("w", "created_by", "p", role = "director")))
        val qs = gen.generate(base.facts.first(), Random(1))
        val asked = qs.single { it.direction == PhrasedQuestion.DIRECTION_TARGET }
        assertTrue(asked.prompt, asked.prompt.contains("« Orig Film » (Film Français)"))
        val reverse = qs.single { it.direction == PhrasedQuestion.DIRECTION_SUBJECT }
        assertEquals("Orig Film (Film Français)", reverse.answer)
        assertTrue(reverse.acceptableAnswers.containsAll(listOf("Orig Film", "Film Français", "Orig Film (Film Français)")))
    }

    @Test
    fun namesOverlayFillsFrenchAndOriginalTitlesWithoutTouchingTheSeed() {
        val real = KnowledgeBase.fromSeed { if (it == "names.json") "[]" else File(assets, it).readText(Charsets.UTF_8) }.entitiesById.getValue("sunflowers")
        val overlaid = KnowledgeBase.fromSeed { name ->
            if (name == "names.json") """[{"id":"sunflowers","labelFr":"Les Tournesols","originalTitle":"Zonnebloemen","originalLanguage":"nl"}]"""
            else File(assets, name).readText(Charsets.UTF_8)
        }.entitiesById.getValue("sunflowers")
        assertNull(real.labelFr)
        assertEquals("Les Tournesols", overlaid.labelFr)
        assertEquals("Zonnebloemen", overlaid.originalTitle)
    }

    @Test
    fun definedThingsAreAskedFromTheirClueAmongThingsOfTheSameKind() {
        val defined = generator.generateAll(Random(16)).filter { it.direction == PhrasedQuestion.DIRECTION_DEFINITION }
        assertTrue(defined.size > 150)
        assertTrue(defined.filterNot { it.options.size == 4 }.map { it.id }.toString(), defined.all { it.options.size == 4 })
        val cicada = defined.first { it.subjectIds == listOf("cicada") }
        assertEquals(4, cicada.options.distinct().size)
        assertEquals(cicada.answer, cicada.options[cicada.correctIndex!!])
    }

    @Test
    fun whoAmIDrawsSeveralCluesFromEveryTopicWithoutNamingTheAnswer() {
        val riddles = generator.generateAll(Random(18)).filter { it.direction == PhrasedQuestion.DIRECTION_RIDDLE }
        assertTrue(riddles.size > 350)
        assertTrue(riddles.all { it.clues.size == 4 && it.clues.distinct().size == it.clues.size })
        val named = riddles.filter { q -> q.clues.any { " ${AnswerMatcher.key(q.answer)} " in " ${AnswerMatcher.key(it.replace(Regex("""[^\p{L}\p{N}'’]+"""), " "))} " } }
        assertTrue(named.map { it.id }.toString(), named.isEmpty())
        // An artwork is a clue through its author, without its title.
        val horse = (1..20).flatMap { generator.riddles(kb.entitiesById.getValue("horse"), Random(it)) }.flatMap { it.clues }.toSet()
        assertTrue(horse.toString(), "Un célèbre tableau de Jacques-Louis David me représente." in horse)
        assertTrue(horse.toString(), horse.none { "Guernica" in it })
        // Topics without any hand-written clue get theirs from their relations.
        val written = kb.riddles.map { it.id }.toSet()
        assertTrue(riddles.any { it.id.endsWith(":drawn") && it.subjectIds.single() !in written })
        // Four clues of one kind are no riddle, and an obscure thing is not drawn from relations alone.
        assertTrue(generator.riddles(kb.entitiesById.getValue("auguste-rodin"), Random(1)).none { it.id.endsWith(":drawn") })
        assertTrue(riddles.none { it.id.startsWith("gen:riddle:harold-griffith:drawn") || it.id.startsWith("gen:riddle:third-estate:drawn") })
        assertTrue(riddles.any { it.id.startsWith("gen:riddle:john-a-macdonald:original") })
        // A relation does not repeat what a hand-written clue says.
        val malaysia = (1..20).flatMap { generator.riddles(kb.entitiesById.getValue("malaysia"), Random(it)) }.map { it.clues }
        assertTrue(malaysia.toString(), malaysia.none { clues -> clues.count { "Kuala Lumpur" in it } > 1 })
    }

    @Test
    fun wrongOptionsComeFromTheAnswersCircleAndCityNamesKeepTheirArticle() {
        val mozart = kb.entitiesById.getValue("mozart")
        assertTrue(generator.distractors(mozart, mozart, Random(19)).all { kb.circleOf(it.id) == "compositeur" })
        val all = generator.generateAll(Random(19))
        assertTrue(all.any { "Quelle œuvre représente Le Havre ?" == it.prompt })
        assertTrue(all.none { q -> (q.clues + q.prompt).any { "le Havre" in it || "à la Haye" in it } })
    }

    @Test
    fun titleOddOneOutIsRetired() {
        // Reviewed as trivial (the options give the answer away): title_groups.json is empty.
        val all = generator.generateAll(Random(17))
        assertEquals(0, all.count { it.direction == PhrasedQuestion.DIRECTION_TITLES })
    }

    @Test
    fun droppedEntitiesLeaveTheLabAndTheSeedStaysConsistent() {
        assertNull(kb.entitiesById["un-clocher"])
        assertNull(kb.entitiesById["spectacles-et-combats"])
        assertTrue(kb.validate().toString(), kb.validate().isEmpty())
        assertTrue(generator.generateAll(Random(13)).none { "un-clocher" in it.subjectIds })
    }

    @Test
    fun imagesBelongToTheThingPhotographedNotToTheAnswerOfAnotherQuestion() {
        fun imagesOf(id: String) = kb.media.filter { it.subjectId == id }
        assertTrue(imagesOf("machu-picchu").isNotEmpty())
        assertTrue(imagesOf("peru").isEmpty())
        assertTrue(imagesOf("moai").isNotEmpty())
        assertTrue(imagesOf("colosseum").isNotEmpty()) // rescued from a dropped placeholder
        // The Mona Lisa image is the painting's, not Leonardo's.
        assertTrue(imagesOf("mona-lisa").isNotEmpty())
        assertTrue(imagesOf("leonardo-da-vinci").isEmpty())
        // Every image still points at a real entity.
        assertTrue(kb.validate().toString(), kb.validate().isEmpty())
    }

    @Test
    fun namePatternsExpandOptionalPartsAndAlternatives() {
        assertEquals(listOf("Autruche"), NamePattern.expand("Autruche"))
        assertEquals(setOf("Tortue", "Tortue verte", "Tortue de mer", "Tortue marine", "Tortue verte de mer", "Tortue verte marine"),
            NamePattern.expand("Tortue [verte] [de mer/marine]").toSet())
        assertTrue(NamePattern.expand("Tortue [de mer/marine] [verte]").contains("Tortue marine verte"))
    }

    @Test
    fun answerShowsTheCoreNameAndRevealsTheFullOne() {
        val q = generator.generateAll(Random(14)).first { it.direction == PhrasedQuestion.DIRECTION_IDENTIFY && it.subjectIds == listOf("ostrich") }
        assertEquals("Autruche", q.answer)
        assertEquals("Autruche d'Afrique", q.reveal)
        assertTrue(q.acceptableAnswers.containsAll(listOf("Autruche", "Autruche d'Afrique")))
        assertTrue(q.options.none { it.contains("d'Afrique") })
        // Aliases from names.json are accepted; the sea turtle takes any combination of its terms.
        val turtle = generator.generateAll(Random(15)).first { it.direction == PhrasedQuestion.DIRECTION_IDENTIFY && it.subjectIds == listOf("green-sea-turtle") }
        assertTrue(turtle.acceptableAnswers.containsAll(listOf("Tortue marine", "Tortue de mer verte", "Tortue")))
        assertTrue(kb.entitiesById.getValue("capybara").aliases.contains("Cabiaï"))
    }

    @Test
    fun imageQuestionIsDroppedWhenItsAnswerWouldSpoilTheTitle() {
        val base = KnowledgeBase(
            emptyList(),
            listOf(
                KbEntity("work", "painting", "Rembrandt", ambiguousTitle = true),
                KbEntity("painter", "person", "Rembrandt")
            ),
            listOf(KbFact("work", "created_by", "painter", role = "painter")),
            emptyList(),
            listOf(KbMedia("media/x.jpg", "work"))
        )
        val gen = QuestionGenerator(base, Phraser(rules) { base.entitiesById[it] })
        assertTrue(gen.generate(base.facts.first(), Random(1)).none { it.imagePath != null })
    }

    @Test
    fun fallsBackToWrittenAnswerWhenTooFewCandidates() {
        val (base, gen) = small(
            listOf(KbEntity("a", "person", "Alice"), KbEntity("b", "person", "Bob"), KbEntity("w", "painting", "Work")),
            listOf(KbFact("w", "created_by", "a", role = "painter"))
        )
        val questions = gen.generate(base.facts.first(), Random(3))
        assertTrue(questions.isNotEmpty())
        questions.forEach { assertFalse(it.isMultipleChoice); assertNull(it.correctIndex) }
    }

    @Test
    fun picturePuzzlesAreReplayedAndNeverUsedAsPictures() {
        val all = generator.generateAll(Random(2))
        val puzzles = all.filter { it.direction == PhrasedQuestion.DIRECTION_PUZZLE }
        assertEquals(kb.puzzles.size, puzzles.size)
        val images = puzzles.map { it.imagePath!! }.toSet()
        assertTrue(all.none { it.direction != PhrasedQuestion.DIRECTION_PUZZLE && it.imagePath in images })
        assertTrue(kb.media.none { it.path in images })
        val capital = puzzles.single { it.id == "gen:puzzle:geographie-beyrouth" }
        assertEquals("Quelle capitale se cache dans cette charade visuelle ?", capital.prompt)
        assertTrue("Beyrouth" in capital.acceptableAnswers)
    }

    @Test
    fun aPictureRoundDrawsItsCategoryAndItsEffectAtBuildTime() {
        val all = generator.generateAll(Random(2))
        val pictures = all.filter { it.direction == PhrasedQuestion.DIRECTION_IDENTIFY }
        assertTrue("pictures ${pictures.size}", pictures.size > 500)
        // Nothing is stored with a picture: the category and the effect only exist in a round.
        assertTrue(pictures.all { it.pictureHint == null })
        assertTrue(kb.media.none { it.path.endsWith("kilauea.jpg") || it.path.endsWith("johan-pirlouit.jpg") })
        // Plain things are only worth asking uncovered; paintings are not.
        assertTrue(pictures.single { it.subjectIds == listOf("hedgehog") }.revealOnly)
        assertTrue(pictures.any { it.imagePath != null && !it.revealOnly && it.prompt.contains("tableau") })
        val rounds = (1..40).map { generator.pictureRound(5, Random(it)) }
        assertTrue(rounds.all { it != null && it.questions.size == 5 && it.effect in RevealEffect.ALL })
        // One category and one effect for the whole round; both vary between rounds.
        assertTrue(rounds.all { r -> r!!.questions.all { it.pictureHint == r.hint } })
        assertTrue(rounds.all { r -> r!!.questions.map { it.subjectIds.single() }.distinct().size == 5 })
        assertTrue(rounds.map { it!!.effect }.toSet().size > 1)
        assertTrue(rounds.map { it!!.hint }.toSet().size > 5)
        // The visible category never names the answer, and the wrong options come from under it.
        assertTrue(rounds.all { r -> r!!.questions.none { q -> r.hint.contains(q.answer, ignoreCase = true) } })
        assertEquals(null, generator.pictureRound(5, Random(1), hint = "Pas une catégorie"))
        assertTrue(generator.pictureHints().getValue("Animaux") >= 40)
    }

    @Test
    fun aMonumentPictureAlsoAsksWhereItIs() {
        val path = kb.media.first { it.subjectId == "eiffel-tower" }.path
        val asked = generator.generateAll(Random(2)).filter { it.imagePath == path }.map { it.prompt }
        assertTrue(asked.toString(), asked.any { it.startsWith("Dans quelle ville") || it.startsWith("Dans quel pays") })
    }

    @Test
    fun countriesWithSeveralLeadersAreAskedByPeriod() {
        val all = generator.generateAll(Random(5))
        val countries = kb.terms.map { it.country }.toSet()
        assertTrue(all.none { q ->
            q.fact?.predicate == "leader_of" && q.direction == PhrasedQuestion.DIRECTION_SUBJECT && q.fact?.targetId in countries
        })
        val periods = all.filter { it.direction == PhrasedQuestion.DIRECTION_TERM }
        assertEquals(kb.terms.size, periods.size)
        kb.terms.forEach { term ->
            assertTrue(term.leader, term.spans.any { it[0] <= term.asked[0] && term.asked[1] <= it[1] })
            val q = generator.term(term, Random(9))!!
            // No wrong option led that country during the years asked about.
            val present = kb.terms.filter { it.country == term.country && it.leader != term.leader && it.overlaps(term.asked) }
                .map { generator.plainName(kb.entitiesById.getValue(it.leader)) }
            assertTrue("${q.prompt} ${q.options}", q.options.none { it in present })
            assertEquals(4, q.options.distinct().size)
        }
        val kennedy = periods.single { it.prompt == "Qui était président des États-Unis au début des années 1960 ?" }
        val presidents = kb.terms.filter { it.country == "united-states" }.map { generator.plainName(kb.entitiesById.getValue(it.leader)) }
        assertTrue(kennedy.options.toString(), presidents.containsAll(kennedy.options))
    }

    @Test
    fun distractorsPreferTheSameFranchise() {
        fun character(id: String) = KbEntity(id, "fictional-character", id)
        val ids = listOf("hero", "same1", "same2", "same3", "far1", "far2", "far3")
        val franchiseOf = mapOf("hero" to "fr1", "same1" to "fr1", "same2" to "fr1", "same3" to "fr1",
            "far1" to "fr2", "far2" to "fr2", "far3" to "fr2")
        val (base, gen) = small(
            ids.map(::character) + listOf(KbEntity("fr1", "franchise", "F1"), KbEntity("fr2", "franchise", "F2")),
            franchiseOf.map { (c, f) -> KbFact(c, "part_of_franchise", f) }
        )
        repeat(10) { seed ->
            // Asked about an unrelated anchor so only franchise closeness decides.
            val picked = gen.distractors(base.entitiesById.getValue("hero"), KbEntity("x", "person", "X"), Random(seed))
            assertEquals(3, picked.size)
            assertTrue(picked.map { it.id }.toString(), picked.all { it.id.startsWith("same") })
        }
    }

    @Test
    fun appearsInRiddleClueNamesTheWorkAndNeverTheAnswer() {
        val phraser = Phraser(rules, kb::sharesName) { kb.entitiesById[it] }
        val clues = kb.facts.filter { it.predicate == "appears_in" && it.targetId != null }
            .mapNotNull { f -> phraser.riddleClue(f, answerIsTarget = false)?.let { f to it } }
        assertTrue("appears_in clues: ${clues.size}", clues.size > 5)
        // Printed so a person can read how the clue sounds (gradle test report, standard output).
        clues.take(10).forEach { (f, clue) -> println("appears_in clue: ${f.subjectId} -> $clue") }
        // A title containing the answer's name ("Alice au pays des merveilles") is filtered later, in the riddle builder;
        // here the clue is checked for the old mistake: it must name the work (the target), not the answer, and contract "du/des".
        val bad = clues.filter { (f, clue) ->
            val work = kb.entitiesById.getValue(f.targetId!!)
            val title = work.displayName.replace(Regex("""\s*\(.*\)$"""), "").lowercase()
            !clue.lowercase().contains(title.take(8)) || Regex("""\bde (le|les) """).containsMatchIn(clue)
        }.map { (f, clue) -> "${f.subjectId}: $clue" }
        assertTrue(bad.take(5).toString(), bad.isEmpty())
    }
}
