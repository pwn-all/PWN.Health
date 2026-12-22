package com.pwnall.health

import java.time.LocalDate

/** The hormonal methods: a bleed under them is the method's, and no ovulation is counted back from it. */
private val HORMONAL_METHODS = setOf(
    "COMBINED_PILL",
    "PROGESTOGEN_PILL",
    "IUD_HORMONAL",
    "IMPLANT",
    "INJECTION",
    "PATCH",
    "RING",
)

/** Those of them with a break every month, and so with a bleed that can be foretold. */
private val MONTHLY_METHODS = setOf("COMBINED_PILL", "PATCH", "RING")

private const val PREGNANT = "PREGNANT"
private const val BREASTFEEDING = "BREASTFEEDING"
private val PREGNANCY_HOLDS = setOf(PREGNANT, BREASTFEEDING)
private const val PREGNANCY_WEEKS_MAX = 44L

/**
 * What the medical history says of a cycle that the dates of its periods cannot: [pregnant] now, and the stretches,
 * past and present, in which a pregnancy, breastfeeding or a hormonal method decided it.
 */
data class CycleBody(
    val pregnant: Boolean = false,
    /** Whether one of the [stretches] goes on: no fertile day is estimated, and a period is not late. */
    val held: Boolean = false,
    /** Whether nothing tells when the next bleed comes: a pregnancy, breastfeeding, a method with no monthly break. */
    val silent: Boolean = false,
    /** The day after the last stretch that is over: the cycles begun before it are not hers to predict from. */
    val ownFrom: LocalDate? = null,
    private val stretches: List<ClosedRange<LocalDate>> = emptyList(),
    private val pregnancies: List<ClosedRange<LocalDate>> = emptyList(),
    private val nursing: List<ClosedRange<LocalDate>> = emptyList(),
) {
    fun pregnantOn(day: LocalDate): Boolean = pregnancies.any { day in it }

    /** Whether a pregnancy or breastfeeding on [day] changes what a body needs and what it may be given. */
    fun nourishesTwoOn(day: LocalDate): Boolean = pregnantOn(day) || nursing.any { day in it }

    /** Whether the cycle from [start] to [next] was her own from end to end. */
    fun ownCycle(start: LocalDate, next: LocalDate): Boolean =
        stretches.none { start <= it.endInclusive && next > it.start }

    /** Whether the cycle begun on [start] is one to predict the next from. */
    fun counts(start: LocalDate): Boolean = ownFrom == null || start >= ownFrom

    /** The day a missing period is counted from: a pregnancy that ended last week made none late. */
    fun missingSince(lastStart: LocalDate): LocalDate = ownFrom?.let { maxOf(it, lastStart) } ?: lastStart
}

internal fun cycleBody(history: List<MedicalHistoryRow>, today: LocalDate): CycleBody {
    val pregnancies = history.stretchesOf(HistoryKind.PREGNANCY, setOf(PREGNANT))
    val unforetold = history.stretchesOf(HistoryKind.PREGNANCY, PREGNANCY_HOLDS) +
        history.stretchesOf(HistoryKind.CONTRACEPTION, HORMONAL_METHODS - MONTHLY_METHODS)
    val stretches = unforetold + history.stretchesOf(HistoryKind.CONTRACEPTION, MONTHLY_METHODS)
    val held = stretches.any { today in it }
    return CycleBody(
        pregnant = pregnancies.any { today in it },
        held = held,
        silent = unforetold.any { today in it },
        // From one pill to the next the bleeds go on as they were.
        ownFrom = (if (held) unforetold else stretches)
            .map { it.endInclusive }.filter { it < today }.maxOrNull()?.plusDays(1),
        stretches = stretches,
        // One nobody has ended lasts no longer than one can: the birth is not always written down, and her weight,
        // pressure and vitamins would be read by a pregnancy for years.
        pregnancies = pregnancies.map { spell ->
            if (spell.start == LocalDate.MIN) {
                spell
            } else {
                spell.start..minOf(spell.endInclusive, spell.start.plusWeeks(PREGNANCY_WEEKS_MAX))
            }
        },
        nursing = history.stretchesOf(HistoryKind.PREGNANCY, setOf(BREASTFEEDING)),
    )
}

/** Each answer of [kind] among [codes], from its day to its end, or to the answer that took its place. */
private fun List<MedicalHistoryRow>.stretchesOf(kind: HistoryKind, codes: Set<String>): List<ClosedRange<LocalDate>> {
    val answers = ofHistoryKind(kind)
    return answers.mapIndexedNotNull { index, answer ->
        val from = answer.standingFrom().asHistoryDay() ?: LocalDate.MIN
        val until = answer.endDay.asHistoryDay()
            ?: answers.getOrNull(index - 1)?.standingFrom()?.asHistoryDay()?.minusDays(1)
            ?: LocalDate.MAX
        (from..until).takeIf { answer.title in codes && from <= until }
    }
}
