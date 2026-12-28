package eu.kanade.tachiyomi.extension.ja.asmrone

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList

internal class TagFilter : Filter.Text("Tag")

internal class VoiceActorFilter : Filter.Text("Voice actor")

internal class CircleFilter : Filter.Text("Circle")

private enum class AgeCategory(val label: String, val query: String?) {
    ANY("All ages", null),
    GENERAL("General", "general"),
    R15("R15", "r15"),
    ADULT("Adult", "adult"),
}

internal class AgeFilter :
    Filter.Select<String>(
        "Age rating",
        AgeCategory.entries.map { it.label }.toTypedArray(),
    ) {
    val query: String? get() = AgeCategory.entries[state].query
}

private enum class SortField(val label: String, val order: String) {
    RELEASE_DATE("Release date", "release"),
    DATE_ADDED("Date added", "create_date"),
    RATING("Rating", "rate_average_2dp"),
    DOWNLOADS("Downloads", "dl_count"),
    PRICE("Price", "price"),
    REVIEWS("Reviews", "review_count"),
    WORK_ID("Work ID", "id"),
}

internal class SortFilter :
    Filter.Sort(
        "Sort",
        SortField.entries.map { it.label }.toTypedArray(),
        Selection(0, false),
    ) {
    val order: String get() = SortField.entries[state?.index ?: 0].order
    val ascending: Boolean get() = state?.ascending ?: false
}

internal fun filterList() = FilterList(
    Filter.Header("Filter values use exact names shown on the site"),
    TagFilter(),
    VoiceActorFilter(),
    CircleFilter(),
    AgeFilter(),
    SortFilter(),
)
