package org.jellyfin.androidtv.data.discoverylists

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jellyfin.androidtv.data.homerows.FakeHomeRowsTransport
import org.jellyfin.androidtv.data.homerows.HomeRowsHttpResult
import org.jellyfin.androidtv.data.itemactions.ItemAction
import org.jellyfin.androidtv.data.itemactions.ItemActionsException
import org.jellyfin.androidtv.data.itemactions.QueueEntry
import java.io.IOException
import java.util.UUID

class DiscoveryListApiTests : FunSpec({
	val film = UUID.fromString("11111111-2222-3333-4444-555555555555")
	val backdrop = UUID.fromString("66666666-2222-3333-4444-555555555555")

	test("page decodes the list and its films, with the id encoded once") {
		val transport = FakeHomeRowsTransport { _, _ ->
			HomeRowsHttpResult(
				200,
				"""{"Id":"user:abc","Title":"Saved","Overview":null,"BackdropItemId":"$backdrop","PrimaryItemId":null,
				"Items":[{"Id":"$film","Name":"Heat","Type":"Movie"}]}"""
			)
		}

		val result = DiscoveryListApi(transport).page("user:abc")

		val page = result.shouldBeInstanceOf<ListPageResult.Loaded>().page
		page.id shouldBe "user:abc"
		page.title shouldBe "Saved"
		page.overview shouldBe null
		page.backdropItemId shouldBe backdrop
		page.primaryItemId shouldBe null
		page.items.single().name shouldBe "Heat"
		page.items.single().id shouldBe film
		transport.calls.single().method shouldBe "GET"
		transport.calls.single().path shouldBe "Discovery/Lists/user%3Aabc/Page"
	}

	test("the encoded path reaches the wire once") {
		"http://server:8096/Discovery/Lists/user%3Aabc/Page".toHttpUrl().newBuilder().build().encodedPath shouldBe
			"/Discovery/Lists/user%3Aabc/Page"
	}

	test("page 404 is Missing, other failures are Failed") {
		DiscoveryListApi(FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(404, "") }).page("x") shouldBe ListPageResult.Missing
		DiscoveryListApi(FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(500, "") }).page("x") shouldBe ListPageResult.Failed
		DiscoveryListApi(FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(200, "not json") }).page("x") shouldBe ListPageResult.Failed
		DiscoveryListApi(FakeHomeRowsTransport { _, _ -> throw IOException("offline") }).page("x") shouldBe ListPageResult.Failed
	}

	test("actions decode, and are empty on any failure") {
		val transport = FakeHomeRowsTransport { _, _ ->
			HomeRowsHttpResult(200, """[{"Id":"watch-trailers","Label":"Watch trailers","Icon":"trailer","Kind":"play-queue"}]""")
		}

		DiscoveryListApi(transport).actions("user:abc") shouldBe listOf(
			ItemAction("watch-trailers", "Watch trailers", "trailer", "play-queue")
		)
		transport.calls.single().path shouldBe "Discovery/Lists/user%3Aabc/Actions"

		DiscoveryListApi(FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(404, "") }).actions("x").shouldBeEmpty()
		DiscoveryListApi(FakeHomeRowsTransport { _, _ -> throw IOException("offline") }).actions("x").shouldBeEmpty()
	}

	test("queue decodes ids and titles") {
		val transport = FakeHomeRowsTransport { _, _ ->
			HomeRowsHttpResult(
				200,
				"""{"ItemIds":["$backdrop"],"Items":[{"Id":"$backdrop","Title":"Heat","Subtitle":"Trailer","FilmId":"$film"}]}"""
			)
		}

		val queue = DiscoveryListApi(transport).queue("user:abc", "watch-trailers")

		queue.itemIds shouldBe listOf(backdrop)
		queue.items shouldBe listOf(QueueEntry(backdrop, "Heat", "Trailer", film))
		transport.calls.single().path shouldBe "Discovery/Lists/user%3Aabc/Actions/watch-trailers/Queue"
	}

	test("queue failure throws") {
		val transport = FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(404, "") }

		shouldThrow<ItemActionsException> { DiscoveryListApi(transport).queue("x", "watch-trailers") }.status shouldBe 404
	}

	test("page asks for the films' overviews, images and user data, as the web does") {
		val transport = FakeHomeRowsTransport { _, _ -> HomeRowsHttpResult(200, """{"Id":"x","Items":[]}""") }

		DiscoveryListApi(transport).page("x")

		transport.calls.single().query shouldBe mapOf(
			"Fields" to "PrimaryImageAspectRatio,Overview",
			"EnableImageTypes" to "Primary,Backdrop,Thumb,Logo",
			"EnableUserData" to "true",
		)
	}
})
