package org.jellyfin.androidtv.ui.itemdetail.seasons

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.data.showseasons.EpisodeInfo
import org.jellyfin.androidtv.data.showseasons.SeasonInfo
import org.jellyfin.androidtv.data.showseasons.ShowSeasons
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.UserItemDataDto
import java.util.Locale
import java.util.UUID

class SeasonsRowModelTests : FunSpec({
	val en = Locale.US

	fun libraryItem(id: UUID = UUID.randomUUID()) = BaseItemDto(id = id, type = BaseItemKind.EPISODE)

	fun episode(number: Int, state: String, itemId: String? = null, season: Int = 4) = EpisodeInfo(
		seasonNumber = season,
		episodeNumber = number,
		name = "Episode $number",
		itemId = itemId,
		state = state,
	)

	fun season(
		number: Int,
		state: String,
		episodes: List<EpisodeInfo> = emptyList(),
		onServer: Int = 0,
		canGet: Boolean = false,
	) = SeasonInfo(
		seasonNumber = number,
		name = "Season $number",
		state = state,
		onServer = onServer,
		aired = episodes.size,
		total = episodes.size,
		canGet = canGet,
		episodes = episodes,
	)

	test("A null show has no model, so the page keeps the stock rows") {
		SeasonsRowModel.build(null, emptyMap(), null, en) shouldBe null
	}

	test("An owned show has no status card and no dimmed cards") {
		val items = (1..3).map { libraryItem() }
		val show = ShowSeasons(
			seasons = listOf(
				season(1, "onServer", items.mapIndexed { i, item -> episode(i + 1, "onServer", item.id.toServerKey()) }, onServer = 3),
			),
		)

		val model = SeasonsRowModel.build(show, libraryEpisodesById(items), null, en)!!

		model.selectedSeason shouldBe 1
		model.seasons.map { it.season.seasonNumber } shouldContainExactly listOf(1)
		model.seasons.single().status shouldBe SeasonDisplay.menuStatus(show.seasons.single())
		model.episodes shouldContainExactly items.map { LibraryEpisode(it) }
	}

	test("A missing season starts with a status card reading Get season 4, then dimmed cards in order") {
		val episodes = (1..3).map { episode(it, "notOnServer") }
		val show = ShowSeasons(
			canGetSeries = true,
			seasons = listOf(
				season(3, "onServer", onServer = 10),
				season(4, "notOnServer", episodes, canGet = true),
			),
		)

		val model = SeasonsRowModel.build(show, emptyMap(), 4, en)!!

		model.selectedSeason shouldBe 4
		val status = model.episodes.first().shouldBeInstanceOf<StatusItem>()
		status.season.seasonNumber shouldBe 4
		status.line.getLabel shouldBe UiText(R.string.season_get, listOf(4))
		model.episodes.drop(1).map { (it as MissingEpisode).episode.episodeNumber } shouldContainExactly listOf(1, 2, 3)
		(model.episodes[1] as MissingEpisode).row shouldBe SeasonDisplay.episodeRow(episodes.first(), en)
	}

	test("Library and missing episodes interleave by number in server order") {
		val e1 = libraryItem()
		val e3 = libraryItem()
		val show = ShowSeasons(
			seasons = listOf(
				season(
					1, "partly",
					listOf(
						episode(1, "onServer", e1.id.toServerKey(), season = 1),
						episode(2, "notOnServer", season = 1),
						episode(3, "onServer", e3.id.toServerKey(), season = 1),
						episode(4, "notAired", season = 1),
					),
					onServer = 2,
					canGet = true,
				),
			),
		)

		val model = SeasonsRowModel.build(show, libraryEpisodesById(listOf(e1, e3)), null, en)!!

		model.episodes[0].shouldBeInstanceOf<StatusItem>()
		model.episodes.drop(1).map {
			when (it) {
				is LibraryEpisode -> "library ${it.item.id}"
				is MissingEpisode -> "missing ${it.episode.episodeNumber}"
				is StatusItem -> "status"
			}
		} shouldContainExactly listOf("library ${e1.id}", "missing 2", "library ${e3.id}", "missing 4")
	}

	test("Server item ids match the library with or without dashes and in any case") {
		val item = libraryItem()
		val dashed = item.id.toString().uppercase()
		val show = ShowSeasons(seasons = listOf(season(1, "onServer", listOf(episode(1, "onServer", dashed, 1)), onServer = 1)))

		SeasonsRowModel.build(show, libraryEpisodesById(listOf(item)), null, en)!!.episodes shouldContainExactly
			listOf(LibraryEpisode(item))
	}

	test("An on-server episode the library didn't return shows as a card that isn't dimmed") {
		val episode = episode(1, "onServer", UUID.randomUUID().toServerKey(), 1)
		val show = ShowSeasons(seasons = listOf(season(1, "onServer", listOf(episode), onServer = 1)))

		val missing = SeasonsRowModel.build(show, emptyMap(), null, en)!!.episodes.single()

		missing.shouldBeInstanceOf<MissingEpisode>().row.muted shouldBe false
	}

	test("The selected season falls back to the default when the asked one isn't listed") {
		val show = ShowSeasons(seasons = listOf(season(1, "notOnServer"), season(2, "onServer", onServer = 4)))

		SeasonsRowModel.build(show, emptyMap(), 9, en)!!.selectedSeason shouldBe 2
		SeasonsRowModel.build(show, emptyMap(), 1, en)!!.selectedSeason shouldBe 1
	}

	test("A show with no seasons has an empty model") {
		val model = SeasonsRowModel.build(ShowSeasons(), emptyMap(), null, en)!!

		model.selectedSeason shouldBe null
		model.seasons.shouldBeEmpty()
		model.episodes.shouldBeEmpty()
	}

	test("Library ids to fetch by id are the on-server episodes the series list didn't return") {
		val known = libraryItem()
		val unknown = UUID.randomUUID()
		val show = ShowSeasons(
			seasons = listOf(
				season(
					1, "partly",
					listOf(
						episode(1, "onServer", known.id.toServerKey(), 1),
						episode(2, "onServer", unknown.toServerKey(), 1),
						episode(3, "notOnServer", season = 1),
					),
				),
			),
		)

		missingLibraryEpisodeIds(show, libraryEpisodesById(listOf(known))) shouldContainExactly listOf(unknown)
	}

	test("The Seasons row opens on the selected season, so D-pad focus enters it there") {
		val show = ShowSeasons(
			seasons = listOf(season(1, "notOnServer"), season(2, "onServer", onServer = 4), season(3, "notOnServer")),
		)

		SeasonsRowModel.build(show, emptyMap(), null, en)!!.selectedSeasonIndex shouldBe 1
		SeasonsRowModel.build(show, emptyMap(), 3, en)!!.selectedSeasonIndex shouldBe 2
		SeasonsRowModel.build(ShowSeasons(), emptyMap(), null, en)!!.selectedSeasonIndex shouldBe 0
	}

	test("Back on the page, the rows open on the season remembered for that series") {
		val show = ShowSeasons(
			seasons = listOf(season(1, "notOnServer"), season(2, "onServer", onServer = 4), season(3, "notOnServer")),
		)
		val office = UUID.randomUUID()
		val other = UUID.randomUUID()
		val remembered = RememberedSeasons()
		remembered[office] shouldBe null
		remembered.remember(office, 3)

		val model = SeasonsRowModel.build(show, emptyMap(), remembered[office], en)!!
		model.selectedSeason shouldBe 3
		model.selectedSeasonIndex shouldBe 2
		model.episodes.first().shouldBeInstanceOf<StatusItem>().season.seasonNumber shouldBe 3

		// Another series opens on its default; a remembered season the server no longer lists falls back too
		SeasonsRowModel.build(show, emptyMap(), remembered[other], en)!!.selectedSeason shouldBe 2
		remembered.remember(office, 9)
		SeasonsRowModel.build(show, emptyMap(), remembered[office], en)!!.selectedSeason shouldBe 2
	}

	test("A season with no episodes and no status line has no Episodes row") {
		val show = ShowSeasons(
			seasons = listOf(season(1, "onServer"), season(2, "notOnServer", canGet = true)),
		)

		SeasonsRowModel.build(show, emptyMap(), 1, en)!!.showsEpisodesRow shouldBe false
		// The status card alone still makes a row ("Get season 2")
		SeasonsRowModel.build(show, emptyMap(), 2, en)!!.showsEpisodesRow shouldBe true
	}

	test("Library cards are kept across reloads, and replaced when the episode changed (watched after playback)") {
		val cards = LibraryRowItems()
		val episode = libraryItem().copy(indexNumber = 1)
		val first = cards[episode]

		cards[episode.copy()] shouldBeSameInstanceAs first
		val watched = episode.copy(userData = UserItemDataDto(played = true, playbackPositionTicks = 0, playCount = 1,
			isFavorite = false, key = "k", itemId = episode.id))
		val updated = cards[watched]
		(updated === first) shouldBe false
		updated.baseItem shouldBe watched
		updated.showLastPlayed shouldBe true
		cards[watched] shouldBeSameInstanceAs updated
	}

	context("episodesRowKey") {
		val missing = MissingEpisode(episode(2, "notOnServer"), season(4, "notOnServer"), EpisodeRow(true, null, Tint.Grey))

		test("A reload keeps each card's identity, so focus stays on the same card") {
			val coming = missing.copy(episode = episode(2, "coming"), row = EpisodeRow(true, null, Tint.Orange))
			val arrived = LibraryEpisode(libraryItem().copy(indexNumber = 2))
			val status = StatusItem(season(4, "notOnServer"), StatusLine(UiText(R.string.season_not_on_server), null, null))
			val downloading = StatusItem(season(4, "downloading"), StatusLine(UiText(R.string.season_downloading), null, null))

			episodesRowKey(coming) shouldBe episodesRowKey(missing)
			episodesRowKey(arrived) shouldBe episodesRowKey(missing)
			episodesRowKey(downloading) shouldBe episodesRowKey(status)
		}

		test("Different episodes are different cards") {
			val other = missing.copy(episode = episode(3, "notOnServer"))
			val unnumbered = LibraryEpisode(libraryItem())

			(episodesRowKey(other) == episodesRowKey(missing)) shouldBe false
			(episodesRowKey(unnumbered) == episodesRowKey(missing)) shouldBe false
			(episodesRowKey(unnumbered) == episodesRowKey(LibraryEpisode(libraryItem()))) shouldBe false
		}
	}

	context("SeasonsLoadGuard") {
		test("A load started before a rebuild is stale") {
			val guard = SeasonsLoadGuard()
			val first = guard.start()
			val second = guard.start()

			guard.isCurrent(first) shouldBe false
			guard.isCurrent(second) shouldBe true
		}

		test("Invalidating drops the running load") {
			val guard = SeasonsLoadGuard()
			val load = guard.start()
			guard.invalidate()

			guard.isCurrent(load) shouldBe false
		}
	}

	context("PendingLibraryRefresh") {
		test("nothing is pending until playback asks for it") {
			PendingLibraryRefresh().take() shouldBe null
		}

		test("the reload that lands after the request uses it, and the next one doesn't") {
			val refresh = PendingLibraryRefresh()
			refresh.request()

			val taken = refresh.take()
			taken shouldNotBe null
			refresh.landed(taken, libraryLoaded = true)

			refresh.take() shouldBe null
		}

		test("an overlapping reload that supersedes the watched refresh still uses it") {
			val refresh = PendingLibraryRefresh()
			refresh.request()
			val afterPlayback = refresh.take()
			// A poll or a Get's reload starts before the playback one lands, which never does
			val poll = refresh.take()

			poll shouldNotBe null
			refresh.landed(poll, libraryLoaded = true)
			refresh.take() shouldBe null
			refresh.landed(afterPlayback, libraryLoaded = true)
			refresh.take() shouldBe null
		}

		test("a request made while a reload is in flight is kept for the next one") {
			val refresh = PendingLibraryRefresh()
			refresh.request()
			val first = refresh.take()
			refresh.request()
			refresh.landed(first, libraryLoaded = true)

			refresh.take() shouldNotBe null
		}

		test("a reload whose library episodes failed to load leaves the refresh pending") {
			val refresh = PendingLibraryRefresh()
			refresh.request()
			val taken = refresh.take()
			refresh.landed(taken, libraryLoaded = false)

			refresh.take() shouldNotBe null
		}

		test("a reload that took nothing clears nothing") {
			val refresh = PendingLibraryRefresh()
			val poll = refresh.take()
			refresh.request()
			refresh.landed(poll, libraryLoaded = true)

			refresh.take() shouldNotBe null
		}
	}

	context("seasonsRowsIndex") {
		test("The rows go after Next up when it is on the page") {
			seasonsRowsIndex(nextUpIndex = 1, detailsIndex = 0) shouldBe 2
		}

		test("Without Next up they go right below the details row") {
			seasonsRowsIndex(nextUpIndex = -1, detailsIndex = 0) shouldBe 1
		}
	}
})

private fun UUID.toServerKey() = toString().replace("-", "")
