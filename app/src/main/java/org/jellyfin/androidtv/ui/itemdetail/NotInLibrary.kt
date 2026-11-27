package org.jellyfin.androidtv.ui.itemdetail

import org.jellyfin.androidtv.data.itemactions.ITEM_ACTION_WATCH_TRAILER
import org.jellyfin.androidtv.data.itemactions.ItemActionsLoad
import org.jellyfin.sdk.model.api.BaseItemDto

/*
 * Personal fork: the "Not in your library" line on a discovery film or show page (Sharkfin's grey line in the Play
 * spot, the web's `createNotInLibraryLine`). It shows only when the server answered the page's actions and offered no
 * trailer; a failed load leaves it hidden, as the answer is unknown.
 */

/** A discovery film or show whose actions loaded, with no `watch-trailer`: the page says it isn't in the library. */
fun isNotInLibrary(item: BaseItemDto, load: ItemActionsLoad): Boolean =
	item.isDiscoveryItem && !load.failed && load.actions.none { it.id == ITEM_ACTION_WATCH_TRAILER }

/**
 * Drives the line through [show]. Each [begin] hides it and returns the callback for that page's actions load; a
 * callback from an earlier [begin] (a load for a page since rebuilt or replaced) changes nothing.
 */
class NotInLibraryLine(private val show: (Boolean) -> Unit) {
	private var generation = 0

	fun begin(item: BaseItemDto): (ItemActionsLoad) -> Unit {
		val mine = ++generation
		show(false)
		return { load -> if (mine == generation) show(isNotInLibrary(item, load)) }
	}
}
