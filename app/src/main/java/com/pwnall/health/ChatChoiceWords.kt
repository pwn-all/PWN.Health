package com.pwnall.health

/**
 * A complete, explicit reply to the choices currently shown. Extra words remain a message for the
 * usual reader: "no, I cannot breathe" must never dismiss a question about urgent signs.
 */
internal fun ChatReply.Choose.answerIn(text: String): SymptomOption? {
    val words = loweredText(text).trim().trimEnd('.', '!', '。', '！', '।', '॥').trim().replace(CHOICE_SPACE, " ")
    val meant = when (words) {
        in NEGATIVE_CHOICE_WORDS -> when (step) {
            // "Are you able to keep yourself safe?" — "none of these" says there are no such thoughts.
            SymptomStep.CRISIS_NOW -> listOf(SymptomOption.CRISIS_UNSAFE).takeIf { words !in NOTHING_CHOICE_WORDS }

            else -> listOf(SymptomOption.NONE, SymptomOption.NO)
        }

        in AFFIRMATIVE_CHOICE_WORDS -> when (step) {
            SymptomStep.CRISIS_NOW -> listOf(SymptomOption.SAFE_NOW).takeIf { words != "有" }
            in MAX_STEPS -> listOf(SymptomOption.MORE_THAN_IT_SAYS)
            else -> listOf(SymptomOption.YES)
        }

        else -> null
    }
    return meant?.firstOrNull { it in options }
}

private val CHOICE_SPACE = Regex("$SPACE+")
private val NEGATIVE_CHOICE_WORDS = setOf(
    "no",
    "nope",
    "none",
    "none of these",
    "none of those",
    "нет",
    "ничего из этого",
    // «Ne» and «nej» of no other language of the app's a "yes"; the Polish «no» is one, and is not read here.
    "لا", "ne", "nein", "nee", "nö", "non", "नहीं", "नही", "nahi", "tidak", "nggak", "enggak", "gak", "いいえ", "いや",
    "아니요", "아니오", "아뇨", "아니", "nie", "não", "nao", "hayır", "hayir", "不", "不是", "没有", "沒有",
)

/** The words among them that say "nothing of it" and not "no". */
private val NOTHING_CHOICE_WORDS =
    setOf("none", "none of these", "none of those", "ничего из этого", "没有", "沒有")

private val AFFIRMATIVE_CHOICE_WORDS = setOf(
    "yes", "yeah", "yep", "да", "ага", "نعم", "أيوه", "ايوه", "ano", "ja", "sí", "si", "oui", "हाँ", "हां", "haan",
    "ya",
    "iya", "sì", "はい", "うん", "네", "예", "응", "tak", "sim", "evet", "是", "是的", "对", "對", "有",
)

/**
 * Words sent from the composer can answer a choice question just as its button does. Only the live
 * question's offered options count; opening messages, amounts, maps and ambiguous answers are left
 * to their usual path. Keep the person's wording with the answer for its transcript and reopening.
 */
internal fun ChatLog.typedChoiceLast(text: String, setting: ChatSetting): ChatLog? {
    if (held != null) return null
    val question = chatTurn(told(), setting).reply as? ChatReply.Choose ?: return null
    if (question.step.kind.holds != StepHolds.OPTIONS) return null
    val option = question.answerIn(text) ?: return null
    return answeredLast(setting) {
        it.copy(answers = it.answers + (question.step to listOf(option)))
            .valued(question.step, text.trim().take(SYMPTOM_TEXT_MAX))
            .answered(question.step)
    }
}
