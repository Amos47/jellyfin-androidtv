package org.jellyfin.androidtv.ui.home.serverrows

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.androidtv.data.homerows.HomeRowInstance
import org.jellyfin.androidtv.data.homerows.HomeRowItems
import org.jellyfin.androidtv.data.homerows.HomeRowPresentation
import org.jellyfin.androidtv.data.homerows.HomeRowsApi
import org.jellyfin.androidtv.ui.GridButton
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.PlayAccess
import timber.log.Timber
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/*
 * Home screen rows from the personal fork server's HomeRows API (Custom Home Rows). Rows are generic: the server
 * decides what is in them and how they look. See docs/home-rows.md.
 */

enum class ServerRowStyle { THUMB, POSTER, SQUARE, LIBRARY_BUTTONS, LIBRARY_TILES }

private val libraryKinds = setOf(BaseItemKind.COLLECTION_FOLDER, BaseItemKind.USER_VIEW)

/** How to draw a row, from its presentation hint and items. Libraries get the library rows, as on the web. */
fun serverRowStyle(presentation: HomeRowPresentation, items: List<BaseItemDto>): ServerRowStyle = when {
	presentation.cardShape == "Button" -> ServerRowStyle.LIBRARY_BUTTONS
	items.isNotEmpty() && items.all { it.type in libraryKinds } -> ServerRowStyle.LIBRARY_TILES
	presentation.cardShape == "Poster" -> ServerRowStyle.POSTER
	presentation.cardShape == "Square" -> ServerRowStyle.SQUARE
	else -> ServerRowStyle.THUMB
}

/** Hidden rows take no space: disabled, unavailable, failed, needing configuration, or empty. */
fun isRowShown(row: HomeRowInstance, items: HomeRowItems?): Boolean =
	row.enabled && row.isAvailable && items != null && items.error == null && items.items.isNotEmpty()

fun serverRowTitle(row: HomeRowInstance, items: HomeRowItems): String =
	row.title?.trim()?.takeIf { it.isNotEmpty() } ?: items.title?.takeIf { it.isNotBlank() } ?: row.provider

data class LoadedServerRow(
	val row: HomeRowInstance,
	val items: HomeRowItems,
	val title: String,
	val style: ServerRowStyle,
)

/**
 * The list a row's "See all" card opens: the presentation's list page (discovery rows and user lists), or null when the
 * row has none (stock servers, rows that aren't lists). Library rows aren't drawn as cards, so they never get one.
 */
fun seeAllFor(row: LoadedServerRow): String? = when (row.style) {
	ServerRowStyle.LIBRARY_BUTTONS, ServerRowStyle.LIBRARY_TILES -> null
	else -> row.items.presentation.pageListId?.takeIf { it.isNotBlank() }
}

/**
 * What a server home row's adapter holds: its items, then its [seeAll] card when it has one. An empty row (a refresh
 * that came back empty, which removes the row) gets no card.
 */
fun serverRowEntries(items: List<BaseItemDto>, seeAll: GridButton?): List<Any> =
	if (seeAll == null || items.isEmpty()) items else items + seeAll

/**
 * Personal fork: one row's outcome on a load. [Failed] is a row whose items request failed or took too long, so it isn't
 * known to be hidden; a reload keeps it as it is. Hidden rows (disabled, unavailable, empty, with an error) give none.
 */
sealed interface ServerRowResult {
	val id: UUID

	data class Loaded(val row: LoadedServerRow) : ServerRowResult {
		override val id: UUID get() = row.row.id
	}

	data class Failed(override val id: UUID) : ServerRowResult
}

/**
 * Loads the server layout and every shown row's first page, in parallel, in layout order. Returns null on a stock
 * server, or when the layout can't be loaded, so the caller falls back to the stock sections. A row that fails or takes
 * longer than [timeout] is [ServerRowResult.Failed]; a hidden row is left out.
 */
suspend fun loadServerRows(api: HomeRowsApi, timeout: Duration = 10.seconds): List<ServerRowResult>? {
	if (!api.isSupported()) return null

	val configuration = runCatching { api.getConfiguration(expand = true) }
		.onFailure { Timber.w(it, "Could not load the home rows layout") }
		.getOrNull() ?: return null

	return coroutineScope {
		configuration.rows
			.filter { it.enabled && it.isAvailable }
			.map { row ->
				async {
					val items = withTimeoutOrNull(timeout) {
						runCatching { api.getItems(row.id) }
							.onFailure { Timber.w(it, "Could not load home row ${row.id}") }
							.getOrNull()
					}
					when {
						items == null -> ServerRowResult.Failed(row.id)
						!isRowShown(row, items) -> null
						else -> ServerRowResult.Loaded(
							LoadedServerRow(row, items, serverRowTitle(row, items), serverRowStyle(items.presentation, items.items))
						)
					}
				}
			}
			.awaitAll()
			.filterNotNull()
	}
}

/** The rows [loadServerRows] loaded, for a first build: a row that failed or timed out is left out. */
suspend fun buildServerRows(api: HomeRowsApi, timeout: Duration = 10.seconds): List<LoadedServerRow>? =
	loadServerRows(api, timeout)?.mapNotNull { (it as? ServerRowResult.Loaded)?.row }

/**
 * The row published to the TV launcher: the first shown row that isn't a library row (personal fork). A row where
 * nothing can be played (discovery films) stays off the launcher; a mixed row is fine.
 */
fun launcherRow(rows: List<LoadedServerRow>): LoadedServerRow? = rows.firstOrNull { row ->
	row.style != ServerRowStyle.LIBRARY_BUTTONS && row.style != ServerRowStyle.LIBRARY_TILES &&
		!(row.items.items.isNotEmpty() && row.items.items.all { it.playAccess == PlayAccess.NONE })
}
