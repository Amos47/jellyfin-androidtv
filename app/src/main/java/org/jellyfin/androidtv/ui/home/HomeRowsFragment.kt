package org.jellyfin.androidtv.ui.home

import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import androidx.leanback.app.RowsSupportFragment
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.OnItemViewClickedListener
import androidx.leanback.widget.OnItemViewSelectedListener
import androidx.leanback.widget.Presenter
import androidx.leanback.widget.Row
import androidx.leanback.widget.RowPresenter
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.jellyfin.androidtv.auth.repository.UserRepository
import org.jellyfin.androidtv.constant.CustomMessage
import org.jellyfin.androidtv.constant.HomeSectionType
import org.jellyfin.androidtv.constant.LiveTvOption
import org.jellyfin.androidtv.constant.QueryType
import org.jellyfin.androidtv.data.model.DataRefreshService
import org.jellyfin.androidtv.data.repository.CustomMessageRepository
import org.jellyfin.androidtv.data.repository.NotificationsRepository
import org.jellyfin.androidtv.data.repository.UserViewsRepository
import org.jellyfin.androidtv.data.homerows.HomeRowsApi
import org.jellyfin.androidtv.data.service.BackgroundService
import org.jellyfin.androidtv.preference.UserPreferences
import org.jellyfin.androidtv.preference.UserSettingPreferences
import org.jellyfin.androidtv.ui.GridButton
import org.jellyfin.androidtv.ui.browsing.CompositeClickedListener
import org.jellyfin.androidtv.ui.browsing.CompositeSelectedListener
import org.jellyfin.androidtv.ui.itemhandling.BaseRowItem
import org.jellyfin.androidtv.ui.itemhandling.HomeRowItemAdapter
import org.jellyfin.androidtv.ui.itemhandling.ItemLauncher
import org.jellyfin.androidtv.ui.itemhandling.ItemRowAdapter
import org.jellyfin.androidtv.ui.itemhandling.refreshItem
import org.jellyfin.androidtv.ui.navigation.Destinations
import org.jellyfin.androidtv.ui.home.serverrows.HomeFragmentServerRow
import org.jellyfin.androidtv.ui.home.serverrows.LoadedServerRow
import org.jellyfin.androidtv.ui.home.serverrows.ServerRowResult
import org.jellyfin.androidtv.ui.home.serverrows.buildServerRows
import org.jellyfin.androidtv.ui.home.serverrows.loadServerRows
import org.jellyfin.androidtv.ui.navigation.NavigationRepository
import org.jellyfin.androidtv.ui.playback.AudioEventListener
import org.jellyfin.androidtv.ui.playback.MediaManager
import org.jellyfin.androidtv.ui.presentation.CardPresenter
import org.jellyfin.androidtv.ui.presentation.MutableObjectAdapter
import org.jellyfin.androidtv.ui.presentation.PositionableListRowPresenter
import org.jellyfin.androidtv.util.KeyProcessor
import org.jellyfin.playback.core.PlaybackManager
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.sockets.subscribe
import org.jellyfin.sdk.model.api.LibraryChangedMessage
import org.jellyfin.sdk.model.api.UserDataChangedMessage
import org.koin.android.ext.android.inject
import timber.log.Timber
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

class HomeRowsFragment : RowsSupportFragment(), AudioEventListener, View.OnKeyListener {
	private val api by inject<ApiClient>()
	private val backgroundService by inject<BackgroundService>()
	private val playbackManager by inject<PlaybackManager>()
	private val mediaManager by inject<MediaManager>()
	private val notificationsRepository by inject<NotificationsRepository>()
	private val userRepository by inject<UserRepository>()
	private val userPreferences by inject<UserPreferences>()
	private val userSettingPreferences by inject<UserSettingPreferences>()
	private val userViewsRepository by inject<UserViewsRepository>()
	private val dataRefreshService by inject<DataRefreshService>()
	private val customMessageRepository by inject<CustomMessageRepository>()
	private val navigationRepository by inject<NavigationRepository>()
	private val itemLauncher by inject<ItemLauncher>()
	private val keyProcessor by inject<KeyProcessor>()
	private val homeRowsApi by inject<HomeRowsApi>()
	private val homeRebuild by inject<HomeRebuildSignal>()

	private val helper by lazy { HomeFragmentHelper(requireContext(), userRepository, userPreferences) }

	// Data
	private var currentItem: BaseRowItem? = null
	private var currentRow: ListRow? = null
	private var justLoaded = true
	// Personal fork: when Home was last in front, for shouldReloadHome
	private var lastShownAt: Long? = null
	// Personal fork: the server rows Home shows, by id and as rows, for refreshServerRows; null on a stock Home
	private var serverRowIds: List<UUID>? = null
	private var serverListRows: List<Row> = emptyList()

	// Special rows
	private val notificationsRow by lazy { NotificationsHomeFragmentRow(lifecycleScope, notificationsRepository) }
	private val nowPlaying by lazy { HomeFragmentNowPlayingRow(lifecycleScope, playbackManager, mediaManager) }

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)

		adapter = MutableObjectAdapter<Row>(PositionableListRowPresenter())

		lifecycleScope.launch(Dispatchers.IO) {
			val currentUser = withTimeout(30.seconds) {
				userRepository.currentUser.filterNotNull().first()
			}

			// Start out with default sections
			val homesections = userSettingPreferences.activeHomesections

			// Make sure the rows are empty
			val rows = mutableListOf<HomeFragmentRow>()

			// Check for coroutine cancellation
			if (!isActive) return@launch

			// Personal fork: rows from the server's HomeRows API when it has one, see ui/home/serverrows
			val serverRows = buildServerRows(homeRowsApi)

			// Actually add the sections
			if (serverRows != null) serverRows.mapTo(rows) { HomeFragmentServerRow(it) } else for (section in homesections) when (section) {
				HomeSectionType.LATEST_MEDIA -> rows.add(helper.loadRecentlyAdded(userViewsRepository.views.first()))
				HomeSectionType.LIBRARY_TILES_SMALL -> rows.add(HomeFragmentViewsRow(small = false))
				HomeSectionType.LIBRARY_BUTTONS -> rows.add(HomeFragmentViewsRow(small = true))
				HomeSectionType.RESUME -> rows.add(helper.loadResumeVideo())
				HomeSectionType.RESUME_AUDIO -> rows.add(helper.loadResumeAudio())
				HomeSectionType.RESUME_BOOK -> Unit // Books are not (yet) supported
				HomeSectionType.ACTIVE_RECORDINGS -> rows.add(helper.loadLatestLiveTvRecordings())
				HomeSectionType.NEXT_UP -> rows.add(helper.loadNextUp())
				HomeSectionType.LIVE_TV -> if (currentUser.policy?.enableLiveTvAccess == true) {
					rows.add(HomeFragmentLiveTVRow(requireActivity(), userRepository))
					rows.add(helper.loadOnNow())
				}

				HomeSectionType.CONTINUE_WATCHING_COMBINED -> rows.add(helper.loadContinueWatchingCombined())
				HomeSectionType.NEW_RELEASES -> rows.add(helper.loadNewReleases())
				HomeSectionType.NONE -> Unit
			}

			// Add sections to layout
			withContext(Dispatchers.Main) {
				val cardPresenter = CardPresenter()

				// Add rows in order
				notificationsRow.addToRowsAdapter(requireContext(), cardPresenter, adapter as MutableObjectAdapter<Row>)
				nowPlaying.addToRowsAdapter(requireContext(), cardPresenter, adapter as MutableObjectAdapter<Row>)
				val firstServerRow = adapter.size()
				for (row in rows) row.addToRowsAdapter(requireContext(), cardPresenter, adapter as MutableObjectAdapter<Row>)
				// Personal fork: remember the server rows, so a reload can tell when they changed
				if (serverRows != null) trackServerRows(serverRows.map { it.row.id }, firstServerRow)

				// Wire up Live TV sibling rows so the On Now row removes the buttons row when empty
				@Suppress("UNCHECKED_CAST")
				val rowsAdapter = adapter as MutableObjectAdapter<Row>
				for (i in 0 until rowsAdapter.size()) {
					val listRow = rowsAdapter.get(i) as? ListRow ?: continue
					val itemAdapter = listRow.adapter as? ItemRowAdapter ?: continue
					if (itemAdapter.queryType == QueryType.LiveTvProgram && i > 0) {
						val previousRow = rowsAdapter.get(i - 1)
						if (previousRow != null) itemAdapter.setSiblingRow(previousRow)
					}
				}
			}
		}

		onItemViewClickedListener = CompositeClickedListener().apply {
			registerListener(ItemViewClickedListener())
			registerListener(notificationsRow::onItemClicked)
		}

		onItemViewSelectedListener = CompositeSelectedListener().apply {
			registerListener(ItemViewSelectedListener())
		}

		customMessageRepository.message
			.flowWithLifecycle(lifecycle, Lifecycle.State.RESUMED)
			.onEach { message ->
				when (message) {
					CustomMessage.RefreshCurrentItem -> refreshCurrentItem()
					else -> Unit
				}
			}.launchIn(lifecycleScope)

		lifecycleScope.launch {
			lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
				api.webSocket.subscribe<UserDataChangedMessage>()
					.onEach { refreshRows(force = true, delayed = false) }
					.launchIn(this)

				api.webSocket.subscribe<LibraryChangedMessage>()
					.onEach { refreshRows(force = true, delayed = false) }
					.launchIn(this)
			}
		}

		// Subscribe to Audio messages
		mediaManager.addAudioEventListener(this)
	}

	override fun onKey(v: View?, keyCode: Int, event: KeyEvent?): Boolean {
		if (event?.action != KeyEvent.ACTION_UP) return false
		// Personal fork: the focused row, so a wide episode or film card's menu offers Open
		return keyProcessor.handleKey(keyCode, currentItem, currentRow?.adapter, activity)
	}

	override fun onResume() {
		super.onResume()

		//React to deletion
		if (currentRow != null && currentItem != null && currentItem?.baseItem != null && currentItem!!.baseItem!!.id == dataRefreshService.lastDeletedItemId) {
			(currentRow!!.adapter as ItemRowAdapter).remove(currentItem)
			currentItem = null
			dataRefreshService.lastDeletedItemId = null
		}

		// Personal fork: always takes the rebuild flag, so a freshly built Home clears one it already shows
		val reloadServerRows = homeResumeReloads(justLoaded, lastShownAt, SystemClock.elapsedRealtime(), homeRebuild)

		if (!justLoaded) {
			//Re-retrieve anything that needs it but delay slightly so we don't take away gui landing
			refreshCurrentItem()
			refreshRows()
			// Personal fork: after a Save, Download or Get, or time away, the server's rows load again in place
			if (reloadServerRows) refreshServerRows()
		} else {
			justLoaded = false
		}

		// Update audio queue
		Timber.i("Updating audio queue in HomeFragment (onResume)")
		nowPlaying.update(requireContext(), adapter as MutableObjectAdapter<Row>)
	}

	override fun onPause() {
		super.onPause()

		lastShownAt = SystemClock.elapsedRealtime()
	}

	override fun onQueueStatusChanged(hasQueue: Boolean) {
		if (activity == null || requireActivity().isFinishing) return

		Timber.i("Updating audio queue in HomeFragment (onQueueStatusChanged)")
		nowPlaying.update(requireContext(), adapter as MutableObjectAdapter<Row>)
	}

	private fun refreshRows(force: Boolean = false, delayed: Boolean = true) {
		lifecycleScope.launch(Dispatchers.IO) {
			if (delayed) delay(1.5.seconds)

			repeat(adapter.size()) { i ->
				val rowAdapter = (adapter[i] as? ListRow)?.adapter as? ItemRowAdapter
				if (force) rowAdapter?.Retrieve()
				else rowAdapter?.ReRetrieveIfNeeded()
			}
		}
	}

	/** Personal fork: the server rows added from [first] on, as [ids]. */
	private fun trackServerRows(ids: List<UUID>, first: Int) {
		serverRowIds = ids
		serverListRows = (first until adapter.size()).mapNotNull { adapter[it] as? Row }
	}

	/**
	 * Personal fork: loads the HomeRows layout and rows again. The same rows get their new items in place, keeping
	 * focus. When rows appeared, went or moved (a Save fills the Saved row, hidden while empty), the rows are brought up
	 * to date in place too. Rows a stock refresh took off count as gone, so they come back; a row that failed or timed
	 * out stays as it is where it's shown, and stays absent where it isn't.
	 */
	private fun refreshServerRows() {
		val shown = serverRowIds ?: return
		lifecycleScope.launch {
			val results = withContext(Dispatchers.IO) { loadServerRows(homeRowsApi) } ?: return@launch
			// Another reload got there first
			if (serverRowIds !== shown || view == null) return@launch

			@Suppress("UNCHECKED_CAST")
			val rowsAdapter = adapter as MutableObjectAdapter<Row>
			val present = presentServerRows(shown, serverListRows) { rowsAdapter.indexOfRow(it) >= 0 }
			val presentIds = present.map { it.first }
			val target = serverRowsAfterReload(presentIds, results)
			val loaded = results.filterIsInstance<ServerRowResult.Loaded>().associate { it.id to it.row }

			if (!serverRowsChanged(presentIds, target)) {
				for ((id, row) in present) {
					val rowAdapter = (row as? ListRow)?.adapter as? HomeRowItemAdapter ?: continue
					loaded[id]?.let { rowAdapter.setInitialItems(it.items.items) }
				}
				serverRowIds = presentIds
				serverListRows = present.map { it.second }
			} else {
				rebuildServerRows(present, target, loaded)
			}
		}
	}

	/**
	 * Personal fork: brings the server rows from [present] to [target] in place. Rows still shown stay (with their new
	 * items from [loaded]; a row that failed keeps its items), so the focused one keeps focus; rows gone are removed and
	 * new ones go in at their place. When the focused row went, focus goes to the row now in its place.
	 */
	private fun rebuildServerRows(present: List<Pair<UUID, Row>>, target: List<UUID>, loaded: Map<UUID, LoadedServerRow>) {
		@Suppress("UNCHECKED_CAST")
		val rowsAdapter = adapter as MutableObjectAdapter<Row>
		val presentIds = present.map { it.first }
		val selectedServerRow = present.indexOfFirst { it.second === rowsAdapter[selectedPosition] }
		val existing = present.toMap()

		for ((id, row) in present) if (id !in target) rowsAdapter.remove(row)
		// Server rows are the last rows: they start after the rows still on screen
		val first = rowsAdapter.size() - present.count { (id, _) -> id in target }
		val cardPresenter = CardPresenter()
		val placed = mutableListOf<UUID>()
		for (id in target) {
			val position = first + placed.size
			val row = existing[id]
			if (row == null) {
				// A new row is added at the end, then moved to its place
				val fresh = loaded[id] ?: continue
				HomeFragmentServerRow(fresh).addToRowsAdapter(requireContext(), cardPresenter, rowsAdapter)
				val added = rowsAdapter[rowsAdapter.size() - 1] ?: continue
				if (rowsAdapter.size() - 1 != position) {
					rowsAdapter.remove(added)
					rowsAdapter.add(position, added)
				}
			} else {
				if (rowsAdapter.indexOfRow(row) != position) {
					rowsAdapter.remove(row)
					rowsAdapter.add(position, row)
				}
				loaded[id]?.let { ((row as? ListRow)?.adapter as? HomeRowItemAdapter)?.setInitialItems(it.items.items) }
			}
			placed += id
		}
		trackServerRows(placed, first)

		// The focused row was removed: focus goes to the row now in its place
		if (selectedServerRow >= 0 && presentIds[selectedServerRow] !in placed) {
			val focus = serverRowFocusAfterRebuild(presentIds, selectedServerRow, placed)
			if (focus >= 0) setSelectedPosition(first + focus, false)
		}
	}

	private fun MutableObjectAdapter<Row>.indexOfRow(row: Row?): Int =
		if (row == null) -1 else (0 until size()).indexOfFirst { this[it] === row }

	private fun refreshCurrentItem() {
		val adapter = currentRow?.adapter as? ItemRowAdapter ?: return
		val item = currentItem ?: return

		Timber.i("Refresh item ${item.getFullName(requireContext())}")
		adapter.refreshItem(api, this, item)
	}

	override fun onDestroy() {
		super.onDestroy()

		mediaManager.removeAudioEventListener(this)
	}

	private inner class ItemViewClickedListener : OnItemViewClickedListener {
		override fun onItemClicked(
			itemViewHolder: Presenter.ViewHolder?,
			item: Any?,
			rowViewHolder: RowPresenter.ViewHolder?,
			row: Row?,
		) {
			if (item is GridButton) {
				when (item.id) {
					LiveTvOption.LIVE_TV_GUIDE_OPTION_ID -> navigationRepository.navigate(Destinations.liveTvGuide)
					LiveTvOption.LIVE_TV_SCHEDULE_OPTION_ID -> navigationRepository.navigate(Destinations.liveTvSchedule)
					LiveTvOption.LIVE_TV_RECORDINGS_OPTION_ID -> navigationRepository.navigate(Destinations.liveTvRecordings)
					LiveTvOption.LIVE_TV_SERIES_OPTION_ID -> navigationRepository.navigate(Destinations.liveTvSeriesRecordings)
				}
			}

			if (item !is BaseRowItem) return
			if (row !is ListRow) return
			@Suppress("UNCHECKED_CAST")
			itemLauncher.launch(item, row.adapter as MutableObjectAdapter<Any>, requireContext())
		}
	}

	private inner class ItemViewSelectedListener : OnItemViewSelectedListener {
		override fun onItemSelected(
			itemViewHolder: Presenter.ViewHolder?,
			item: Any?,
			rowViewHolder: RowPresenter.ViewHolder?,
			row: Row?,
		) {
			if (item !is BaseRowItem) {
				currentItem = null
				//fill in default background
				backgroundService.clearBackgrounds()
			} else {
				currentItem = item
				currentRow = row as ListRow

				val itemRowAdapter = row.adapter as? ItemRowAdapter
				itemRowAdapter?.loadMoreItemsIfNeeded(itemRowAdapter.indexOf(item))

				backgroundService.setBackground(item.baseItem)
			}
		}
	}
}
