package org.jellyfin.androidtv.ui.discoverylist

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.data.discoverylists.DiscoveryListApi
import org.jellyfin.androidtv.data.discoverylists.DiscoveryListPage
import org.jellyfin.androidtv.data.homerows.FakeHomeRowsTransport
import org.jellyfin.androidtv.data.homerows.HomeRowsHttpResult
import org.jellyfin.androidtv.data.itemactions.ActionQueue
import org.jellyfin.androidtv.data.itemactions.ItemAction
import org.jellyfin.androidtv.data.itemactions.QueueEntry
import org.jellyfin.sdk.model.api.BaseItemDto
import java.io.IOException
import java.util.UUID

private val heat = UUID.fromString("11111111-2222-3333-4444-555555555555")
private val ronin = UUID.fromString("66666666-2222-3333-4444-555555555555")

private val pageJson = """{"Id":"heist","Title":"Heist films","Overview":"Crews and capers.","BackdropItemId":"$ronin",
	"Items":[{"Id":"$heat","Name":"Heat","Type":"Movie"},{"Id":"$ronin","Name":"Ronin","Type":"Movie"}]}"""
private const val actionsJson =
	"""[{"Id":"save","Label":"Save","Kind":"toggle"},{"Id":"watch-trailers","Label":"Watch trailers","Icon":"trailer","Kind":"play-queue"},
	{"Id":"other-queue","Label":"Other","Kind":"play-queue"}]"""

/** Answers the list routes: [page] for the page, [actions] for its actions. */
private fun transport(
	page: () -> HomeRowsHttpResult = { HomeRowsHttpResult(200, pageJson) },
	actions: () -> HomeRowsHttpResult = { HomeRowsHttpResult(200, actionsJson) },
) = FakeHomeRowsTransport { _, path -> if (path.endsWith("/Page")) page() else actions() }

private fun FakeHomeRowsTransport.pageCalls() = calls.count { it.path.endsWith("/Page") }

private fun film(id: UUID, name: String) = BaseItemDto(id = id, name = name, type = org.jellyfin.sdk.model.api.BaseItemKind.TRAILER)

class DiscoveryListModelTests : FunSpec({
	context("show") {
		test("starts loading, then has the page and its first play-queue action as Watch trailers") {
			val transport = transport()
			val loader = DiscoveryListLoader("heist", DiscoveryListApi(transport))
			loader.state shouldBe DiscoveryListState.Loading

			val loaded = loader.show().shouldBeInstanceOf<DiscoveryListState.Loaded>()

			loaded.page.title shouldBe "Heist films"
			loaded.page.overview shouldBe "Crews and capers."
			loaded.page.items.map { it.name } shouldBe listOf("Heat", "Ronin")
			loaded.watchTrailers shouldBe ItemAction("watch-trailers", "Watch trailers", "trailer", "play-queue")
			loader.state shouldBe loaded
		}

		test("has no Watch trailers when the list has no play-queue action, or its actions fail") {
			DiscoveryListLoader("heist", DiscoveryListApi(transport(actions = { HomeRowsHttpResult(200, "[]") }))).show()
				.shouldBeInstanceOf<DiscoveryListState.Loaded>().watchTrailers shouldBe null
			DiscoveryListLoader("heist", DiscoveryListApi(transport(actions = { HomeRowsHttpResult(404, "") }))).show()
				.shouldBeInstanceOf<DiscoveryListState.Loaded>().watchTrailers shouldBe null
		}

		test("is Missing on a 404 (stock servers too) and Failed on any other failure") {
			DiscoveryListLoader("x", DiscoveryListApi(transport(page = { HomeRowsHttpResult(404, "") }))).show() shouldBe
				DiscoveryListState.Missing
			DiscoveryListLoader("x", DiscoveryListApi(transport(page = { HomeRowsHttpResult(500, "") }))).show() shouldBe
				DiscoveryListState.Failed
			DiscoveryListLoader("x", DiscoveryListApi(transport(page = { throw IOException("offline") }))).show() shouldBe
				DiscoveryListState.Failed
		}

		test("tries again when shown after a failure") {
			var status = 500
			val transport = transport(page = { HomeRowsHttpResult(status, pageJson) })
			val loader = DiscoveryListLoader("heist", DiscoveryListApi(transport))

			loader.show() shouldBe DiscoveryListState.Failed
			status = 200
			loader.show().shouldBeInstanceOf<DiscoveryListState.Loaded>()

			transport.pageCalls() shouldBe 2
		}

		test("keeps a loaded page when shown again (Back from a film)") {
			val transport = transport()
			val loader = DiscoveryListLoader("heist", DiscoveryListApi(transport))

			val first = loader.show()
			loader.show() shouldBe first

			transport.pageCalls() shouldBe 1
		}

		test("keeps a missing list when shown again") {
			val transport = transport(page = { HomeRowsHttpResult(404, "") })
			val loader = DiscoveryListLoader("gone", DiscoveryListApi(transport))

			loader.show()
			loader.show() shouldBe DiscoveryListState.Missing

			transport.pageCalls() shouldBe 1
		}

		test("passes a user list id through to the list routes, encoded once") {
			val transport = transport()

			DiscoveryListLoader("user:abc", DiscoveryListApi(transport)).show()

			transport.calls.map { it.path }.toSet() shouldBe setOf(
				"Discovery/Lists/user%3Aabc/Page",
				"Discovery/Lists/user%3Aabc/Actions",
			)
		}
	}

	context("messageFor") {
		fun loaded(items: List<BaseItemDto>) = DiscoveryListState.Loaded(DiscoveryListPage(id = "x", items = items), null)

		test("says why there are no films") {
			messageFor(loaded(emptyList())) shouldBe R.string.discovery_list_no_items
			messageFor(DiscoveryListState.Missing) shouldBe R.string.discovery_list_missing
			messageFor(DiscoveryListState.Failed) shouldBe R.string.discovery_list_failed
		}

		test("is null while loading and when there are films") {
			messageFor(DiscoveryListState.Loading) shouldBe null
			messageFor(loaded(listOf(film(heat, "Heat")))) shouldBe null
		}
	}

	context("messageButtonFor") {
		test("a failed list offers Retry and a missing one Back") {
			messageButtonFor(DiscoveryListState.Failed) shouldBe DiscoveryListButton.RETRY
			messageButtonFor(DiscoveryListState.Missing) shouldBe DiscoveryListButton.BACK
		}

		test("loading and loaded pages have no message button") {
			messageButtonFor(DiscoveryListState.Loading) shouldBe null
			messageButtonFor(DiscoveryListState.Loaded(DiscoveryListPage(id = "x"), null)) shouldBe null
			messageButtonFor(DiscoveryListState.Loaded(DiscoveryListPage(id = "x", items = listOf(film(heat, "Heat"))), null)) shouldBe
				null
		}
	}

	context("filmAfterTrailers") {
		val heatTrailer = UUID.fromString("aaaaaaaa-2222-3333-4444-555555555555")
		val roninTrailer = UUID.fromString("bbbbbbbb-2222-3333-4444-555555555555")
		val films = listOf(film(heat, "Heat"), film(ronin, "Ronin"))
		val queue = ActionQueue(
			itemIds = listOf(heatTrailer, roninTrailer),
			items = listOf(QueueEntry(heatTrailer, filmId = heat), QueueEntry(roninTrailer, filmId = ronin)),
		)

		test("is the film of the trailer the player was on when it closed") {
			filmAfterTrailers(queue, listOf(heatTrailer, roninTrailer), playerPosition = 1, films) shouldBe 1
			filmAfterTrailers(queue, listOf(heatTrailer, roninTrailer), playerPosition = 0, films) shouldBe 0
		}

		test("is the last trailer's film when the player's place ran past the queue") {
			filmAfterTrailers(queue, listOf(heatTrailer, roninTrailer), playerPosition = 2, films) shouldBe 1
		}

		test("is the queue entry itself when the server gives no film for it and it is on the page") {
			val bare = ActionQueue(itemIds = listOf(ronin))
			filmAfterTrailers(bare, listOf(ronin), playerPosition = 0, films) shouldBe 1
		}

		test("is null when the player played something else, has nothing, or the film isn't on the page") {
			filmAfterTrailers(queue, listOf(UUID.randomUUID()), playerPosition = 0, films) shouldBe null
			filmAfterTrailers(queue, emptyList(), playerPosition = -1, films) shouldBe null
			val elsewhere = ActionQueue(listOf(heatTrailer), listOf(QueueEntry(heatTrailer, filmId = UUID.randomUUID())))
			filmAfterTrailers(elsewhere, listOf(heatTrailer), playerPosition = 0, films) shouldBe null
			filmAfterTrailers(ActionQueue(itemIds = listOf(heatTrailer)), listOf(heatTrailer), playerPosition = 0, films) shouldBe null
		}
	}

	test("Back from Watch trailers selects a film only after a player that keeps its place in the queue (not the new player)") {
		playerKeepsQueuePlace(newPlayerEnabled = false) shouldBe true
		playerKeepsQueuePlace(newPlayerEnabled = true) shouldBe false
	}

	test("a Retry that fails again says so; one that loads or finds the list missing says nothing") {
		retryFailedMessage(DiscoveryListState.Failed) shouldBe R.string.discovery_list_failed
		retryFailedMessage(DiscoveryListState.Missing) shouldBe null
		retryFailedMessage(DiscoveryListState.Loading) shouldBe null
	}

	context("focus") {
		val trailers = ItemAction("watch-trailers", "Watch trailers", "trailer", "play-queue")
		val withFilms = DiscoveryListPage(id = "x", items = listOf(film(heat, "Heat")))
		val empty = DiscoveryListPage(id = "x")

		test("a list that loads in place of Retry gives focus to Watch trailers, else the first film") {
			focusAfterRender(DiscoveryListState.Failed, DiscoveryListState.Loaded(withFilms, trailers)) shouldBe
				DiscoveryListFocus.WATCH_TRAILERS
			focusAfterRender(DiscoveryListState.Failed, DiscoveryListState.Loaded(withFilms, null)) shouldBe
				DiscoveryListFocus.FIRST_FILM
			focusAfterRender(DiscoveryListState.Failed, DiscoveryListState.Loaded(empty, null)) shouldBe null
		}

		test("a first load keeps the grid's own focus") {
			focusAfterRender(null, DiscoveryListState.Loading) shouldBe null
			focusAfterRender(DiscoveryListState.Loading, DiscoveryListState.Loaded(withFilms, trailers)) shouldBe null
			focusAfterRender(DiscoveryListState.Loading, DiscoveryListState.Loaded(withFilms, null)) shouldBe null
		}

		test("Retry or Back takes focus as it shows") {
			focusAfterRender(DiscoveryListState.Loading, DiscoveryListState.Failed) shouldBe DiscoveryListFocus.MESSAGE_BUTTON
			focusAfterRender(DiscoveryListState.Loading, DiscoveryListState.Missing) shouldBe DiscoveryListFocus.MESSAGE_BUTTON
			focusAfterRender(DiscoveryListState.Failed, DiscoveryListState.Missing) shouldBe DiscoveryListFocus.MESSAGE_BUTTON
		}

		test("back in front, a page showing Retry or Back gives it focus (it may have failed while behind another page)") {
			focusOnResume(DiscoveryListState.Failed) shouldBe DiscoveryListFocus.MESSAGE_BUTTON
			focusOnResume(DiscoveryListState.Missing) shouldBe DiscoveryListFocus.MESSAGE_BUTTON
			focusOnResume(DiscoveryListState.Loaded(withFilms, trailers)) shouldBe null
			focusOnResume(DiscoveryListState.Loading) shouldBe null
		}
	}

	test("backdropItem is the page's backdrop film, else none") {
		val films = listOf(film(heat, "Heat"), film(ronin, "Ronin"))

		backdropItem(DiscoveryListPage(id = "x", backdropItemId = ronin, items = films))?.id shouldBe ronin
		backdropItem(DiscoveryListPage(id = "x", backdropItemId = null, primaryItemId = heat, items = films)) shouldBe null
		backdropItem(DiscoveryListPage(id = "x", backdropItemId = UUID.randomUUID(), items = films)) shouldBe null
	}

	test("pageTitle is the server's title, else the row's") {
		pageTitle(DiscoveryListState.Loaded(DiscoveryListPage(id = "x", title = "Heist films"), null), "Row") shouldBe "Heist films"
		pageTitle(DiscoveryListState.Loaded(DiscoveryListPage(id = "x", title = " "), null), "Row") shouldBe "Row"
		pageTitle(DiscoveryListState.Missing, "Row") shouldBe "Row"
	}

	context("film grid") {
		test("films go in rows of the grid's columns, in list order") {
			filmRows(listOf(1, 2, 3, 4, 5), columns = 2) shouldBe listOf(listOf(1, 2), listOf(3, 4), listOf(5))
			filmRows(emptyList<Int>(), columns = 7) shouldBe emptyList()
		}

		test("moving to another film row keeps the column") {
			columnOnRowChange(previousColumn = 4, rowSize = 7) shouldBe 4
			columnOnRowChange(previousColumn = 0, rowSize = 7) shouldBe 0
		}

		test("Down into a shorter last row lands on its last film, and Up from it keeps its column") {
			columnOnRowChange(previousColumn = 5, rowSize = 3) shouldBe 2
			columnOnRowChange(previousColumn = 2, rowSize = 7) shouldBe 2
		}

		test("an empty row has no column") {
			columnOnRowChange(previousColumn = 3, rowSize = 0) shouldBe null
		}

		test("a film's place is its row (after the header row) and column") {
			filmPlace(index = 0, columns = 7) shouldBe FilmPlace(row = 1, column = 0)
			filmPlace(index = 9, columns = 7) shouldBe FilmPlace(row = 2, column = 2)
		}
	}
})
