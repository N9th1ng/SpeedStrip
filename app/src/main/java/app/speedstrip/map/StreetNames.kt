package app.speedstrip.map

/**
 * Compares the street named in a Navigator hint ("ул. Покровка", "на Б. Никитскую ул.") with a
 * street name of the map ("улица Покровка"): both are reduced to their distinctive words, and the
 * map's words must all be in the hint. Pure Kotlin (unit-tested).
 */
object StreetNames {
    /** Words that say what kind of street it is, and their abbreviations. */
    private val KIND = setOf(
        "улица", "ул", "проспект", "пр-т", "пр-кт", "просп", "переулок", "пер", "проезд", "пр-д", "пр",
        "шоссе", "ш", "бульвар", "б-р", "бул", "набережная", "наб", "площадь", "пл", "тупик", "туп",
        "аллея", "ал", "линия", "тракт", "дорога", "дор",
    )

    /** Words of the hint's own phrase. */
    private val FILLER = setOf("на", "в", "к", "по", "и", "съезд", "поворот", "направо", "налево")

    /** Adjectives that are abbreviated and change their ending: all forms become one word. */
    private val STEMS = listOf(
        "больш" to listOf("б", "бол", "большой", "большая", "большое", "большую"),
        "мал" to listOf("м", "мал", "малый", "малая", "малое", "малую"),
        "средн" to listOf("ср", "средний", "средняя", "среднее", "среднюю"),
        "верхн" to listOf("верх", "верхний", "верхняя", "верхнее", "верхнюю"),
        "нижн" to listOf("ниж", "нижний", "нижняя", "нижнее", "нижнюю"),
        "нов" to listOf("нов", "новый", "новая", "новое", "новую"),
        "стар" to listOf("ст", "стар", "старый", "старая", "старое", "старую"),
    ).flatMap { (stem, forms) -> forms.map { it to stem } }.toMap()

    private val ORDINAL = Regex("^(\\d+)-?(й|я|е|ый|ий|ой|ая|яя|ое|ье|го|ю|ую)$")

    /** The distinctive words of a street name. */
    fun key(text: String): Set<String> {
        val clean = StringBuilder()
        for (ch in text.lowercase().replace('ё', 'е')) clean.append(if (ch.isLetterOrDigit() || ch == '-') ch else ' ')
        val out = LinkedHashSet<String>()
        for (raw in clean.split(' ')) {
            val w = raw.trim('-')
            if (w.isEmpty() || w in KIND || w in FILLER) continue
            val ordinal = ORDINAL.find(w)
            out += ordinal?.groupValues?.get(1) ?: STEMS[w] ?: w
        }
        return out
    }

    fun matches(mapName: String, hint: String): Boolean {
        val k = key(mapName)
        return k.isNotEmpty() && key(hint).containsAll(k)
    }
}

/** The distance in a Navigator hint ("350 м", "1,2 км") in metres; null when it is not one. */
object NaviDistance {
    private val PATTERN = Regex("^([0-9][0-9 .,]*)(км|km|м|m)(?!\\p{L})")

    fun metres(text: String?): Float? {
        val t = text?.lowercase()?.replace(' ', ' ')?.replace(' ', ' ')?.trim() ?: return null
        val m = PATTERN.find(t) ?: return null
        val number = m.groupValues[1].replace(" ", "").replace(',', '.').trimEnd('.')
        val v = number.toFloatOrNull() ?: return null
        return if (m.groupValues[2] == "км" || m.groupValues[2] == "km") v * 1000f else v
    }
}
