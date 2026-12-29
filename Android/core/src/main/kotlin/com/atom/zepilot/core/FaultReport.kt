package com.atom.zepilot.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

data class EcuReport(val ecu: EcuDefinition, val result: EcuScanResult)

/** Faults of the whole van at one moment. */
data class FaultReport(
    val date: Instant,
    val variant: VehicleVariant,
    /** Made on the simulated van. The text says so. */
    val isDemo: Boolean,
    /** In km, null when the dashboard did not give it. */
    val odometer: Double?,
    val results: List<EcuReport>,
) {
    val faults: List<Fault> get() = results.flatMap { (it.result as? EcuScanResult.Faults)?.faults.orEmpty() }

    /** Plain text to keep or to send to a garage. It holds nothing that identifies the van. */
    fun text(language: Language, zone: ZoneId = ZoneId.systemDefault()): String {
        val words = ReportWords(language)
        val date = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(zone).format(date)
        val van = if (isDemo) "${variant.name} (${words.demo})" else variant.name
        val lines = mutableListOf(words.title, date, van)
        if (odometer != null) lines += words.pair(words.odometer, "${odometer.roundToLong()} km")
        for (report in results) {
            val name = report.ecu.name.text(language)
            lines += ""
            when (val result = report.result) {
                is EcuScanResult.Faults -> {
                    lines += name
                    result.faults.mapTo(lines) { "- " + words.describe(it) }
                }
                EcuScanResult.None -> lines += words.pair(name, words.noFault)
                EcuScanResult.NoAnswer -> lines += words.pair(name, words.noAnswer)
                is EcuScanResult.Refused -> lines += words.pair(name, words.refused(result.code))
                EcuScanResult.Unreadable -> lines += words.pair(name, words.unreadable)
            }
        }
        return lines.joinToString("\n", postfix = "\n")
    }
}

/** The words of a report. They are here because the text is built in the engine, the same for both apps. */
private class ReportWords(private val language: Language) {
    private fun pick(en: String, fr: String): String = LocalizedText(en, fr).text(language)

    val title = pick("ZE Pilot fault report", "Rapport de défauts ZE Pilot")
    val demo = pick("Demo", "Démo")
    val odometer = pick("Odometer", "Compteur")
    val noFault = pick("no fault", "aucun défaut")
    val noAnswer = pick("no answer", "pas de réponse")
    val unreadable = pick("answer not understood", "réponse non comprise")

    fun refused(code: NegativeCode): String = pick("refused", "refus") + " (${code.value.toHex(2)})"

    /** French puts a no-break space before the colon. */
    fun pair(name: String, value: String): String = name + pick(": ", "\u00A0: ") + value

    fun describe(fault: Fault): String {
        val title = fault.title?.text(language) ?: pick("no published description", "pas de description publiée")
        val states = listOfNotNull(
            pick("present now", "présent").takeIf { fault.isActive },
            pick("stored", "mémorisé").takeIf { fault.isStored },
            pick("high voltage", "haute tension").takeIf { fault.isHighVoltage },
        )
        val text = listOfNotNull(title, fault.failure?.text(language)).joinToString(", ")
        return "${fault.codeText} $text" + if (states.isEmpty()) "" else states.joinToString(", ", " (", ")")
    }
}
