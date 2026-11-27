package org.jellyfin.androidtv.ui.itemdetail.seasons

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.data.itemactions.ItemAction
import org.jellyfin.androidtv.data.itemactions.ItemActionsException
import org.jellyfin.androidtv.data.itemactions.confirmsGetSeries
import org.jellyfin.androidtv.data.showseasons.GetResult
import org.jellyfin.androidtv.data.showseasons.ShowSeasons
import org.jellyfin.androidtv.data.showseasons.ShowSeasonsApi
import org.jellyfin.androidtv.data.showseasons.ShowSeasonsException
import org.jellyfin.sdk.model.api.BaseItemKind
import timber.log.Timber
import java.util.UUID
import kotlin.coroutines.CoroutineContext

// Personal fork: Get season and Get series from the show page's Seasons and Episodes rows, the confirmation before Get
// series, and the polling that keeps the statuses live while a season is on its way. No Android here: the screen
// passes its dialogs, toasts and timer in (SeasonsRows.kt), so the behaviour is unit tested.

/** The screen's dialogs and toasts. */
interface SeasonGetsUi {
	/** A list of [choices] (Cancel included, as the last); [onChoice] gets the one picked. Dismissing picks nothing. */
	fun choose(title: String?, choices: List<TapChoice>, onChoice: (TapChoice) -> Unit)

	/** A yes/cancel question; [onConfirm] runs only on [confirmLabel]. */
	fun confirm(question: UiText, confirmLabel: UiText, onConfirm: () -> Unit)

	fun toast(text: UiText)

	/** Closes the dialog [choose] or [confirm] has open, if any: the page went away under it. */
	fun dismiss()
}

/** Runs [tick] once after [delayMs]; disposing the handle before then drops it. */
fun interface PollScheduler {
	fun schedule(delayMs: Long, tick: () -> Unit): DisposableHandle
}

/**
 * Where a choices dialog starts: on Cancel, so a remote's second OK after opening it sends nothing ([tapChoices] puts
 * Cancel last). -1 when there is no Cancel.
 */
fun defaultChoiceIndex(choices: List<TapChoice>): Int = choices.indexOf(TapChoice.Cancel)

/** The question before Get series: [SeasonDisplay.getSeriesConfirmation], or "Get the whole series?" without the seasons. */
fun getSeriesQuestion(show: ShowSeasons?): UiText =
	show?.let(SeasonDisplay::getSeriesConfirmation) ?: UiText(R.string.series_get_confirm_whole)

/** Whether a season of [show] is on its way to the server, so its statuses change without the user doing anything. */
fun isOnItsWay(show: ShowSeasons?): Boolean =
	show?.seasons.orEmpty().any { it.state == REQUESTED || it.state == DOWNLOADING }

/**
 * Sharkfin's `getFailedMessage`: why Get [season] (or the series, for null) failed. A server answer says its status
 * ("the server answered 500. Try again later."), anything else its message.
 */
fun getFailedMessage(season: Int?, error: Throwable): UiText {
	val status = when (error) {
		is ShowSeasonsException -> error.status
		is ItemActionsException -> error.status
		else -> null
	}
	val message = error.message ?: error.javaClass.simpleName
	return when {
		status != null && season != null -> UiText(R.string.season_get_failed_status, listOf(season, status))
		status != null -> UiText(R.string.series_get_failed_status, listOf(status))
		season != null -> UiText(R.string.season_get_failed, listOf(season, message))
		else -> UiText(R.string.series_get_failed, listOf(message))
	}
}

/**
 * What an item page's action button says when its press failed: the series' Get series says why ([getFailedMessage]),
 * as the Seasons rows' own Gets do, and nothing on a 409 (already on its way, or nothing left to get: the seasons only
 * reload); any other action the page's plain "That didn't work".
 */
fun actionFailedMessage(type: BaseItemKind?, action: ItemAction, error: Throwable): UiText? = when {
	!confirmsGetSeries(type, action) -> UiText(R.string.item_action_failed)
	(error as? ItemActionsException)?.status == HTTP_CONFLICT -> null
	else -> getFailedMessage(season = null, error)
}

private const val HTTP_CONFLICT = 409

const val SEASON_POLL_INTERVAL_MS = 30_000L
private const val REQUESTED = "requested"
private const val DOWNLOADING = "downloading"

/**
 * The Get controls of one series page. A Get runs one at a time: while it (and the reload after it) is in flight, the
 * cards and dialogs ignore further presses. After any Get the seasons reload in place ([reload]), then the page's
 * action buttons ([refreshActions]); a 409 (already on its way, or nothing left to get) only reloads, any other
 * failure also says so. While the page is in front ([resume] to [pause]) and a season is requested or downloading,
 * the seasons reload every [SEASON_POLL_INTERVAL_MS]; a tick while a reload is running is skipped.
 */
@Suppress("LongParameterList")
class SeasonGets(
	private val seriesId: UUID,
	private val api: ShowSeasonsApi,
	private val scope: CoroutineScope,
	private val ui: SeasonGetsUi,
	private val scheduler: PollScheduler,
	/** The seasons the page shows now; null before they land (or on a stock server). */
	private val show: () -> ShowSeasons?,
	/** Asks for the seasons again and updates the rows in place; the page keeps them when that fails. */
	private val reload: suspend () -> Unit,
	private val refreshActions: () -> Unit,
	/** A Get was accepted (not "already on its way"): Home rebuilds its rows when it shows again. */
	private val onGot: () -> Unit = {},
	private val io: CoroutineContext = Dispatchers.IO,
) {
	private var getting = false
	private var reloading = false
	private var resumed = false
	private var stopped = false
	private var pendingPoll: DisposableHandle? = null

	/** The status card: its Get label ("Get season 4", "Get missing 2") gets the season. */
	fun onStatusClicked(item: StatusItem) {
		if (item.line.getLabel == null) return
		getSeason(item.season.seasonNumber)
	}

	/**
	 * A card in the Episodes row without a library item: the choices [SeasonDisplay.tapChoices] gives, as a list; a lone
	 * note as a toast; nothing for none (an on-server episode whose library card didn't load, one not aired).
	 */
	fun onMissingEpisodeClicked(item: MissingEpisode) {
		if (getting) return
		val choices = SeasonDisplay.tapChoices(item.episode, item.season, canGetSeries = show()?.canGetSeries == true)
		val note = choices.singleOrNull() as? TapChoice.Note
		when {
			choices.isEmpty() -> Unit
			note != null -> ui.toast(note.title)
			else -> ui.choose(item.episode.name, choices) { choice ->
				when (choice) {
					is TapChoice.GetSeason -> getSeason(choice.number)
					TapChoice.GetSeries -> confirmGetSeries()
					TapChoice.Cancel, is TapChoice.Note -> Unit
				}
			}
		}
	}

	/** Get series, after the confirmation ([getSeriesQuestion]). */
	fun confirmGetSeries() {
		if (getting) return
		ui.confirm(getSeriesQuestion(show()), UiText(R.string.series_get_confirm_button)) {
			send(season = null) { api.getAll(seriesId) }
		}
	}

	/** The page's own Get series (its action button) went through: the seasons follow. */
	fun onSeriesGot() {
		scope.launch { reloadNow() }
	}

	/** The seasons just landed or changed: poll if one is on its way. */
	fun showChanged() = schedulePoll()

	fun resume() {
		resumed = true
		schedulePoll()
	}

	fun pause() {
		resumed = false
		cancelPoll()
		// A dialog left open would Get from a page no longer in front
		ui.dismiss()
	}

	/** The page was rebuilt or destroyed: this controller never polls again. */
	fun stop() {
		stopped = true
		pause()
	}

	private fun getSeason(number: Int) = send(season = number) { api.getSeason(seriesId, number) }

	private fun send(season: Int?, get: suspend () -> GetResult) {
		if (getting) return
		getting = true
		scope.launch {
			try {
				val result = withContext(io) { get() }
				Timber.i("Get ${season?.let { "season $it" } ?: "series"} of $seriesId: $result")
				if (result == GetResult.Requested) onGot()
			} catch (error: CancellationException) {
				throw error
			} catch (@Suppress("TooGenericExceptionCaught") error: Throwable) {
				Timber.w(error, "Failed to get ${season?.let { "season $it" } ?: "the series"} of $seriesId")
				ui.toast(getFailedMessage(season, error))
			}

			try {
				reloadNow()
				refreshActions()
			} finally {
				getting = false
			}
		}
	}

	private suspend fun reloadNow() {
		reloading = true
		try {
			reload()
		} finally {
			reloading = false
		}
		schedulePoll()
	}

	private fun schedulePoll() {
		val inFront = resumed && !stopped
		if (!inFront || pendingPoll != null || !isOnItsWay(show())) return
		pendingPoll = scheduler.schedule(SEASON_POLL_INTERVAL_MS) {
			pendingPoll = null
			onPollTick()
		}
	}

	private fun onPollTick() {
		if (stopped || !resumed) return
		// The reload running now sets the next tick when it ends
		if (reloading) return
		scope.launch { reloadNow() }
	}

	private fun cancelPoll() {
		pendingPoll?.dispose()
		pendingPoll = null
	}
}
