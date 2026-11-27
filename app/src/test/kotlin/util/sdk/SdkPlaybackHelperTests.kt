package org.jellyfin.androidtv.util.sdk

import io.kotest.core.spec.style.FunSpec
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.jellyfin.androidtv.preference.UserPreferences
import org.jellyfin.androidtv.preference.constant.StillWatchingBehavior
import org.jellyfin.androidtv.ui.InteractionTrackerViewModel
import org.jellyfin.androidtv.ui.playback.PlaybackControllerContainer
import org.jellyfin.androidtv.ui.playback.PlaybackLauncher
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

private fun episode() = BaseItemDto(id = UUID.randomUUID(), type = BaseItemKind.EPISODE)

class SdkPlaybackHelperTests : FunSpec({
	fun tracker(): InteractionTrackerViewModel {
		val prefs = mockk<UserPreferences>(relaxed = true)
		every { prefs[UserPreferences.stillWatchingBehavior] } returns StillWatchingBehavior.SHORT
		every { prefs[UserPreferences.screensaverInAppEnabled] } returns false
		return InteractionTrackerViewModel(prefs, mockk<PlaybackControllerContainer>(relaxed = true))
	}

	test("playing a retrieved episode queue starts a still-watching session and launches it") {
		val tracker = tracker()
		tracker.onEpisodeWatched()
		tracker.onEpisodeWatched() // stale counts from earlier playback would show the prompt
		tracker.getShowStillWatching() shouldBe true

		val launcher = mockk<PlaybackLauncher>(relaxed = true)
		val helper = SdkPlaybackHelper(mockk(relaxed = true), mockk(relaxed = true), launcher, mockk(relaxed = true), tracker)
		val queue = listOf(episode(), episode(), episode())

		helper.launchRetrieved(mockk(relaxed = true), queue.first(), queue, 1000, false)

		tracker.getShowStillWatching() shouldBe false
		verify { launcher.launch(any(), queue, 1000, any(), 0, false) }
	}

	// Personal fork: a missing item (404, network error) must not crash the app
	test("retrievingOrNull returns the value when the block succeeds") {
		retrievingOrNull { 42 } shouldBe 42
	}

	test("retrievingOrNull returns null when the block throws") {
		retrievingOrNull<Int> { throw IllegalStateException("404") } shouldBe null
	}

	test("retrievingOrNull rethrows cancellation") {
		shouldThrow<CancellationException> { retrievingOrNull<Int> { throw CancellationException("cancelled") } }
	}
})
