package org.jellyfin.androidtv.data.discoverylists

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jellyfin.androidtv.data.homerows.HomeRowsTransport
import org.jellyfin.androidtv.data.itemactions.ActionQueue
import org.jellyfin.androidtv.data.itemactions.ItemAction
import org.jellyfin.androidtv.data.itemactions.ItemActionsException
import org.jellyfin.sdk.api.client.util.ApiSerializer
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.serializer.UUIDSerializer
import timber.log.Timber
import java.net.URLEncoder
import java.util.UUID

/*
 * Client for the personal fork server's discovery list pages: a series-style page for one list, plus the list's
 * actions and trailer queue. See "List pages (clients)" in docs/discovery-api.md in the server repository. Stock
 * servers answer 404. Calls share the HomeRows transport.
 */

/** A list's page (server `DiscoveryListPageDto`). The backdrop and primary ids are films of [items]. */
@Serializable
data class DiscoveryListPage(
	@SerialName("Id") val id: String,
	@SerialName("Title") val title: String? = null,
	@SerialName("Overview") val overview: String? = null,
	@SerialName("BackdropItemId") @Serializable(with = UUIDSerializer::class) val backdropItemId: UUID? = null,
	@SerialName("PrimaryItemId") @Serializable(with = UUIDSerializer::class) val primaryItemId: UUID? = null,
	@SerialName("Items") val items: List<BaseItemDto> = emptyList(),
)

sealed interface ListPageResult {
	data class Loaded(val page: DiscoveryListPage) : ListPageResult

	/** The server doesn't know the list (404), which includes stock servers. */
	data object Missing : ListPageResult

	/** Any other failure (network, 5xx, bad body). */
	data object Failed : ListPageResult
}

class DiscoveryListApi(private val transport: HomeRowsTransport) {
	private val json: Json = ApiSerializer.json

	/** The page for [listId], with the films' overviews, images and user data (as the web asks). */
	suspend fun page(listId: String): ListPageResult = try {
		val result = transport.send("GET", "${listPath(listId)}/Page", pageQuery)
		when {
			result.status in 200..299 -> ListPageResult.Loaded(json.decodeFromString<DiscoveryListPage>(result.body))
			result.status == 404 -> ListPageResult.Missing
			else -> ListPageResult.Failed
		}
	} catch (error: CancellationException) {
		throw error
	} catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
		Timber.d(error, "Failed to get the page of list $listId")
		ListPageResult.Failed
	}

	/** The actions to offer for [listId], in server order. Empty on a 404 or any failure. */
	suspend fun actions(listId: String): List<ItemAction> = try {
		val result = transport.send("GET", "${listPath(listId)}/Actions")
		if (result.status in 200..299) json.decodeFromString<List<ItemAction>>(result.body)
		else emptyList()
	} catch (error: CancellationException) {
		throw error
	} catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
		Timber.d(error, "Failed to get the actions of list $listId")
		emptyList()
	}

	/** The queue [actionId] plays for [listId]. Throws [ItemActionsException] on a non-2xx answer. */
	suspend fun queue(listId: String, actionId: String): ActionQueue {
		val result = transport.send("GET", "${listPath(listId)}/Actions/${encode(actionId)}/Queue")
		if (result.status !in 200..299) throw ItemActionsException(result.status)
		return json.decodeFromString<ActionQueue>(result.body)
	}

	private val pageQuery = mapOf(
		"Fields" to "PrimaryImageAspectRatio,Overview",
		"EnableImageTypes" to "Primary,Backdrop,Thumb,Logo",
		"EnableUserData" to "true",
	)

	// Encoded once here; the transport's URL parser keeps existing percent escapes as they are.
	private fun listPath(listId: String) = "Discovery/Lists/${encode(listId)}"

	private fun encode(segment: String) = URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
}
