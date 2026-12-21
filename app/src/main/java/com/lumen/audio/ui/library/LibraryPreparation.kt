package com.lumen.audio.ui.library

import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.model.SongItem
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicReferenceArray
import kotlin.coroutines.CoroutineContext

/** LazyColumn can inspect nearby keys and row kinds without materializing any row objects. */
internal abstract class LibraryRows : AbstractList<KeyedLibraryRow>() {
    abstract val songs: List<SongItem>
    abstract fun songIndexAt(rowIndex: Int): Int
    abstract fun keyAt(index: Int): Any
    abstract fun contentTypeAt(index: Int): String

    object Empty : LibraryRows() {
        override val songs: List<SongItem> = emptyList()
        override fun songIndexAt(rowIndex: Int): Int = -1
        override val size: Int get() = 0
        override fun get(index: Int): KeyedLibraryRow = throw IndexOutOfBoundsException("Index: $index, size: 0")
        override fun keyAt(index: Int): Any = throw IndexOutOfBoundsException("Index: $index, size: 0")
        override fun contentTypeAt(index: Int): String = throw IndexOutOfBoundsException("Index: $index, size: 0")
    }
}

/** The displayed rows and their playback queue always describe the same input generation. */
internal class LibrarySnapshot(
    val sourceSongs: List<SongItem>,
    val sortOrder: SortOrder,
    val searchQuery: String,
    val rows: LibraryRows
) {
    val filteredSongs: List<SongItem> get() = rows.songs

    fun matches(songs: List<SongItem>, order: SortOrder, query: String): Boolean =
        sourceSongs === songs && sortOrder == order && searchQuery == query
}

/** SongItem equality only compares IDs; edited metadata must still restart preparation. */
internal class LibrarySourceKey(private val songs: List<SongItem>) {
    override fun equals(other: Any?): Boolean = other is LibrarySourceKey && songs === other.songs
    override fun hashCode(): Int = System.identityHashCode(songs)
}

/** Build once on Default for each source-list identity, independently of query cancellation. */
internal suspend fun prepareLibraryIndex(
    songs: List<SongItem>,
    nowSeconds: Long = System.currentTimeMillis() / 1000
): LibraryIndex = LibraryIndex.create(songs, nowSeconds)

/** Compatibility helper for callers that do not retain an index. */
internal suspend fun prepareLibrarySnapshot(
    songs: List<SongItem>,
    sortOrder: SortOrder,
    searchQuery: String,
    nowSeconds: Long = System.currentTimeMillis() / 1000
): LibrarySnapshot = prepareLibraryIndex(songs, nowSeconds).prepare(sortOrder, searchQuery, nowSeconds)

/** Immutable source columns and lazily built sort plans are shared by every query. */
internal class LibraryIndex private constructor(private val source: IndexedLibrarySource) {
    val sourceSongs: List<SongItem> get() = source.original
    private val cacheLock = Any()
    private val preparation = Mutex()
    private var sortScratch: IntArray? = null
    private val orders = arrayOfNulls<PreparedLibraryOrder>(SortOrder.entries.size)
    private val queries = Array(SortOrder.entries.size) { LinkedHashMap<String, LibrarySnapshot>(4, 0.75f, true) }

    /** A short, main-safe lookup. Returned snapshots and their row objects never change. */
    fun cachedSnapshot(
        order: SortOrder,
        query: String,
        nowSeconds: Long = System.currentTimeMillis() / 1000
    ): LibrarySnapshot? = synchronized(cacheLock) {
        val prepared = orders[order.ordinal] ?: return@synchronized null
        if (!prepared.isValidAt(nowSeconds)) return@synchronized null
        if (query.isEmpty()) return@synchronized prepared.emptySnapshot
        val key = foldSearchText(query)
        val cache = queries[order.ordinal]
        val cached = cache[key] ?: return@synchronized null
        if (cached.searchQuery == query) cached else LibrarySnapshot(
            source.original, order, query, cached.rows
        ).also { cache[key] = it }
    }

    val nextDateChangeSeconds: Long
        get() = synchronized(cacheLock) { orders[SortOrder.DATE_ADDED.ordinal]?.validUntil ?: Long.MAX_VALUE }

    /** Reuse an existing sort on the caller thread only while filtering stays within its budget. */
    fun filterCachedSnapshot(
        order: SortOrder,
        query: String,
        nowSeconds: Long = System.currentTimeMillis() / 1000,
        budgetNanos: Long = 1_000_000L,
        clockNanos: () -> Long = System::nanoTime
    ): LibrarySnapshot? {
        cachedSnapshot(order, query, nowSeconds)?.let { return it }
        if (budgetNanos <= 0L) return null
        val prepared = synchronized(cacheLock) {
            orders[order.ordinal]?.takeIf { it.isValidAt(nowSeconds) }
        } ?: return null
        val started = clockNanos()
        val checkpoint = {
            if (clockNanos() - started >= budgetNanos) throw LibraryFilterBudgetExceeded
        }
        return try {
            val snapshot = filterSnapshot(source, prepared, query, checkpoint)
            val queryKey = foldSearchText(query)
            checkpoint()
            synchronized(cacheLock) {
                checkpoint()
                if (orders[order.ordinal] !== prepared || !prepared.isValidAt(nowSeconds)) return@synchronized null
                val cache = queries[order.ordinal]
                cache[queryKey] = snapshot
                while (cache.size > QUERIES_PER_ORDER) cache.remove(cache.keys.first())
                snapshot
            }
        } catch (_: LibraryFilterBudgetExceeded) {
            null
        }
    }

    /** Filtering is linear. Sorting, source keys and Unicode normalization are already prepared. */
    suspend fun prepare(
        order: SortOrder,
        query: String,
        nowSeconds: Long = System.currentTimeMillis() / 1000
    ): LibrarySnapshot {
        val context = currentCoroutineContext()
        context.ensureActive()
        cachedSnapshot(order, query, nowSeconds)?.let { return it }
        return preparation.withLock {
            context.ensureActive()
            cachedSnapshot(order, query, nowSeconds)?.let { return@withLock it }
            var prepared = synchronized(cacheLock) { orders[order.ordinal] }
            if (prepared == null || !prepared.isValidAt(nowSeconds)) {
                val previous = prepared
                val sorted = previous?.sortedSources ?: sortSources(
                    source, order, sortScratch ?: IntArray(source.songs.size).also { sortScratch = it }, context
                )
                prepared = prepareOrder(source, order, sorted, nowSeconds, context, previous?.rankInOrder)
                context.ensureActive()
                synchronized(cacheLock) {
                    orders[order.ordinal] = prepared
                    queries[order.ordinal].clear()
                }
            }
            if (query.isEmpty()) return@withLock prepared.emptySnapshot
            val snapshot = filterSnapshot(source, prepared, query) { context.ensureActive() }
            context.ensureActive()
            synchronized(cacheLock) {
                context.ensureActive()
                val cache = queries[order.ordinal]
                cache[foldSearchText(query)] = snapshot
                while (cache.size > QUERIES_PER_ORDER) cache.remove(cache.keys.first())
            }
            snapshot
        }
    }

    companion object {
        private const val QUERIES_PER_ORDER = 2

        internal suspend fun create(songs: List<SongItem>, @Suppress("UNUSED_PARAMETER") nowSeconds: Long): LibraryIndex {
            val context = currentCoroutineContext()
            context.ensureActive()
            val source = indexSource(songs, context)
            context.ensureActive()
            return LibraryIndex(source)
        }
    }
}

private class IndexedLibrarySource(
    val original: List<SongItem>,
    val songs: List<SongItem>,
    val titleSort: Array<String>,
    val artistSort: Array<String>,
    val titleSearch: Array<String>,
    val artistSearch: Array<String>,
    val needsNativeSearch: BooleanArray,
    val titleHeaders: Array<String>,
    val keys: Array<Any>
)

private fun indexSource(songs: List<SongItem>, context: CoroutineContext): IndexedLibrarySource {
    val size = songs.size
    val references = ArrayList<SongItem>(size)
    val titleSort = Array(size) { "" }
    val artistSort = Array(size) { "" }
    val titleSearch = Array(size) { "" }
    val artistSearch = Array(size) { "" }
    val needsNativeSearch = BooleanArray(size)
    val headers = Array(size) { "" }
    val keys = Array<Any>(size) { 0L }
    val counts = LongOccurrences(size)
    songs.forEachIndexed { index, song ->
        if (index % 128 == 0) context.ensureActive()
        references.add(song)
        counts.increment(song.id)
        titleSort[index] = song.title.lowercase()
        artistSort[index] = song.artist.lowercase()
        titleSearch[index] = foldSearchText(song.title, titleSort[index])
        artistSearch[index] = foldSearchText(song.artist, artistSort[index])
        needsNativeSearch[index] = song.title.any { it.isSurrogate() } || song.artist.any { it.isSurrogate() }
        val first = song.title.firstOrNull()?.toString()?.uppercase()?.firstOrNull()
        headers[index] = if (first?.isLetter() == true) first.toString() else "#"
    }
    val duplicateOccurrences = HashMap<String, Int>()
    references.forEachIndexed { index, song ->
        if (index % 128 == 0) context.ensureActive()
        keys[index] = if (counts[song.id] == 1) song.id else {
            val identity = songIdentity(song)
            val occurrence = duplicateOccurrences[identity] ?: 0
            duplicateOccurrences[identity] = occurrence + 1
            "$identity:$occurrence"
        }
    }
    return IndexedLibrarySource(songs, references, titleSort, artistSort, titleSearch, artistSearch, needsNativeSearch, headers, keys)
}

/** Keep Kotlin's one-character ignoreCase mappings, including dotted I and final sigma. */
private fun foldSearchText(text: String, lower: String = text.lowercase()): String {
    if (lower.length == text.length && text.indices.all { text[it].uppercaseChar().lowercaseChar() == lower[it] }) return lower
    return buildString(text.length) { text.forEach { append(it.uppercaseChar().lowercaseChar()) } }
}

private fun sortSources(
    source: IndexedLibrarySource, order: SortOrder, scratch: IntArray, context: CoroutineContext
): IntArray {
    var sorted = IntArray(source.songs.size) { it }
    var destination = scratch
    var width = 1
    var comparisons = 0
    while (width < sorted.size) {
        var start = 0
        while (start < sorted.size) {
            context.ensureActive()
            val middle = minOf(start + width, sorted.size)
            val end = minOf(middle + width, sorted.size)
            var left = start
            var right = middle
            for (target in start until end) {
                if (comparisons++ % 256 == 0) context.ensureActive()
                val takeLeft = right == end || left < middle && compareSources(source, order, sorted[left], sorted[right]) <= 0
                destination[target] = if (takeLeft) sorted[left++] else sorted[right++]
            }
            start = end
        }
        val previous = sorted
        sorted = destination
        destination = previous
        width = if (width > sorted.size / 2) sorted.size else width * 2
    }
    return if (sorted === scratch) sorted.copyOf() else sorted
}

private fun compareSources(source: IndexedLibrarySource, order: SortOrder, left: Int, right: Int): Int = when (order) {
    SortOrder.A_Z -> source.titleSort[left].compareTo(source.titleSort[right])
    SortOrder.ARTIST -> source.artistSort[left].compareTo(source.artistSort[right])
    SortOrder.DATE_ADDED -> source.songs[right].dateAdded.compareTo(source.songs[left].dateAdded)
    SortOrder.DURATION -> source.songs[right].duration.compareTo(source.songs[left].duration)
}

private class PreparedLibraryOrder(
    val source: IndexedLibrarySource,
    val order: SortOrder,
    val sortedSources: IntArray,
    val rankInOrder: IntArray,
    val groups: IntArray,
    val headers: List<String>,
    val groupSizes: IntArray,
    val validFrom: Long,
    val validUntil: Long
) {
    val headerKeys = Array(headers.size) { "header:${order.name}:${headers[it]}" }
    val headerRows = AtomicReferenceArray<KeyedLibraryRow>(headers.size)
    val songRows = AtomicReferenceArray<KeyedLibraryRow>(source.songs.size)
    lateinit var emptySnapshot: LibrarySnapshot

    fun isValidAt(now: Long): Boolean = order != SortOrder.DATE_ADDED || now >= validFrom && now < validUntil
}

private fun prepareOrder(
    source: IndexedLibrarySource, order: SortOrder, sorted: IntArray, now: Long, context: CoroutineContext,
    existingRanks: IntArray? = null
): PreparedLibraryOrder {
    val groupLookup = HashMap<String, Int>()
    val headers = ArrayList<String>()
    val groups = IntArray(source.songs.size)
    val counts = IntArray(source.songs.size)
    val ranks = existingRanks ?: IntArray(source.songs.size)
    var validUntil = Long.MAX_VALUE
    sorted.forEachIndexed { index, sourceIndex ->
        if (index % 128 == 0) context.ensureActive()
        if (existingRanks == null) ranks[sourceIndex] = index
        val song = source.songs[sourceIndex]
        val header = when (order) {
            SortOrder.A_Z -> source.titleHeaders[sourceIndex]
            SortOrder.ARTIST -> ArtistCredit.display(song.artist)
            SortOrder.DURATION -> durationHeader(song.duration)
            SortOrder.DATE_ADDED -> {
                val days = (now - song.dateAdded) / DAY_SECONDS
                val bucket = DATE_LIMITS.indexOfFirst { days < it }.let { if (it < 0) DATE_HEADERS.lastIndex else it }
                if (bucket < DATE_LIMITS.size) {
                    val delta = DATE_LIMITS[bucket] * DAY_SECONDS
                    val boundary = if (song.dateAdded > Long.MAX_VALUE - delta) Long.MAX_VALUE else song.dateAdded + delta
                    validUntil = minOf(validUntil, boundary)
                }
                DATE_HEADERS[bucket]
            }
        }
        val group = groupLookup.getOrPut(header) { headers.add(header); headers.lastIndex }
        groups[sourceIndex] = group
        counts[group]++
    }
    val prepared = PreparedLibraryOrder(source, order, sorted, ranks, groups, headers, counts.copyOf(headers.size), now, validUntil)
    val rows = buildRows(prepared, null, source.songs.size) { context.ensureActive() }
    prepared.emptySnapshot = LibrarySnapshot(source.original, order, "", rows)
    return prepared
}

private fun filterSnapshot(
    source: IndexedLibrarySource, prepared: PreparedLibraryOrder, query: String, checkpoint: () -> Unit
): LibrarySnapshot {
    checkpoint()
    val folded = foldSearchText(query)
    val queryLength = folded.length
    val nativeQuery = query.any { it.isSurrogate() }
    val songs = source.songs
    val titleSearch = source.titleSearch
    val artistSearch = source.artistSearch
    val needsNativeSearch = source.needsNativeSearch
    var sourceIndices = IntArray(minOf(16, songs.size))
    var count = 0
    for (index in songs.indices) {
        if (index % 128 == 0) checkpoint()
        val matchesQuery = if (nativeQuery || needsNativeSearch[index]) {
            val song = songs[index]
            song.title.contains(query, ignoreCase = true) || song.artist.contains(query, ignoreCase = true)
        } else {
            val title = titleSearch[index]
            val artist = artistSearch[index]
            (title.length >= queryLength && title.indexOf(folded, 0, false) >= 0) ||
                (artist.length >= queryLength && artist.indexOf(folded, 0, false) >= 0)
        }
        if (matchesQuery) {
            if (count == sourceIndices.size) sourceIndices = sourceIndices.copyOf(minOf(songs.size, count * 2))
            sourceIndices[count++] = index
        }
    }
    if (count == source.songs.size) return LibrarySnapshot(source.original, prepared.order, query,
        prepared.emptySnapshot.rows)
    if (count == 0) return LibrarySnapshot(source.original, prepared.order, query, LibraryRows.Empty)
    val matchedSources = if (sourceIndices.size == count) sourceIndices else sourceIndices.copyOf(count)
    val rows = if (count <= SMALL_MATCH_LIMIT) {
        buildSmallMatchRows(prepared, matchedSources, checkpoint)
    } else {
        val matches = BooleanArray(source.songs.size)
        matchedSources.forEachIndexed { index, sourceIndex ->
            if (index % 128 == 0) checkpoint()
            matches[sourceIndex] = true
        }
        buildRows(prepared, matches, count, checkpoint)
    }
    return LibrarySnapshot(source.original, prepared.order, query, rows)
}

/** Narrow queries only visit their matches after the one source search pass. */
private fun buildSmallMatchRows(
    prepared: PreparedLibraryOrder, sourceIndices: IntArray, checkpoint: () -> Unit
): LibraryRows {
    val ranks = IntArray(sourceIndices.size) { prepared.rankInOrder[sourceIndices[it]] }
    ranks.sort()
    checkpoint()
    val groups = SmallMatchGroups(sourceIndices.size)
    val sizes = IntArray(sourceIndices.size)
    ranks.forEachIndexed { index, rank ->
        if (index % 128 == 0) checkpoint()
        val sourceIndex = prepared.sortedSources[rank]
        sizes[groups.getOrAdd(prepared.groups[sourceIndex])]++
    }
    val entries = IntArray(sourceIndices.size + groups.size)
    val rowGroups = IntArray(entries.size)
    val starts = IntArray(groups.size)
    val offsets = IntArray(groups.size)
    var row = 0
    var hasPartialGroups = false
    for (group in 0 until groups.size) {
        if (group % 128 == 0) checkpoint()
        starts[group] = row
        entries[row] = -groups.ids[group] - 1
        offsets[group] = row + 1
        row += sizes[group] + 1
        if (sizes[group] != prepared.groupSizes[groups.ids[group]]) hasPartialGroups = true
    }
    ranks.forEachIndexed { index, rank ->
        if (index % 128 == 0) checkpoint()
        val sourceIndex = prepared.sortedSources[rank]
        val group = groups.getOrAdd(prepared.groups[sourceIndex])
        val target = offsets[group]++
        entries[target] = sourceIndex
        rowGroups[target] = group
    }
    return IndexedLibraryRows(prepared, entries, starts, sizes, hasPartialGroups, sourceIndices.size, checkpoint, rowGroups)
}

/** An allocation-free primitive lookup sized by the matches, rather than all artist sections. */
private class SmallMatchGroups(maxGroups: Int) {
    val ids = IntArray(maxGroups)
    private val slots = IntArray(Integer.highestOneBit(maxGroups * 2 - 1) shl 1) { -1 }
    var size = 0
        private set

    fun getOrAdd(group: Int): Int {
        var slot = group * -1640531527 and (slots.size - 1)
        while (true) {
            val existing = slots[slot]
            if (existing < 0) {
                val inserted = size++
                ids[inserted] = group
                slots[slot] = inserted
                return inserted
            }
            if (ids[existing] == group) return existing
            slot = (slot + 1) and (slots.size - 1)
        }
    }
}

private fun buildRows(
    prepared: PreparedLibraryOrder, matches: BooleanArray?, count: Int, checkpoint: () -> Unit
): LibraryRows {
    if (count == 0) return LibraryRows.Empty
    val sizes = IntArray(prepared.headers.size)
    val groupOrder = IntArray(prepared.headers.size)
    var groupCount = 0
    prepared.sortedSources.forEachIndexed { index, source ->
        if (index % 128 == 0) checkpoint()
        if (matches == null || matches[source]) {
            val group = prepared.groups[source]
            if (sizes[group]++ == 0) groupOrder[groupCount++] = group
        }
    }
    val entries = IntArray(count + groupCount)
    val starts = IntArray(sizes.size)
    val offsets = IntArray(sizes.size)
    var row = 0
    for (index in 0 until groupCount) {
        if (index % 128 == 0) checkpoint()
        val group = groupOrder[index]
        starts[group] = row
        entries[row] = -group - 1
        offsets[group] = row + 1
        row += sizes[group] + 1
    }
    prepared.sortedSources.forEachIndexed { index, source ->
        if (index % 128 == 0) checkpoint()
        if (matches == null || matches[source]) entries[offsets[prepared.groups[source]]++] = source
    }
    val hasPartialGroups = sizes.indices.any { sizes[it] != 0 && sizes[it] != prepared.groupSizes[it] }
    return IndexedLibraryRows(prepared, entries, starts, sizes, hasPartialGroups, count, checkpoint)
}

/** Only composition materializes rows; key and content-type lookup read primitive row entries. */
private class IndexedLibraryRows(
    private val prepared: PreparedLibraryOrder,
    private val entries: IntArray,
    private val starts: IntArray,
    private val groupSizes: IntArray,
    hasPartialGroups: Boolean,
    songCount: Int,
    checkpoint: () -> Unit,
    private val rowGroups: IntArray? = null
) : LibraryRows() {
    private val partialRows = if (hasPartialGroups) AtomicReferenceArray<KeyedLibraryRow>(entries.size) else null
    override val size: Int get() = entries.size

    private val headerPositions = IntArray(entries.size - songCount)
    override val songs = buildList(songCount) {
        var headerCount = 0
        entries.forEachIndexed { rowIndex, sourceIndex ->
            if (rowIndex % 128 == 0) checkpoint()
            if (sourceIndex < 0) headerPositions[headerCount++] = rowIndex
            else add(prepared.source.songs[sourceIndex])
        }
    }

    override fun songIndexAt(rowIndex: Int): Int {
        if (rowIndex !in entries.indices) return -1
        val header = headerPositions.binarySearch(rowIndex)
        return if (header >= 0) -1 else rowIndex - header.inv()
    }

    override fun keyAt(index: Int): Any {
        val sourceIndex = entries[index]
        return if (sourceIndex < 0) prepared.headerKeys[-sourceIndex - 1] else prepared.source.keys[sourceIndex]
    }

    override fun contentTypeAt(index: Int): String = if (entries[index] < 0) "header" else "song"

    override fun get(index: Int): KeyedLibraryRow {
        val sourceIndex = entries[index]
        if (sourceIndex < 0) {
            val group = -sourceIndex - 1
            return memoized(prepared.headerRows, group) {
                val title = prepared.headers[group]
                KeyedLibraryRow(prepared.headerKeys[group], LibraryRow.Header(title))
            }
        }
        val group = prepared.groups[sourceIndex]
        val localGroup = rowGroups?.get(index) ?: group
        val cache = if (groupSizes[localGroup] == prepared.groupSizes[group]) prepared.songRows else partialRows!!
        val slot = if (cache === prepared.songRows) sourceIndex else index
        return memoized(cache, slot) {
            KeyedLibraryRow(prepared.source.keys[sourceIndex], LibraryRow.Song(
                prepared.source.songs[sourceIndex], index - starts[localGroup] - 1, groupSizes[localGroup]))
        }
    }
}

private inline fun memoized(
    rows: AtomicReferenceArray<KeyedLibraryRow>, index: Int, create: () -> KeyedLibraryRow
): KeyedLibraryRow {
    rows.get(index)?.let { return it }
    val row = create()
    return if (rows.compareAndSet(index, null, row)) row else rows.get(index)!!
}

private fun songIdentity(song: SongItem): String {
    val videoId = song.videoId.orEmpty()
    val file = song.path ?: song.data.orEmpty()
    return "song:${song.id}:${videoId.length}:$videoId:${file.length}:$file"
}

/** Counts primitive IDs without allocating map entries for every unique local song. */
private class LongOccurrences(size: Int) {
    private val capacity = if (size == 0) 2 else Integer.highestOneBit(size * 2 - 1).let { maxOf(2, it shl 1) }
    private val keys = LongArray(capacity)
    private val counts = IntArray(capacity)

    fun increment(key: Long) {
        val slot = slot(key)
        keys[slot] = key
        counts[slot]++
    }

    operator fun get(key: Long): Int = counts[slot(key)]

    private fun slot(key: Long): Int {
        var hash = key xor (key ushr 33)
        hash *= -49064778989728563L
        hash = hash xor (hash ushr 33)
        var slot = hash.toInt() and (capacity - 1)
        while (counts[slot] != 0 && keys[slot] != key) slot = (slot + 1) and (capacity - 1)
        return slot
    }
}

private fun durationHeader(durationMs: Long): String = when (durationMs / 60_000) {
    in Long.MIN_VALUE until 2L -> "Under 2 min"
    in 2L until 4L -> "2-4 min"
    in 4L until 6L -> "4-6 min"
    in 6L until 10L -> "6-10 min"
    else -> "Over 10 min"
}

private const val DAY_SECONDS = 86_400L
private const val SMALL_MATCH_LIMIT = 256
private val DATE_LIMITS = longArrayOf(1, 2, 7, 30, 365)
private val DATE_HEADERS = arrayOf("Today", "Yesterday", "This Week", "This Month", "This Year", "Older")

private object LibraryFilterBudgetExceeded : RuntimeException(null, null, false, false)
