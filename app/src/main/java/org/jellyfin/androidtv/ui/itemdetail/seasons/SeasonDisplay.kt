package org.jellyfin.androidtv.ui.itemdetail.seasons

import androidx.annotation.StringRes
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.data.showseasons.EpisodeInfo
import org.jellyfin.androidtv.data.showseasons.SeasonInfo
import org.jellyfin.androidtv.data.showseasons.ShowSeasons
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

// Personal fork: what the show page shows for a season or episode state. The server decides the state; these only
// map it to copy and a colour role. Ported from Sharkfin's SeasonDisplay.swift (and the web port); statuses are text
// plus a tint, with no icons. Results are string ids plus args so the logic needs no Android Context.

/** A string resource and its format args; the screen resolves it with `context.getString(id, *args)`. */
data class UiText(@StringRes val id: Int, val args: List<Any> = emptyList())

/** A colour role; the screen maps it to a theme colour. */
enum class Tint { Primary, Grey, Orange }

/** A season's mark in the season card. [text] is null for a state with no text (not on the server, unknown). */
data class MenuStatus(val text: UiText?, val tint: Tint)

/** The line under the season header. */
data class StatusLine(
	/** The bold part. */
	val title: UiText,
	/** The rest, after " · ". */
	val detail: UiText?,
	/** The button ("Get season 4", "Get missing 4"); null when the season can't be got. */
	val getLabel: UiText?,
)

/**
 * How an episode row looks. For an on-server (or unknown) episode the row is today's: [bottom] is null so the page
 * keeps its own run time and watched state.
 */
data class EpisodeRow(val muted: Boolean, val bottom: UiText?, val tint: Tint)

/** One choice in the dialog a click on a muted episode opens. */
sealed interface TapChoice {
	val title: UiText

	data class GetSeason(val number: Int) : TapChoice {
		override val title get() = UiText(R.string.season_get, listOf(number))
	}

	data object GetSeries : TapChoice {
		override val title get() = UiText(R.string.episode_get_series)
	}

	data object Cancel : TapChoice {
		override val title get() = UiText(R.string.episode_get_cancel)
	}

	/** Only a message, no action ("Downloading to your server"). */
	data class Note(override val title: UiText) : TapChoice
}

object SeasonDisplay {
	private const val NOT_ON_SERVER = "notOnServer"
	private const val REQUESTED = "requested"
	private const val DOWNLOADING = "downloading"
	private const val ON_SERVER = "onServer"
	private const val PARTLY = "partly"
	private const val COMING = "coming"
	private const val NOT_AIRED = "notAired"

	fun menuStatus(season: SeasonInfo): MenuStatus {
		val count = UiText(R.string.season_count_of, listOf(season.onServer, season.aired))
		return when (season.state) {
			NOT_ON_SERVER -> MenuStatus(null, Tint.Grey)
			REQUESTED -> MenuStatus(UiText(R.string.season_requested), Tint.Orange)
			DOWNLOADING -> MenuStatus(count, Tint.Orange)
			ON_SERVER -> MenuStatus(UiText(R.string.season_on_server), Tint.Primary)
			PARTLY -> MenuStatus(count, Tint.Grey)
			else -> MenuStatus(null, Tint.Grey)
		}
	}

	/** The season's status line; null when hidden (on the server, or a state this client doesn't know). */
	fun statusLine(season: SeasonInfo): StatusLine? = when (season.state) {
		NOT_ON_SERVER -> StatusLine(
			title = UiText(R.string.season_not_on_server),
			detail = episodeCount(season.total),
			getLabel = if (season.canGet) UiText(R.string.season_get, listOf(season.seasonNumber)) else null,
		)

		REQUESTED -> StatusLine(
			title = UiText(R.string.season_requested),
			detail = UiText(R.string.season_searching, listOf(season.seasonNumber)),
			getLabel = null,
		)

		DOWNLOADING -> StatusLine(
			title = UiText(R.string.season_downloading),
			detail = UiText(R.string.season_count_on_the_server, listOf(season.onServer, season.aired)),
			getLabel = null,
		)

		PARTLY -> StatusLine(
			title = UiText(R.string.season_count_on_your_server, listOf(season.onServer, season.aired)),
			detail = null,
			getLabel = if (season.canGet) {
				UiText(R.string.season_get_missing, listOf(maxOf(season.aired - season.onServer, 0)))
			} else null,
		)

		else -> null
	}

	private fun episodeCount(count: Int) =
		if (count == 1) UiText(R.string.season_episodes_one) else UiText(R.string.season_episodes_other, listOf(count))

	fun episodeRow(episode: EpisodeInfo, locale: Locale): EpisodeRow = when (episode.state) {
		NOT_ON_SERVER -> EpisodeRow(true, episode.runtimeMinutes?.let(::runtime), Tint.Grey)
		COMING -> EpisodeRow(true, UiText(R.string.episode_coming_soon), Tint.Orange)
		NOT_AIRED -> EpisodeRow(
			muted = true,
			bottom = episode.airDate?.let { airsText(it, locale) } ?: UiText(R.string.episode_not_aired),
			tint = Tint.Grey,
		)

		else -> EpisodeRow(false, null, Tint.Primary)
	}

	private fun runtime(minutes: Int): UiText = when {
		minutes < 60 -> UiText(R.string.episode_runtime_minutes, listOf(minutes))
		minutes % 60 == 0 -> UiText(R.string.episode_runtime_hours, listOf(minutes / 60))
		else -> UiText(R.string.episode_runtime_hours_minutes, listOf(minutes / 60, minutes % 60))
	}

	/** "Airs Mar 3" from a `yyyy-MM-dd` date (anything after the date is ignored); null when it doesn't parse. */
	private fun airsText(airDate: String, locale: Locale): UiText? {
		val date = try {
			LocalDate.parse(airDate.take(10))
		} catch (_: DateTimeParseException) {
			return null
		}
		// A calendar date has no zone, so format the date itself: nothing can shift it a day.
		return UiText(R.string.episode_airs, listOf(DateTimeFormatter.ofPattern("MMM d", locale).format(date)))
	}

	/**
	 * The question before Get series: "Get season 4?" when one season would be got, "Get all N seasons?" when none of
	 * the show is on the server yet, "Get N missing seasons?" when some of it is. N is the server's count.
	 */
	fun getSeriesConfirmation(show: ShowSeasons): UiText {
		val gettable = show.seasons.filter { it.canGet }
		val count = if (show.getSeriesSeasonCount > 0) show.getSeriesSeasonCount else gettable.size
		if (count == 1 && gettable.size == 1) {
			return UiText(R.string.series_get_confirm_season, listOf(gettable.single().seasonNumber))
		}
		val someOnServer = show.seasons.any { it.onServer > 0 }
		return UiText(
			if (someOnServer) R.string.series_get_confirm_missing else R.string.series_get_confirm_all,
			listOf(count),
		)
	}

	/**
	 * What a click on the episode offers: for one not on the server, "Get season N" (when the season can be got), "Get
	 * the whole series" (when [canGetSeries]) and "Cancel", or nothing when neither can be got; for a coming one a note;
	 * otherwise nothing (an episode on the server plays; one not aired does nothing).
	 */
	fun tapChoices(episode: EpisodeInfo, season: SeasonInfo, canGetSeries: Boolean): List<TapChoice> =
		when (episode.state) {
			NOT_ON_SERVER -> {
				val gets = buildList {
					if (season.canGet) add(TapChoice.GetSeason(season.seasonNumber))
					if (canGetSeries) add(TapChoice.GetSeries)
				}
				if (gets.isEmpty()) emptyList() else gets + TapChoice.Cancel
			}

			COMING -> listOf(TapChoice.Note(UiText(R.string.episode_downloading_note)))
			else -> emptyList()
		}

	/**
	 * The season to open on: [requested] when that season is listed; else the lowest season >= 1 with episodes on the
	 * server; else the lowest season >= 1; else the first listed (specials only); null with no seasons.
	 */
	fun defaultSeasonNumber(show: ShowSeasons, requested: Int?): Int? {
		val numbers = show.seasons.map { it.seasonNumber }
		if (numbers.isEmpty()) return null
		if (requested != null && requested in numbers) return requested
		val regular = show.seasons.filter { it.seasonNumber >= 1 }
		return regular.filter { it.onServer > 0 }.minOfOrNull { it.seasonNumber }
			?: regular.minOfOrNull { it.seasonNumber }
			?: numbers.first()
	}
}
