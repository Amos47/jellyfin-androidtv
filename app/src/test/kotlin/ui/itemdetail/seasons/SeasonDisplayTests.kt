package org.jellyfin.androidtv.ui.itemdetail.seasons

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.data.showseasons.EpisodeInfo
import org.jellyfin.androidtv.data.showseasons.SeasonInfo
import org.jellyfin.androidtv.data.showseasons.ShowSeasons
import java.util.Locale

class SeasonDisplayTests : FunSpec({
	val en = Locale.US

	fun season(
		state: String,
		number: Int = 4,
		onServer: Int = 0,
		aired: Int = 22,
		total: Int = 22,
		canGet: Boolean = false,
	) = SeasonInfo(
		seasonNumber = number,
		name = "Season $number",
		state = state,
		onServer = onServer,
		aired = aired,
		total = total,
		canGet = canGet,
	)

	fun episode(state: String, airDate: String? = null, runtime: Int? = null) = EpisodeInfo(
		seasonNumber = 4,
		episodeNumber = 1,
		name = "E",
		airDate = airDate,
		runtimeMinutes = runtime,
		state = state,
	)

	fun show(seasons: List<SeasonInfo>, count: Int = 0) =
		ShowSeasons(canGetSeries = true, getSeriesSeasonCount = count, seasons = seasons)

	fun text(id: Int, vararg args: Any) = UiText(id, args.toList())

	context("menuStatus") {
		test("notOnServer") {
			SeasonDisplay.menuStatus(season("notOnServer", canGet = true)) shouldBe MenuStatus(null, Tint.Grey)
		}
		test("requested") {
			SeasonDisplay.menuStatus(season("requested")) shouldBe
				MenuStatus(text(R.string.season_requested), Tint.Orange)
		}
		test("downloading") {
			SeasonDisplay.menuStatus(season("downloading", onServer = 9)) shouldBe
				MenuStatus(text(R.string.season_count_of, 9, 22), Tint.Orange)
		}
		test("onServer") {
			SeasonDisplay.menuStatus(season("onServer", onServer = 22)) shouldBe
				MenuStatus(text(R.string.season_on_server), Tint.Primary)
		}
		test("partly") {
			SeasonDisplay.menuStatus(season("partly", onServer = 18)) shouldBe
				MenuStatus(text(R.string.season_count_of, 18, 22), Tint.Grey)
		}
		test("unknown state has no text") {
			SeasonDisplay.menuStatus(season("mystery")) shouldBe MenuStatus(null, Tint.Grey)
		}
	}

	context("statusLine") {
		test("notOnServer with Get season 4") {
			SeasonDisplay.statusLine(season("notOnServer", canGet = true)) shouldBe StatusLine(
				title = text(R.string.season_not_on_server),
				detail = text(R.string.season_episodes_other, 22),
				getLabel = text(R.string.season_get, 4),
			)
		}
		test("notOnServer cannot get has no button") {
			SeasonDisplay.statusLine(season("notOnServer", canGet = false))!!.getLabel shouldBe null
		}
		test("requested") {
			SeasonDisplay.statusLine(season("requested")) shouldBe StatusLine(
				title = text(R.string.season_requested),
				detail = text(R.string.season_searching, 4),
				getLabel = null,
			)
		}
		test("downloading is 9 of 22") {
			SeasonDisplay.statusLine(season("downloading", onServer = 9)) shouldBe StatusLine(
				title = text(R.string.season_downloading),
				detail = text(R.string.season_count_on_the_server, 9, 22),
				getLabel = null,
			)
		}
		test("onServer is hidden") {
			SeasonDisplay.statusLine(season("onServer", onServer = 22)) shouldBe null
		}
		test("unknown state is hidden") {
			SeasonDisplay.statusLine(season("mystery")) shouldBe null
		}
		test("partly with Get missing 4") {
			SeasonDisplay.statusLine(season("partly", onServer = 18, canGet = true)) shouldBe StatusLine(
				title = text(R.string.season_count_on_your_server, 18, 22),
				detail = null,
				getLabel = text(R.string.season_get_missing, 4),
			)
		}
		test("partly cannot get has no button") {
			SeasonDisplay.statusLine(season("partly", onServer = 18, canGet = false))!!.getLabel shouldBe null
		}
		test("singular episode") {
			SeasonDisplay.statusLine(season("notOnServer", aired = 1, total = 1))!!.detail shouldBe
				text(R.string.season_episodes_one)
		}
		test("Get missing never goes negative") {
			SeasonDisplay.statusLine(season("partly", onServer = 25, canGet = true))!!.getLabel shouldBe
				text(R.string.season_get_missing, 0)
		}
	}

	context("episodeRow") {
		test("notOnServer is muted with runtime") {
			SeasonDisplay.episodeRow(episode("notOnServer", runtime = 23), en) shouldBe
				EpisodeRow(true, text(R.string.episode_runtime_minutes, 23), Tint.Grey)
		}
		test("notOnServer without runtime has no bottom text") {
			SeasonDisplay.episodeRow(episode("notOnServer"), en).bottom shouldBe null
		}
		test("formats runtimes over an hour") {
			SeasonDisplay.episodeRow(episode("notOnServer", runtime = 60), en).bottom shouldBe
				text(R.string.episode_runtime_hours, 1)
			SeasonDisplay.episodeRow(episode("notOnServer", runtime = 65), en).bottom shouldBe
				text(R.string.episode_runtime_hours_minutes, 1, 5)
		}
		test("coming shows Coming soon in orange") {
			SeasonDisplay.episodeRow(episode("coming"), en) shouldBe
				EpisodeRow(true, text(R.string.episode_coming_soon), Tint.Orange)
		}
		test("notAired shows the air date") {
			SeasonDisplay.episodeRow(episode("notAired", airDate = "2027-03-03"), en) shouldBe
				EpisodeRow(true, text(R.string.episode_airs, "Mar 3"), Tint.Grey)
		}
		test("notAired with no or bad date") {
			SeasonDisplay.episodeRow(episode("notAired"), en).bottom shouldBe text(R.string.episode_not_aired)
			SeasonDisplay.episodeRow(episode("notAired", airDate = "soon"), en).bottom shouldBe
				text(R.string.episode_not_aired)
			SeasonDisplay.episodeRow(episode("notAired", airDate = "2027-13-45"), en).bottom shouldBe
				text(R.string.episode_not_aired)
		}
		test("onServer is not muted; the app keeps today's row") {
			SeasonDisplay.episodeRow(episode("onServer", runtime = 23), en) shouldBe EpisodeRow(false, null, Tint.Primary)
		}
		test("unknown state is unmuted") {
			SeasonDisplay.episodeRow(episode("mystery"), en) shouldBe EpisodeRow(false, null, Tint.Primary)
		}
	}

	context("tapChoices") {
		test("notOnServer offers Get season, Get series, Cancel") {
			val choices = SeasonDisplay.tapChoices(episode("notOnServer"), season("notOnServer", canGet = true), true)
			choices shouldBe listOf(TapChoice.GetSeason(4), TapChoice.GetSeries, TapChoice.Cancel)
			choices.map { it.title } shouldBe listOf(
				text(R.string.season_get, 4),
				text(R.string.episode_get_series),
				text(R.string.episode_get_cancel),
			)
		}
		test("season not gettable offers no Get season") {
			SeasonDisplay.tapChoices(episode("notOnServer"), season("notOnServer"), true) shouldBe
				listOf(TapChoice.GetSeries, TapChoice.Cancel)
		}
		test("series not gettable") {
			SeasonDisplay.tapChoices(episode("notOnServer"), season("notOnServer", canGet = true), false) shouldBe
				listOf(TapChoice.GetSeason(4), TapChoice.Cancel)
		}
		test("nothing gettable offers nothing") {
			SeasonDisplay.tapChoices(episode("notOnServer"), season("notOnServer"), false) shouldBe emptyList()
		}
		test("coming is a note") {
			val choices = SeasonDisplay.tapChoices(episode("coming"), season("requested"), true)
			choices shouldBe listOf(TapChoice.Note(text(R.string.episode_downloading_note)))
			choices.single().title shouldBe text(R.string.episode_downloading_note)
		}
		test("notAired, onServer and unknown have no choices") {
			SeasonDisplay.tapChoices(episode("notAired"), season("notOnServer"), true) shouldBe emptyList()
			SeasonDisplay.tapChoices(episode("onServer"), season("onServer"), true) shouldBe emptyList()
			SeasonDisplay.tapChoices(episode("mystery"), season("onServer"), true) shouldBe emptyList()
		}
	}

	context("getSeriesConfirmation") {
		test("one gettable season names it") {
			SeasonDisplay.getSeriesConfirmation(show(listOf(season("notOnServer", canGet = true)), count = 1)) shouldBe
				text(R.string.series_get_confirm_season, 4)
		}
		test("none on the server gets all") {
			val seasons = (1..5).map { season("notOnServer", number = it, canGet = true) }
			SeasonDisplay.getSeriesConfirmation(show(seasons, count = 5)) shouldBe text(R.string.series_get_confirm_all, 5)
		}
		test("some on the server gets missing") {
			val seasons = listOf(season("onServer", number = 1, onServer = 10)) +
				(2..4).map { season("notOnServer", number = it, canGet = true) }
			SeasonDisplay.getSeriesConfirmation(show(seasons, count = 3)) shouldBe
				text(R.string.series_get_confirm_missing, 3)
		}
		test("falls back to the gettable count") {
			val seasons = (1..2).map { season("notOnServer", number = it, canGet = true) }
			SeasonDisplay.getSeriesConfirmation(show(seasons)) shouldBe text(R.string.series_get_confirm_all, 2)
		}
	}

	context("defaultSeasonNumber") {
		fun s(number: Int, onServer: Int = 0) = season("partly", number = number, onServer = onServer)

		test("uses the requested season when listed") {
			SeasonDisplay.defaultSeasonNumber(show(listOf(s(0), s(1, 5), s(4))), 4) shouldBe 4
		}
		test("falls back when the requested season is not listed") {
			SeasonDisplay.defaultSeasonNumber(show(listOf(s(0), s(1), s(2, 3))), 99) shouldBe 2
		}
		test("lowest season with episodes on the server, skipping specials") {
			SeasonDisplay.defaultSeasonNumber(show(listOf(s(0, 2), s(3, 1), s(2, 4))), null) shouldBe 2
		}
		test("lowest season >= 1 when none on the server") {
			SeasonDisplay.defaultSeasonNumber(show(listOf(s(0), s(3), s(2))), null) shouldBe 2
		}
		test("specials only gives 0") {
			SeasonDisplay.defaultSeasonNumber(show(listOf(s(0, 2))), null) shouldBe 0
		}
		test("no seasons gives null") {
			SeasonDisplay.defaultSeasonNumber(show(emptyList()), null) shouldBe null
		}
	}
})
