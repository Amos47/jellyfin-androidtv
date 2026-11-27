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
import org.jellyfin.androidtv.data.itemactions.inQueueOrder
import org.jellyfin.sdk.model.api.BaseItemDto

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
 * What Watch trailers plays: the [fetched] items in the [queue]'s order (ids the server didn't return are skipped),
 * each named by the queue's title for it (the film's name), when the server sends one.
 */
fun playableQueue(queue: ActionQueue, fetched: List<BaseItemDto>): List<BaseItemDto> {
	val titles = queue.items.mapNotNull { entry -> entry.title?.takeIf { it.isNotBlank() }?.let { entry.id to it } }.toMap()
	return inQueueOrder(queue.itemIds, fetched) { it.id }.map { item -> titles[item.id]?.let { item.copy(name = it) } ?: item }
}
