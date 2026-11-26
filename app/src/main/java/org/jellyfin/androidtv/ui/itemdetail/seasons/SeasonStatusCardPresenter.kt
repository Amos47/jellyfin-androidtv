package org.jellyfin.androidtv.ui.itemdetail.seasons

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jellyfin.androidtv.ui.base.JellyfinTheme
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.design.Tokens

/**
 * Personal fork: the first card of the Episodes row, the selected season's status line ([SeasonDisplay.statusLine]):
 * the bold title, the detail, and the Get label ("Get season 4") when the season can be got. The size of today's
 * episode card. Clicks are Task 4's (SeasonsRowsController.onStatusClicked).
 */
class SeasonStatusCardPresenter : ComposeCardPresenter<StatusItem>(StatusItem::class.java) {
	@Composable
	override fun Content(item: StatusItem, focused: Boolean) {
		val context = LocalContext.current
		val shape = JellyfinTheme.shapes.medium

		Column(
			verticalArrangement = Arrangement.spacedBy(6.dp),
			modifier = Modifier
				.size(width = EpisodeCardWidth, height = EpisodeCardHeight)
				.background(JellyfinTheme.colorScheme.surface, shape)
				.border(2.dp, if (focused) Tokens.Color.colorWhite else Color.Transparent, shape)
				.padding(12.dp),
		) {
			Text(
				text = item.line.title.resolve(context),
				color = Tokens.Color.colorWhite,
				fontSize = 14.sp,
				fontWeight = FontWeight.Bold,
				maxLines = 2,
				overflow = TextOverflow.Ellipsis,
			)
			item.line.detail?.let { detail ->
				Text(
					text = detail.resolve(context),
					color = Tokens.Color.colorGrey300,
					fontSize = 12.sp,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
				)
			}
			item.line.getLabel?.let { label ->
				Box(
					modifier = Modifier
						.background(if (focused) Tokens.Color.colorWhite else Tokens.Color.colorBluegrey700, JellyfinTheme.shapes.small)
						.padding(horizontal = 10.dp, vertical = 4.dp),
				) {
					Text(
						text = label.resolve(context),
						color = if (focused) Tokens.Color.colorBluegrey900 else Tokens.Color.colorWhite,
						fontSize = 13.sp,
						fontWeight = FontWeight.Bold,
						maxLines = 1,
					)
				}
			}
		}
	}
}
