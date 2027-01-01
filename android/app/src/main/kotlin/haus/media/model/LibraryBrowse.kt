package haus.media.model

import java.text.Collator
import java.text.Normalizer
import java.util.Locale

internal const val MOVIES_FILTER = "type:movies"
internal const val SHOWS_FILTER = "type:shows"
internal const val MUSIC_FILTER = "type:music"
internal const val FOLDER_FILTER = "folder:"

internal enum class CollectionKind { SERIES, ALBUM }

internal sealed interface BrowseEntry {
    val key: String
    val name: String

    data class Media(
        val title: Title,
    ) : BrowseEntry {
        override val key = "title:${title.id}"
        override val name = title.name
    }

    data class Collection(
        override val key: String,
        override val name: String,
        val kind: CollectionKind,
        val titles: List<Title>,
    ) : BrowseEntry

    data class Season(
        val number: String,
        val titles: List<Title>,
    ) : BrowseEntry {
        override val key = "season:$number"
        override val name = number
    }
}

private val seasonFolder = Regex("(?i)^(season[ ._-]*[0-9]+|specials)$")
private val discFolder = Regex("(?i)^(?:disc|disk|cd)[ ._-]*([0-9]+)$")
private val naturalParts = Regex("\\d+|\\D+")
private val collators =
    object : ThreadLocal<Collator>() {
        override fun initialValue() = Collator.getInstance().apply { strength = Collator.PRIMARY }
    }

internal fun seasonKey(value: String): String =
    if (value.isNotEmpty() && value.all { it in '0'..'9' }) value.trimStart('0').ifEmpty { "0" } else value

private fun Title.collectionKey(): String? {
    val parts = folder.split('/').filter { it.isNotBlank() }.toMutableList()
    if (parts.isEmpty()) return null
    val namespace = id.substringBefore('_').takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }.orEmpty()
    val kind: String
    val name: String
    if (!isAudio && showTitle.isNotBlank()) {
        kind = "series"
        name = showTitle
        if (seasonFolder.matches(parts.last())) parts.removeAt(parts.lastIndex)
    } else if (isAudio && artist.isNotBlank() && album.isNotBlank()) {
        kind = "album"
        name = "$artist\u0000$album"
        if (discFolder.matches(parts.last())) parts.removeAt(parts.lastIndex)
    } else {
        return null
    }
    val groupCategory = if (parts.isEmpty() && category.equals(folder, ignoreCase = true)) "" else category
    if (parts.isEmpty() && groupCategory.isNotEmpty()) return null
    return listOf(kind, namespace, groupCategory, parts.joinToString("/"), name)
        .joinToString("\u0000")
        .lowercase(Locale.ROOT)
}

internal fun browseEntries(
    titles: List<Title>,
    grouped: Boolean,
): List<BrowseEntry> {
    if (!grouped) return titles.map(BrowseEntry::Media)
    val collections = titles.mapNotNull { title -> title.collectionKey()?.let { it to title } }.groupBy({ it.first }, { it.second })
    val entries =
        titles.mapNotNull { title ->
            val key = title.collectionKey()
            if (key == null) {
                BrowseEntry.Media(title)
            } else {
                val members = collections.getValue(key)
                if (members.first().id != title.id) return@mapNotNull null
                BrowseEntry.Collection(
                    key = key,
                    name = if (title.isAudio) title.album else title.showTitle,
                    kind = if (title.isAudio) CollectionKind.ALBUM else CollectionKind.SERIES,
                    titles = members,
                )
            }
        }
    return entries.sortedWith { a, b -> compareBrowseNames(a.name, b.name).takeIf { it != 0 } ?: a.key.compareTo(b.key) }
}

internal fun collectionEntries(
    collection: BrowseEntry.Collection,
    season: String?,
): List<BrowseEntry> {
    if (collection.kind == CollectionKind.ALBUM) {
        return collection.titles
            .sortedWith(
                compareBy<Title> {
                    discFolder
                        .matchEntire(it.folder.substringAfterLast('/'))
                        ?.groupValues
                        ?.get(1)
                        ?.toIntOrNull() ?: 0
                }.thenBy { it.track.substringBefore('/').toIntOrNull() ?: Int.MAX_VALUE }
                    .thenComparator {
                        a,
                        b,
                        ->
                        naturalCompare(a.name, b.name)
                    },
            ).map(BrowseEntry::Media)
    }
    if (season != null) {
        return collection.titles
            .filter { seasonKey(it.season) == season }
            .sortedWith(
                compareBy<Title> {
                    it.episode.toIntOrNull()
                        ?: Int.MAX_VALUE
                }.thenComparator { a, b -> naturalCompare(a.name, b.name) },
            ).map(BrowseEntry::Media)
    }
    val seasons = collection.titles.filter { it.season.isNotBlank() }.groupBy { seasonKey(it.season) }
    val entries =
        seasons.entries
            .sortedWith(
                compareBy<Map.Entry<String, List<Title>>> {
                    it.key.toIntOrNull() ?: Int.MAX_VALUE
                }.thenBy { it.key },
            ).map { BrowseEntry.Season(it.key, it.value) }
    return entries +
        collection.titles
            .filter { it.season.isBlank() }
            .sortedWith { a, b -> naturalCompare(a.name, b.name) }
            .map(BrowseEntry::Media)
}

internal fun alphabetGroup(name: String): String {
    val first = Normalizer.normalize(name.trim(), Normalizer.Form.NFD).firstOrNull() ?: return "#"
    return if (first.isLetter()) first.uppercase(Locale.getDefault()) else "#"
}

internal fun compareBrowseNames(
    a: String,
    b: String,
): Int {
    val left = alphabetGroup(a)
    val right = alphabetGroup(b)
    if (left != right) {
        if (left == "#") return 1
        if (right == "#") return -1
        val group = naturalCompare(left, right).takeIf { it != 0 } ?: left.compareTo(right)
        if (group != 0) return group
    }
    return naturalCompare(a, b)
}

internal fun naturalCompare(
    a: String,
    b: String,
): Int {
    val collator = collators.get()!!
    val left = naturalParts.findAll(a).map { it.value }.toList()
    val right = naturalParts.findAll(b).map { it.value }.toList()
    for (index in 0 until minOf(left.size, right.size)) {
        val x = left[index]
        val y = right[index]
        val comparison =
            if (x[0].isDigit() && y[0].isDigit()) {
                val nx = x.trimStart('0').ifEmpty { "0" }
                val ny = y.trimStart('0').ifEmpty { "0" }
                nx.length.compareTo(ny.length).takeIf { it != 0 } ?: nx.compareTo(ny)
            } else {
                collator.compare(x, y)
            }
        if (comparison != 0) return comparison
    }
    return left.size.compareTo(right.size)
}
