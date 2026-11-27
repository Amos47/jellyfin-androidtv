package org.jellyfin.androidtv.ui.itemdetail.seasons

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.data.homerows.HomeRowsHttpResult
import org.jellyfin.androidtv.data.homerows.HomeRowsTransport
import org.jellyfin.androidtv.data.itemactions.ItemAction
import org.jellyfin.androidtv.data.itemactions.ItemActionsException
import org.jellyfin.androidtv.data.itemactions.confirmsGetSeries
import org.jellyfin.androidtv.data.showseasons.EpisodeInfo
import org.jellyfin.androidtv.data.showseasons.SeasonInfo
import org.jellyfin.androidtv.data.showseasons.ShowSeasons
import org.jellyfin.androidtv.data.showseasons.ShowSeasonsApi
import org.jellyfin.androidtv.ui.home.HomeRebuildSignal
import org.jellyfin.sdk.model.api.BaseItemKind
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext

/** A transport whose answer may suspend (a Get still in flight). */
private class SuspendingTransport(
	private val respond: suspend (method: String, path: String) -> HomeRowsHttpResult,
) : HomeRowsTransport {
	val calls = mutableListOf<Pair<String, String>>()

	override suspend fun send(method: String, path: String, query: Map<String, String>, body: String?): HomeRowsHttpResult {
		calls += method to path
		return respond(method, path)
	}
}

private class FakeUi : SeasonGetsUi {
	val toasts = mutableListOf<UiText>()
	val choices = mutableListOf<List<TapChoice>>()
	var onChoice: ((TapChoice) -> Unit)? = null
	val questions = mutableListOf<UiText>()
	var onConfirm: (() -> Unit)? = null

	override fun choose(title: String?, choices: List<TapChoice>, onChoice: (TapChoice) -> Unit) {
		this.choices += choices
		this.onChoice = onChoice
	}

	override fun confirm(question: UiText, confirmLabel: UiText, onConfirm: () -> Unit) {
		questions += question
		this.onConfirm = onConfirm
	}

	override fun toast(text: UiText) {
		toasts += text
	}

	var dismissals = 0

	override fun dismiss() {
		dismissals++
	}
}

private class FakeScheduler : PollScheduler {
	inner class Pending(val delayMs: Long, val tick: () -> Unit) : DisposableHandle {
		var cancelled = false
		override fun dispose() {
			cancelled = true
		}
	}

	val scheduled = mutableListOf<Pending>()
	val live get() = scheduled.filter { !it.cancelled }

	override fun schedule(delayMs: Long, tick: () -> Unit): DisposableHandle = Pending(delayMs, tick).also { scheduled += it }

	/** Time passes: the live tick fires once. */
	fun fire() {
		val pending = live.single()
		pending.cancelled = true
		pending.tick()
	}
}

class SeasonGetsTests : FunSpec({
	val seriesId = UUID.fromString("11111111-2222-3333-4444-555555555555")
	val seasonPath = "Shows/$seriesId/Seasons/4/Get"
	val allPath = "Shows/$seriesId/GetAll"

	fun episode(number: Int, state: String) = EpisodeInfo(seasonNumber = 4, episodeNumber = number, name = "Ep $number", state = state)

	fun season(
		number: Int,
		state: String,
		canGet: Boolean = false,
		onServer: Int = 0,
		episodes: List<EpisodeInfo> = emptyList(),
	) = SeasonInfo(
		seasonNumber = number, name = "Season $number", state = state, onServer = onServer, aired = 3, total = 3,
		canGet = canGet, episodes = episodes,
	)

	val missing = season(4, "notOnServer", canGet = true, episodes = (1..3).map { episode(it, "notOnServer") })
	val showWithMissing = ShowSeasons(
		canGetSeries = true,
		getSeriesSeasonCount = 2,
		seasons = listOf(season(3, "onServer", onServer = 3), missing, season(5, "notOnServer", canGet = true)),
	)

	class Harness(
		respond: suspend (String, String) -> HomeRowsHttpResult = { _, _ -> HomeRowsHttpResult(204, "") },
		var show: ShowSeasons? = null,
		val reloadGate: (suspend () -> Unit)? = null,
		seriesId: UUID,
	) {
		val transport = SuspendingTransport(respond)
		val ui = FakeUi()
		val scheduler = FakeScheduler()
		val scope = CoroutineScope(Dispatchers.Unconfined)
		var reloads = 0
		var actionRefreshes = 0
		val homeRebuild = HomeRebuildSignal()
		val events = mutableListOf<String>()
		val gets = SeasonGets(
			seriesId = seriesId,
			api = ShowSeasonsApi(transport),
			scope = scope,
			ui = ui,
			scheduler = scheduler,
			show = { show },
			reload = {
				reloads++
				events += "reload"
				reloadGate?.invoke()
			},
			refreshActions = {
				actionRefreshes++
				events += "actions"
			},
			onGot = homeRebuild::request,
			io = EmptyCoroutineContext,
		)
	}

	fun harness(
		show: ShowSeasons? = showWithMissing,
		reloadGate: (suspend () -> Unit)? = null,
		respond: suspend (String, String) -> HomeRowsHttpResult = { _, _ -> HomeRowsHttpResult(204, "") },
	) = Harness(respond, show, reloadGate, seriesId)

	fun statusItem(season: SeasonInfo) = StatusItem(season, SeasonDisplay.statusLine(season)!!)

	fun missingEpisode(episode: EpisodeInfo, season: SeasonInfo) =
		MissingEpisode(episode, season, SeasonDisplay.episodeRow(episode, Locale.US))

	test("status card gets the season once") {
		val answer = CompletableDeferred<HomeRowsHttpResult>()
		val h = harness(respond = { _, _ -> answer.await() })

		h.gets.onStatusClicked(statusItem(missing))
		h.gets.onStatusClicked(statusItem(missing))
		h.transport.calls shouldContainExactly listOf("POST" to seasonPath)
		h.reloads shouldBe 0

		answer.complete(HomeRowsHttpResult(204, ""))
		h.transport.calls shouldContainExactly listOf("POST" to seasonPath)
		h.events shouldContainExactly listOf("reload", "actions")
		h.ui.toasts.shouldBeEmpty()

		// Done: the next press sends again
		h.gets.onStatusClicked(statusItem(missing))
		h.transport.calls.size shouldBe 2
		h.scope.cancel()
	}

	test("a status card without a Get label sends nothing") {
		val h = harness()
		val requested = season(4, "requested")

		h.gets.onStatusClicked(statusItem(requested))

		h.transport.calls.shouldBeEmpty()
		h.reloads shouldBe 0
	}

	test("a Get that went through asks Home to rebuild; 409 and failures do not") {
		val ok = harness()
		ok.gets.onStatusClicked(statusItem(missing))
		ok.homeRebuild.take() shouldBe true
		ok.scope.cancel()

		val already = harness(respond = { _, _ -> HomeRowsHttpResult(409, "") })
		already.gets.onStatusClicked(statusItem(missing))
		already.homeRebuild.take() shouldBe false
		already.scope.cancel()

		val failed = harness(respond = { _, _ -> HomeRowsHttpResult(500, "") })
		failed.gets.onStatusClicked(statusItem(missing))
		failed.homeRebuild.take() shouldBe false
		failed.scope.cancel()
	}

	test("409 reloads without a toast") {
		val h = harness(respond = { _, _ -> HomeRowsHttpResult(409, "") })

		h.gets.onStatusClicked(statusItem(missing))

		h.ui.toasts.shouldBeEmpty()
		h.events shouldContainExactly listOf("reload", "actions")
	}

	test("500 toasts Sharkfin's message") {
		val h = harness(respond = { _, _ -> HomeRowsHttpResult(500, "") })

		h.gets.onStatusClicked(statusItem(missing))
		h.ui.toasts shouldContainExactly listOf(UiText(R.string.season_get_failed_status, listOf(4, 500)))
		h.reloads shouldBe 1

		h.gets.confirmGetSeries()
		h.ui.onConfirm!!.invoke()
		h.ui.toasts.last() shouldBe UiText(R.string.series_get_failed_status, listOf(500))
	}

	test("a network failure toasts its message") {
		val h = harness(respond = { _, _ -> throw IOException("timeout") })

		h.gets.onStatusClicked(statusItem(missing))
		h.ui.toasts shouldContainExactly listOf(UiText(R.string.season_get_failed, listOf(4, "timeout")))

		h.gets.confirmGetSeries()
		h.ui.onConfirm!!.invoke()
		h.ui.toasts.last() shouldBe UiText(R.string.series_get_failed, listOf("timeout"))
	}

	test("dimmed episode offers the choices") {
		val h = harness()

		h.gets.onMissingEpisodeClicked(missingEpisode(missing.episodes[1], missing))

		h.ui.choices.single() shouldContainExactly listOf(TapChoice.GetSeason(4), TapChoice.GetSeries, TapChoice.Cancel)
		h.transport.calls.shouldBeEmpty()

		h.ui.onChoice!!.invoke(TapChoice.GetSeason(4))
		h.transport.calls shouldContainExactly listOf("POST" to seasonPath)
		h.events shouldContainExactly listOf("reload", "actions")
	}

	test("a dimmed episode with nothing to get offers nothing") {
		val h = harness(show = showWithMissing.copy(canGetSeries = false))
		val stuck = missing.copy(canGet = false)

		h.gets.onMissingEpisodeClicked(missingEpisode(stuck.episodes[0], stuck))

		h.ui.choices.shouldBeEmpty()
		h.ui.toasts.shouldBeEmpty()
	}

	test("coming episode toasts") {
		val h = harness()
		val coming = episode(2, "coming")

		h.gets.onMissingEpisodeClicked(missingEpisode(coming, season(4, "downloading", onServer = 1)))

		h.ui.toasts shouldContainExactly listOf(UiText(R.string.episode_downloading_note))
		h.ui.choices.shouldBeEmpty()
		h.transport.calls.shouldBeEmpty()
	}

	test("an on-server episode without its library card does nothing on click") {
		val h = harness()
		val onServer = episode(1, "onServer")
		val item = missingEpisode(onServer, season(3, "onServer", onServer = 3))
		item.row.muted shouldBe false

		h.gets.onMissingEpisodeClicked(item)

		h.ui.choices.shouldBeEmpty()
		h.ui.toasts.shouldBeEmpty()
		h.ui.questions.shouldBeEmpty()
		h.transport.calls.shouldBeEmpty()
	}

	test("the choices dialog opens on Cancel, so a second OK sends nothing") {
		val withBoth = listOf(TapChoice.GetSeason(3), TapChoice.GetSeries, TapChoice.Cancel)
		val seriesOnly = listOf(TapChoice.GetSeries, TapChoice.Cancel)

		defaultChoiceIndex(withBoth) shouldBe 2
		defaultChoiceIndex(seriesOnly) shouldBe 1
		defaultChoiceIndex(SeasonDisplay.tapChoices(episode(1, "notOnServer"), season(3, "notOnServer", canGet = true), true)) shouldBe 2
	}

	test("get series confirms first") {
		val h = harness()

		h.gets.onMissingEpisodeClicked(missingEpisode(missing.episodes[0], missing))
		h.ui.onChoice!!.invoke(TapChoice.GetSeries)

		h.ui.questions shouldContainExactly listOf(SeasonDisplay.getSeriesConfirmation(showWithMissing))
		h.ui.questions.single() shouldBe UiText(R.string.series_get_confirm_missing, listOf(2))
		h.transport.calls.shouldBeEmpty()

		h.ui.onConfirm!!.invoke()
		h.transport.calls shouldContainExactly listOf("POST" to allPath)
		h.events shouldContainExactly listOf("reload", "actions")
	}

	test("without the seasons, Get series asks about the whole series") {
		getSeriesQuestion(null) shouldBe UiText(R.string.series_get_confirm_whole)
		getSeriesQuestion(showWithMissing) shouldBe SeasonDisplay.getSeriesConfirmation(showWithMissing)
	}

	test("only a series' download action confirms before it runs") {
		val download = ItemAction("download", "Get series", "download", "request", state = "available", enabled = true)
		val save = ItemAction("save", "Save", "bookmark", "toggle", state = "off", enabled = true)

		confirmsGetSeries(BaseItemKind.SERIES, download) shouldBe true
		confirmsGetSeries(BaseItemKind.MOVIE, download) shouldBe false
		confirmsGetSeries(BaseItemKind.SERIES, save) shouldBe false
		confirmsGetSeries(null, download) shouldBe false
	}

	test("cancel sends nothing") {
		val h = harness()

		h.gets.onMissingEpisodeClicked(missingEpisode(missing.episodes[0], missing))
		h.ui.onChoice!!.invoke(TapChoice.Cancel)
		h.ui.questions.shouldBeEmpty()

		// Get series, then Cancel in its confirmation (the dialog never calls back)
		h.gets.onMissingEpisodeClicked(missingEpisode(missing.episodes[0], missing))
		h.ui.onChoice!!.invoke(TapChoice.GetSeries)
		h.ui.questions.size shouldBe 1

		h.transport.calls.shouldBeEmpty()
		h.reloads shouldBe 0
	}

	test("polls every 30 s while downloading and stops on pause") {
		val downloading = ShowSeasons(seasons = listOf(season(4, "downloading", onServer = 1)))
		val h = harness(show = downloading)

		h.gets.resume()
		h.scheduler.live.single().delayMs shouldBe 30_000L
		h.reloads shouldBe 0

		h.scheduler.fire()
		h.reloads shouldBe 1
		h.scheduler.live.single().delayMs shouldBe 30_000L

		h.scheduler.fire()
		h.reloads shouldBe 2

		h.gets.pause()
		h.scheduler.live.shouldBeEmpty()

		// Back in front: polling resumes
		h.gets.resume()
		h.scheduler.live.size shouldBe 1

		// Everything arrived: the next reload ends the polling
		h.show = ShowSeasons(seasons = listOf(season(4, "onServer", onServer = 3)))
		h.scheduler.fire()
		h.reloads shouldBe 3
		h.scheduler.live.shouldBeEmpty()
	}

	test("nothing on its way: no polling, until a Get puts a season on its way") {
		val h = harness()

		h.gets.resume()
		h.scheduler.live.shouldBeEmpty()

		h.gets.onStatusClicked(statusItem(missing))
		h.scheduler.live.shouldBeEmpty()

		// The reload after the Get says requested: polling starts
		h.show = ShowSeasons(seasons = listOf(season(4, "requested")))
		h.gets.onStatusClicked(statusItem(season(5, "notOnServer", canGet = true)))
		h.scheduler.live.single().delayMs shouldBe 30_000L
	}

	test("the rows arriving start the polling while the page is in front") {
		val h = harness(show = null)
		h.gets.resume()
		h.scheduler.live.shouldBeEmpty()

		h.show = ShowSeasons(seasons = listOf(season(4, "requested")))
		h.gets.showChanged()
		h.scheduler.live.size shouldBe 1

		h.gets.showChanged()
		h.scheduler.live.size shouldBe 1
	}

	test("a tick while a reload is in flight is skipped") {
		val gate = CompletableDeferred<Unit>()
		val h = harness(show = ShowSeasons(seasons = listOf(season(4, "requested"))), reloadGate = { gate.await() })
		h.gets.resume()

		// A Get's reload is still running when the tick comes
		h.gets.onStatusClicked(statusItem(missing))
		h.reloads shouldBe 1
		h.scheduler.fire()
		h.reloads shouldBe 1
		h.scheduler.live.shouldBeEmpty()

		// That reload ends: the buttons refresh and the next tick is set
		gate.complete(Unit)
		h.events shouldContainExactly listOf("reload", "actions")
		h.scheduler.live.single().delayMs shouldBe 30_000L
		h.scope.cancel()
	}

	test("a stopped page never polls again") {
		val h = harness(show = ShowSeasons(seasons = listOf(season(4, "downloading"))))

		h.gets.resume()
		h.gets.stop()
		h.scheduler.live.shouldBeEmpty()

		h.gets.resume()
		h.gets.showChanged()
		h.scheduler.live.shouldBeEmpty()
	}

	test("a page that pauses or stops takes its open dialog with it") {
		val h = harness()

		h.gets.onMissingEpisodeClicked(missingEpisode(missing.episodes.first(), missing))
		h.gets.pause()
		h.ui.dismissals shouldBe 1

		h.gets.confirmGetSeries()
		h.gets.stop()
		h.ui.dismissals shouldBe 2
	}

	test("the action button's Get series says what failed as Sharkfin does; other actions keep the plain message") {
		val getSeries = ItemAction("download", "Get series", kind = "request")
		val save = ItemAction("save", "Save", kind = "toggle")

		actionFailedMessage(BaseItemKind.SERIES, getSeries, ItemActionsException(503)) shouldBe
			UiText(R.string.series_get_failed_status, listOf(503))
		actionFailedMessage(BaseItemKind.SERIES, getSeries, IOException("timeout")) shouldBe
			UiText(R.string.series_get_failed, listOf("timeout"))
		actionFailedMessage(BaseItemKind.SERIES, save, ItemActionsException(500)) shouldBe UiText(R.string.item_action_failed)
		actionFailedMessage(BaseItemKind.MOVIE, getSeries.copy(label = "Download"), IOException("timeout")) shouldBe
			UiText(R.string.item_action_failed)
	}

	test("a 409 on the action button's Get series says nothing (it only reloads), as the rows' own Gets") {
		val getSeries = ItemAction("download", "Get series", kind = "request")

		actionFailedMessage(BaseItemKind.SERIES, getSeries, ItemActionsException(409)) shouldBe null
		actionFailedMessage(BaseItemKind.MOVIE, getSeries.copy(label = "Download"), ItemActionsException(409)) shouldBe
			UiText(R.string.item_action_failed)
	}

	context("focusAfterStatusChange") {
		val requested = season(4, "requested", episodes = missing.episodes)
		val episodes = listOf(statusItem(missing)) + missing.episodes.map { missingEpisode(it, missing) }

		test("a focused status card that turns into Get season 4 hands focus to the first episode") {
			focusAfterStatusChange(statusItem(requested), episodes) shouldBe 1
		}

		test("with no episode card to go to, focus stays") {
			focusAfterStatusChange(statusItem(requested), listOf(statusItem(missing))) shouldBe null
		}

		test("a card that already showed a Get label, another season, or no focused status card: focus stays") {
			focusAfterStatusChange(statusItem(missing), episodes) shouldBe null
			focusAfterStatusChange(statusItem(season(3, "requested")), episodes) shouldBe null
			focusAfterStatusChange(null, episodes) shouldBe null
			focusAfterStatusChange(statusItem(missing), listOf(statusItem(requested))) shouldBe null
		}
	}
})
