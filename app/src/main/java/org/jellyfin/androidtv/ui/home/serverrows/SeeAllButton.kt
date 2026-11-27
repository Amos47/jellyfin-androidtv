package org.jellyfin.androidtv.ui.home.serverrows

import org.jellyfin.androidtv.ui.GridButton

/**
 * The card at the end of a server home row that has a list page (personal fork): opens the list [listId] under the
 * row's [title]. Drawn like the TV's other grid button cards; [text] is "See all".
 */
class SeeAllButton(
	val listId: String,
	val title: String,
	text: String,
) : GridButton(ID, text) {
	companion object {
		/** Apart from the Live TV option ids, the other grid buttons that can be in a home row. */
		const val ID = 9001
	}
}
