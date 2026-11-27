package org.jellyfin.androidtv.ui.itemdetail

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.data.itemactions.ItemAction
import org.jellyfin.androidtv.data.itemactions.ItemActionsLoad
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.LocationType
import java.util.UUID

private fun item(type: BaseItemKind, locationType: LocationType? = LocationType.VIRTUAL) =
	BaseItemDto(id = UUID.randomUUID(), type = type, locationType = locationType)

private val trailer = ItemAction("watch-trailer", "Watch trailer", "trailer", "play-queue")
private val save = ItemAction("save", "Save", "bookmark", "toggle", state = "off")
private val download = ItemAction("download", "Download", "download", "request")

private fun loaded(vararg actions: ItemAction) = ItemActionsLoad(actions.toList(), failed = false)
private val failed = ItemActionsLoad(emptyList(), failed = true)

/** A line that records what it was last told to show. */
private class FakeLine {
	var shown: Boolean? = null
	val line = NotInLibraryLine { shown = it }
}

class NotInLibraryTests : FunSpec({
	context("isNotInLibrary") {
		test("a discovery film or show without a trailer is not in the library") {
			isNotInLibrary(item(BaseItemKind.MOVIE), loaded(save, download)) shouldBe true
			isNotInLibrary(item(BaseItemKind.SERIES), loaded(save)) shouldBe true
			isNotInLibrary(item(BaseItemKind.MOVIE), loaded()) shouldBe true
		}

		test("a discovery item with a trailer says nothing") {
			isNotInLibrary(item(BaseItemKind.MOVIE), loaded(save, trailer)) shouldBe false
			isNotInLibrary(item(BaseItemKind.SERIES), loaded(trailer)) shouldBe false
		}

		test("a failed load says nothing: the answer is unknown") {
			isNotInLibrary(item(BaseItemKind.MOVIE), failed) shouldBe false
			isNotInLibrary(item(BaseItemKind.SERIES), failed) shouldBe false
		}

		test("owned films and shows, and other virtual items, say nothing") {
			isNotInLibrary(item(BaseItemKind.MOVIE, LocationType.FILE_SYSTEM), loaded(save)) shouldBe false
			isNotInLibrary(item(BaseItemKind.SERIES, LocationType.FILE_SYSTEM), loaded()) shouldBe false
			isNotInLibrary(item(BaseItemKind.MOVIE, locationType = null), loaded()) shouldBe false
			isNotInLibrary(item(BaseItemKind.EPISODE), loaded()) shouldBe false
			isNotInLibrary(item(BaseItemKind.SEASON), loaded()) shouldBe false
		}
	}

	context("NotInLibraryLine") {
		test("begin hides the line until the actions load") {
			val fake = FakeLine()

			fake.line.begin(item(BaseItemKind.MOVIE))

			fake.shown shouldBe false
		}

		test("shows for a discovery film whose actions loaded without a trailer") {
			val fake = FakeLine()

			fake.line.begin(item(BaseItemKind.MOVIE))(loaded(save))

			fake.shown shouldBe true
		}

		test("stays hidden with a trailer or after a failed load") {
			val fake = FakeLine()

			fake.line.begin(item(BaseItemKind.MOVIE))(loaded(trailer))
			fake.shown shouldBe false

			fake.line.begin(item(BaseItemKind.MOVIE))(failed)
			fake.shown shouldBe false
		}

		test("a stale load from an earlier page can't show the line on the current one") {
			val fake = FakeLine()
			val first = fake.line.begin(item(BaseItemKind.MOVIE))
			val second = fake.line.begin(item(BaseItemKind.MOVIE, LocationType.FILE_SYSTEM))

			second(loaded(save))
			first(loaded(save))

			fake.shown shouldBe false
		}

		test("a stale load can't hide the line the current page showed") {
			val fake = FakeLine()
			val first = fake.line.begin(item(BaseItemKind.MOVIE))
			val second = fake.line.begin(item(BaseItemKind.SERIES))

			second(loaded(save))
			first(loaded(trailer))

			fake.shown shouldBe true
		}
	}
})
