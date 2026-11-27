package org.jellyfin.androidtv.ui.discoverylist

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.leanback.app.RowsSupportFragment
import androidx.leanback.widget.ClassPresenterSelector
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.ListRowPresenter
import androidx.leanback.widget.OnItemViewClickedListener
import androidx.leanback.widget.OnItemViewSelectedListener
import androidx.leanback.widget.Row
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.constant.ImageType
import org.jellyfin.androidtv.data.discoverylists.DiscoveryListApi
import org.jellyfin.androidtv.data.itemactions.ActionPressGate
import org.jellyfin.androidtv.data.itemactions.ActionQueue
import org.jellyfin.androidtv.data.itemactions.ItemAction
import org.jellyfin.androidtv.data.itemactions.actionIcon
import org.jellyfin.androidtv.data.itemactions.playableQueue
import org.jellyfin.androidtv.data.repository.ItemRepository
import org.jellyfin.androidtv.data.service.BackgroundService
import org.jellyfin.androidtv.preference.UserPreferences
import org.jellyfin.androidtv.ui.InteractionTrackerViewModel
import org.jellyfin.androidtv.ui.TextUnderButton
import org.jellyfin.androidtv.ui.itemhandling.BaseItemDtoBaseRowItem
import org.jellyfin.androidtv.ui.navigation.Destinations
import org.jellyfin.androidtv.ui.navigation.NavigationRepository
import org.jellyfin.androidtv.ui.playback.PlaybackLauncher
import org.jellyfin.androidtv.ui.playback.VideoQueueManager
import org.jellyfin.androidtv.ui.presentation.CardPresenter
import org.jellyfin.androidtv.ui.presentation.CustomListRowPresenter
import org.jellyfin.androidtv.ui.presentation.MutableObjectAdapter
import org.jellyfin.androidtv.util.Utils
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.koin.android.ext.android.inject
import timber.log.Timber

/**
 * Personal fork: a discovery list's page, opened from a Home row's See all (Sharkfin's DiscoveryListView, TV form).
 * A header row (the list's backdrop as the page background, its title and overview, Watch trailers when the list has
 * a `play-queue` action), then the films as poster rows laid out like a library grid. A film opens its page with the
 * list id. Back from the player lands on the film whose trailer was playing; a list that failed to load offers Retry,
 * a missing one Back. What it shows is decided in DiscoveryListModel.
 */
class DiscoveryListFragment : RowsSupportFragment() {
	companion object {
		const val ARGUMENT_LIST_ID = "ListId"
		const val ARGUMENT_TITLE = "Title"

		/** Posters per row: the library grid's column count for large posters. */
		private const val COLUMNS = 7
		private const val BUTTON_SIZE_DP = 40
	}

	private val api by inject<ApiClient>()
	private val discoveryListApi by inject<DiscoveryListApi>()
	private val backgroundService by inject<BackgroundService>()
	private val navigationRepository by inject<NavigationRepository>()
	private val playbackLauncher by inject<PlaybackLauncher>()
	private val interactionTracker by inject<InteractionTrackerViewModel>()
	private val videoQueueManager by inject<VideoQueueManager>()
	private val userPreferences by inject<UserPreferences>()

	private val listId by lazy { requireNotNull(requireArguments().getString(ARGUMENT_LIST_ID)) }
	private val rowTitle by lazy { requireArguments().getString(ARGUMENT_TITLE).orEmpty() }
	private val loader by lazy { DiscoveryListLoader(listId, discoveryListApi) }

	private val rows = MutableObjectAdapter<Row>(ClassPresenterSelector().apply {
		addClassPresenter(DiscoveryListHeaderRow::class.java, DiscoveryListHeaderPresenter())
		addClassPresenter(ListRow::class.java, CustomListRowPresenter())
	})
	private val cardPresenter = CardPresenter(true, ImageType.POSTER, 150)
	private val pressGate = ActionPressGate()

	/** The state on screen, and its header row. */
	private var shown: DiscoveryListState? = null
	private var shownHeader: DiscoveryListHeaderRow? = null

	private var showJob: Job? = null

	/** The film last opened from the page (or whose trailer last played), by its place in the list, so Back lands on it. */
	private var openedFilm: Int? = null

	/** The queue Watch trailers started, until the page is shown again and selects the film the player was on. */
	private var playedTrailers: ActionQueue? = null

	/** The film row and column focus is on, so moving between rows keeps the column, as a grid does. */
	private var selectedFilmRow: Int? = null
	private var selectedColumn: Int? = null

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)

		adapter = rows
		render(loader.state)

		onItemViewSelectedListener = OnItemViewSelectedListener { _, item, _, row ->
			// The header keeps the column, so Down from Watch trailers goes back to the film row as it was left
			val filmRow = row as? ListRow ?: return@OnItemViewSelectedListener
			@Suppress("UNCHECKED_CAST")
			val films = filmRow.adapter as MutableObjectAdapter<BaseItemDtoBaseRowItem>
			val rowIndex = rows.indexOf(filmRow)
			val column = films.indexOf(item as? BaseItemDtoBaseRowItem ?: return@OnItemViewSelectedListener)

			val previousColumn = selectedColumn
			val rowChanged = rowIndex != selectedFilmRow
			selectedFilmRow = rowIndex
			val target = if (rowChanged && previousColumn != null) columnOnRowChange(previousColumn, films.size()) else null
			if (target != null && target != column) {
				// Selecting the target reports it here again, on the same row, which records it
				setSelectedPosition(rowIndex, false, ListRowPresenter.SelectItemViewHolderTask(target))
			} else {
				selectedColumn = column
			}
		}

		onItemViewClickedListener = OnItemViewClickedListener { _, item, _, _ ->
			val film = (item as? BaseItemDtoBaseRowItem)?.baseItem ?: return@OnItemViewClickedListener
			val films = (shown as? DiscoveryListState.Loaded)?.page?.items.orEmpty()
			openedFilm = films.indexOfFirst { it.id == film.id }.takeIf { it >= 0 }
			navigationRepository.navigate(Destinations.itemDetails(film.id, listId))
		}
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)

		// Back from a film: the rebuilt rows open on it (Leanback keeps the row, not the card within it)
		openedFilm?.let(::selectFilm)
		verticalGridView.requestFocus()
	}

	/** Selects the film at [index] in the list, and makes its row and column the grid's, so the column logic keeps it. */
	private fun selectFilm(index: Int) {
		val place = filmPlace(index, COLUMNS)
		if (place.row >= rows.size()) return
		selectedFilmRow = place.row
		selectedColumn = place.column
		setSelectedPosition(place.row, false, ListRowPresenter.SelectItemViewHolderTask(place.column))
	}

	/** Back from Watch trailers: the film of the trailer the player was on when it closed (Sharkfin's DiscoveryListFocus). */
	private fun selectFilmAfterTrailers() {
		val queue = playedTrailers ?: return
		playedTrailers = null
		// The new player doesn't keep the queue's place, so its place would name the wrong film
		if (!playerKeepsQueuePlace(userPreferences[UserPreferences.playbackRewriteVideoEnabled])) return
		val films = (shown as? DiscoveryListState.Loaded)?.page?.items.orEmpty()
		val playerQueue = videoQueueManager.getCurrentVideoQueue().map { it.id }
		val index = filmAfterTrailers(queue, playerQueue, videoQueueManager.getCurrentMediaPosition(), films) ?: return
		openedFilm = index
		selectFilm(index)
	}

	override fun onResume() {
		super.onResume()

		showBackdrop()
		selectFilmAfterTrailers()
		// A list that failed (or went missing) while the page was behind another one: its Retry or Back wasn't focused
		shown?.let(::focusOnResume)?.let(::focus)
		load()
	}

	/** [retry] is the Retry button: a list that fails again then says so, since the page itself stays as it was. */
	private fun load(retry: Boolean = false) {
		// The first show loads; a show after a failure tries again; a loaded or missing list stays as it is
		if (showJob?.isActive == true) return
		showJob = lifecycleScope.launch {
			val state = loader.show()
			if (!isAdded) return@launch
			if (state != shown) render(state)
			if (retry) retryFailedMessage(state)?.let { Toast.makeText(requireContext(), it, Toast.LENGTH_SHORT).show() }
		}
	}

	private fun render(state: DiscoveryListState) {
		val previous = shown
		shown = state
		val loaded = state as? DiscoveryListState.Loaded
		val films = loaded?.page?.items.orEmpty()

		val header = DiscoveryListHeaderRow(
			title = pageTitle(state, rowTitle),
			overview = loaded?.page?.overview,
			message = messageFor(state)?.let(::getString),
			button = loaded?.watchTrailers?.let(::watchTrailersButton),
			messageButton = messageButtonFor(state)?.let(::messageButton),
		)
		val filmRows = filmRows(films, COLUMNS).map { chunk ->
			ListRow(MutableObjectAdapter<BaseItemDtoBaseRowItem>(cardPresenter).apply {
				chunk.forEach { add(BaseItemDtoBaseRowItem(it)) }
			})
		}
		shownHeader = header
		rows.replaceAll(listOf(header) + filmRows)

		// Without a Watch trailers button the header can't take focus, so the films start with it
		if (header.button == null && filmRows.isNotEmpty() && openedFilm == null) setSelectedPosition(1, false)
		// Retry or Back takes focus as it shows; a list loaded by Retry moves it off the gone button
		focusAfterRender(previous, state)?.let(::focus)
		if (isResumed) showBackdrop()
	}

	/** Gives [target] focus once the rows are laid out, when the page is in front. */
	private fun focus(target: DiscoveryListFocus) {
		val header = shownHeader ?: return
		when (target) {
			DiscoveryListFocus.MESSAGE_BUTTON -> header.messageButton?.let(::focusHeaderButton)
			DiscoveryListFocus.WATCH_TRAILERS -> header.button?.let(::focusHeaderButton)
			DiscoveryListFocus.FIRST_FILM -> {
				if (rows.size() < 2) return
				selectFilm(0)
				val grid = verticalGridView ?: return
				grid.post { if (isResumed && shownHeader === header) grid.requestFocus() }
			}
		}
	}

	private fun focusHeaderButton(button: View) {
		setSelectedPosition(0, false)
		button.post { if (isResumed && button.isAttachedToWindow) button.requestFocus() }
	}

	private fun showBackdrop() {
		val page = (shown as? DiscoveryListState.Loaded)?.page
		val backdrop = page?.let(::backdropItem)
		if (backdrop != null) backgroundService.setBackground(backdrop) else backgroundService.clearBackgrounds()
	}

	private fun watchTrailersButton(action: ItemAction) = textButton(actionIcon(action), action.label) { playTrailers(action) }

	private fun messageButton(kind: DiscoveryListButton) = when (kind) {
		DiscoveryListButton.RETRY -> textButton(R.drawable.ic_loop, getString(R.string.discovery_list_retry)) { load(retry = true) }
		DiscoveryListButton.BACK -> textButton(R.drawable.ic_arrow_back, getString(R.string.discovery_list_back)) {
			requireActivity().onBackPressedDispatcher.onBackPressed()
		}
	}

	private fun textButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit) = TextUnderButton.create(
		requireContext(),
		icon,
		Utils.convertDpToPixel(requireContext(), BUTTON_SIZE_DP),
		2,
		label,
	) { onClick() }

	/** Plays the list's queue for [action], in the server's order and with its titles. */
	private fun playTrailers(action: ItemAction) {
		// A second press while the queue is being fetched does nothing
		if (!pressGate.tryStart()) return

		lifecycleScope.launch {
			val (queue, items) = try {
				withContext(Dispatchers.IO) {
					val queue = discoveryListApi.queue(listId, action.id)
					val items = if (queue.itemIds.isEmpty()) emptyList()
					else playableQueue(queue, api.itemsApi.getItems(ids = queue.itemIds, fields = ItemRepository.itemFields).content.items)
					queue to items
				}
			} catch (error: CancellationException) {
				throw error
			} catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
				Timber.w(error, "Failed to get the ${action.id} queue for list $listId")
				null to null
			} finally {
				pressGate.finish()
			}

			// The press is dropped quietly when the page is no longer in front
			if (!isResumed) return@launch

			if (items.isNullOrEmpty()) {
				if (items != null) Timber.w("The ${action.id} queue for list $listId is empty")
				Toast.makeText(requireContext(), getString(R.string.msg_video_playback_error), Toast.LENGTH_LONG).show()
				return@launch
			}

			// Queues of trailers start a binge-protection session, as on the film page
			interactionTracker.notifyStartSession(items.first(), items)
			playedTrailers = queue
			playbackLauncher.launch(requireContext(), items, 0)
		}
	}
}
