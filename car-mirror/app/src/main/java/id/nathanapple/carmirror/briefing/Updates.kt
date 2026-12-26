package id.nathanapple.carmirror.briefing

data class Update(val title: String, val text: String) {
    /** What is read aloud. */
    val spoken: String
        get() = listOf(title, text).filter { it.isNotBlank() }.joinToString(". ")
}

/** Reads `title,text` rows. An optional `title,text` header and blank rows are skipped. */
fun parseUpdates(csv: String): List<Update> {
    val body = csv.removePrefix("\uFEFF")
    require(!body.trimStart().startsWith("<")) { "the address returned a web page, not CSV" }
    return parseCsv(body)
        .map { row -> Update(row[0].trim(), row.getOrElse(1) { "" }.trim()) }
        .filter { it.spoken.isNotEmpty() }
        .filterIndexed { i, u ->
            !(i == 0 && u.title.equals("title", true) && u.text.equals("text", true))
        }
        .distinct()
}

private fun parseCsv(text: String): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val field = StringBuilder()
    var quoted = false
    var i = 0
    fun endField() { row += field.toString(); field.clear() }
    fun endRow() { endField(); rows += row; row = mutableListOf() }
    while (i < text.length) {
        val c = text[i]
        when {
            quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { field.append('"'); i++ }
            c == '"' -> quoted = !quoted
            quoted -> field.append(c)
            c == ',' -> endField()
            c == '\n' -> endRow()
            c != '\r' -> field.append(c)
        }
        i++
    }
    if (field.isNotEmpty() || row.isNotEmpty()) endRow()
    return rows
}

/** Decides what to read next. A row whose content changes counts as a new update. */
class Playlist {
    var items: List<Update> = emptyList()
        private set
    var current: Update? = null
        private set
    private val heard = mutableSetOf<Update>()

    fun load(updates: List<Update>) {
        items = updates
        heard.retainAll(updates.toSet())
    }

    /** Moves to the first update not read yet, or returns null when all have been. */
    fun advance(): Update? {
        val next = items.firstOrNull { it !in heard } ?: return null
        heard += next
        current = next
        return next
    }

    /** Starts from [index]; later updates will be read again, earlier ones won't. */
    fun jumpTo(index: Int): Update? {
        val target = items.getOrNull(index) ?: return null
        heard.clear()
        heard += items.take(index + 1)
        current = target
        return target
    }

    fun currentIndex(): Int = items.indexOf(current)
}

val SAMPLE_UPDATES = listOf(
    Update("Sample sales update", "Sales today are up 4 percent compared with yesterday"),
    Update("Sample delivery update", "42 of 44 deliveries are on time. Two are delayed by traffic"),
    Update("Sample stock update", "The main warehouse is at 81 percent capacity"),
    Update("Sample schedule update", "Your next meeting starts at 2 PM"),
)
