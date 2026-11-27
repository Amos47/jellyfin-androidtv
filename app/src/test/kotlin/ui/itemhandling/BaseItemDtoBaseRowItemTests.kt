package org.jellyfin.androidtv.ui.itemhandling

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.jellyfin.androidtv.R
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.UserItemDataDto
import java.time.LocalDateTime
import java.util.Locale
import java.util.UUID

class BaseItemDtoBaseRowItemTests : FunSpec({
	val context = mockk<Context>(relaxed = true)
	val configuration = mockk<Configuration>(relaxed = true).apply {
		@Suppress("DEPRECATION")
		locale = Locale.US
	}
	val resources = mockk<Resources>(relaxed = true)
	every { resources.configuration } returns configuration
	every { context.resources } returns resources
	every { context.getString(R.string.episode_last_played, any()) } answers { "Last played ${secondArg<Array<Any>>()[0]}" }

	val watched = BaseItemDto(
		id = UUID.randomUUID(),
		type = BaseItemKind.EPISODE,
		name = "The Injury",
		userData = UserItemDataDto(
			playbackPositionTicks = 0,
			playCount = 2,
			isFavorite = false,
			played = true,
			key = "k",
			itemId = UUID.randomUUID(),
			lastPlayedDate = LocalDateTime.of(2026, 10, 16, 4, 49),
		),
	)

	test("an episode card shows today's text by default (Home, search, person rows)") {
		BaseItemDtoBaseRowItem(watched).getSubText(context) shouldBe "The Injury"
	}

	test("an episode card flagged showLastPlayed starts with Last played (show page Episodes row, season page)") {
		BaseItemDtoBaseRowItem(watched).apply { showLastPlayed = true }.getSubText(context) shouldBe
			"Last played 10/16/26 · The Injury"
	}
})
