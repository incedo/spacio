package com.incedo.spacio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class OllamaModelTest {
    @Test
    fun leestAntwoordEnSlaatOnbruikbareRegelsOver() {
        val answer = OllamaModel.parse(
            """{"summary":"Kort","suggestions":[{"code":"a1","proposal":"archive","reason":"oud","uncertain":false},{"code":"a2","proposal":"delete"},7]}""",
        )
        assertEquals(
            ModelAnswer(plain("Kort"), listOf(Suggestion("a1", Proposal.ArchiveNow, plain("oud"), false))),
            answer,
        )
    }

    @Test
    fun verstuurtAlleenDeAfgesprokenGegevens() {
        val text = OllamaModel.describe(
            listOf(Fact("a1", FileKind.Video, 5, 400, ProjectState.Inactive, Verification.Missing, true)),
        )
        assertEquals(
            """{"files":[{"code":"a1","type":"Video","size":"5 bytes","daysUnchanged":400,"project":"Inactive","nasCopy":"Missing","eligible":true}]}""",
            text,
        )
        assertFalse("/" in text)
    }
}
