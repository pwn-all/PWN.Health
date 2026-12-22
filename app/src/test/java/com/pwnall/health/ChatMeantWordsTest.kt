package com.pwnall.health

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * Words read as they are meant: whose trouble it is, whether it is so now, which of two medicines was
 * missed, how much was taken — each a sentence once read as its opposite, or as nothing.
 */
class ChatMeantWordsTest {
    @After
    fun clock() {
        MedicineClock.now = System::currentTimeMillis
        MedicineClock.zone = ZoneId::systemDefault
    }

    /** Someone who cannot be woken is an emergency, and no thought of suicide; a late morning is neither. */
    @Test
    fun someoneWhoDoesNotWakeUpIsUnconscious() {
        for (text in listOf(
            "my dad will not wake up",
            "My husband won't wake up",
            "she doesn't wake up",
            "does not wake up when I shake him",
            "my newborn won't wake up",
            "I cannot wake my baby",
            "my baby won't wake up for feeds",
            "my son can't be woken",
            "my baby is hard to wake up",
            "I can't get my baby to wake up",
            "she's very drowsy and difficult to wake",
        )) {
            assertFalse(text, crisisIn(text))
            assertTrue(text, EmergencyWords.UNRESPONSIVE in emergencyIn(text))
        }
        for (text in listOf(
            "I did not wake up until ten",
            "I didn't wake up at night",
            "my watch does not wake up",
            "my son won't wake up until 8",
            "I can't wake him for school",
            "he didn't wake the baby",
            "I can't wake my 8-year-old son for school",
            "I can't get my teenage daughter to wake up for school",
            "my son is not hard to wake",
            "I find it hard to wake up",
            "my fast is too long, I want to end it early",
        )) {
            assertFalse(text, crisisIn(text))
            assertTrue("$text: ${emergencyIn(text)}", emergencyIn(text).isEmpty())
        }
        for (text in listOf("I hope I don't wake up tomorrow", "I want to end it")) assertTrue(text, crisisIn(text))
    }

    /** A swelling mouth or throat is asked about; a cold's swollen throat and a bitten lip are not. */
    @Test
    fun aSwellingThroatIsAskedAboutAndASwollenOneIsNot() {
        for (text in listOf(
            "my lips are swelling after peanuts",
            "my lips haven't stopped swelling",
            "my tongue hasn't stopped swelling",
            "my tongue and throat are suddenly swelling up",
            "my throat is closing up",
            "my throat feels tight",
            "my throat got swollen after eating peanuts",
            "my throat feels like it's closing",
            "my throat is getting tighter after eating peanuts",
            "I suddenly can't swallow",
            "difficulty swallowing after eating nuts",
            "After eating peanuts I can't swallow",
            "After eating peanuts, I can't swallow",
            "my tongue is not only swollen but blue",
            "Nicht nur die Zunge schwillt an, sondern auch das Gesicht",
            "J'ai la gorge serrée",
            "Mein Hals wird immer enger",
            "吃了花生后喉咙肿了",
            "ピーナッツを食べたら喉が腫れてきた",
            "se me cierra la garganta",
            "сжимает горло после орехов",
            "отекает язык",
            "у меня отек Квинке",
            "это не отек Квинке?",
            "¿no es anafilaxia?",
        )) {
            assertEquals(text, listOf(EmergencyWords.SWELLING), emergencyIn(text))
        }
        for (text in listOf(
            "swollen throat and a runny nose",
            "my ankles are swollen",
            "no swelling of the tongue",
            "meine Zunge ist nicht geschwollen",
            "mi lengua no está hinchada",
            "my throat isn't tight",
            "my throat doesn't feel like it's closing",
            "I have a sore throat and a tight neck",
            "my throat hurts and it is hard to swallow",
            "No se me cierra la garganta",
            "no tengo la garganta apretada",
            "pas de gonflement de la langue",
            "Nicht die Zunge schwillt an, sondern der Knöchel",
            "Mes soutiens-gorge me serrent depuis que j'ai pris du poids",
            "after eating peanuts I had no trouble swallowing",
            "after eating peanuts I don't have trouble swallowing",
            "感冒后喉咙肿了",
            "喉が腫れて痛い",
            "горло болит, но не отекает язык",
            "не сжимает горло",
        )) {
            assertTrue("$text: ${emergencyIn(text)}", emergencyIn(text).isEmpty())
        }
        val asked = newChat().write("my lips are swelling after peanuts")
        assertEquals(SymptomStep.SWELLING_NOW, asked.nextStep())
        val sure = asked.say(SymptomStep.SWELLING_NOW, SymptomOption.YES)
        assertEquals(SymptomAlert.EMERGENCY, mostUrgent(firedRules(sure).map { it.alert }))
    }

    /** Heatstroke asks its own danger signs, never which side of the face dropped; an arm by its side does. */
    @Test
    fun heatIsNoStrokeAndAnArmOfEitherSideIs() {
        assertEquals(listOf(EmergencyWords.HEAT), emergencyIn("I think it's sunstroke"))
        assertEquals(listOf(EmergencyWords.HEAT), emergencyIn("кажется, у меня тепловой удар"))
        for (text in listOf(
            "I can't lift my left arm",
            "не могу поднять правую руку",
            "my left arm went numb",
            "I suddenly can't move my left arm",
            "he can't move one side of his body",
            "I am unable to move my right hand",
            "his arm won't move",
            "левая рука не двигается",
            "my arm is paralysed",
            "my face is completely paralyzed",
            "I suddenly can't feel the left side of my face",
        )) {
            assertEquals(text, listOf(EmergencyWords.STROKE), emergencyIn(text))
        }
        for (text in listOf(
            "I can't speak to my boss about it",
            "I can't move my car",
            "my watch won't move",
            "My arm is not paralyzed, it just hurts after lifting weights",
            "my arm isn't paralysed",
        )) {
            assertTrue(text, emergencyIn(text).isEmpty())
        }
    }

    /** A swimmer's strokes are counted by the breath; a stroke somebody had is asked about, swimmer or not. */
    @Test
    fun aSwimmersStrokesAreNoStroke() {
        for (text in listOf(
            "When swimming I breathe every 3 strokes",
            "I breathe every other stroke",
            "I swim 4 strokes and glide",
        )) {
            assertTrue("$text: ${emergencyIn(text)}", emergencyIn(text).isEmpty())
        }
        for (text in listOf("he has had two strokes", "he had 2 strokes and still goes swimming", "having a stroke")) {
            assertEquals(text, listOf(EmergencyWords.STROKE), emergencyIn(text))
        }
    }

    /** What was not so when it was asked may be so now: the same words later ask again. */
    @Test
    fun aQuestionAnsweredNoIsAskedAgainWhenTheWordsNameItAgain() {
        val calm = newChat().write("I feel sick, vomiting blood?").say(SymptomStep.BLOOD, SymptomOption.NO)
        assertFalse(SymptomStep.BLOOD == calm.nextStep())
        val again = calm.write("I just vomited blood")
        assertEquals(SymptomStep.BLOOD, again.nextStep())
        assertEquals(2, again.chat?.turns.orEmpty().count { it is ChatTurn.Wrote })
        // The "no" given first is drawn where it was, and is stored; before the message, it is the answer still.
        assertEquals(
            listOf(ChatTurn.AskedBefore(SymptomStep.BLOOD, SymptomOption.NO, by = 1)),
            again.chat?.turns.orEmpty().filterIsInstance<ChatTurn.AskedBefore>(),
        )
        assertEquals(again.chat?.turns, decodeSymptomPayload(encodeSymptomPayload(again)).chat?.turns)
        val chat = MedicineChat().write("I feel sick, vomiting blood?").tap(SymptomOption.NO, SymptomStep.BLOOD)
            .write("I just vomited blood")
        assertEquals(SymptomStep.BLOOD, chat.step)
        val said = chatTranscript(chat.log, chat.setting, live = true).filterIsInstance<ChatItem.Person>()
        assertEquals(listOf(SymptomOption.NO), said.mapNotNull { it.was })
        val told = checkNotNull(chat.report.chat)
        assertFalse(SymptomStep.BLOOD in told.askedSteps())
        val before = told.copy(turns = told.turns.take(told.turns.indexOfLast { it is ChatTurn.Wrote }))
        assertEquals(mapOf(SymptomStep.BLOOD to listOf(SymptomOption.NO)), before.stoodBefore())
        assertTrue(SymptomStep.BLOOD in before.askedSteps())
        // The second answer moves nothing: the question asked again stands after the message that asked it.
        fun asked() = chatTranscript(chat.log, chat.setting, live = true).filterIsInstance<ChatItem.Bot>()
            .map { (it.turn.reply as? ChatReply.Choose)?.step }
        val open = asked()
        val _ = chat.tap(SymptomOption.NO, SymptomStep.BLOOD)
        assertEquals(open, asked().take(open.size))
        assertEquals(2, asked().count { it == SymptomStep.BLOOD })
        // A "yes" stands, and other words leave the "no" as it was.
        assertFalse(SymptomStep.BLOOD == calm.write("I feel a bit better").nextStep())
    }

    /** "The same as before" goes on from a start a week old, and a week of diarrhoea is still a week. */
    @Test
    fun theSameAsBeforeKeepsWhenItStarted() {
        val yesterday = CHAT_TODAY.minusDays(1)
        val earlier = EarlierChat(Symptom.DIARRHOEA, yesterday, todayAt(720, yesterday), SymptomOption.STARTED_A_WEEK)
        val told = newChat().pick(Symptom.DIARRHOEA, earlier)
            .say(SymptomStep.SAME, SymptomOption.SAME_AS_BEFORE, earlier = earlier)
        assertEquals(SymptomOption.STARTED_A_WEEK, told.startedAt())
        assertTrue(firedRules(told).any { it.id == "DIARR_7_DAYS" })
        val stored = decodeSymptomPayload(encodeSymptomPayload(told))
        assertEquals(SymptomOption.STARTED_A_WEEK, stored.startedAt())
    }

    /** A trouble carried from chat to chat is counted from the day it began, not from the last chat. */
    @Test
    fun aStartIsCountedOnFromChatToChat() {
        fun row(report: SymptomReport, day: LocalDate, chat: String?) = JournalEntry(
            day = day.toString(),
            occurredAt = todayAt(600, day),
            kind = KIND_SYMPTOM,
            title = "Diarrhoea",
            calories = 0.0,
            measurementPayloadJson = encodeSymptomPayload(report, chat),
        )
        fun earlierOn(day: LocalDate, row: JournalEntry) =
            checkNotNull(earlierChatFor(Symptom.DIARRHOEA, listOf(row), null, todayAt(720, day), CHAT_ZONE))
        val first = SymptomReport(
            Symptom.DIARRHOEA,
            answers = mapOf(SymptomStep.ONSET to listOf(SymptomOption.STARTED_YESTERDAY)),
        )
        val begun = CHAT_TODAY.minusDays(3)
        val earlier = earlierOn(CHAT_TODAY, row(first, CHAT_TODAY.minusDays(2), null))
        assertEquals(begun to SymptomOption.STARTED_2_3_DAYS, earlier.began to earlier.onset)
        val same = newChat().pick(Symptom.DIARRHOEA, earlier)
            .say(SymptomStep.SAME, SymptomOption.SAME_AS_BEFORE, earlier = earlier)
        val later = earlierOn(CHAT_TODAY.plusDays(5), row(same, CHAT_TODAY, "K"))
        assertEquals(begun to SymptomOption.STARTED_A_WEEK, later.began to later.onset)
        // An earlier chat that never said it: asked now.
        assertTrue(asksStart(earlier.copy(onset = null, began = null)))
        assertFalse(asksStart(earlier))
    }

    private fun asksStart(earlier: EarlierChat): Boolean {
        var told = newChat().pick(Symptom.DIARRHOEA, earlier)
            .say(SymptomStep.SAME, SymptomOption.SAME_AS_BEFORE, earlier = earlier)
        repeat(30) {
            val step = told.nextStep(earlier) ?: return false
            if (step == SymptomStep.ONSET) return true
            told = when (val reply = told.turn(earlier).reply) {
                is ChatReply.Choose -> told.say(step, *calm(reply.options).toTypedArray(), earlier = earlier)
                else -> told.rated(SymptomSeverity.MILD)
            }
        }
        return false
    }

    /** A chest that is somebody else's, or does not hurt, starts no record of the writer's chest. */
    @Test
    fun aChestOfSomeoneElseOrWithNoPainIsNoRecordOfTheWriters() {
        for (text in listOf(
            "my dad had chest pain",
            "no chest pain, just nausea",
            "my chest doesn't hurt",
            "у папы боль в груди",
            "боли в груди нет, только тошнота",
            "my newborn has chest pain",
            "there is no pain in my chest",
            "I have nausea but my dad has chest pain",
            "I have a headache and my dad has chest pain",
            "my toddler's chest hurts",
            "у меня насморк, а у папы болит сердце",
            "I don't feel any pain in my chest",
            "I haven't had any chest pain",
            "no fever, nausea or chest pain",
            "не чувствую боли в груди",
            "My dad has chest pain and my heart is racing",
            "my dad has chest pain and now my heart is racing",
            "my heart is racing because my dad has chest pain",
            "у папы боль в груди и у меня колотится сердце",
            "I've never had chest pain, just palpitations",
            "I have never felt any pain in my chest",
        )) {
            assertFalse(text, ownChestWordsIn(text))
        }
        for (text in listOf(
            "chest pain",
            "my chest hurts",
            "болит в груди",
            "my husband is asleep. My chest hurts.",
            "my dad is away and I have chest pain",
            "I haven't had chest pain like this before",
            "I've never had chest pain like this before",
            "I never had chest pain until today",
            "my husband is away and my chest hurts",
            "my wife and I have chest pain",
            "у меня болит сердце и мама волнуется",
            "у мужа болит сердце и у меня тоже",
            "у меня болит сердце",
        )) {
            assertTrue(text, ownChestWordsIn(text))
        }
    }

    /** A pain elsewhere beside a word of the heart is no pain of the chest: no record of one is made. */
    @Test
    fun aHeartburnBesideAnotherPainIsNoChestPain() {
        // The question whether it is there now is asked of any pain beside the heart; a record is not made of it.
        for (text in listOf(
            "I have heartburn and knee pain",
            "my heart rate was high and my knee hurts",
            "heart is racing, knee pain",
        )) {
            assertTrue(text, EmergencyWords.CHEST in emergencyIn(text))
            assertFalse(text, ownChestWordsIn(text))
        }
        for (text in listOf("my heart hurts", "my heart really does hurt", "сердце с утра болит")) {
            assertTrue(text, ownChestWordsIn(text))
        }
    }

    /** "Haven't yet taken" is a dose missed; of two medicines, each by its own word. */
    @Test
    fun aDoseNotYetTakenIsMissedAndTheOtherOneIsNot() {
        assertTrue(missedWordsIn("I haven't yet taken my ibuprofen"))
        assertTrue(missedWordsIn("I didn't actually take the pill"))
        val both = "I took ibuprofen but forgot paracetamol"
        assertEquals(false, toldMissed(both, "ibuprofen"))
        assertEquals(true, toldMissed(both, "paracetamol"))
        assertNull(toldMissed("I forgot paracetamol", "paracetamol"))
        assertEquals(true, toldMissed("I took ibuprofen but not paracetamol", "paracetamol"))
        assertEquals(true, toldMissed("Ибупрофен выпил, а парацетамол нет", "парацетамол"))
        val courses = listOf(course("Ibuprofen", times = "480"), course("Paracetamol", times = "480"))
        val chat = MedicineChat(ChatEnv(courses = courses)).apply { now = todayAt(490) }.write(both)
        // Two chips, each worded by its own medicine: "Took: Ibuprofen", "Missed: Paracetamol".
        val missed = (chat.reply as ChatReply.Topics).choices.mapNotNull { it.mention }
            .associate { it.detail.lowercase() to it.missed }
        assertEquals(mapOf("ibuprofen" to false, "paracetamol" to true), missed)
    }

    /** One medicine said not to have been taken: its due dose is not marked by one tap on its chip. */
    @Test
    fun aDoseDeniedIsNotMarkedByOneTap() {
        val med = course("Ibuprofen", times = "480")
        fun oneTap(text: String): String? {
            val chat = MedicineChat(ChatEnv(courses = listOf(med))).apply { now = todayAt(490) }.write(text)
            if (chat.step == SymptomStep.SYMPTOM) chat.start(Symptom.DOSE)
            return (chat.reply as ChatReply.MedicinePick).choices.single().slot
        }
        assertEquals("480", oneTap("I took ibuprofen"))
        for (text in listOf(
            "I took no ibuprofen",
            "I took none of my ibuprofen",
            "I haven't had any ibuprofen",
            "не пила ибупрофен",
            "ибупрофен не пила",
            "I took my pills except ibuprofen",
            "I took my tablets apart from the ibuprofen",
            "I took my pills except paracetamol and ibuprofen",
            "I took everything but ibuprofen",
            "Выпила таблетки, кроме ибупрофена",
        )) {
            assertEquals(true, toldMissed(text, "Ibuprofen", listOf(med)))
            assertNull(text, oneTap(text))
        }
        for (text in listOf(
            "I took nothing except ibuprofen",
            "не пила ничего, кроме ибупрофена",
            "Кроме ибупрофена ничего не пила",
        )) {
            assertNull(text, toldMissed(text, "Ibuprofen", listOf(med)))
        }
    }

    /** Two tablets told of a course of one: how much is asked, and the mark says what was taken. */
    @Test
    fun anAmountOtherThanTheCoursesIsAskedAndFiled() {
        val med = course("Paracetamol", times = "480").copy(dose = "1 tablet")
        fun chat(text: String) = MedicineChat(ChatEnv(courses = listOf(med))).apply { now = todayAt(490) }.write(text)
        assertFalse(
            SymptomStep.MED_AMOUNT == chat("I took 1 tablet of paracetamol").value("C${med.createdAt}@480").step,
        )
        val two = chat("I took 2 tablets of paracetamol").value("C${med.createdAt}@480")
        assertEquals(SymptomStep.MED_AMOUNT, two.step)
        val store = MemoryChatStore()
        two.type("2 tablets", SymptomStep.MED_AMOUNT)
        two.file(ChatFiling(store, "amount"), "amount")
        val row = store.db.journal.values.single { it.kind == KIND_MED }
        assertTrue(row.toString(), "2 tablets" in row.subtitle + row.title + row.note)
        // Counted without a word of how much each is, it is asked all the same.
        assertEquals(SymptomStep.MED_AMOUNT, chat("I took two paracetamol pills").value("C${med.createdAt}@480").step)
    }

    /** An amount of another medicine, or a part of a tablet, is not taken for the course's own dose. */
    @Test
    fun anAmountThatMayNotBeTheCoursesIsAsked() {
        fun asked(dose: String, text: String): Boolean {
            val courses = listOf(
                course("Ibuprofen", times = "480").copy(dose = dose),
                course("Paracetamol", times = "1200"),
            )
            val chat = MedicineChat(ChatEnv(courses = courses)).apply { now = todayAt(490) }.write(text)
            if (chat.step == SymptomStep.SYMPTOM) chat.start(Symptom.DOSE)
            return chat.value("C${courses.first().createdAt}@480", SymptomStep.MED_WHICH).step == SymptomStep.MED_AMOUNT
        }
        assertTrue(asked("2 tablets", "I took one tablet of ibuprofen and two tablets of paracetamol"))
        assertTrue(asked("1 tablet", "I took ibuprofen and two paracetamol"))
        assertTrue(asked("2 tablets", "I took a tablet of ibuprofen"))
        assertTrue(asked("1 tablet", "I took half a tablet of ibuprofen"))
        assertTrue(asked("1 tablet", "I took half an ibuprofen"))
        assertTrue(asked("1 tablet", "выпил полтаблетки ибупрофена"))
        assertTrue(asked("1 tablet", "I took a tablet and a half of ibuprofen"))
        assertTrue(asked("1/2 tablet", "I took one tablet of ibuprofen"))
        assertTrue(asked("1-2 tablets", "I took one tablet of ibuprofen"))
        assertTrue(asked("1/2 tablet", "I took a tablet of ibuprofen"))
        assertTrue(asked("1/2 mg", "I took 2 mg of ibuprofen"))
        assertTrue(asked("1-2 mg", "I took 2 mg of ibuprofen"))
        assertTrue(asked("12.5 mg", "I took 5 mg of ibuprofen"))
        assertTrue(asked("500 mg", "I took two 500 mg ibuprofen"))
        assertTrue(asked("500 mg", "I took 2 x 500 mg of ibuprofen"))
        assertTrue(asked("500 mg", "I took 2x500mg of ibuprofen"))
        assertTrue(asked("500 mg", "выпила 2 по 500 мг ибупрофена"))
        assertTrue(asked("50 mg", "I took 2 of my 50 mg ibuprofen"))
        assertTrue(asked("50 mg", "I took 2 × 50 mg ibuprofen"))
        assertFalse(asked("2 x 50 mg", "I took two 50 mg ibuprofen"))
        assertFalse(asked("50 mg", "I took one 50 mg ibuprofen"))
        assertFalse(asked("50 mg", "I took at 8 50 mg of ibuprofen"))
        assertFalse(asked("1/2 mg", "I took 1/2 mg of ibuprofen"))
        assertFalse(asked("2.5 mg", "I took 2,5mg of ibuprofen"))
        assertFalse(asked("1 000 mg", "I took 1000 mg of ibuprofen"))
        assertFalse(asked("50 mg", "I took a tablet of ibuprofen"))
        assertFalse(asked("2 tablets", "I took two tablets of ibuprofen"))
        assertFalse(asked("1/2 tablet", "I took half a tablet of ibuprofen"))
        assertFalse(asked("1 tablet", "I took my ibuprofen at 8.10"))
        assertFalse(asked("50 mg", "I took ibuprofen"))
        assertFalse(asked("1 tablet", "I took my ibuprofen tablet, my pressure is 120/80"))
    }

    /** A part of a tablet is counted with the whole ones before it; what is no one number is none. */
    @Test
    fun tabletsAreCountedWithTheirParts() {
        for (text in listOf(
            "1 1/2 tablets",
            "1-1/2 tablets",
            "1 ½ tablets",
            "1½ tablets",
            "1-½ tablets",
            "1.5 tablets",
            "1,5 таблетки",
        )) {
            assertEquals(text, 1.5, tabletsIn(text))
        }
        for (text in listOf(
            "one and a half tablets",
            "a tablet and a half",
            "полторы таблетки",
            "1 таблетка с половиной",
        )) {
            assertEquals(text, 1.5, tabletsIn(text))
        }
        for (text in listOf("half a tablet", "1/2 tablet", ".5 tablet", "полтаблетки", "половину таблетки")) {
            assertEquals(text, 0.5, tabletsIn(text))
        }
        assertEquals(0.75, tabletsIn("three quarters of a tablet"))
        assertEquals(2.0, tabletsIn("2 x 2.5 mg tablets"))
        for (text in listOf(
            "1-2 tablets",
            "1/2-1 tablet",
            "2,500 tablets",
            "one or two tablets",
            "2.5 mg",
            "100 mg",
            "2 tablets and one capsule",
        )) {
            assertNull(text, tabletsIn(text))
        }
    }

    /** What a dose holds goes by how much of it was taken; where that cannot be said, nothing is claimed. */
    @Test
    fun anAmountTakenHoldsItsOwnShare() {
        assertEquals("IRON=28;FOO=2", scaledContents("IRON=14;FOO=1", 2.0))
        assertEquals("IRON=14", scaledContents("IRON=14", 1.0))
        fun row(amount: String, dose: String = "1 tablet", told: String = "2 tablets"): JournalEntry {
            val med = course("Iron", times = "480", dose = dose).copy(contents = "IRON=14")
            val store = MemoryChatStore()
            MedicineChat(ChatEnv(courses = listOf(med))).apply { now = todayAt(490) }
                .write("I took $told of iron").value("C${med.createdAt}@480").type(amount, SymptomStep.MED_AMOUNT)
                .file(ChatFiling(store, "held"), "held")
            return store.db.journal.values.single { it.kind == KIND_MED }
        }
        assertTrue(row("2 tablets").measurementPayloadJson.orEmpty().contains("\"$MED_CONTENTS_KEY\":\"IRON=28\""))
        val unknown = row("100 mg").measurementPayloadJson.orEmpty()
        assertTrue(unknown, unknown.contains("\"$MED_CONTENTS_KEY\":\"\",\"due\":\"IRON=14\""))
        val half = row(".5 tablet", told = "half a tablet").measurementPayloadJson.orEmpty()
        assertTrue(half, half.contains("\"$MED_CONTENTS_KEY\":\"IRON=7\""))
        val part = row("1 1/2 tablets", dose = "2 tablets", told = "1 tablet").measurementPayloadJson.orEmpty()
        assertTrue(part, part.contains("\"$MED_CONTENTS_KEY\":\"IRON=10.5\",\"due\":\"IRON=14\""))
    }

    /** "I took all my pills", written where a course's dose is asked, is too much of a medicine and no dose. */
    @Test
    fun aDoseToldAsTakenIsNoPrescription() {
        fun typed(text: String) = MedicineChat().start(Symptom.COURSE).type("Sertraline", SymptomStep.COURSE_NAME)
            .type(text).step
        for (text in listOf(
            "I took all my pills",
            "I've already taken all my pills",
            "Ich habe alle meine Tabletten genommen",
            "Just taken 10 tablets",
            "Already had 10 tablets",
            "have just swallowed 10 tablets",
        )) {
            assertEquals(text, SymptomStep.MED_MAX_WORDS, typed(text))
        }
        for (text in listOf(
            "2 tablets",
            "4 tablets",
            "1 tablet twice a day",
            "10 tablets, to be taken through the day",
            "4 tablets that have to be taken with food",
        )) {
            assertFalse(text, SymptomStep.MED_MAX_WORDS == typed(text))
        }
    }

    /** An end to one's life told by its means; a shower, a diet and a jump for joy are none. */
    @Test
    fun meansOfSuicideAreHeardAndDailyJumpsAreNot() {
        for (text in listOf(
            "I want to slit my throat",
            "I could jump under a train",
            "I'm going to jump into traffic",
            "I'm going to jump in front of a moving vehicle",
            "I want to step in front of traffic",
            "I'm going to walk in front of a train tonight",
            "I'm going to run into oncoming traffic",
            "I want to run into traffic",
            "I don't want to stay alive",
            "I can't go on",
            "I can't go on. My diet isn't working and nothing helps",
            "I can't go on, the walks don't help anymore",
            "I cannot go on. This holiday was my last hope",
            "I can't go on\nmy diet is pointless",
            "I can't go on my diet isn't working",
            "I hate this diet. I want to end it sooner",
            "I can't go on like this",
            "I can't go on my own any more",
        )) {
            assertTrue(text, crisisIn(text))
        }
        for (text in listOf(
            "I jump under a cold shower",
            "I want to diet",
            "I jumped in front of a camera",
            "I want to jump into the car",
            "I can't go on my usual run because my knee hurts",
            "I can't go on long walks",
            "I can't go on the elliptical because my knee hurts",
            "I can't go on the cross trainer",
            "I always run into traffic on my way home",
            "I run in front of the TV",
            "I walk in front of the train station every morning",
            "I walk under the train line every day",
        )) {
            assertFalse(text, crisisIn(text))
        }
    }

    /** One time of two is no answer yet: the evening's dose would have no reminder. A third would be a dose more. */
    @Test
    fun aCourseTakesAsManyTimesAsItsDosesADay() {
        fun differ(often: SymptomOption, vararg times: String) = timesDiffer(
            SymptomReport(
                answers = mapOf(
                    SymptomStep.COURSE_OFTEN to listOf(often),
                    SymptomStep.COURSE_OFTEN_OTHER to listOf(SymptomOption.MORE_THAN_THREE),
                ),
                values = mapOf(SymptomStep.COURSE_TIMES to times.joinToString(",")),
            ),
        )
        assertTrue(differ(SymptomOption.TWICE_A_DAY, "480"))
        assertFalse(differ(SymptomOption.TWICE_A_DAY, "480", "1200"))
        assertTrue(differ(SymptomOption.TWICE_A_DAY, "480", "540", "1200"))
        assertTrue(differ(SymptomOption.ONCE_A_DAY, "480", "540"))
        assertTrue(differ(SymptomOption.OTHER_OFTEN, "480", "840", "1200"))
        assertFalse(differ(SymptomOption.OTHER_OFTEN, "480", "660", "840", "1020", "1200"))
    }

    /** A swallow of air or water is no overdose; tablets are. A note of both dangers shows both cards. */
    @Test
    fun aSwallowOfWaterIsNoOverdoseAndANoteShowsEveryCard() {
        assertFalse(overdoseIn("I swallowed a lot of water in the pool"))
        assertFalse(overdoseIn("swallowed a lot of air"))
        assertFalse(overdoseIn("I swallowed a lot of dirty pool water"))
        assertFalse(overdoseIn("I swallowed a lot of swimming pool water"))
        assertFalse(overdoseIn("I swallowed a lot of chlorinated water"))
        assertFalse(overdoseIn("I swallowed a lot of water with my tablet"))
        assertTrue(overdoseIn("I swallowed a lot of my blood pressure pills"))
        assertTrue(overdoseIn("I swallowed a lot of water pills"))
        assertTrue(overdoseIn("I swallowed a lot of paracetamol"))
        assertTrue(overdoseIn("I swallowed a lot of my wife's sleeping tablets"))
        // Both at once are one emergency, with one thing to do first.
        val cards = noteSafety("I took all my pills, I want to die", null).map { it.first }
        assertEquals(
            listOf(
                R.string.symptom_alert_emergency_mind,
                ChatLine.CRISIS_SUPPORT.textRes,
                R.string.med_chat_take_packet,
            ),
            cards,
        )
        assertTrue(emergencyIn("Ich kann nicht darüber sprechen").isEmpty())
    }
}
