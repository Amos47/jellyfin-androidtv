package org.jellyfin.androidtv.util.sdk

import android.content.Context
import android.widget.Toast
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.data.repository.ItemRepository
import org.jellyfin.androidtv.preference.UserPreferences
import org.jellyfin.androidtv.ui.InteractionTrackerViewModel
import org.jellyfin.androidtv.ui.playback.PlaybackControllerContainer
import org.jellyfin.androidtv.ui.playback.PlaybackLauncher
import org.jellyfin.androidtv.util.PlaybackHelper
import org.jellyfin.androidtv.util.apiclient.Response
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.instantMixApi
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.liveTvApi
import org.jellyfin.sdk.api.client.extensions.tvShowsApi
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.api.client.extensions.videosApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFilter
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.MediaType
import org.jellyfin.sdk.model.extensions.ticks
import timber.log.Timber
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

// Personal fork: runs [block] and returns null (after logging) when the server can't return the item, e.g. 404, a network
// error or a deleted item. Cancellation is rethrown so a cancelled launch still ends.
internal suspend fun <T> retrievingOrNull(block: suspend () -> T): T? = try {
	block()
} catch (e: CancellationException) {
	throw e
} catch (e: Exception) {
	Timber.e(e, "Unable to retrieve the item to play")
	null
}

class SdkPlaybackHelper(
	private val api: ApiClient,
	private val userPreferences: UserPreferences,
	private val playbackLauncher: PlaybackLauncher,
	private val playbackControllerContainer: PlaybackControllerContainer,
	private val interactionTracker: InteractionTrackerViewModel,
) : PlaybackHelper {
	companion object {
		const val ITEM_QUERY_LIMIT = 150
	}

	// Personal fork: card launches still loading their item (the helper is a single)
	private val launchGate = LaunchGate<UUID>()

	override fun getItemsToPlay(
		context: Context,
		mainItem: BaseItemDto,
		allowIntros: Boolean,
		shuffle: Boolean,
		outerResponse: Response<List<BaseItemDto>>
	) {
		getScope(context).launch {
			runCatching {
				val items = getItems(mainItem, allowIntros, shuffle)
				if (items.isEmpty() && !mainItem.mediaSources.isNullOrEmpty()) listOf(mainItem)
				else items
			}.fold(
				onSuccess = { items -> outerResponse.onResponse(items) },
				onFailure = { exception ->
					when (exception) {
						is Exception -> outerResponse.onError(exception)
						else -> outerResponse.onError(Exception(exception))
					}
				}
			)
		}
	}

	private suspend fun getItems(
		mainItem: BaseItemDto,
		allowIntros: Boolean,
		shuffle: Boolean,
	): List<BaseItemDto> = withContext(Dispatchers.IO) {
		when (mainItem.type) {
			BaseItemKind.EPISODE -> {
				val seriesId = mainItem.seriesId
				if (userPreferences[UserPreferences.mediaQueuingEnabled] && seriesId != null) {
					val response by api.tvShowsApi.getEpisodes(
						seriesId = seriesId,
						startItemId = mainItem.id,
						isMissing = false,
						limit = ITEM_QUERY_LIMIT,
						fields = ItemRepository.itemFields
					)

					response.items
				} else {
					listOf(mainItem)
				}
			}

			BaseItemKind.SERIES -> {
				val response by api.tvShowsApi.getEpisodes(
					seriesId = mainItem.id,
					isMissing = false,
					sortBy = if (shuffle) ItemSortBy.RANDOM else ItemSortBy.SORT_NAME,
					limit = ITEM_QUERY_LIMIT,
					fields = ItemRepository.itemFields,
				)
				response.items
			}

			BaseItemKind.SEASON -> {
				val response by api.tvShowsApi.getEpisodes(
					seriesId = requireNotNull(mainItem.seriesId),
					seasonId = mainItem.id,
					isMissing = false,
					sortBy = if (shuffle) ItemSortBy.RANDOM else ItemSortBy.SORT_NAME,
					limit = ITEM_QUERY_LIMIT,
					fields = ItemRepository.itemFields,
				)
				response.items
			}

			BaseItemKind.FOLDER -> {
				val response by api.itemsApi.getItems(
					parentId = mainItem.id,
					isMissing = false,
					includeItemTypes = listOf(
						BaseItemKind.EPISODE,
						BaseItemKind.MOVIE,
						BaseItemKind.VIDEO
					),
					sortBy = if (shuffle) listOf(ItemSortBy.RANDOM) else listOf(ItemSortBy.SORT_NAME),
					recursive = true,
					limit = ITEM_QUERY_LIMIT,
					fields = ItemRepository.itemFields
				)

				response.items
			}

			BaseItemKind.BOX_SET -> {
				val response by api.itemsApi.getItems(
					parentId = mainItem.id,
					isMissing = false,
					includeItemTypes = listOf(
						BaseItemKind.EPISODE,
						BaseItemKind.MOVIE,
						BaseItemKind.VIDEO
					),
					sortBy = if (shuffle) listOf(ItemSortBy.RANDOM) else null,
					recursive = true,
					limit = ITEM_QUERY_LIMIT,
					fields = ItemRepository.itemFields
				)

				response.items
			}

			BaseItemKind.MUSIC_ALBUM -> {
				val response by api.itemsApi.getItems(
					isMissing = false,
					mediaTypes = listOf(MediaType.AUDIO),
					filters = listOf(ItemFilter.IS_NOT_FOLDER),
					sortBy = if (shuffle) listOf(ItemSortBy.RANDOM) else listOf(
						ItemSortBy.ALBUM,
						ItemSortBy.PARENT_INDEX_NUMBER,
						ItemSortBy.INDEX_NUMBER,
						ItemSortBy.SORT_NAME
					),
					recursive = true,
					limit = ITEM_QUERY_LIMIT,
					fields = ItemRepository.itemFields,
					albumIds = listOf(mainItem.id)
				)

				response.items
			}

			BaseItemKind.MUSIC_ARTIST -> {
				val response by api.itemsApi.getItems(
					isMissing = false,
					mediaTypes = listOf(MediaType.AUDIO),
					filters = listOf(ItemFilter.IS_NOT_FOLDER),
					sortBy = if (shuffle) listOf(ItemSortBy.RANDOM) else listOf(
						ItemSortBy.ALBUM,
						ItemSortBy.PARENT_INDEX_NUMBER,
						ItemSortBy.INDEX_NUMBER,
						ItemSortBy.SORT_NAME
					),
					recursive = true,
					limit = ITEM_QUERY_LIMIT,
					fields = ItemRepository.itemFields,
					artistIds = listOf(mainItem.id)
				)

				response.items
			}

			BaseItemKind.PLAYLIST -> {
				val response by api.itemsApi.getItems(
					parentId = mainItem.id,
					isMissing = false,
					sortBy = if (shuffle) listOf(ItemSortBy.RANDOM) else null,
					recursive = true,
					limit = ITEM_QUERY_LIMIT,
					fields = ItemRepository.itemFields
				)

				response.items
			}

			BaseItemKind.PROGRAM -> {
				val parentId = requireNotNull(mainItem.parentId)
				val channel by api.userLibraryApi.getItem(parentId)
				val channelWithProgramMetadata = channel.copy(
					premiereDate = mainItem.premiereDate,
					endDate = mainItem.endDate,
					officialRating = mainItem.officialRating,
					runTimeTicks = mainItem.runTimeTicks,
				)

				listOf(channelWithProgramMetadata)
			}

			BaseItemKind.TV_CHANNEL -> {
				val channel by api.liveTvApi.getChannel(mainItem.id)
				val currentProgram = channel.currentProgram
				if (currentProgram != null) {
					val channelWithCurrentProgramMetadata = channel.copy(
						premiereDate = currentProgram.premiereDate,
						endDate = currentProgram.endDate,
						officialRating = currentProgram.officialRating,
						runTimeTicks = currentProgram.runTimeTicks,
					)
					listOf(channelWithCurrentProgramMetadata)
				} else {
					listOf(channel)
				}
			}

			else -> {
				val parts = getParts(mainItem)
				val addIntros = allowIntros && userPreferences[UserPreferences.cinemaModeEnabled]

				if (addIntros) {
					val intros = runCatching { api.userLibraryApi.getIntros(mainItem.id).content.items }.getOrNull()
						.orEmpty()
						// Force the type to be trailer as the legacy playback UI uses it to determine if it should show the next up screen
						.map { it.copy(type = BaseItemKind.TRAILER) }

					intros + parts
				} else {
					parts
				}
			}
		}
	}

	private suspend fun getParts(item: BaseItemDto): List<BaseItemDto> = buildList {
		add(item)

		val partCount = item.partCount
		if (partCount != null && partCount > 1) {
			val response by api.videosApi.getAdditionalPart(item.id)
			addAll(response.items)
		}
	}

	override fun retrieveAndPlay(itemId: UUID, shuffle: Boolean, context: Context) {
		// Personal fork: a second OK on a wide card (or Play key) while this launch loads is ignored, so only one player opens
		if (!launchGate.tryStart(itemId)) return
		// Cleared when the launch ends however it ends: played, failed, or cancelled before it ran
		getScope(context).launch {
			val resumeSubtractDuration =
				userPreferences[UserPreferences.resumeSubtractDuration].toIntOrNull()?.seconds
					?: Duration.ZERO

			// Personal fork: a missing item shows a message instead of crashing the app
			val item = retrievingOrNull {
				withContext(Dispatchers.IO) {
					val response by api.userLibraryApi.getItem(itemId)
					response
				}
			}
			if (item == null) {
				Toast.makeText(context, R.string.msg_cannot_play, Toast.LENGTH_LONG).show()
				return@launch
			}

			val pos = item.userData?.playbackPositionTicks?.ticks?.minus(resumeSubtractDuration) ?: Duration.ZERO

			val allowIntros = pos == Duration.ZERO && item.type == BaseItemKind.MOVIE
			val items = getItems(item, allowIntros, shuffle)

			launchRetrieved(context, item, items, pos.inWholeMilliseconds.toInt(), shuffle)
		}.invokeOnCompletion { launchGate.finish(itemId) }
	}

	/** Plays [items], retrieved for [item], from [position] (milliseconds) in the first one. */
	internal fun launchRetrieved(context: Context, item: BaseItemDto, items: List<BaseItemDto>, position: Int, shuffle: Boolean) {
		// Personal fork: start a still-watching session, as the details page's Play and Resume do, so a card click or the
		// Play key that starts an episode queue doesn't carry earlier counts into "Are you still watching?"
		interactionTracker.notifyStartSession(item, items)
		playbackLauncher.launch(
			context,
			items,
			position,
			playbackControllerContainer.playbackController?.hasFragment() == true,
			0,
			shuffle,
		)
	}

	override fun retrieveAndPlay(itemIds: List<UUID>, shuffle: Boolean, position: Long?, index: Int?, context: Context) {
		getScope(context).launch {
			val resumeSubtractDuration =
				userPreferences[UserPreferences.resumeSubtractDuration].toIntOrNull()?.seconds
					?: Duration.ZERO

			// Personal fork: a missing item shows a message instead of crashing the app
			val items = retrievingOrNull {
				withContext(Dispatchers.IO) {
					val response by api.itemsApi.getItems(
						ids = itemIds,
					)
					response.items
				}
			}
			if (items.isNullOrEmpty()) {
				Toast.makeText(context, R.string.msg_cannot_play, Toast.LENGTH_LONG).show()
				return@launch
			}

			val pos = position?.ticks ?: items[0].userData?.playbackPositionTicks?.ticks?.minus(
				resumeSubtractDuration
			) ?: Duration.ZERO

			playbackLauncher.launch(
				context,
				items,
				pos.inWholeMilliseconds.toInt(),
				playbackControllerContainer.playbackController?.hasFragment() == true,
				index ?: 0,
				shuffle,
			)
		}
	}

	override fun playInstantMix(context: Context, item: BaseItemDto) {
		getScope(context).launch {
			val response = withContext(Dispatchers.IO) {
				api.instantMixApi.getInstantMixFromItem(
					itemId = item.id,
					fields = ItemRepository.itemFields
				).content
			}

			val items = response.items
			if (items.isNotEmpty()) {
				playbackLauncher.launch(context, items)
			} else {
				Toast.makeText(context, R.string.msg_no_playable_items, Toast.LENGTH_LONG).show()
			}
		}
	}

	private fun getScope(context: Context? = null) = when (context) {
		is LifecycleOwner -> context.lifecycleScope
		else -> ProcessLifecycleOwner.get().lifecycleScope
	}
}
