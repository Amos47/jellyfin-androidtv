package org.jellyfin.androidtv.ui.itemdetail.seasons

import org.jellyfin.androidtv.data.showseasons.EpisodeInfo
import org.jellyfin.androidtv.data.showseasons.SeasonInfo
import org.jellyfin.androidtv.data.showseasons.ShowSeasons
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.serializer.toUUIDOrNull
import java.util.Locale
import java.util.UUID

// Personal fork: what the series page's Seasons and Episodes rows show, from the server's FullSeasons answer. Plain
// Kotlin so it can be tested; SeasonsRows.kt puts it on the page.

/** A card in the Seasons row. */
data class SeasonItem(val season: SeasonInfo, val status: MenuStatus)

/** A card in the Episodes row. */
sealed interface EpisodesRowItem

/** The selected season's status ("Not on your server · 22 episodes", "Get season 4"); first in the row. */
data class StatusItem(val season: SeasonInfo, val line: StatusLine) : EpisodesRowItem

/** An episode in the library: today's episode card, which plays and opens as before. */
data class LibraryEpisode(val item: BaseItemDto) : EpisodesRowItem

/** An episode the library doesn't have (or didn't return): a card from the server's still, dimmed when [row] is muted. */
data class MissingEpisode(val episode: EpisodeInfo, val season: SeasonInfo, val row: EpisodeRow) : EpisodesRowItem

data class SeasonsRowModel(
	/** The season the Episodes row shows; null when the show has no seasons. */
	val selectedSeason: Int?,
	val seasons: List<SeasonItem>,
	val episodes: List<EpisodesRowItem>,
) {
	/** Where [selectedSeason] is in [seasons] (0 when it isn't), so D-pad focus enters the Seasons row on it. */
	val selectedSeasonIndex: Int
		get() = seasons.indexOfFirst { it.season.seasonNumber == selectedSeason }.coerceAtLeast(0)

	/** Whether the page shows the Episodes row: not for a season with no episodes and no status line (nothing to show). */
	val showsEpisodesRow: Boolean
		get() = episodes.isNotEmpty()

	companion object {
		/**
		 * The rows for [show] with [selectedSeason] (or the default season when that one isn't listed) open. Null when
		 * the server didn't answer, so the page keeps its stock rows. [libraryEpisodesById] is keyed by [libraryKey].
		 */
		fun build(
			show: ShowSeasons?,
			libraryEpisodesById: Map<String, BaseItemDto>,
			selectedSeason: Int?,
			locale: Locale = Locale.getDefault(),
		): SeasonsRowModel? {
			if (show == null) return null

			val selected = SeasonDisplay.defaultSeasonNumber(show, selectedSeason)
			val season = show.seasons.firstOrNull { it.seasonNumber == selected }
			val episodes = buildList {
				if (season == null) return@buildList
				SeasonDisplay.statusLine(season)?.let { add(StatusItem(season, it)) }
				season.episodes.forEach { episode ->
					val item = episode.libraryItem(libraryEpisodesById)
					add(item?.let(::LibraryEpisode) ?: MissingEpisode(episode, season, SeasonDisplay.episodeRow(episode, locale)))
				}
			}

			return SeasonsRowModel(
				selectedSeason = selected,
				seasons = show.seasons.map { SeasonItem(it, SeasonDisplay.menuStatus(it)) },
				episodes = episodes,
			)
		}

		private fun EpisodeInfo.libraryItem(library: Map<String, BaseItemDto>): BaseItemDto? =
			if (state == ON_SERVER) itemId?.let { library[libraryKey(it)] } else null
	}
}

/**
 * What makes two Episodes row cards the same card across a reload: the status card is always the same one, and an
 * episode is the same by its number, whether it is missing, coming or now in the library. A reload then changes cards in
 * place instead of replacing them, so focus stays where it was.
 */
fun episodesRowKey(item: EpisodesRowItem): Any = when (item) {
	is StatusItem -> "status"
	is LibraryEpisode -> item.item.indexNumber?.let { "episode $it" } ?: "item ${item.item.id}"
	is MissingEpisode -> item.episode.episodeNumber?.let { "episode $it" } ?: "missing ${item.episode.name}"
}

/**
 * After a reload: where focus goes when it was on the status card [focused] and that card now offers a Get it didn't
 * before (a poll turned "Requested" into "Get season 4"). OK on the card would then send a Get the user never saw
 * appear, so focus moves to the first episode card in [episodes] (its index); null to leave focus where it is (no
 * such change, or no episode card to go to).
 */
fun focusAfterStatusChange(focused: StatusItem?, episodes: List<EpisodesRowItem>): Int? {
	if (focused == null || focused.line.getLabel != null) return null
	val status = episodes.firstOrNull { it is StatusItem } as? StatusItem ?: return null
	if (status.season.seasonNumber != focused.season.seasonNumber || status.line.getLabel == null) return null
	return episodes.indexOfFirst { it !is StatusItem }.takeIf { it >= 0 }
}

/** The key the server's `ItemId` (32 hex characters) and a library id share: no dashes, lower case. */
fun libraryKey(id: String): String = id.replace("-", "").lowercase(Locale.ROOT)

fun libraryKey(id: UUID): String = libraryKey(id.toString())

/** [items] keyed by [libraryKey], to match the server's episode `ItemId`s. */
fun libraryEpisodesById(items: List<BaseItemDto>): Map<String, BaseItemDto> = items.associateBy { libraryKey(it.id) }

/** The on-server episodes of [show] that [libraryEpisodesById] doesn't have, to fetch by id. */
fun missingLibraryEpisodeIds(show: ShowSeasons, libraryEpisodesById: Map<String, BaseItemDto>): List<UUID> =
	show.seasons.asSequence()
		.flatMap { it.episodes }
		.filter { it.state == ON_SERVER }
		.mapNotNull { it.itemId }
		.filter { libraryKey(it) !in libraryEpisodesById }
		.mapNotNull { it.toUUIDOrNull() }
		.distinct()
		.toList()

private const val ON_SERVER = "onServer"

/**
 * Personal fork: a page rebuild clears the rows, so a FullSeasons load only lands on the page that started it. Each
 * [start] makes the loads before it stale.
 */
class SeasonsLoadGuard {
	private var generation = 0

	fun start(): Int = ++generation

	fun isCurrent(load: Int): Boolean = load == generation

	/** Makes the running load stale (the page is rebuilding without one). */
	fun invalidate() {
		generation++
	}
}

/**
 * Personal fork: the library refresh asked for on Back from playback (watched marks and progress). It stays pending
 * until a reload that took it lands, so a poll or a Get's reload that supersedes the playback one still refreshes the
 * library. A reload [take]s it as it starts and calls [landed] with what it took once it has updated the rows; a reload
 * whose library episodes failed to load leaves it pending, so the next one tries again.
 */
class PendingLibraryRefresh {
	private var requested = 0
	private var done = 0

	fun request() {
		requested++
	}

	/** What a starting reload covers; null when no refresh is pending. */
	fun take(): Int? = requested.takeIf { it != done }

	/** The reload that [take]s [taken] landed: those requests are done (when [libraryLoaded]), later ones stay pending. */
	fun landed(taken: Int?, libraryLoaded: Boolean) {
		if (libraryLoaded && taken != null && taken > done) done = taken
	}
}

/**
 * Personal fork: the season each series page last showed, kept by the page (FullDetailsFragment), which outlives its
 * rows: Back from an episode rebuilds the rows, and they open on this season again instead of the default.
 */
class RememberedSeasons {
	private val bySeries = mutableMapOf<UUID, Int>()

	operator fun get(seriesId: UUID): Int? = bySeries[seriesId]

	fun remember(seriesId: UUID, seasonNumber: Int?) {
		if (seasonNumber == null) bySeries.remove(seriesId) else bySeries[seriesId] = seasonNumber
	}
}

/** Where the Seasons and Episodes rows go: after Next up when it is on the page, else right below the details row. */
fun seasonsRowsIndex(nextUpIndex: Int, detailsIndex: Int): Int =
	if (nextUpIndex >= 0) nextUpIndex + 1 else detailsIndex + 1
