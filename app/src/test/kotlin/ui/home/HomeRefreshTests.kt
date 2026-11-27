package org.jellyfin.androidtv.ui.home

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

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
})
