package org.jellyfin.androidtv.ui.discoverylist

import androidx.annotation.StringRes
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.data.discoverylists.DiscoveryListApi
import org.jellyfin.androidtv.data.discoverylists.DiscoveryListPage
import org.jellyfin.androidtv.data.discoverylists.ListPageResult
import org.jellyfin.androidtv.data.itemactions.ActionQueue
import org.jellyfin.androidtv.data.itemactions.ITEM_ACTION_KIND_PLAY_QUEUE
import org.jellyfin.androidtv.data.itemactions.ItemAction
import org.jellyfin.sdk.model.api.BaseItemDto
import java.util.UUID

/*
 * Personal fork: what a discovery list's page shows (Sharkfin's DiscoveryListView, TV form). Everything comes from the
 * server: `Discovery/Lists/{id}/Page` and `/Actions`. See DiscoveryListFragment for the page itself.
 */

sealed interface DiscoveryListState {
	data object Loading : DiscoveryListState

	/** The page, and its first `play-queue` action, offered as the Watch trailers button. */
	data class Loaded(val page: DiscoveryListPage, val watchTrailers: ItemAction?) : DiscoveryListState

	/** The server doesn't know the list (404, stock servers too). */
	data object Missing : DiscoveryListState

	data object Failed : DiscoveryListState
}

/**
 * Loads one list's page and actions. The page calls [show] each time it is shown: the first show loads, and so does a
 * show after a failure; a loaded or missing list is kept (Back from a film keeps the page as it was).
 */
class DiscoveryListLoader(
	private val listId: String,
	private val api: DiscoveryListApi,
) {
	var state: DiscoveryListState = DiscoveryListState.Loading
		private set

	suspend fun show(): DiscoveryListState {
		if (state is DiscoveryListState.Loaded || state is DiscoveryListState.Missing) return state

		state = coroutineScope {
			val actions = async { api.actions(listId) }
			when (val result = api.page(listId)) {
				is ListPageResult.Loaded -> DiscoveryListState.Loaded(result.page, watchTrailersAction(actions.await()))
				ListPageResult.Missing -> DiscoveryListState.Missing.also { actions.cancel() }
				ListPageResult.Failed -> DiscoveryListState.Failed.also { actions.cancel() }
			}
		}
		return state
	}
}

/** The list's Watch trailers button: its first `play-queue` action, as on Sharkfin. */
fun watchTrailersAction(actions: List<ItemAction>): ItemAction? = actions.firstOrNull { it.kind == ITEM_ACTION_KIND_PLAY_QUEUE }

/** The line the page shows in place of films: none while loading or when there are films. */
@StringRes
fun messageFor(state: DiscoveryListState): Int? = when (state) {
	DiscoveryListState.Loading -> null
	is DiscoveryListState.Loaded -> if (state.page.items.isEmpty()) R.string.discovery_list_no_items else null
	DiscoveryListState.Missing -> R.string.discovery_list_missing
	DiscoveryListState.Failed -> R.string.discovery_list_failed
}

/** The button under the message: Retry for a list that failed to load, Back for one the server doesn't know. */
enum class DiscoveryListButton { RETRY, BACK }

fun messageButtonFor(state: DiscoveryListState): DiscoveryListButton? = when (state) {
	DiscoveryListState.Failed -> DiscoveryListButton.RETRY
	DiscoveryListState.Missing -> DiscoveryListButton.BACK
	else -> null
}

/** The page's title: the server's, else the title of the row it was opened from. */
fun pageTitle(state: DiscoveryListState, rowTitle: String): String =
	(state as? DiscoveryListState.Loaded)?.page?.title?.takeIf { it.isNotBlank() } ?: rowTitle

/** The header's backdrop: the list's backdrop film, else none. */
fun backdropItem(page: DiscoveryListPage): BaseItemDto? = page.backdropItemId?.let { id -> page.items.firstOrNull { it.id == id } }

/** The films as rows of a grid with [columns] columns, in list order. */
fun <T> filmRows(films: List<T>, columns: Int): List<List<T>> = films.chunked(columns)

/** Where a film is on the page: its grid row (the header is row 0) and column. */
data class FilmPlace(val row: Int, val column: Int)

/**
 * The column to select when focus moves into another film row (each row scrolls on its own, so it would otherwise land
 * where that row was last left): the column focus came from, or the row's last film when the row is shorter. Null for
 * an empty row.
 */
fun columnOnRowChange(previousColumn: Int, rowSize: Int): Int? =
	if (rowSize <= 0) null else previousColumn.coerceIn(0, rowSize - 1)

fun filmPlace(index: Int, columns: Int) = FilmPlace(row = 1 + index / columns, column = index % columns)


/**
 * The film to select when the player closes after Watch trailers (Sharkfin's DiscoveryListFocus), by its place in
 * [films]: the film of the trailer the player was on, [playerPosition] in [playerQueue] (a place past the end is the
 * last trailer). The film is its [queue] entry's `FilmId`, else the entry itself. Null when the player was on something
 * that isn't in [queue], or the film isn't on the page.
 */
fun filmAfterTrailers(queue: ActionQueue, playerQueue: List<UUID>, playerPosition: Int, films: List<BaseItemDto>): Int? {
	if (playerQueue.isEmpty() || playerPosition < 0) return null
	val playing = playerQueue[playerPosition.coerceAtMost(playerQueue.lastIndex)]
	if (playing !in queue.itemIds) return null
	val filmId = queue.items.firstOrNull { it.id == playing }?.filmId ?: playing
	return films.indexOfFirst { it.id == filmId }.takeIf { it >= 0 }
}

/**
 * Whether the player keeps `VideoQueueManager`'s place in the queue up to date, so [filmAfterTrailers] can be trusted.
 * The old player and the external one do; the new player (`playbackRewriteVideoEnabled`) never moves it, so after it
 * the page selects nothing rather than the wrong film.
 */
fun playerKeepsQueuePlace(newPlayerEnabled: Boolean): Boolean = !newPlayerEnabled

/** The toast after a Retry: the failed message when the list failed again (nothing re-renders then), else none. */
@StringRes
fun retryFailedMessage(state: DiscoveryListState): Int? = if (state == DiscoveryListState.Failed) R.string.discovery_list_failed else null

/** What the page gives focus to after it renders or comes back to the front. */
enum class DiscoveryListFocus { MESSAGE_BUTTON, WATCH_TRAILERS, FIRST_FILM }

/**
 * Focus after the page goes from [previous] to [state]: Retry or Back as it shows (the header had nothing focusable
 * while loading); after a list loads in place of Retry, which had focus and is gone, Watch trailers, else the first
 * film. A first load keeps the grid's own focus. Null to leave focus as it is.
 */
fun focusAfterRender(previous: DiscoveryListState?, state: DiscoveryListState): DiscoveryListFocus? = when {
	messageButtonFor(state) != null -> DiscoveryListFocus.MESSAGE_BUTTON
	previous == null || messageButtonFor(previous) == null || state !is DiscoveryListState.Loaded -> null
	state.watchTrailers != null -> DiscoveryListFocus.WATCH_TRAILERS
	state.page.items.isNotEmpty() -> DiscoveryListFocus.FIRST_FILM
	else -> null
}

/** Focus when the page is back in front: Retry or Back when it shows one, since it may have shown while behind another page. */
fun focusOnResume(state: DiscoveryListState): DiscoveryListFocus? =
	if (messageButtonFor(state) != null) DiscoveryListFocus.MESSAGE_BUTTON else null
