package org.jellyfin.androidtv.util.sdk

/**
 * Personal fork: lets one launch per key run at a time. A second OK on a card (or the Play key) while the first launch
 * still loads its item would otherwise open a second player on top of the first.
 */
class LaunchGate<K> {
	private val pending = mutableSetOf<K>()

	/** Whether a launch for [key] may start now; false while one is pending. */
	@Synchronized
	fun tryStart(key: K): Boolean = pending.add(key)

	/** The launch for [key] started the player, or failed. */
	@Synchronized
	fun finish(key: K) {
		pending.remove(key)
	}
}
