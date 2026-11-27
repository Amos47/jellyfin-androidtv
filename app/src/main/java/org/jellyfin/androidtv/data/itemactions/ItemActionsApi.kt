package org.jellyfin.androidtv.data.itemactions

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jellyfin.androidtv.data.homerows.HomeRowsTransport
import org.jellyfin.sdk.api.client.util.ApiSerializer
import org.jellyfin.sdk.model.serializer.UUIDSerializer
import timber.log.Timber
import java.util.UUID

/*
 * Client for the personal fork server's item actions API: the buttons the server offers on an item page. See
 * docs/discovery-api.md in the server repository. Stock servers answer 404, which means no extra buttons. Calls share
 * the HomeRows transport (OkHttp with the SDK's authorization header).
 */

/** One action the server offers on an item page (server `ItemActionDto`). */
@Serializable
data class ItemAction(
	@SerialName("Id") val id: String,
	@SerialName("Label") val label: String,
	@SerialName("Icon") val icon: String? = null,
	@SerialName("Kind") val kind: String,
	@SerialName("State") val state: String? = null,
	@SerialName("Labels") val labels: Map<String, String>? = null,
	@SerialName("Enabled") val enabled: Boolean? = null,
)

/** One entry of an action queue (server `ActionQueueEntryDto`). For a trailer, [filmId] is the film it belongs to. */
@Serializable
data class QueueEntry(
	@SerialName("Id") @Serializable(with = UUIDSerializer::class) val id: UUID,
	@SerialName("Title") val title: String? = null,
	@SerialName("Subtitle") val subtitle: String? = null,
	@SerialName("FilmId") @Serializable(with = UUIDSerializer::class) val filmId: UUID? = null,
)

/** What an action plays: the ids in play order, and (newer servers) a title per id. */
@Serializable
data class ActionQueue(
	@SerialName("ItemIds") val itemIds: List<@Serializable(with = UUIDSerializer::class) UUID> = emptyList(),
	@SerialName("Items") val items: List<QueueEntry> = emptyList(),
)

/** An item page's actions as loaded: [failed] when the server gave no usable answer, so [actions] is unknown. */
data class ItemActionsLoad(val actions: List<ItemAction>, val failed: Boolean)

class ItemActionsException(val status: Int) : Exception("Item actions request failed with status $status")

class ItemActionsApi(private val transport: HomeRowsTransport) {
	private val json: Json = ApiSerializer.json

	/** The actions to offer for [itemId], in server order. Empty on a 404 (stock server, missing item) or any failure. */
	suspend fun getActions(itemId: UUID): List<ItemAction> = loadActions(itemId).actions

	/**
	 * The actions for [itemId], and whether the load failed: callers that act on there being no actions ("Not in your
	 * library") can tell "none" from "unknown". Unlike the web's `loadItemActions`, a 404 counts as failed too: a stock
	 * server (or a missing item) can't say whether the item is in the library.
	 */
	suspend fun loadActions(itemId: UUID): ItemActionsLoad = try {
		val result = transport.send("GET", "Items/$itemId/Actions")
		if (result.status in 200..299) ItemActionsLoad(json.decodeFromString<List<ItemAction>>(result.body), failed = false)
		else ItemActionsLoad(emptyList(), failed = true)
	} catch (error: CancellationException) {
		throw error
	} catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
		Timber.d(error, "Failed to get item actions for $itemId")
		ItemActionsLoad(emptyList(), failed = true)
	}

	/** Runs [actionId] (a `toggle` or `request` action) on [itemId] and answers the updated action; null on any failure. */
	suspend fun post(itemId: UUID, actionId: String): ItemAction? = try {
		postOrThrow(itemId, actionId)
	} catch (error: CancellationException) {
		throw error
	} catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
		Timber.w(error, "Failed to run item action $actionId for $itemId")
		null
	}

	/**
	 * Personal fork: [post] that says why it failed, for a caller that shows it (the show page's Get series). Throws
	 * [ItemActionsException] on a non-2xx answer, and the transport's or the decoder's error otherwise.
	 */
	suspend fun postOrThrow(itemId: UUID, actionId: String): ItemAction {
		val result = transport.send("POST", "Items/$itemId/Actions/$actionId")
		if (result.status !in 200..299) throw ItemActionsException(result.status)
		return json.decodeFromString<ItemAction>(result.body)
	}

	/**
	 * What [actionId] plays for [itemId], in play order. [listId] (a discovery list page) is sent when given. Throws
	 * [ItemActionsException] on a non-2xx answer.
	 */
	suspend fun getQueue(itemId: UUID, actionId: String, listId: String? = null): ActionQueue {
		val query = if (listId != null) mapOf("listId" to listId) else emptyMap()
		val result = transport.send("GET", "Items/$itemId/Actions/$actionId/Queue", query)
		if (result.status !in 200..299) throw ItemActionsException(result.status)
		return json.decodeFromString<ActionQueue>(result.body)
	}
}
