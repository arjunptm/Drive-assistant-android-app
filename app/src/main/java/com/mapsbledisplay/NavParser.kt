package com.mapsbledisplay

/**
 * Wandelt die Textfelder einer Google-Maps-Navigations-Benachrichtigung in
 * eine [NavData] um.
 *
 * WICHTIG: Google Maps hat KEINE offizielle API dafuer. Die genauen Strings
 * unterscheiden sich je nach App-Version, Sprache und Verkehrsmittel. Dieser
 * Parser ist daher bewusst heuristisch (Schluesselwoerter + Regex) und deckt
 * Deutsch und Englisch ab. Weitere Varianten lassen sich mit synthetischen Testfaellen
 * in NavParserTest pruefen.
 */
object NavParser {

    // Entfernung: z.B. "200 m", "1,2 km", "350m", "0.5 mi", "500 ft"
    private const val DISTANCE = """\d+(?:[.,]\d+)? *(?:km|mi|ft|m)"""
    internal val distanceOnly = Regex(DISTANCE, RegexOption.IGNORE_CASE)
    private val distanceRegex = Regex("""$DISTANCE\b""", RegexOption.IGNORE_CASE)
    private val spaces = Regex("""\p{Zs}+""")
    internal fun normalize(field: String) = spaces.replace(field.trim(), " ")

    // Capture only the distance prefix and command. Road names can contain
    // words like "Destination" or "Emergency" that would otherwise win detection.
    internal val instruction = Regex(
        """^(?:($DISTANCE) *(?:[·,:-] *)?)?(""" +
            """turn (?:slight |sharp )?(?:left|right)|""" +
            """keep (?:left|right)(?=$| (?:on|onto|towards?|to stay on|to take exit \d+[a-z]?)\b)|""" +
            """merge onto|""" +
            """(?:links|rechts) (?:abbiegen|richtung|halten(?=$| (?:auf|richtung) ))|""" +
            """(?:continue|head) (?:on|onto|towards?|(?:north(?:east|west)?|south(?:east|west)?|east|west)(?:bound)?)|""" +
            """auf(?= .+ nach (?:nord|süd|sued|ost|west))|richtung(?= )|geradeaus|""" +
            """im kreisverkehr|(?:at |enter )the roundabout|make a u-turn|wenden)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * @param title  android.title der Benachrichtigung
     * @param text   android.text
     * @param sub    android.subText (optional)
     */
    fun parse(title: String?, text: String?, sub: String?): NavData {
        val parts = listOfNotNull(title, text, sub)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val all = parts.joinToString("  ")
        if (all.isBlank()) return NavData.EMPTY

        // Manoever und Strasse nur aus Titel/Text: der subText ist bei Maps
        // die Ankunftszeit ("Ankunft um 15:21") und enthaelt keine Anweisung.
        val main = listOfNotNull(title, text).joinToString("  ").ifBlank { all }
        val prefix = instruction.find(main.trimStart())
        val maneuver = detectManeuver(prefix?.groupValues?.get(2) ?: main)
        val distance = prefix?.groupValues?.get(1) ?: (distanceRegex.find(main) ?: distanceRegex.find(all))
            ?.value?.replace("  ", " ")?.trim().orEmpty()
        val street = extractStreet(title, text)

        return NavData(maneuver, distance, street, raw = all)
    }

    // --- Status-Meldungen ohne Anweisung ------------------------------------
    // Maps (ab 26.46, Live-Update-Benachrichtigung) zeigt zwischendurch eine
    // Uebersicht ("5 min (1,9 km) mit dem Rad", "1 Std. 5 Min. (20 km)") ohne
    // Pfeilbild, beim Neuberechnen "Route wird neu berechnet..." und bei
    // fehlendem GPS eine Suchmeldung. Der Listener löscht in diesem Fall
    // die bisherige Anweisung der aktiven Benachrichtigung.
    private val etaSummaryRegex =
        Regex("""^\s*(\d+\s*(std|stunden?|h|hr|hrs|min)\.?\s*)+\(""", RegexOption.IGNORE_CASE)
    private val statusWords = listOf(
        "neu berechnet", "wird berechnet", "rerouting", "recalculating",
        "gps-signal", "gps signal", "searching for gps", "gps wird gesucht"
    )

    fun isStatusOnly(title: String?, text: String?): Boolean {
        val t = normalize(title.orEmpty())
        if (etaSummaryRegex.containsMatchIn(t)) return true
        val both = "$t ${normalize(text.orEmpty())}".lowercase()
        return statusWords.any { both.contains(it) }
    }

    // --- Manoever-Erkennung -------------------------------------------------
    // Reihenfolge ist wichtig: spezial (scharf/leicht/wenden) VOR allgemein.
    private fun detectManeuver(s: String): String {
        val t = s.lowercase()

        // Wenden / U-Turn
        if (t.contains("wenden") || t.contains("u-turn") || t.contains("u turn"))
            return "uturn"

        // Kreisverkehr
        if (t.contains("kreisverkehr") || t.contains("roundabout") || t.contains("rotary"))
            return "roundabout"

        // Ziel erreicht
        if (t.contains("ziel") || t.contains("angekommen") ||
            t.contains("arrive") || t.contains("destination"))
            return "arrive"

        // Auffahren / Einfaedeln
        if (t.contains("auffahr") || t.contains("einfaedel") || t.contains("einfädel") ||
            t.contains("merge"))
            return "merge"

        // scharf
        if (t.contains("scharf rechts") || t.contains("sharp right")) return "sharp-right"
        if (t.contains("scharf links") || t.contains("sharp left")) return "sharp-left"

        // leicht / halten Sie sich / keep
        val slightRight = t.contains("leicht rechts") || t.contains("slight right") ||
                t.contains("halten sie sich rechts") || t.contains("keep right") ||
                t.contains("rechts halten")
        val slightLeft = t.contains("leicht links") || t.contains("slight left") ||
                t.contains("halten sie sich links") || t.contains("keep left") ||
                t.contains("links halten")
        if (slightRight) return "slight-right"
        if (slightLeft) return "slight-left"

        // normal abbiegen
        if (t.contains("rechts abbiegen") || t.contains("turn right") ||
            t.contains("nach rechts") || t.contains("right onto") || t.contains("right on"))
            return "turn-right"
        if (t.contains("links abbiegen") || t.contains("turn left") ||
            t.contains("nach links") || t.contains("left onto") || t.contains("left on"))
            return "turn-left"

        // geradeaus / weiter
        if (t.contains("geradeaus") || t.contains("straight") ||
            t.contains("weiter") || t.contains("continue") || t.contains("head"))
            return "straight"

        // Himmelsrichtung ("Auf X nach Nordosten") oder nur "Richtung X":
        // der Strasse folgen -> geradeaus
        if (t == "auf" || t == "richtung" || headingRegex.containsMatchIn(t) || t.trimStart().startsWith("richtung "))
            return "straight"

        // Fallback: nur "rechts"/"links" als Richtungswort vorhanden?
        if (Regex("""\brechts\b|\bright\b""").containsMatchIn(t)) return "turn-right"
        if (Regex("""\blinks\b|\bleft\b""").containsMatchIn(t)) return "turn-left"

        return "unknown"
    }

    private val headingRegex =
        Regex("""\bnach (nord|süd|sued|ost|west)""")

    // --- Strassenname-Erkennung --------------------------------------------
    // Maps formuliert oft "... auf <Strasse>" / "... onto <Street>".
    private val streetMarker = Regex(
        """ (?:auf|onto|on|richtung|towards?|to take(?= exit \d)) """, RegexOption.IGNORE_CASE
    )

    private fun extractStreet(title: String?, text: String?): String {
        for (raw in listOfNotNull(title, text)) {
            // fuehrendes Leerzeichen: Marker auch am Anfang finden
            // ("Richtung Dreibirkenweg", "Auf Guenter-Porsiel-Str. nach Nordosten")
            val src = " $raw"
            streetMarker.find(src)?.let {
                val street = src.substring(it.range.last + 1).trim()
                if (street.isNotEmpty()) return cleanStreet(street)
            }
        }
        // Fallback: 'text' ohne Entfernungsangabe, falls es nach Strasse aussieht
        val cand = text?.let { distanceRegex.replace(it, "").trim() }.orEmpty()
        return cleanStreet(cand)
    }

    // Verb bzw. Himmelsrichtung hinter dem Strassennamen:
    // "Paderborner Str. abbiegen", "Guenter-Porsiel-Str. nach Nordosten"
    private val streetTailRegex = Regex(
        """\s+(abbiegen|einbiegen|weiterfahren|fahren|halten|nehmen|folgen|""" +
            """nach (nord|süd|sued|ost|west)\S*)\s*$""",
        RegexOption.IGNORE_CASE
    )

    private fun cleanStreet(s: String): String {
        // Bindestrich-/Punkt-Reste am Ende und doppelte Leerzeichen entfernen
        return s.replace(Regex("""\s+"""), " ")
            .replace(streetTailRegex, "")
            .trim()
            .trim('-', '·', '•', ',', '.')
    }
}
