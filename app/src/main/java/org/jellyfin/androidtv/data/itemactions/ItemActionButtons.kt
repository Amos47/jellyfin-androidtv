package org.jellyfin.androidtv.data.itemactions

import androidx.annotation.DrawableRes
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.isTrailer
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID

const val ITEM_ACTION_KIND_PLAY_QUEUE = "play-queue"
const val ITEM_ACTION_KIND_TOGGLE = "toggle"
const val ITEM_ACTION_KIND_REQUEST = "request"
const val ITEM_ACTION_WATCH_TRAILER = "watch-trailer"
const val ITEM_ACTION_DOWNLOAD = "download"
const val ITEM_ACTION_ICON_TRAILER = "trailer"
const val ITEM_ACTION_ICON_BOOKMARK = "bookmark"
const val ITEM_ACTION_ICON_DOWNLOAD = "download"
private const val ITEM_ACTION_STATE_ON = "on"
private val shownKinds = setOf(ITEM_ACTION_KIND_PLAY_QUEUE, ITEM_ACTION_KIND_TOGGLE, ITEM_ACTION_KIND_REQUEST)

/** A server action to show as a button on the item page. */
data class ItemActionButton(
	val action: ItemAction,
	@DrawableRes val icon: Int,
)

/** Which server buttons the item page shows, in server order, and whether the stock trailer button stays. */
data class ActionPlan(
	val buttons: List<ItemActionButton>,
	val showStockTrailer: Boolean,
)

/**
 * Plans the item page buttons for the server's [actions]. `play-queue` (Watch trailer), `toggle` (Save) and `request`
 * (Download) actions are shown, other kinds are ignored until the app knows them. A `watch-trailer` action replaces the
 * stock trailer button ([hasLocalTrailers] is whether the page would show it), so there is only one trailer button.
 */
fun actionButtonsFor(actions: List<ItemAction>, hasLocalTrailers: Boolean): ActionPlan {
	val buttons = actions
		.filter { it.kind in shownKinds }
		.map { action -> ItemActionButton(action, actionIcon(action)) }

	val hasServerTrailer = buttons.any { it.action.id == ITEM_ACTION_WATCH_TRAILER }
	return ActionPlan(buttons, showStockTrailer = hasLocalTrailers && !hasServerTrailer)
}

/** The button icon for [action]: a bookmark is filled while its toggle is on. */
@DrawableRes
fun actionIcon(action: ItemAction): Int = when (action.icon) {
	ITEM_ACTION_ICON_TRAILER -> R.drawable.ic_trailer
	ITEM_ACTION_ICON_BOOKMARK -> if (action.state == ITEM_ACTION_STATE_ON) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark
	ITEM_ACTION_ICON_DOWNLOAD -> R.drawable.ic_download
	else -> R.drawable.ic_play
}

/** Whether a press on [action] does anything: false only when the server disabled it (a film already requested). */
fun isPressable(action: ItemAction): Boolean = action.enabled != false

/**
 * Whether a press on [action] asks first: a show's Download is the server's "Get series" (same id), which always
 * confirms with the seasons it would get. A film's Download runs straight away, as before.
 */
fun confirmsGetSeries(type: BaseItemKind?, action: ItemAction): Boolean =
	type == BaseItemKind.SERIES && action.id == ITEM_ACTION_DOWNLOAD

/**
 * Picks the item page button to focus after the buttons change: the [focused] button while it is still in [buttons]
 * and can take focus, otherwise the first one that can (Resume or Play for an owned film, Watch trailer for a virtual
 * one). Null when no button can take focus.
 */
fun <T> focusTargetFor(buttons: List<T>, focused: T?, canFocus: (T) -> Boolean): T? =
	focused?.takeIf { it in buttons && canFocus(it) } ?: buttons.firstOrNull(canFocus)

/**
 * Whether the item page sends focus to the rows below its buttons once the server has answered: when none of [buttons]
 * can take focus (a virtual series without a trailer has none). Focus can't enter the rows from the toolbar otherwise,
 * because the list only lets it in through its selected row, which is the button row.
 */
fun <T> focusRowsBelowButtons(buttons: List<T>, canFocus: (T) -> Boolean): Boolean = buttons.none(canFocus)

/**
 * Remembers that the item page's buttons can't take focus, so focus goes to the first row below them: now, when the
 * page has a row below the details row, and again whenever rows are added there later (the series page's Seasons row
 * can land after the buttons are settled, even on a page that had no other rows).
 */
class RowsBelowButtonsFocus {
	private var requested = false

	/** The buttons can't take focus. Returns whether a row below them can be selected now. */
	fun request(rowCount: Int): Boolean {
		requested = true
		return rowCount >= MIN_ROWS
	}

	/** Rows were added right below the details row. Returns whether the first of them should be selected. */
	fun onRowsAdded(rowCount: Int): Boolean = requested && rowCount >= MIN_ROWS

	/** The buttons were rebuilt; they decide again. */
	fun reset() {
		requested = false
	}

	private companion object {
		/** The details row and one row below it. */
		const val MIN_ROWS = 2
	}
}

/**
 * Whether the item page moves focus to its default button. It does when nothing has focus, when the focused view has
 * left the window (stale focus crashes the next D-pad press), when focus is still on the page being left (its views stay
 * in the window while it fades out, and lose focus once they go, leaving the page with none), when focus is on a button
 * row button that is going away, or when the button row was just attached or re-added. Any other focus on the page is
 * the user's choice.
 */
fun shouldTakeFocus(
	hasFocus: Boolean,
	focusAttached: Boolean,
	focusInPage: Boolean,
	focusInRow: Boolean,
	rowRebuilt: Boolean,
): Boolean = !hasFocus || !focusAttached || !focusInPage || focusInRow || rowRebuilt

/**
 * Pairs each of [buttons] with its new action after a press: the action with the same id in [refreshed] (the page's
 * actions fetched again after the POST), or [posted] (the POST's answer) for the action that was pressed. One press can
 * change other actions too (a Download also saves the title, so Save turns on). [posted] is null for a refetch
 * without a press of these buttons (a Get from the show page's seasons). Buttons whose action isn't answered,
 * or that have no action ([actionOf] null), are left out and keep what they show.
 */
fun <B> actionUpdatesById(
	buttons: List<B>,
	actionOf: (B) -> ItemAction?,
	refreshed: List<ItemAction>,
	posted: ItemAction?,
): List<Pair<B, ItemAction>> {
	val byId = refreshed.associateBy { it.id } + listOfNotNull(posted?.let { it.id to it })
	return buttons.mapNotNull { button ->
		val id = actionOf(button)?.id ?: return@mapNotNull null
		byId[id]?.let { button to it }
	}
}

/** Puts [items] in the order of [ids]; ids without an item (not returned by the server) are skipped. */
fun <T> inQueueOrder(ids: List<UUID>, items: List<T>, id: (T) -> UUID): List<T> {
	val byId = items.associateBy(id)
	return ids.mapNotNull { byId[it] }
}

/**
 * What a `play-queue` action plays: the [fetched] items in the [queue]'s order (ids the server didn't return are
 * skipped), each named by the queue's `Title` for it (for a trailer, the film's name) when the server sends one. The
 * queue's `Subtitle` ("Trailer · 1994") goes in `seriesName`, which both players show as the second line under the
 * title (the old player through [trailerSubtitle]). These are copies for the player only.
 */
fun playableQueue(queue: ActionQueue, fetched: List<BaseItemDto>): List<BaseItemDto> {
	val entries = queue.items.associateBy { it.id }
	return inQueueOrder(queue.itemIds, fetched) { it.id }.map { item ->
		val entry = entries[item.id] ?: return@map item
		val title = entry.title?.takeIf { it.isNotBlank() }
		val subtitle = entry.subtitle?.takeIf { it.isNotBlank() }
		if (title == null && subtitle == null) item
		else item.copy(name = title ?: item.name, seriesName = subtitle ?: item.seriesName)
	}
}

/**
 * The old player's second line for a trailer: its queue subtitle ([playableQueue]), null for anything else (the line
 * is otherwise only for episodes).
 */
fun trailerSubtitle(item: BaseItemDto): String? = item.seriesName?.takeIf { isTrailer(item) }

/** The list a film page's queues are started from: the page's list id (opened from a list page), else none. */
fun queueListId(pageListId: String?): String? = pageListId?.takeIf { it.isNotBlank() }

/** Ignores further presses of a server action while its queue fetch is in flight. */
class ActionPressGate {
	private var inFlight = false

	/** True when this press may start; false while an earlier one is still in flight. */
	fun tryStart(): Boolean {
		if (inFlight) return false
		inFlight = true
		return true
	}

	fun finish() {
		inFlight = false
	}
}
