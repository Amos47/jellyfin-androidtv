package org.jellyfin.androidtv.ui.itemdetail.seasons

import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.leanback.widget.ClassPresenterSelector
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.ObjectAdapter
import androidx.leanback.widget.Row
import androidx.leanback.widget.RowPresenter
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.auth.repository.UserRepository
import org.jellyfin.androidtv.data.repository.ItemRepository
import org.jellyfin.androidtv.data.showseasons.ShowSeasons
import org.jellyfin.androidtv.data.showseasons.ShowSeasonsApi
import org.jellyfin.androidtv.ui.browsing.BrowsingUtils
import org.jellyfin.androidtv.ui.home.HomeRebuildSignal
import org.jellyfin.androidtv.ui.itemdetail.hasSeriesChildRows
import org.jellyfin.androidtv.ui.itemhandling.BaseItemDtoBaseRowItem
import org.jellyfin.androidtv.ui.itemhandling.ItemRowAdapter
import org.jellyfin.androidtv.ui.presentation.CardPresenter
import org.jellyfin.androidtv.ui.presentation.CustomListRowPresenter
import org.jellyfin.androidtv.ui.presentation.MutableObjectAdapter
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.tvShowsApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.koin.android.ext.android.inject
import timber.log.Timber
import java.util.UUID

/** The series page as these rows need it (FullDetailsFragment). */
interface SeasonsRowsPage {
	/** Whether the page still shows [seriesId] in [rows] (not rebuilt or moved on since a load started). */
	fun showsSeasonsRows(seriesId: UUID, rows: MutableObjectAdapter<Row>): Boolean

	/** The details row (title and buttons), the top of [rows]. */
	fun seasonsRowsDetailsRow(): Row

	/** The rows were just added below the details row: if its buttons can't take focus, the first new row selects. */
	fun onSeasonsRowsAddedBelowButtons()

	/** A Get from these rows went through (or failed) and the seasons reloaded: the action buttons follow. */
	fun onSeasonsGot()

	/** Moves focus to card [index] of [row], only while focus is in that row (a reload never pulls it in from elsewhere). */
	fun selectSeasonsRowsItem(row: Row, index: Int)
}

/**
 * The app's alert dialogs (as the page's delete confirmation) and a toast while the page is in front. The open dialog
 * closes when the page pauses or the rows stop ([dismiss]), so it never Gets from a page that went away.
 */
class SeasonGetsDialogs(private val fragment: Fragment) : SeasonGetsUi {
	private var open: AlertDialog? = null
	private val pauseObserver = object : DefaultLifecycleObserver {
		override fun onPause(owner: LifecycleOwner) = dismiss()
	}

	override fun choose(title: String?, choices: List<TapChoice>, onChoice: (TapChoice) -> Unit) {
		val context = fragment.context ?: return
		val dialog = AlertDialog.Builder(context)
			.apply { if (title != null) setTitle(title) }
			.setItems(choices.map { it.title.resolve(context) }.toTypedArray()) { _, which -> onChoice(choices[which]) }
			.create()
		// Opens on Cancel, so OK on a dimmed episode and OK again doesn't send a Get
		val start = defaultChoiceIndex(choices)
		if (start >= 0) dialog.setOnShowListener {
			dialog.listView?.apply {
				setSelection(start)
				requestFocus()
			}
		}
		show(dialog)
	}

	override fun confirm(question: UiText, confirmLabel: UiText, onConfirm: () -> Unit) {
		val context = fragment.context ?: return
		val dialog = AlertDialog.Builder(context)
			.setTitle(question.resolve(context))
			.setNegativeButton(R.string.episode_get_cancel, null)
			.setPositiveButton(confirmLabel.resolve(context)) { _, _ -> onConfirm() }
			.create()
		// Opens on Cancel, so a second OK doesn't send the Get
		dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus() }
		show(dialog)
	}

	override fun toast(text: UiText) {
		val context = fragment.context ?: return
		if (fragment.isResumed) Toast.makeText(context, text.resolve(context), Toast.LENGTH_LONG).show()
	}

	override fun dismiss() {
		val dialog = open ?: return
		open = null
		fragment.lifecycle.removeObserver(pauseObserver)
		dialog.dismiss()
	}

	// One dialog at a time, watched for the page pausing until it closes
	private fun show(dialog: AlertDialog) {
		dismiss()
		open = dialog
		fragment.lifecycle.addObserver(pauseObserver)
		dialog.setOnDismissListener {
			if (open !== dialog) return@setOnDismissListener
			open = null
			fragment.lifecycle.removeObserver(pauseObserver)
		}
		dialog.show()
	}
}

/**
 * One row item per library episode, so a refresh keeps the cards that didn't change; an episode that did (watched,
 * or played partway, after playback) gets a new item, so its card shows the new state.
 */
class LibraryRowItems {
	private val byId = mutableMapOf<UUID, BaseItemDtoBaseRowItem>()

	operator fun get(item: BaseItemDto): BaseItemDtoBaseRowItem {
		val known = byId[item.id]
		if (known != null && known.baseItem == item) return known
		return BaseItemDtoBaseRowItem(item).apply { showLastPlayed = true }.also { byId[item.id] = it }
	}
}

/** The Seasons row; [selectedIndex] is the selected season's card, where D-pad focus enters the row. */
class SeasonsListRow(header: HeaderItem, adapter: ObjectAdapter, val selectedIndex: () -> Int) : ListRow(header, adapter)

/**
 * The page's row presenter for [SeasonsListRow]: a bound Seasons row starts on the selected season instead of the first
 * card, so moving down into it keeps the Episodes row on the season it shows.
 */
class SeasonsListRowPresenter(topPadding: Int) : CustomListRowPresenter(topPadding) {
	override fun onBindRowViewHolder(holder: RowPresenter.ViewHolder, item: Any) {
		super.onBindRowViewHolder(holder, item)
		val row = item as? SeasonsListRow ?: return
		(holder as? ViewHolder)?.gridView?.selectedPosition = row.selectedIndex()
	}
}

/** [PollScheduler] on the main thread. */
class MainThreadPollScheduler : PollScheduler {
	private val handler = Handler(Looper.getMainLooper())

	override fun schedule(delayMs: Long, tick: () -> Unit): DisposableHandle {
		val runnable = Runnable { tick() }
		handler.postDelayed(runnable, delayMs)
		return DisposableHandle { handler.removeCallbacks(runnable) }
	}
}

/**
 * Personal fork: the series page's Seasons row (every season with its status) and Episodes row (the selected season:
 * its status card, then library episodes as today's cards and missing ones dimmed), from the server's FullSeasons.
 * The rows go where the stock Seasons row was (after Next up); when the server doesn't answer, the stock Seasons row
 * goes there instead, as before. Focusing or clicking a season swaps the Episodes row in place, without moving focus.
 * A load only lands on the page that started it ([SeasonsLoadGuard]), and a later failure keeps the shown rows.
 * Clicks on the status card and the dimmed episodes go to [SeasonGets], which also keeps the statuses live while the
 * page is resumed; [stop] ends that when the page rebuilds. A season with nothing to show has no Episodes row.
 */
class SeasonsRowsController<P>(
	private val fragment: P,
	private val rows: MutableObjectAdapter<Row>,
	private val series: BaseItemDto,
	/** The Next up row, which the new rows follow; null when the page has none. */
	private val nextUpRow: Row?,
	private val guard: SeasonsLoadGuard,
	/** The page's last shown season per series, which a rebuilt page (Back from an episode) opens on. */
	private val remembered: RememberedSeasons,
) where P : Fragment, P : SeasonsRowsPage {
	private val showSeasonsApi by fragment.inject<ShowSeasonsApi>()
	private val api by fragment.inject<ApiClient>()
	private val userRepository by fragment.inject<UserRepository>()
	private val homeRebuild by fragment.inject<HomeRebuildSignal>()

	private val selectedSeason = MutableStateFlow<Int?>(null)
	// Where the selected season is in the Seasons row, which the row starts on when it binds
	private var seasonsIndex = 0
	private val seasonsAdapter = MutableObjectAdapter<Any>(SeasonCardPresenter(selectedSeason))
	private val episodesAdapter = MutableObjectAdapter<Any>(
		ClassPresenterSelector().apply {
			addClassPresenter(StatusItem::class.java, SeasonStatusCardPresenter())
			addClassPresenter(MissingEpisode::class.java, MissingEpisodeCardPresenter())
			addClassPresenter(BaseItemDtoBaseRowItem::class.java, CardPresenter(true, EPISODE_CARD_HEIGHT))
		}
	)

	/** The seasons the rows show; null before they land, or when the server didn't answer. */
	var show: ShowSeasons? = null
		private set
	private var stopped = false
	private val library = mutableMapOf<String, BaseItemDto>()
	// Back from playback: the next reload to land loads the library episodes again (their watched state)
	private val libraryRefresh = PendingLibraryRefresh()
	private val rowItems = LibraryRowItems()
	private var seasonsRow: SeasonsListRow? = null
	private val episodesRow by lazy { ListRow(HeaderItem(fragment.getString(R.string.lbl_episodes)), episodesAdapter) }
	// The status card while it has focus, so a reload that gives it a Get label can move focus off it
	private var focusedStatus: StatusItem? = null

	private val gets = SeasonGets(
		seriesId = series.id,
		api = showSeasonsApi,
		scope = fragment.lifecycleScope,
		ui = SeasonGetsDialogs(fragment),
		scheduler = MainThreadPollScheduler(),
		show = { show },
		reload = ::reload,
		refreshActions = { if (fragment.isAdded) fragment.onSeasonsGot() },
		onGot = { homeRebuild.request() },
	)

	// Polls only while the page is resumed; added now, so a page already resumed starts at once
	private val lifecycleObserver = object : DefaultLifecycleObserver {
		override fun onResume(owner: LifecycleOwner) = gets.resume()
		override fun onPause(owner: LifecycleOwner) = gets.pause()
		override fun onDestroy(owner: LifecycleOwner) = stop()
	}

	init {
		fragment.lifecycle.addObserver(lifecycleObserver)
	}

	/** Asks the server for the seasons and adds the rows (or, when it doesn't answer, the stock Seasons row). */
	fun load() {
		val load = guard.start()
		fragment.lifecycleScope.launch {
			val answer = withContext(Dispatchers.IO) { showSeasonsApi.fullSeasons(series.id) }
			if (!isCurrent(load)) return@launch
			if (answer == null || answer.seasons.isEmpty()) {
				addStockSeasonsRow()
				return@launch
			}

			val episodes = loadLibraryEpisodes(answer, library.toMap(), all = true)
			if (!isCurrent(load)) return@launch
			library.putAll(episodes.found)
			show = answer
			addRows()
		}
	}

	/**
	 * Asks the server again (after a Get, a poll, or playback); a failure keeps the rows as they are. While a library
	 * refresh is pending ([libraryRefresh]) it loads the library episodes again too (their watched state), instead of
	 * only the ones the rows don't have yet.
	 */
	private suspend fun reload() {
		// A stopped controller's Get may still land: its reload must not take the guard from the rebuilt page's load
		if (show == null || stopped) return
		val load = guard.start()
		val answer = withContext(Dispatchers.IO) { showSeasonsApi.fullSeasons(series.id) }
		if (!isCurrent(load) || answer == null || answer.seasons.isEmpty()) return

		val refresh = libraryRefresh.take()
		val episodes = loadLibraryEpisodes(answer, library.toMap(), all = refresh != null)
		if (!isCurrent(load)) return
		library.putAll(episodes.found)
		show = answer
		update()
		// A failed library fetch keeps the watched refresh pending, so the next reload tries it again
		libraryRefresh.landed(refresh, libraryLoaded = episodes.allLoaded)
	}

	/** The page's Get series button went through (or failed): the seasons reload (and poll while one is on its way). */
	fun onSeriesGot() = gets.onSeriesGot()

	/** Back on the page after playback: the rows reload in place, so the Episodes row's watched marks and progress follow. */
	fun refreshAfterPlayback() {
		// Pending until a reload lands with it, so a poll or a Get's reload overlapping this one can't drop it
		libraryRefresh.request()
		fragment.lifecycleScope.launch { reload() }
	}

	/** The page rebuilt or went away: no more polling. */
	fun stop() {
		stopped = true
		gets.stop()
		fragment.lifecycle.removeObserver(lifecycleObserver)
	}

	/** Selection on the page: a focused season shows its episodes. */
	fun onItemSelected(item: Any?) {
		focusedStatus = item as? StatusItem
		if (item is SeasonItem) selectSeason(item.season.seasonNumber)
	}

	/** A click on one of these rows' own cards; false for anything else (library episodes launch as today). */
	fun onItemClicked(item: Any?): Boolean = when (item) {
		is SeasonItem -> {
			selectSeason(item.season.seasonNumber)
			true
		}

		is StatusItem -> {
			onStatusClicked(item)
			true
		}

		is MissingEpisode -> {
			onMissingEpisodeClicked(item)
			true
		}

		else -> false
	}

	/** The status card: its Get label gets the season. */
	fun onStatusClicked(item: StatusItem) = gets.onStatusClicked(item)

	/** A dimmed episode: Get season / Get series (confirmed first), a note, or nothing. */
	fun onMissingEpisodeClicked(item: MissingEpisode) = gets.onMissingEpisodeClicked(item)

	private fun isCurrent(load: Int): Boolean =
		guard.isCurrent(load) && fragment.isAdded && fragment.showsSeasonsRows(series.id, rows)

	private fun insertIndex(): Int = seasonsRowsIndex(
		nextUpIndex = nextUpRow?.let(rows::indexOf) ?: -1,
		detailsIndex = rows.indexOf(fragment.seasonsRowsDetailsRow()),
	)

	private fun addStockSeasonsRow() {
		if (!series.hasSeriesChildRows) return
		val seasons = ItemRowAdapter(
			fragment.requireContext(),
			BrowsingUtils.createSeasonsRequest(series.id),
			CardPresenter(),
			rows,
		)
		val row = ListRow(HeaderItem(1, fragment.getString(R.string.lbl_seasons)), seasons)
		rows.add(insertIndex(), row)
		seasons.setRow(row)
		seasons.Retrieve()
	}

	private fun addRows() {
		val model = SeasonsRowModel.build(show, library, remembered[series.id]) ?: return
		val index = insertIndex()
		select(model.selectedSeason)
		seasonsIndex = model.selectedSeasonIndex
		seasonsAdapter.replaceAll(model.seasons)
		episodesAdapter.replaceAll(model.episodes.map(::adapterItem))
		val seasons = SeasonsListRow(HeaderItem(fragment.getString(R.string.lbl_seasons)), seasonsAdapter) { seasonsIndex }
		seasonsRow = seasons
		rows.add(index, seasons)
		if (model.showsEpisodesRow) rows.add(index + 1, episodesRow)

		if (index == rows.indexOf(fragment.seasonsRowsDetailsRow()) + 1) fragment.onSeasonsRowsAddedBelowButtons()
		gets.showChanged()
	}

	private fun update() {
		val model = SeasonsRowModel.build(show, library, selectedSeason.value) ?: return
		val focused = focusedStatus?.takeIf { episodesAdapter.indexOf(it) >= 0 }
		select(model.selectedSeason)
		seasonsIndex = model.selectedSeasonIndex
		seasonsAdapter.replaceAll(model.seasons, areItemsTheSame = { old, new ->
			(old as? SeasonItem)?.season?.seasonNumber == (new as? SeasonItem)?.season?.seasonNumber
		})
		// Same cards by episode number, so a poll that changes them leaves focus on the card it was on
		episodesAdapter.replaceAll(model.episodes.map(::adapterItem), areItemsTheSame = { old, new ->
			adapterKey(old) == adapterKey(new)
		})
		showEpisodesRow(model.showsEpisodesRow)

		if (focused == null) return
		// Focus stays on the status card it was on (now this one), unless that card just offered a Get
		focusedStatus = model.episodes.firstOrNull { it is StatusItem } as? StatusItem
		focusAfterStatusChange(focused, model.episodes)?.let { fragment.selectSeasonsRowsItem(episodesRow, it) }
	}

	/** Adds the Episodes row below the Seasons row, or takes it away, so a season with nothing to show has none. */
	private fun showEpisodesRow(shown: Boolean) {
		val seasons = seasonsRow ?: return
		val shownNow = rows.indexOf(episodesRow) >= 0
		if (shown && !shownNow) {
			val at = rows.indexOf(seasons)
			if (at >= 0) rows.add(at + 1, episodesRow)
		} else if (!shown && shownNow) {
			rows.remove(episodesRow)
		}
	}

	private fun adapterKey(item: Any): Any = when (item) {
		is EpisodesRowItem -> episodesRowKey(item)
		is BaseItemDtoBaseRowItem -> item.baseItem?.let { episodesRowKey(LibraryEpisode(it)) } ?: item
		else -> item
	}

	private fun selectSeason(number: Int) {
		if (number == selectedSeason.value) return
		val model = SeasonsRowModel.build(show, library, number) ?: return
		select(model.selectedSeason)
		seasonsIndex = model.selectedSeasonIndex
		episodesAdapter.replaceAll(model.episodes.map(::adapterItem))
		showEpisodesRow(model.showsEpisodesRow)
	}

	private fun select(season: Int?) {
		selectedSeason.value = season
		remembered.remember(series.id, season)
	}

	private fun adapterItem(item: EpisodesRowItem): Any = when (item) {
		is LibraryEpisode -> rowItems[item.item]
		else -> item
	}

	/**
	 * The library's episodes of the series, the way the stock season page asks for them, once per series ([all]);
	 * then by id any on-server episode the list and [known] didn't have (one added since). Returns the new ones, keyed by
	 * [libraryKey]; a failure leaves those episodes to show undimmed without a library card.
	 */
	private suspend fun loadLibraryEpisodes(
		show: ShowSeasons,
		known: Map<String, BaseItemDto>,
		all: Boolean,
	): LoadedLibraryEpisodes = withContext(Dispatchers.IO) {
		val userId = userRepository.currentUser.value?.id
		val found = known.toMutableMap()
		val allEpisodes = if (all) {
			fetch("the episodes of ${series.id}") {
				api.tvShowsApi.getEpisodes(seriesId = series.id, userId = userId, fields = ItemRepository.itemFields)
					.content.items
			}?.also { found.putAll(libraryEpisodesById(it)) }
		} else null

		val missing = missingLibraryEpisodeIds(show, found)
		if (missing.isNotEmpty()) {
			fetch("${missing.size} episodes by id") {
				api.itemsApi.getItems(ids = missing, userId = userId, fields = ItemRepository.itemFields).content.items
			}?.let { found.putAll(libraryEpisodesById(it)) }
		}
		LoadedLibraryEpisodes(found, allLoaded = !all || allEpisodes != null)
	}

	/** [found] keyed by [libraryKey]; [allLoaded] is false when the series' episodes were asked for and failed. */
	private class LoadedLibraryEpisodes(val found: Map<String, BaseItemDto>, val allLoaded: Boolean)

	private suspend fun fetch(what: String, block: suspend () -> List<BaseItemDto>): List<BaseItemDto>? = try {
		block()
	} catch (error: CancellationException) {
		throw error
	} catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
		Timber.w(error, "Failed to get $what")
		null
	}
}
