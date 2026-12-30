package com.incedo.spacio.core

/** De meervoudsvormen van Unicode CLDR. Elke taal gebruikt er een deel van, en [Other] altijd. */
enum class Plural { Zero, One, Two, Few, Many, Other }

/** Welke vorm een taal bij een aantal gebruikt. Een test vergelijkt dit met de officiële regels in ICU. */
object PluralRules {
    // Eén tabel met de regels van alle talen naast elkaar is beter na te lezen dan een functie per taal.
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    fun of(language: String, count: Long): Plural {
        val n = if (count < 0) -count else count
        val tens = n % 100
        val units = n % 10
        return when (language) {
            "fr" -> if (n <= 1) Plural.One else Plural.Other

            "cs", "sk" -> if (n == 1L) {
                Plural.One
            } else if (n in 2..4) {
                Plural.Few
            } else {
                Plural.Other
            }

            "pl" -> if (n == 1L) {
                Plural.One
            } else if (units in 2..4 && tens !in 12..14) {
                Plural.Few
            } else {
                Plural.Many
            }

            "hr" -> if (units == 1L &&
                tens != 11L
            ) {
                Plural.One
            } else if (units in 2..4 && tens !in 12..14) {
                Plural.Few
            } else {
                Plural.Other
            }

            "lt" -> if (tens in 11..19 || units == 0L) {
                Plural.Other
            } else if (units == 1L) {
                Plural.One
            } else {
                Plural.Few
            }

            "lv" -> if (units == 0L || tens in 11..19) {
                Plural.Zero
            } else if (units == 1L) {
                Plural.One
            } else {
                Plural.Other
            }

            "ro" -> if (n == 1L) {
                Plural.One
            } else if (n == 0L || tens in 1..19) {
                Plural.Few
            } else {
                Plural.Other
            }

            "sl" -> when (tens) {
                1L -> Plural.One;
                2L -> Plural.Two;
                3L, 4L -> Plural.Few;
                else -> Plural.Other
            }

            "ga" -> when (n) {
                1L -> Plural.One;
                2L -> Plural.Two;
                in 3..6 -> Plural.Few;
                in 7..10 -> Plural.Many;
                else -> Plural.Other
            }

            "mt" -> when {
                n == 1L -> Plural.One;

                n == 2L -> Plural.Two;

                n == 0L || tens in 3..10 -> Plural.Few;

                tens in

                    11..19 -> Plural.Many;

                else -> Plural.Other
            }

            else -> if (n == 1L) Plural.One else Plural.Other
        }
    }

    /** Alle vormen die een taal bij hele aantallen nodig heeft. */
    fun needed(language: String): Set<Plural> = (0L..200L).mapTo(HashSet()) { of(language, it) } + Plural.Other
}
