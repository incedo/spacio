package com.incedo.spacio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class OllamaModelTest {
    @Test
    fun leestAntwoordEnSlaatOnbruikbareRegelsOver() {
        val answer = OllamaModel.parse(
            """{"samenvatting":"Kort","adviezen":[{"code":"a1","voorstel":"archiveren","reden":"oud","onzeker":false},{"code":"a2","voorstel":"verwijder"},7]}""",
        )
        assertEquals(ModelAnswer("Kort", listOf(Suggestion("a1", Proposal.ArchiveNow, "oud", false))), answer)
    }

    @Test
    fun verstuurtAlleenDeAfgesprokenGegevens() {
        val text = OllamaModel.describe(listOf(Fact("a1", FileKind.Video, 5, 400, "Niet actief", Verification.Missing, true)))
        assertEquals("""{"bestanden":[{"code":"a1","type":"Video","grootte":"5 bytes","dagenOngewijzigd":400,"project":"Niet actief","nasKopie":"Ontbreekt","komtInAanmerking":true}]}""", text)
        assertFalse("/" in text)
    }
}
