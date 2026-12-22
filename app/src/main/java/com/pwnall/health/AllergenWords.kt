package com.pwnall.health

import java.text.Normalizer

/**
 * The words that name an allergen in the app's other languages, for a name a person typed. The catalogue's own
 * rows are read in English ([FoodAllergens.of]); a packet named «Арахис» has no row, or is named in no English.
 *
 * One line an allergen: what its words begin with, then the phrases that hold such a word and none of the
 * allergen, "кокосовое молоко". `=` stands before a whole word, "ei" being no "eis", and `~` before one found
 * anywhere in another, as "Thunfisch" or an Arabic word behind its article. Chinese, Japanese and Korean words are
 * looked for anywhere, nothing marking where theirs begin.
 */
internal fun allergensInOtherWords(name: String): Set<Allergen> {
    val text = " ${name.foldedFood()} "
    return ALLERGEN_WORDS.filterTo(ArrayList()) { it.standsIn(text) }.mapTo(LinkedHashSet()) { it.allergen }
}

private val ALLERGEN_WORDS: List<AllergenWords> by lazy {
    catalogResource("/allergen_words.csv").lineSequence().drop(1).filter(String::isNotBlank).map { line ->
        val (allergen, words, not) = line.split(';')
        AllergenWords(
            allergen = Allergen.valueOf(allergen),
            words = words.split(',').map(::soughtAs),
            decoys = not.split(',').map(String::foldedFood).filter(String::isNotEmpty),
        )
    }.toList()
}

private class AllergenWords(val allergen: Allergen, private val words: List<String>, private val decoys: List<String>) {
    fun standsIn(text: String): Boolean {
        val searched = decoys.fold(text) { carried, decoy -> carried.replace(decoy, " ") }
        return words.any { it in searched }
    }
}

/** [word] of the table as the piece of a spaced text it is looked for as. */
private fun soughtAs(word: String): String = when {
    word.startsWith('=') -> " ${word.foldedFood()} "
    word.startsWith('~') || word.first() >= FIRST_UNSPACED -> word.foldedFood()
    else -> " ${word.foldedFood()}"
}

/** Kana, Han and Hangul: everything the table holds from here on is written without spaces. */
private const val FIRST_UNSPACED = '\u3040'

/** As the catalogue is searched, and composed again: a Korean syllable taken apart is the start of others. */
private fun String.foldedFood(): String = Normalizer.normalize(normalizeFoodText(this), Normalizer.Form.NFC)
