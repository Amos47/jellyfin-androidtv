package org.jellyfin.androidtv.data.showseasons

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jellyfin.androidtv.data.homerows.HomeRowsTransport
import org.jellyfin.sdk.api.client.util.ApiSerializer
import timber.log.Timber
import java.util.UUID

/*
 * Client for the personal fork server's "show page with every season" API: every season and episode of a show, on the
 * server or not, with each one's state, plus the Get routes that fetch seasons to the server. See docs/discovery-api.md
 * in the server repository. Stock servers answer 404. Calls share the HomeRows transport.
 */

/** The page (server `ShowSeasonsDto`). States are the server's words; the client only maps them. */
@Serializable
data class ShowSeasons(
	@SerialName("SeriesTmdbId") val seriesTmdbId: Int? = null,
	@SerialName("CanGetSeries") val canGetSeries: Boolean = false,
	@SerialName("GetSeriesSeasonCount") val getSeriesSeasonCount: Int = 0,
	@SerialName("Seasons") val seasons: List<SeasonInfo> = emptyList(),
)

@Serializable
data class SeasonInfo(
	@SerialName("SeasonNumber") val seasonNumber: Int,
	@SerialName("Name") val name: String? = null,
	@SerialName("State") val state: String,
	@SerialName("OnServer") val onServer: Int = 0,
	@SerialName("Aired") val aired: Int = 0,
	@SerialName("Total") val total: Int = 0,
	@SerialName("CanGet") val canGet: Boolean = false,
	@SerialName("Episodes") val episodes: List<EpisodeInfo> = emptyList(),
)

@Serializable
data class EpisodeInfo(
	@SerialName("SeasonNumber") val seasonNumber: Int? = null,
	@SerialName("EpisodeNumber") val episodeNumber: Int? = null,
	@SerialName("Name") val name: String? = null,
	@SerialName("Overview") val overview: String? = null,
	@SerialName("AirDate") val airDate: String? = null,
	@SerialName("RuntimeMinutes") val runtimeMinutes: Int? = null,
	@SerialName("StillUrl") val stillUrl: String? = null,
	@SerialName("ItemId") val itemId: String? = null,
	@SerialName("State") val state: String,
)

enum class GetResult { Requested, AlreadyOnItsWay }

class ShowSeasonsException(val status: Int) : Exception("Show seasons request failed with status $status")

class ShowSeasonsApi(private val transport: HomeRowsTransport) {
	private val json: Json = ApiSerializer.json

	/** The page for [seriesId]; null on a 404 (stock server, not a show) or any failure, so the caller falls back. */
	suspend fun fullSeasons(seriesId: UUID): ShowSeasons? = try {
		val result = transport.send("GET", "Shows/$seriesId/FullSeasons")
		if (result.status in 200..299) json.decodeFromString<ShowSeasons>(result.body)
		else null
	} catch (error: CancellationException) {
		throw error
	} catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
		Timber.d(error, "Failed to get the full seasons for $seriesId")
		null
	}

	/** "Get season N": asks the server to fetch it. Throws [ShowSeasonsException] unless 204 or 409. */
	suspend fun getSeason(seriesId: UUID, seasonNumber: Int): GetResult =
		post("Shows/$seriesId/Seasons/$seasonNumber/Get")

	/** "Get series": asks the server to fetch every season that can be got. Throws [ShowSeasonsException] unless 204 or 409. */
	suspend fun getAll(seriesId: UUID): GetResult = post("Shows/$seriesId/GetAll")

	private suspend fun post(path: String): GetResult {
		val status = transport.send("POST", path).status
		return when (status) {
			204 -> GetResult.Requested
			409 -> GetResult.AlreadyOnItsWay
			else -> throw ShowSeasonsException(status)
		}
	}
}
