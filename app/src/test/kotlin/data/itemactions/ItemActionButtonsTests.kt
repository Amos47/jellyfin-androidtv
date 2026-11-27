package org.jellyfin.androidtv.data.itemactions

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.R
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID

class ItemActionButtonsTests : FunSpec({
	val watchTrailer = ItemAction("watch-trailer", "Watch trailer", "trailer", "play-queue")

	test("unknown kinds ignored") {
		val other = ItemAction("other", "Other", "trailer", "open-url")
		val extras = ItemAction("extras", "Extras", "extras", "play-queue")

		val plan = actionButtonsFor(listOf(other, extras, watchTrailer), hasLocalTrailers = false)

		plan.buttons.map { it.action } shouldBe listOf(extras, watchTrailer)
	}

	test("watch-trailer hides stock trailer button") {
		actionButtonsFor(listOf(watchTrailer), hasLocalTrailers = true).showStockTrailer shouldBe false
	}

	test("stock trailer button stays without a watch-trailer action") {
		actionButtonsFor(emptyList(), hasLocalTrailers = true).showStockTrailer shouldBe true
		actionButtonsFor(emptyList(), hasLocalTrailers = false).showStockTrailer shouldBe false
		val unknownTrailer = watchTrailer.copy(kind = "something-new")
		actionButtonsFor(listOf(unknownTrailer), hasLocalTrailers = true).showStockTrailer shouldBe true
	}

	test("icon mapping") {
		val plan = actionButtonsFor(
			listOf(watchTrailer, watchTrailer.copy(id = "a", icon = "extras"), watchTrailer.copy(id = "b", icon = null)),
			hasLocalTrailers = false,
		)

		plan.buttons.map { it.icon } shouldBe listOf(R.drawable.ic_trailer, R.drawable.ic_play, R.drawable.ic_play)
	}

	test("save and download are kept in server order") {
		val save = ItemAction("save", "Save", "bookmark", "toggle", state = "off")
		val download = ItemAction("download", "Download", "download", "request", state = "available")

		val plan = actionButtonsFor(listOf(watchTrailer, save, download), hasLocalTrailers = false)

		plan.buttons.map { it.action } shouldBe listOf(watchTrailer, save, download)
	}

	test("save icon follows its state, download has its own") {
		val save = ItemAction("save", "Save", "bookmark", "toggle", state = "off")

		actionIcon(save) shouldBe R.drawable.ic_bookmark
		actionIcon(save.copy(state = "on")) shouldBe R.drawable.ic_bookmark_filled
		actionIcon(ItemAction("download", "Download", "download", "request")) shouldBe R.drawable.ic_download
	}

	test("only actions the server disabled can't be pressed") {
		val download = ItemAction("download", "Download", "download", "request", state = "available", enabled = true)

		isPressable(download) shouldBe true
		isPressable(download.copy(enabled = null)) shouldBe true
		isPressable(download.copy(state = "requested", enabled = false)) shouldBe false
	}

	test("answered actions go to the buttons with the same id") {
		val save = ItemAction("save", "Save", "bookmark", "toggle", state = "off", enabled = true)
		val download = ItemAction("download", "Download", "download", "request", state = "available", enabled = true)
		val savedNow = save.copy(label = "Saved", state = "on")
		val requested = download.copy(label = "Requested", state = "requested", enabled = false)
		val buttons = listOf("trailer" to watchTrailer, "save" to save, "download" to download)

		// A Download press: the refetch says Saved too, the POST answer is the one for the pressed action
		val updates = actionUpdatesById(buttons, { it.second }, refreshed = listOf(watchTrailer, savedNow, download), posted = requested)

		updates.map { (button, action) -> button.first to action } shouldBe listOf(
			"trailer" to watchTrailer,
			"save" to savedNow,
			"download" to requested,
		)
	}

	test("buttons the answer doesn't name are left alone, a failed refetch still applies the POST answer") {
		val save = ItemAction("save", "Save", "bookmark", "toggle", state = "off")
		val download = ItemAction("download", "Download", "download", "request", state = "available")
		val requested = download.copy(label = "Requested", state = "requested", enabled = false)
		val buttons = listOf("save" to save, "download" to download, "none" to null)

		val updates = actionUpdatesById(buttons, { it.second }, refreshed = emptyList(), posted = requested)

		updates.map { (button, action) -> button.first to action } shouldBe listOf("download" to requested)
	}

	test("items are put in queue order") {
		val a = UUID.randomUUID()
		val b = UUID.randomUUID()
		val c = UUID.randomUUID()
		val missing = UUID.randomUUID()

		inQueueOrder(listOf(c, missing, a, b), listOf(a, b, c)) { it } shouldBe listOf(c, a, b)
	}

	context("playableQueue") {
		val heat = UUID.fromString("11111111-2222-3333-4444-555555555555")
		val ronin = UUID.fromString("66666666-2222-3333-4444-555555555555")
		fun trailer(id: UUID, name: String) = BaseItemDto(id = id, name = name, type = BaseItemKind.TRAILER)

		test("plays the fetched items in queue order with the queue's titles, skipping ids the server didn't return") {
			val missing = UUID.randomUUID()
			val queue = ActionQueue(
				itemIds = listOf(ronin, missing, heat),
				items = listOf(QueueEntry(ronin, "Ronin", "Trailer · 1998", null), QueueEntry(missing, "Gone"), QueueEntry(heat, null)),
			)

			val played = playableQueue(queue, listOf(trailer(heat, "Heat trailer"), trailer(ronin, "Ronin trailer")))

			played.map { it.id } shouldBe listOf(ronin, heat)
			played.map { it.name } shouldBe listOf("Ronin", "Heat trailer")
		}

		test("carries the queue's subtitle as the player's second line (seriesName)") {
			val queue = ActionQueue(
				itemIds = listOf(heat, ronin),
				items = listOf(QueueEntry(heat, "Heat", "Trailer · 1995"), QueueEntry(ronin, "Ronin", " ")),
			)

			val played = playableQueue(queue, listOf(trailer(heat, "Heat trailer"), trailer(ronin, "Ronin trailer")))

			played.map { it.seriesName } shouldBe listOf("Trailer · 1995", null)
		}

		test("keeps the items' own names on an older server without titles") {
			val played = playableQueue(ActionQueue(itemIds = listOf(heat)), listOf(trailer(heat, "Heat trailer"))).single()

			played.name shouldBe "Heat trailer"
			played.seriesName shouldBe null
		}
	}

	test("the old player's second line is a trailer's queue subtitle, nothing for other items") {
		val subtitled = BaseItemDto(id = UUID.randomUUID(), type = BaseItemKind.TRAILER, seriesName = "Trailer · 1995")
		trailerSubtitle(subtitled) shouldBe "Trailer · 1995"
		trailerSubtitle(subtitled.copy(seriesName = null)) shouldBe null
		trailerSubtitle(subtitled.copy(type = BaseItemKind.MOVIE)) shouldBe null
		trailerSubtitle(subtitled.copy(type = BaseItemKind.RECORDING)) shouldBe null
	}

	test("a page opened from a list queues that list; a page without one sends none") {
		queueListId("heist") shouldBe "heist"
		queueListId("user:abc") shouldBe "user:abc"
		queueListId(null) shouldBe null
		queueListId("") shouldBe null
		queueListId("  ") shouldBe null
	}
})

class ActionPressGateTests : FunSpec({
	test("a second press while one is in flight is ignored") {
		val gate = ActionPressGate()

		gate.tryStart() shouldBe true
		gate.tryStart() shouldBe false
	}

	test("a finished press lets the next one start") {
		val gate = ActionPressGate()

		gate.tryStart()
		gate.finish()

		gate.tryStart() shouldBe true
	}

})

class FocusTargetTests : FunSpec({
	val shown = setOf("play", "watch-trailer", "favorite", "more")
	val canFocus = { button: String -> button in shown }

	test("a virtual film focuses Watch trailer, the first button that can take focus") {
		focusTargetFor(listOf("watch-trailer", "favorite", "more"), focused = null, canFocus) shouldBe "watch-trailer"
	}

	test("an owned film focuses Play when Resume is hidden") {
		focusTargetFor(listOf("resume", "play", "watch-trailer", "favorite"), focused = null, canFocus) shouldBe "play"
	}

	test("focus on a button that stays is kept") {
		focusTargetFor(listOf("play", "watch-trailer", "favorite"), focused = "favorite", canFocus) shouldBe "favorite"
	}

	test("focus on a removed button moves to the default") {
		focusTargetFor(listOf("watch-trailer", "favorite"), focused = "stock-trailer", canFocus) shouldBe "watch-trailer"
	}

	test("focus on a hidden button moves to the default") {
		focusTargetFor(listOf("watch-trailer", "resume"), focused = "resume", canFocus) shouldBe "watch-trailer"
	}

	test("no button can take focus") {
		focusTargetFor(listOf("resume"), focused = null, canFocus) shouldBe null
		focusTargetFor(emptyList(), focused = null, canFocus) shouldBe null
	}
})

class FocusRowsBelowButtonsTests : FunSpec({
	val canFocus = { button: String -> button != "more" }

	test("a button row with a focusable button keeps focus") {
		focusRowsBelowButtons(listOf("watch-trailer", "more"), canFocus) shouldBe false
	}

	test("a button row with nothing focusable sends focus to the rows below") {
		focusRowsBelowButtons(listOf("more"), canFocus) shouldBe true
		focusRowsBelowButtons(emptyList(), canFocus) shouldBe true
	}
})

class RowsBelowButtonsFocusTests : FunSpec({
	test("no buttons with only the details row: nothing to select yet, rows arriving later take focus") {
		val focus = RowsBelowButtonsFocus()

		focus.request(rowCount = 1) shouldBe false
		focus.onRowsAdded(rowCount = 3) shouldBe true
	}

	test("no buttons with rows already there selects them now, and again when rows go in above them") {
		val focus = RowsBelowButtonsFocus()

		focus.request(rowCount = 4) shouldBe true
		focus.onRowsAdded(rowCount = 6) shouldBe true
	}

	test("a page whose buttons take focus leaves rows arriving later alone") {
		RowsBelowButtonsFocus().onRowsAdded(rowCount = 3) shouldBe false
	}

	test("rebuilt buttons forget the request") {
		val focus = RowsBelowButtonsFocus()
		focus.request(rowCount = 1)
		focus.reset()

		focus.onRowsAdded(rowCount = 3) shouldBe false
	}
})

class ShouldTakeFocusTests : FunSpec({
	test("nothing focused: take focus") {
		shouldTakeFocus(hasFocus = false, focusAttached = false, focusInPage = false, focusInRow = false, rowRebuilt = false) shouldBe true
	}

	test("focus on a view that left the window: take focus") {
		shouldTakeFocus(hasFocus = true, focusAttached = false, focusInPage = false, focusInRow = false, rowRebuilt = false) shouldBe true
	}

	test("focus still on the page being left (its fade-out keeps it in the window): take focus") {
		shouldTakeFocus(hasFocus = true, focusAttached = true, focusInPage = false, focusInRow = false, rowRebuilt = false) shouldBe true
	}

	test("focus on a button row button that is going away: take focus") {
		shouldTakeFocus(hasFocus = true, focusAttached = true, focusInPage = true, focusInRow = true, rowRebuilt = false) shouldBe true
	}

	test("focus the user moved outside the button row (toolbar, rows below) is left alone") {
		shouldTakeFocus(hasFocus = true, focusAttached = true, focusInPage = true, focusInRow = false, rowRebuilt = false) shouldBe false
	}

	test("a button row just attached or re-added takes focus") {
		shouldTakeFocus(hasFocus = true, focusAttached = true, focusInPage = true, focusInRow = false, rowRebuilt = true) shouldBe true
	}
})
