package org.jellyfin.androidtv.ui.home

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.UUID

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
})
