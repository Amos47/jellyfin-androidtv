package org.jellyfin.androidtv.ui.itemdetail.seasons

import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.base.JellyfinTheme
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.composable.AsyncImage
import org.jellyfin.androidtv.ui.composable.item.ItemCard
import org.jellyfin.androidtv.ui.composable.item.ItemPreview
import org.jellyfin.design.Tokens

private const val MUTED_ALPHA = 0.45f

/**
 * Personal fork: an episode the library doesn't have, in the Episodes row: the server's still, "number. name" and the
 * bottom line from [SeasonDisplay.episodeRow] ("45 min", "Coming soon", "Airs Mar 3"), dimmed when the row is muted.
 * Sized like today's episode card. Clicks are Task 4's (SeasonsRowsController.onMissingEpisodeClicked).
 */
class MissingEpisodeCardPresenter : ComposeCardPresenter<MissingEpisode>(MissingEpisode::class.java) {
	@Composable
	override fun Content(item: MissingEpisode, focused: Boolean) {
		val context = LocalContext.current
		val episode = item.episode
		val title = listOfNotNull(episode.episodeNumber?.let { "$it." }, episode.name).joinToString(" ")
		val bottom = item.row.bottom?.resolve(context)

		ItemPreview(
			modifier = Modifier.alpha(if (item.row.muted) MUTED_ALPHA else 1f),
			card = {
				ItemCard(
					image = {
						if (episode.stillUrl != null) {
							AsyncImage(
								url = episode.stillUrl,
								aspectRatio = EPISODE_CARD_ASPECT_RATIO,
								scaleType = ImageView.ScaleType.CENTER_CROP,
								modifier = Modifier.fillMaxSize(),
							)
						} else {
							Image(
								painter = painterResource(R.drawable.ic_tv),
								contentDescription = null,
								modifier = Modifier
									.fillMaxSize(0.4f)
									.align(Alignment.Center),
							)
						}
					},
					modifier = Modifier
						.size(width = EpisodeCardWidth, height = EpisodeCardHeight)
						.border(2.dp, if (focused) Tokens.Color.colorWhite else Color.Transparent, JellyfinTheme.shapes.medium),
				)
			},
			title = title.takeIf { it.isNotEmpty() }?.let { text ->
				{ Text(text = text, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) }
			},
			subtitle = bottom?.let { text ->
				{
					Text(
						text = text,
						color = item.row.tint.color,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
						textAlign = TextAlign.Center,
					)
				}
			},
		)
	}
}
