package org.jellyfin.androidtv.ui.itemdetail.seasons

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class LastPlayedTests : FunSpec({
	val playedAt = LocalDateTime.of(2026, 11, 6, 12, 0)
	val utc = ZoneId.of("UTC")

	test("a played episode with a date gives the short date in the locale") {
		lastPlayedText(true, playedAt, Locale.US, utc) shouldBe "11/6/26"
		lastPlayedText(true, playedAt, Locale.UK, utc) shouldBe "06/11/2026"
	}

	test("an unplayed episode gives nothing") {
		lastPlayedText(false, playedAt, Locale.US, utc) shouldBe null
	}

	test("a played episode without a date gives nothing") {
		lastPlayedText(true, null, Locale.US, utc) shouldBe null
	}

	test("the date follows the zone the server time is shown in") {
		val lateEvening = LocalDateTime.of(2026, 11, 6, 23, 30)
		lastPlayedText(true, lateEvening, Locale.US, ZoneId.of("Australia/Sydney")) shouldBe "11/7/26"
		lastPlayedText(true, lateEvening, Locale.US, ZoneId.of("America/Los_Angeles")) shouldBe "11/6/26"
	}
})
