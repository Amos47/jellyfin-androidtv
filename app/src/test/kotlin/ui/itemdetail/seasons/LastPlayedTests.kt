package org.jellyfin.androidtv.ui.itemdetail.seasons

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import org.jellyfin.sdk.model.api.UserItemDataDto
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class LastPlayedTests : FunSpec({
	val playedAt = LocalDateTime.of(2026, 11, 6, 12, 0)

	test("a played episode with a date gives the short date in the locale") {
		lastPlayedText(true, playedAt, Locale.US) shouldBe "11/6/26"
		lastPlayedText(true, playedAt, Locale.UK) shouldBe "06/11/2026"
	}

	test("an unplayed episode gives nothing") {
		lastPlayedText(false, playedAt, Locale.US) shouldBe null
	}

	test("a played episode without a date gives nothing") {
		lastPlayedText(true, null, Locale.US) shouldBe null
	}

	test("the SDK hands the server's UTC time over in the device's own zone") {
		val decoded = Json.decodeFromString<UserItemDataDto>(
			"""{"PlaybackPositionTicks":0,"PlayCount":2,"IsFavorite":false,"Played":true,"Key":"k",""" +
				""""ItemId":"d135952cb0956718bc22941a1161703d","LastPlayedDate":"2026-10-16T11:49:03.927Z"}"""
		)
		decoded.lastPlayedDate shouldBe
			ZonedDateTime.parse("2026-10-16T11:49:03.927Z").withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()
	}

	test("the date is the device-local time as given, not shifted again") {
		// 11:49 UTC on 16 October is 04:49 the same day in Los Angeles, which the SDK hands over
		val earlyMorning = LocalDateTime.of(2026, 10, 16, 4, 49)
		lastPlayedText(true, earlyMorning, Locale.US) shouldBe "10/16/26"
		lastPlayedText(true, LocalDateTime.of(2026, 11, 6, 23, 30), Locale.US) shouldBe "11/6/26"
	}

	test("the card subtitle puts the date before the episode name, so a long name can't hide it") {
		episodeSubText("Halloween at the Scranton Branch", "Last played 11/6/26") shouldBe
			"Last played 11/6/26 · Halloween at the Scranton Branch"
		episodeSubText("The Injury", null) shouldBe "The Injury"
		episodeSubText(null, "Last played 11/6/26") shouldBe "Last played 11/6/26"
		episodeSubText(null, null) shouldBe null
	}
})
