package org.jellyfin.androidtv.data.showseasons

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.data.homerows.FakeHomeRowsTransport
import org.jellyfin.androidtv.data.homerows.HomeRowsHttpResult
import java.io.IOException
import java.util.UUID

class ShowSeasonsApiTests : FunSpec({
	val seriesId = UUID.fromString("11111111-2222-3333-4444-555555555555")

	val example = """
		{"SeriesTmdbId":456,"CanGetSeries":true,"GetSeriesSeasonCount":1,"Extra":"ignored","Seasons":[
		{"SeasonNumber":3,"Name":"Season 3","State":"onServer","OnServer":22,"Aired":22,"Total":22,"CanGet":false,
		"Episodes":[{"SeasonNumber":3,"EpisodeNumber":1,"Name":"Homer's Odyssey","Overview":"x","AirDate":"1990-01-21",
		"RuntimeMinutes":23,"StillUrl":"https://image.tmdb.org/t/p/w300/abc.jpg","ItemId":"0f8fad5bd9cb469fa16570867728950e","State":"onServer"}]},
		{"SeasonNumber":4,"Name":"Season 4","State":"notOnServer","OnServer":0,"Aired":22,"Total":22,"CanGet":true,
		"Episodes":[{"SeasonNumber":4,"EpisodeNumber":1,"Name":"Kamp Krusty","State":"notOnServer"}]},
		{"SeasonNumber":5,"State":"downloading","OnServer":9,"Aired":22,"Total":22,"CanGet":false,
		"Episodes":[{"SeasonNumber":5,"EpisodeNumber":10,"State":"coming"}]}]}
	""".trimIndent()

	test("full seasons decode the documented page") {
		val transport = FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(200, example) }

		val page = ShowSeasonsApi(transport).fullSeasons(seriesId)!!

		transport.calls.single().method shouldBe "GET"
		transport.calls.single().path shouldBe "Shows/$seriesId/FullSeasons"
		page.seriesTmdbId shouldBe 456
		page.canGetSeries shouldBe true
		page.getSeriesSeasonCount shouldBe 1
		page.seasons.map { it.seasonNumber } shouldBe listOf(3, 4, 5)
		page.seasons[0].episodes.single() shouldBe EpisodeInfo(
			seasonNumber = 3, episodeNumber = 1, name = "Homer's Odyssey", overview = "x", airDate = "1990-01-21",
			runtimeMinutes = 23, stillUrl = "https://image.tmdb.org/t/p/w300/abc.jpg",
			itemId = "0f8fad5bd9cb469fa16570867728950e", state = "onServer",
		)
		page.seasons[1].canGet shouldBe true
		page.seasons[1].episodes.single().itemId shouldBe null
		page.seasons[2].name shouldBe null
		page.seasons[2].state shouldBe "downloading"
	}

	test("a show with no TMDB id has no series id") {
		val transport = FakeHomeRowsTransport { _, _ ->
			HomeRowsHttpResult(200, """{"CanGetSeries":false,"GetSeriesSeasonCount":0,"Seasons":[]}""")
		}

		ShowSeasonsApi(transport).fullSeasons(seriesId)!!.seriesTmdbId shouldBe null
	}

	test("full seasons gives null on 404 and on failures") {
		ShowSeasonsApi(FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(404, "") }).fullSeasons(seriesId) shouldBe null
		ShowSeasonsApi(FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(500, "") }).fullSeasons(seriesId) shouldBe null
		ShowSeasonsApi(FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(200, "not json") }).fullSeasons(seriesId) shouldBe null
		ShowSeasonsApi(FakeHomeRowsTransport { _, _ -> throw IOException("offline") }).fullSeasons(seriesId) shouldBe null
	}

	test("get season posts to the season route") {
		val transport = FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(204, "") }

		ShowSeasonsApi(transport).getSeason(seriesId, 4) shouldBe GetResult.Requested
		transport.calls.single().method shouldBe "POST"
		transport.calls.single().path shouldBe "Shows/$seriesId/Seasons/4/Get"
	}

	test("get all posts to the get all route") {
		val transport = FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(204, "") }

		ShowSeasonsApi(transport).getAll(seriesId) shouldBe GetResult.Requested
		transport.calls.single().method shouldBe "POST"
		transport.calls.single().path shouldBe "Shows/$seriesId/GetAll"
	}

	test("a 409 means it is already on its way") {
		val transport = FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(409, "") }

		ShowSeasonsApi(transport).getSeason(seriesId, 4) shouldBe GetResult.AlreadyOnItsWay
		ShowSeasonsApi(transport).getAll(seriesId) shouldBe GetResult.AlreadyOnItsWay
	}

	test("other get answers throw with the status") {
		val api = ShowSeasonsApi(FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(500, "") })

		shouldThrow<ShowSeasonsException> { api.getSeason(seriesId, 4) }.status shouldBe 500
		shouldThrow<ShowSeasonsException> { api.getAll(seriesId) }.status shouldBe 500
		val notFound = ShowSeasonsApi(FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(404, "") })
		shouldThrow<ShowSeasonsException> { notFound.getAll(seriesId) }.status shouldBe 404
	}
})
