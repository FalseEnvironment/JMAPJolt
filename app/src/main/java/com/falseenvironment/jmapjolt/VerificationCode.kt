package com.falseenvironment.jmapjolt

/**
 * Finds the one-time code in a sign-in or confirmation mail ("Your verification
 * code is 177945", "HUK6QR ist Ihr Bestätigungscode") so the list and the
 * notification can offer it for copying.
 *
 * A token only counts when it looks like a code and sits near a word that names
 * one (code, passcode, PIN, OTP, ...). Mail is full of numbers — dates, prices,
 * order and phone numbers — so doubtful matches are left out.
 */
internal object VerificationCode {

    private const val MAX_AFTER = 120
    private const val MAX_BEFORE = 60

    private val NOT_A_CODE_PREFIXES = setOf(
        "en", "de", "uni", "x", "vs", "op", "byte", "bar", "post", "zip", "qr", "geo",
        "short", "pseudo", "hash", "leet", "trans", "re", "source", "quell", "programm",
        "program", "status", "error", "fehler", "dress", "color", "colour", "farb", "html",
        "css", "embed", "tracking", "sendungs", "referral", "empfehlungs", "sort", "swift",
        "tax", "ean", "produkt", "product", "artikel", "promo", "coupon", "discount",
        "voucher", "gift", "gutschein", "rabatt", "aktions", "geschenk", "bonus", "vorteils",
        "area", "country", "länder", "laender", "landes", "claude", "studio",
    )

    private val CODE_WORD_ENDINGS = listOf(
        "code", "codes", "codice", "codici", "código", "códigos", "codigo", "codigos",
        "cod", "kod", "kodu", "kodem", "kodunuz", "kód", "kódot", "kódu", "kode", "koden",
        "koodi", "koodia", "kood", "kods", "kodas", "код", "кода", "коду", "кодом",
        "κωδικός", "κωδικό", "קוד", "رمز", "کد",
    )

    private val CODE_WORDS_EXACT = setOf("passcode", "einmalkennwort", "einmalpasswort")

    private val UPPERCASE_CODE_WORDS =
        Regex("^(?:PIN|OTP|(?:m|sms|push|chip|photo|i|e)?TAN)$")

    private val CJK_CODE_WORDS =
        Regex("コード|認証番号|確認番号|验证码|驗證碼|校验码|动态码|인증\\s?번호|인증\\s?코드|코드")

    private val ONE_TIME_PASSWORD = Regex(
        "\\b(?:one[- ]time|single[- ]use|temporary) pass(?:word|code)\\b",
        RegexOption.IGNORE_CASE,
    )

    private val WORD = Regex("[\\p{L}\\p{M}]+(?:-[\\p{L}\\p{M}]+)*")

    private val LABELS_SHORT_NUMBER =
        Regex("^\\s*[:=]?\\s*\\d{1,3}(?![\\p{L}\\p{N}]|[.,]\\d|[ -]\\d)")

    private val CANDIDATE = Regex(
        listOf(
            "(?<![\\p{L}\\p{N}])[A-Za-z0-9]{2,8}(?:-[A-Za-z0-9]{2,8}){1,3}(?![\\p{L}\\p{N}])",
            "(?<!\\d)\\d{3,4}[ -]\\d{3,4}(?!\\d)",
            "(?<![\\p{L}\\p{N}])\\d(?: \\d){3,9}(?![\\p{L}\\p{N}])",
            "(?<![\\p{L}\\p{N}])[A-Za-z0-9]{4,10}(?![\\p{L}\\p{N}])",
        ).joinToString("|"),
    )

    private val GLUED_DIGITS = Regex(
        "(?<=\\p{L})\\d{4,10}(?!\\d)|(?<!\\d)\\d{4,10}(?=\\p{L})",
    )

    private val GLUED_DIGITS_TOKEN = Regex("^\\p{L}*\\d+\\p{L}*$")
    private val YEAR = Regex("^(?:19|20)\\d\\d$")
    private val NUMBER_WITH_UNIT = Regex("^\\d+[a-z]{1,3}$", RegexOption.IGNORE_CASE)
    private val PROMO_CODE = Regex("^[A-Z]{4,}\\d{1,4}$")
    private val PROMO_WORDS = Regex(
        "%|(?<!\\p{L})(?:off|rabatt|spar\\p{L}*|save|discount|coupon|gutschein\\p{L}*|" +
            "voucher|sale|angebot\\p{L}*)(?!\\p{L})",
        RegexOption.IGNORE_CASE,
    )
    private val LABELLED_AS_OTHER = Regex(
        "(?:(?:\\p{L}*(?:nummer|number)|(?<!\\p{L})(?:nr|no|id|line|zeile|version|tel|" +
            "telefon|phone|fax|mobil|plz))\\.?:?" +
            "|(?<!\\p{L})(?:order|bestellung|account|konto|invoice|rechnung|ticket|case|" +
            "page|seite|room|zimmer|commit|issue|pr|build|run|job|step|port)" +
            "|ending in|endet auf|endend auf|ends with)[ #]*$",
        RegexOption.IGNORE_CASE,
    )
    private val LOWERCASE_HEX = Regex("^[0-9a-f-]+$")
    private val LINKED_BY = Regex(
        "(?::|=|(?<!\\p{L})(?:is|lautet|ist|est|es|è|é|är|er|jest|je))\\s*$",
        RegexOption.IGNORE_CASE,
    )

    private const val GLUED_CONTEXT = 40
    private const val MAX_SUBJECT = 1_000
    private const val MAX_PREVIEW = 50_000

    /** Only fresh codes are worth a chip; they expire within minutes to a day. */
    const val MAX_AGE_MS = 24 * 60 * 60 * 1000L

    fun isFresh(receivedAt: Long, now: Long = System.currentTimeMillis()): Boolean {
        if (receivedAt <= 0L) return false
        val age = now - receivedAt
        return age >= -5 * 60 * 1000L && age <= MAX_AGE_MS
    }

    /**
     * The code from the subject first (senders that put it there repeat it next
     * to unrelated numbers in the body), then from [preview].
     */
    fun find(subject: String?, preview: String?): String? =
        bestCandidate(subject.orEmpty().take(MAX_SUBJECT))
            ?: bestCandidate(preview.orEmpty().take(MAX_PREVIEW))

    private data class Span(val start: Int, val end: Int)
    private data class Candidate(val start: Int, val end: Int, val code: String, val score: Int)

    private fun bestCandidate(rawText: String): String? {
        val text = normalize(rawText)
        if (text.isEmpty()) return null
        val keywords = findCodeWords(text)
        if (keywords.isEmpty()) return null

        var best: Candidate? = null
        for (regex in listOf(CANDIDATE, GLUED_DIGITS)) {
            for (match in regex.findAll(text)) {
                if (regex === GLUED_DIGITS &&
                    !gluedToWords(text, match.range.first, match.range.last + 1)
                ) {
                    continue
                }
                val candidate = scoreCandidate(
                    text, match.value, match.range.first, keywords
                ) ?: continue
                val current = best
                if (current == null || candidate.score < current.score) best = candidate
            }
        }
        return best?.code
    }

    private fun normalize(text: String): String =
        text
            .replace(Regex("[\\u00ad\\u200b-\\u200f\\u2060\\ufeff]|\\u034f"), "")
            .replace(Regex("https?://\\S+|www\\.\\S+", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("(?<!\\S)\\S*@\\S+"), " ")
            .replace(Regex("[^\\S\\n]+"), " ")
            .replace(Regex(" ?\\n\\s*"), "\n")
            .replace(
                Regex("(?<![\\p{L}\\p{N}-])[\\p{L}\\p{N}-]*(?:\\.\\.\\.|…)\\s*$"),
                "",
            )
            .trim()

    private fun findCodeWords(text: String): List<Span> {
        val spans = mutableListOf<Span>()
        var previousWord: String? = null
        for (match in WORD.findAll(text)) {
            val start = match.range.first
            val end = match.range.last + 1
            val parts = match.value.split('-')
            val hit = parts.withIndex().any { (index, part) ->
                isCodeWordPart(part, if (index > 0) parts[index - 1] else previousWord)
            }
            val next = text.substring(end, minOf(text.length, end + 12))
            if (hit && !Regex("^\\s+of\\s", RegexOption.IGNORE_CASE).containsMatchIn(next) &&
                !LABELS_SHORT_NUMBER.containsMatchIn(next)
            ) {
                spans += Span(start, end)
            }
            previousWord = parts.last()
        }
        for (regex in listOf(CJK_CODE_WORDS, ONE_TIME_PASSWORD)) {
            for (match in regex.findAll(text)) {
                spans += Span(match.range.first, match.range.last + 1)
            }
        }
        return spans
    }

    private fun isCodeWordPart(part: String, previous: String?): Boolean {
        if (UPPERCASE_CODE_WORDS.matches(part)) return true
        val lower = part.lowercase()
        if (lower in CODE_WORDS_EXACT) return true
        for (ending in CODE_WORD_ENDINGS) {
            if (!lower.endsWith(ending)) continue
            val prefix = lower.dropLast(ending.length)
            val qualifier = if (prefix.isNotEmpty()) prefix else previous?.lowercase()
            return qualifier.isNullOrEmpty() || qualifier !in NOT_A_CODE_PREFIXES
        }
        return false
    }

    private fun scoreCandidate(
        text: String,
        raw: String,
        start: Int,
        keywords: List<Span>,
    ): Candidate? {
        val end = start + raw.length
        val letters = raw.replace(Regex("[^A-Za-z]"), "")
        val digits = raw.replace(Regex("\\D"), "")
        val before = contextWindow(text, start - 40, start)
        val after = text.substring(end, minOf(text.length, end + 8))

        if (digits.isEmpty()) return null
        if (letters.isNotEmpty() && letters != letters.uppercase() &&
            letters != letters.lowercase()
        ) {
            return null
        }

        var code = raw
        if (letters.isEmpty()) {
            code = digits
            if ('-' in raw && !Regex("^\\d{3,4}-\\d{3,4}$").matches(raw)) return null
            if (digits.length !in 4..10) return null
            if (Regex("\\d[.,:/-]$").containsMatchIn(before) ||
                Regex("^[.,:/-]\\d").containsMatchIn(after)
            ) {
                return null
            }
            if (Regex("[#+]$").containsMatchIn(before) ||
                Regex("(?:\\d|\\))[ /-]?$").containsMatchIn(before) ||
                Regex("^[ /-]?\\d").containsMatchIn(after)
            ) {
                return null
            }
            if (Regex("[€$£]\\s?$").containsMatchIn(before) ||
                Regex("^\\s?(?:[€$£%]|eur\\b|usd\\b|chf\\b)", RegexOption.IGNORE_CASE)
                    .containsMatchIn(after)
            ) {
                return null
            }
        } else if (NUMBER_WITH_UNIT.matches(raw) || PROMO_CODE.matches(raw)) {
            return null
        } else if (Regex("^\\d{4}-\\d\\d-\\d\\dT\\d").containsMatchIn(raw)) {
            return null
        }
        if (LABELLED_AS_OTHER.containsMatchIn(before)) return null
        if (PROMO_WORDS.containsMatchIn(contextWindow(text, start - 60, minOf(text.length, end + 40)))) {
            return null
        }

        var best = Int.MAX_VALUE
        var bestAfter = Int.MAX_VALUE
        for (keyword in keywords) {
            if (keyword.start < end && keyword.end > start) return null
            if (keyword.end <= start && start - keyword.end <= MAX_AFTER) {
                val distance = start - keyword.end
                bestAfter = minOf(bestAfter, distance)
                best = minOf(best, distance)
            }
            if (keyword.start >= end && keyword.start - end <= MAX_BEFORE) {
                best = minOf(best, (keyword.start - end) * 3 / 2)
            }
        }
        if (best == Int.MAX_VALUE) return null

        if (letters.isNotEmpty() && letters == letters.lowercase()) {
            if (bestAfter > 40) return null
            if (LOWERCASE_HEX.matches(raw) && bestAfter > 2) return null
        }

        val linked = LINKED_BY.containsMatchIn(before)
        val ownLine = Regex("(?:^|\\n)\\s*$").containsMatchIn(before) &&
            Regex("^\\s*(?:\\n|$)").containsMatchIn(after)
        if (letters.isEmpty() && YEAR.matches(digits) && !linked && !ownLine) return null

        var score = best
        if (linked) score -= 15
        if (ownLine) score -= 15
        return Candidate(start, end, code, score)
    }

    private fun contextWindow(text: String, from: Int, to: Int): String {
        var start = from.coerceAtLeast(0)
        val end = to.coerceAtMost(text.length)
        while (start > 0 && start < end &&
            text[start - 1].isLetter() && text[start].isLetter()
        ) {
            start++
        }
        var stop = end
        while (stop < text.length && stop > start &&
            text[stop].isLetter() && text[stop - 1].isLetter()
        ) {
            stop--
        }
        return text.substring(start, stop)
    }

    private fun gluedToWords(text: String, start: Int, end: Int): Boolean {
        val floor = (start - GLUED_CONTEXT).coerceAtLeast(0)
        val ceiling = (end + GLUED_CONTEXT).coerceAtMost(text.length)
        var left = start
        var right = end
        while (left > floor && text[left - 1].isLetterOrDigit()) left--
        while (right < ceiling && text[right].isLetterOrDigit()) right++
        if ((left > 0 && text[left - 1].isLetterOrDigit()) ||
            (right < text.length && text[right].isLetterOrDigit())
        ) {
            return false
        }
        return GLUED_DIGITS_TOKEN.matches(text.substring(left, right))
    }
}
