package org.jellyfin.androidtv.ui.itemdetail.seasons

import android.content.Context
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.findViewTreeCompositionContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.leanback.widget.Presenter
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.base.JellyfinTheme
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.design.Tokens

// Personal fork: the cards of the series page's Seasons and Episodes rows (see SeasonsRows.kt). Compose cards in a
// Leanback row, like the stock CardPresenter.

/** A Leanback presenter whose card is the Compose [Content] of a [T]. */
abstract class ComposeCardPresenter<T : Any>(private val type: Class<T>) : Presenter() {
	@Composable
	protected abstract fun Content(item: T, focused: Boolean)

	override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
		val view = ComposeView(parent.context).apply {
			setParentCompositionContext(parent.findViewTreeCompositionContext())
			setViewTreeLifecycleOwner(parent.findViewTreeLifecycleOwner())
			setViewTreeSavedStateRegistryOwner(parent.findViewTreeSavedStateRegistryOwner())
			isFocusable = true
			isFocusableInTouchMode = true
		}
		return CardViewHolder(view)
	}

	override fun onBindViewHolder(viewHolder: ViewHolder, item: Any?) {
		if (viewHolder !is ComposeCardPresenter<*>.CardViewHolder) return
		viewHolder.item.value = item?.takeIf { type.isInstance(it) }
		viewHolder.focused.value = viewHolder.view.isFocused
	}

	override fun onUnbindViewHolder(viewHolder: ViewHolder) {
		if (viewHolder !is ComposeCardPresenter<*>.CardViewHolder) return
		viewHolder.item.value = null
		viewHolder.focused.value = false
	}

	private inner class CardViewHolder(composeView: ComposeView) : ViewHolder(composeView) {
		val item = MutableStateFlow<Any?>(null)
		val focused = MutableStateFlow(false)

		init {
			composeView.setContent {
				val current by item.collectAsState()
				val isFocused by focused.collectAsState()
				current?.let { Content(type.cast(it)!!, isFocused) }
			}
			composeView.onFocusChangeListener = { _, hasFocus -> focused.value = hasFocus }
		}
	}
}

/** Resolves the string with its args. */
fun UiText.resolve(context: Context): String = context.getString(id, *args.toTypedArray())

/** The colour of a [Tint] on the dark TV theme. */
val Tint.color: Color
	get() = when (this) {
		Tint.Primary -> Tokens.Color.colorGrey100
		Tint.Grey -> Tokens.Color.colorGrey300
		Tint.Orange -> Tokens.Color.colorOrange400
	}

/** The card height of the Episodes row: today's episode card (16:9 at 130dp, like Next up). */
internal const val EPISODE_CARD_HEIGHT = 130
internal const val EPISODE_CARD_ASPECT_RATIO = 16f / 9f
internal val EpisodeCardWidth = (EPISODE_CARD_HEIGHT * EPISODE_CARD_ASPECT_RATIO).dp
internal val EpisodeCardHeight = EPISODE_CARD_HEIGHT.dp

/**
 * A season in the Seasons row: its name and status (text and tint from [SeasonDisplay.menuStatus]). The season the
 * Episodes row shows ([selectedSeason]) is highlighted; a focused card has a border.
 */
class SeasonCardPresenter(private val selectedSeason: StateFlow<Int?>) :
	ComposeCardPresenter<SeasonItem>(SeasonItem::class.java) {
	@Composable
	override fun Content(item: SeasonItem, focused: Boolean) {
		val context = LocalContext.current
		val selected by selectedSeason.collectAsState()
		val isSelected = selected == item.season.seasonNumber
		val shape = JellyfinTheme.shapes.medium
		val name = item.season.name ?: context.getString(R.string.lbl_season_number, item.season.seasonNumber)

		Column(
			verticalArrangement = Arrangement.spacedBy(4.dp),
			modifier = Modifier
				.size(width = 160.dp, height = 72.dp)
				.background(if (isSelected) Tokens.Color.colorBluegrey700 else JellyfinTheme.colorScheme.surface, shape)
				.border(2.dp, if (focused) Tokens.Color.colorWhite else Color.Transparent, shape)
				.padding(horizontal = 12.dp, vertical = 10.dp),
		) {
			Text(
				text = name,
				color = Tokens.Color.colorWhite,
				fontSize = 14.sp,
				fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
			item.status.text?.let { status ->
				Text(
					text = status.resolve(context),
					color = item.status.tint.color,
					fontSize = 12.sp,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
	}
}
