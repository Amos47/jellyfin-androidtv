package org.jellyfin.androidtv.ui.discoverylist

import android.os.Bundle
import android.view.View
import android.widget.Toast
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
import org.jellyfin.androidtv.data.itemactions.ItemAction
import org.jellyfin.androidtv.data.itemactions.actionIcon
import org.jellyfin.androidtv.data.itemactions.playableQueue
import org.jellyfin.androidtv.data.repository.ItemRepository
import org.jellyfin.androidtv.data.service.BackgroundService
import org.jellyfin.androidtv.ui.InteractionTrackerViewModel
import org.jellyfin.androidtv.ui.TextUnderButton
import org.jellyfin.androidtv.ui.itemhandling.BaseItemDtoBaseRowItem
import org.jellyfin.androidtv.ui.navigation.Destinations
import org.jellyfin.androidtv.ui.navigation.NavigationRepository
import org.jellyfin.androidtv.ui.playback.PlaybackLauncher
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
 * list id. What it shows is decided in DiscoveryListModel.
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

	private val listId by lazy { requireNotNull(requireArguments().getString(ARGUMENT_LIST_ID)) }
	private val rowTitle by lazy { requireArguments().getString(ARGUMENT_TITLE).orEmpty() }
	private val loader by lazy { DiscoveryListLoader(listId, discoveryListApi) }

	private val rows = MutableObjectAdapter<Row>(ClassPresenterSelector().apply {
		addClassPresenter(DiscoveryListHeaderRow::class.java, DiscoveryListHeaderPresenter())
		addClassPresenter(ListRow::class.java, CustomListRowPresenter())
	})
	private val cardPresenter = CardPresenter(true, ImageType.POSTER, 150)
	private val pressGate = ActionPressGate()

	/** The state on screen. */
	private var shown: DiscoveryListState? = null

	private var showJob: Job? = null

	/** The film last opened from the page, by its place in the list, so Back lands on it. */
	private var openedFilm: Int? = null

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
		openedFilm?.let { index ->
			val place = filmPlace(index, COLUMNS)
			if (place.row < rows.size()) setSelectedPosition(place.row, false, ListRowPresenter.SelectItemViewHolderTask(place.column))
		}
		verticalGridView.requestFocus()
	}

	override fun onResume() {
		super.onResume()

		showBackdrop()
		// The first show loads; a show after a failure tries again; a loaded or missing list stays as it is
		if (showJob?.isActive == true) return
		showJob = lifecycleScope.launch {
			val state = loader.show()
			if (state != shown && isAdded) render(state)
		}
	}

	private fun render(state: DiscoveryListState) {
		shown = state
		val loaded = state as? DiscoveryListState.Loaded
		val films = loaded?.page?.items.orEmpty()

		val header = DiscoveryListHeaderRow(
			title = pageTitle(state, rowTitle),
			overview = loaded?.page?.overview,
			message = messageFor(state)?.let(::getString),
			button = loaded?.watchTrailers?.let(::watchTrailersButton),
		)
		val filmRows = filmRows(films, COLUMNS).map { chunk ->
			ListRow(MutableObjectAdapter<BaseItemDtoBaseRowItem>(cardPresenter).apply {
				chunk.forEach { add(BaseItemDtoBaseRowItem(it)) }
			})
		}
		rows.replaceAll(listOf(header) + filmRows)

		// Without a Watch trailers button the header can't take focus, so the films start with it
		if (header.button == null && filmRows.isNotEmpty() && openedFilm == null) setSelectedPosition(1, false)
		if (isResumed) showBackdrop()
	}

	private fun showBackdrop() {
		val page = (shown as? DiscoveryListState.Loaded)?.page
		val backdrop = page?.let(::backdropItem)
		if (backdrop != null) backgroundService.setBackground(backdrop) else backgroundService.clearBackgrounds()
	}

	private fun watchTrailersButton(action: ItemAction) = TextUnderButton.create(
		requireContext(),
		actionIcon(action),
		Utils.convertDpToPixel(requireContext(), BUTTON_SIZE_DP),
		2,
		action.label,
	) { playTrailers(action) }

	/** Plays the list's queue for [action], in the server's order and with its titles. */
	private fun playTrailers(action: ItemAction) {
		// A second press while the queue is being fetched does nothing
		if (!pressGate.tryStart()) return

		lifecycleScope.launch {
			val items = try {
				withContext(Dispatchers.IO) {
					val queue = discoveryListApi.queue(listId, action.id)
					if (queue.itemIds.isEmpty()) emptyList()
					else playableQueue(queue, api.itemsApi.getItems(ids = queue.itemIds, fields = ItemRepository.itemFields).content.items)
				}
			} catch (error: CancellationException) {
				throw error
			} catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
				Timber.w(error, "Failed to get the ${action.id} queue for list $listId")
				null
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
			playbackLauncher.launch(requireContext(), items, 0)
		}
	}
}
