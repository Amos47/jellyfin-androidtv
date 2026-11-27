package org.jellyfin.androidtv.ui.home

import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

// Personal fork: Home reloads its server rows after a Save, Download or Get on an item page, and after time away, as
// Sharkfin and the web do (homeRowsApi / shouldReloadHome there).

/** How long Home may stay hidden before it reloads its rows when it shows again. */
const val HOME_STALE_AFTER_MS = 60_000L

/**
 * Whether Home reloads its rows as it shows again: a Save, Download or Get changed something ([needsRebuild]), or it was
 * hidden for more than [HOME_STALE_AFTER_MS] since [lastShownAt] (null when it was never hidden).
 */
fun shouldReloadHome(lastShownAt: Long?, now: Long, needsRebuild: Boolean): Boolean =
	needsRebuild || (lastShownAt != null && now - lastShownAt > HOME_STALE_AFTER_MS)

/** Set by item pages after a successful Save, Download or Get; Home takes it when it shows again. */
class HomeRebuildSignal {
	private val needed = AtomicBoolean(false)

	fun request() = needed.set(true)

	/** Whether a rebuild was asked for since the last take; clears it. */
	fun take(): Boolean = needed.getAndSet(false)

	/** An item action's answer from the server: null is a failure and asks for nothing. */
	fun requestIfPosted(posted: Any?) {
		if (posted != null) request()
	}
}

/**
 * Home's resume decision. Always takes the [signal], so a flag set while this instance was loading its rows (which
 * already include the change) is cleared exactly once; only a later resume ([justLoaded] false) can reload.
 */
fun homeResumeReloads(justLoaded: Boolean, lastShownAt: Long?, now: Long, signal: HomeRebuildSignal): Boolean {
	val needsRebuild = signal.take()
	return !justLoaded && shouldReloadHome(lastShownAt, now, needsRebuild)
}

/**
 * Whether a reload shows other server rows, or the same in another order, than Home shows now ([shown]). Then Home
 * rebuilds its server rows, as the web's haveHomeRowsChanged; otherwise their items are replaced in place. A Save fills
 * the Saved row, for one, which was left out while empty.
 */
fun serverRowsChanged(shown: List<UUID>, fresh: List<UUID>): Boolean = shown != fresh

/**
 * Which of the [fresh] rows takes focus after a rebuild, from the [selected] index among the [shown] rows: the same row
 * when it is still shown, else the row now in its place. -1 when there is none, or focus wasn't on a server row.
 */
fun serverRowFocusAfterRebuild(shown: List<UUID>, selected: Int, fresh: List<UUID>): Int {
	if (selected !in shown.indices || fresh.isEmpty()) return -1
	val same = fresh.indexOf(shown[selected])
	return if (same >= 0) same else minOf(selected, fresh.lastIndex)
}
