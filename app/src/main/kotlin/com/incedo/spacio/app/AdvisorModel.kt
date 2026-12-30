package com.incedo.spacio.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.incedo.spacio.core.Advice
import com.incedo.spacio.core.AdviceModel
import com.incedo.spacio.core.Advisor
import com.incedo.spacio.core.CheckFailed
import com.incedo.spacio.core.Comparison
import com.incedo.spacio.core.FactSheet
import com.incedo.spacio.core.ScanResult
import com.incedo.spacio.core.msg
import kotlinx.coroutines.CancellationException
import java.util.HexFormat
import kotlin.random.Random

/** Vraagt advies over wat er naar de NAS kan. Het lokale model krijgt alleen feiten en codes, nooit namen. */
class AdvisorModel(
    private val tasks: Tasks,
    private val settings: Settings,
    private val findModel: suspend () -> AdviceModel?,
    private val scan: () -> ScanResult?,
    private val comparison: () -> Comparison,
) {
    var result by mutableStateOf<Advice?>(null)
        private set

    var factSheet by mutableStateOf<FactSheet?>(null)
        private set

    /** Vraagt advies aan het lokale model als dat er is, en anders aan de vaste regels. */
    fun ask(question: String) = tasks.start(msg("advice.collecting")) {
        val current = scan() ?: throw CheckFailed(msg("advice.scan_first"))
        val kind = Advisor.askedKind(question, Language.texts::words)
        val sheet = Advisor.collectFacts(current, comparison(), settings.rules, kind, newCode = {
            "bestand-" + HexFormat.of().withUpperCase().formatHex(Random.nextBytes(3))
        })
        factSheet = sheet
        val fallback = Advisor.validate(msg("advice.source.rules"), Advisor.byRules(question, sheet.facts), sheet.facts)
        val model = if (settings.useAi) findModel() else null
        result = if (model == null) {
            fallback
        } else {
            tasks.report(msg("advice.waiting", model.label))
            try {
                Advisor.validate(model.label, model.advise(question, sheet.facts), sheet.facts)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                tasks.message = msg("advice.unusable")
                fallback
            }
        }
    }

    internal fun clear() {
        result = null
        factSheet = null
    }
}
