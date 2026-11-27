package org.jellyfin.androidtv.ui.home

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.data.homerows.HomeRowInstance
import org.jellyfin.androidtv.data.homerows.HomeRowItems
import org.jellyfin.androidtv.data.homerows.HomeRowPresentation
import org.jellyfin.androidtv.ui.home.serverrows.LoadedServerRow
import org.jellyfin.androidtv.ui.home.serverrows.ServerRowResult
import org.jellyfin.androidtv.ui.home.serverrows.ServerRowStyle
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID

private fun loaded(id: UUID) = ServerRowResult.Loaded(
	LoadedServerRow(
		HomeRowInstance(id, "genre", null),
		HomeRowItems(id, null, listOf(BaseItemDto(id = UUID.randomUUID(), type = BaseItemKind.EPISODE)), presentation = HomeRowPresentation("Thumb", "Thumb")),
		"Row",
		ServerRowStyle.THUMB,
	)
)

class HomeRefreshTests : FunSpec({
	test("a needed rebuild reloads at once") {
		shouldReloadHome(lastShownAt = 1_000, now = 1_500, needsRebuild = true) shouldBe true
	}

	test("away for more than 60 s reloads") {
		shouldReloadHome(lastShownAt = 0, now = 60_001, needsRebuild = false) shouldBe true
	}

	test("away for 60 s or less does not reload") {
		shouldReloadHome(lastShownAt = 0, now = 60_000, needsRebuild = false) shouldBe false
		shouldReloadHome(lastShownAt = 5_000, now = 6_000, needsRebuild = false) shouldBe false
	}

	test("never shown before: only a needed rebuild reloads") {
		shouldReloadHome(lastShownAt = null, now = 999_999, needsRebuild = false) shouldBe false
		shouldReloadHome(lastShownAt = null, now = 999_999, needsRebuild = true) shouldBe true
	}

	test("the signal starts clear, is set by a request and cleared by taking it") {
		val signal = HomeRebuildSignal()
		signal.take() shouldBe false
		signal.request()
		signal.take() shouldBe true
		signal.take() shouldBe false
	}

	test("a posted item action sets the signal, a failed one does not") {
		val signal = HomeRebuildSignal()
		signal.requestIfPosted(null)
		signal.take() shouldBe false
		signal.requestIfPosted("saved")
		signal.take() shouldBe true
	}

	test("a first resume after loading consumes the flag and does not reload") {
		val signal = HomeRebuildSignal().apply { request() }
		homeResumeReloads(justLoaded = true, lastShownAt = null, now = 1_000, signal = signal) shouldBe false
		signal.take() shouldBe false
	}

	test("a later resume reloads for a flag, once") {
		val signal = HomeRebuildSignal().apply { request() }
		homeResumeReloads(justLoaded = false, lastShownAt = 0, now = 1_000, signal = signal) shouldBe true
		homeResumeReloads(justLoaded = false, lastShownAt = 0, now = 2_000, signal = signal) shouldBe false
	}

	test("a later resume without a flag and under 60 s does not reload") {
		homeResumeReloads(justLoaded = false, lastShownAt = 0, now = 30_000, signal = HomeRebuildSignal()) shouldBe false
	}

	val continueWatching = UUID.randomUUID()
	val saved = UUID.randomUUID()
	val comedy = UUID.randomUUID()

	test("the same rows in the same order reload in place") {
		serverRowsChanged(listOf(continueWatching, comedy), listOf(continueWatching, comedy)) shouldBe false
	}

	test("a row that appears, goes or moves rebuilds the rows") {
		// A Save fills the Saved row, which was hidden while empty
		serverRowsChanged(listOf(continueWatching, comedy), listOf(continueWatching, saved, comedy)) shouldBe true
		serverRowsChanged(listOf(continueWatching, saved, comedy), listOf(continueWatching, comedy)) shouldBe true
		serverRowsChanged(listOf(continueWatching, comedy), listOf(comedy, continueWatching)) shouldBe true
	}

	test("after a rebuild focus stays on the same row, wherever it is now") {
		serverRowFocusAfterRebuild(listOf(continueWatching, comedy), 1, listOf(continueWatching, saved, comedy)) shouldBe 2
	}

	test("after a rebuild that dropped the focused row, focus takes the row now in its place") {
		serverRowFocusAfterRebuild(listOf(continueWatching, saved, comedy), 1, listOf(continueWatching, comedy)) shouldBe 1
		serverRowFocusAfterRebuild(listOf(continueWatching, saved), 1, listOf(continueWatching)) shouldBe 0
	}

	test("after a rebuild with no rows, or with focus outside the server rows, nothing is picked") {
		serverRowFocusAfterRebuild(listOf(continueWatching), 0, emptyList()) shouldBe -1
		serverRowFocusAfterRebuild(listOf(continueWatching), -1, listOf(continueWatching)) shouldBe -1
	}

	// Fix 1: a stock refresh can take a row off Home while Home still tracks it
	test("rows a stock refresh took off Home are not counted as shown") {
		val onScreen = setOf("cw", "comedy")
		presentServerRows(listOf(continueWatching, saved, comedy), listOf("cw", "saved", "comedy")) { it in onScreen } shouldBe
			listOf(continueWatching to "cw", comedy to "comedy")
	}

	test("a row a stock refresh took off comes back on a reload that lists it again") {
		val present = presentServerRows(listOf(continueWatching, saved), listOf("cw", "saved")) { it == "cw" }.map { it.first }
		val target = serverRowsAfterReload(present, listOf(loaded(continueWatching), loaded(saved)))
		serverRowsChanged(present, target) shouldBe true
		target shouldBe listOf(continueWatching, saved)
	}

	// Fix 2: a row that failed or timed out is not a row that went
	test("a shown row that failed on a reload stays, in its place") {
		val target = serverRowsAfterReload(
			listOf(continueWatching, saved, comedy),
			listOf(loaded(continueWatching), ServerRowResult.Failed(saved), loaded(comedy)),
		)
		target shouldBe listOf(continueWatching, saved, comedy)
		serverRowsChanged(listOf(continueWatching, saved, comedy), target) shouldBe false
	}

	test("a row not shown that failed on a reload stays absent") {
		serverRowsAfterReload(listOf(continueWatching, comedy), listOf(loaded(continueWatching), ServerRowResult.Failed(saved), loaded(comedy))) shouldBe
			listOf(continueWatching, comedy)
	}

	test("every row failing keeps the rows shown, so Home never goes blank") {
		val shown = listOf(continueWatching, comedy)
		val target = serverRowsAfterReload(shown, listOf(ServerRowResult.Failed(continueWatching), ServerRowResult.Failed(comedy)))
		target shouldBe shown
		serverRowsChanged(shown, target) shouldBe false
	}

	test("a row hidden on a reload (left out of the results) goes, and a new one comes in at its place") {
		serverRowsAfterReload(listOf(continueWatching, comedy), listOf(loaded(saved), loaded(comedy))) shouldBe listOf(saved, comedy)
	}
})
