package org.jellyfin.androidtv.ui.itemhandling

import androidx.leanback.widget.ObjectAdapter
import androidx.leanback.widget.Presenter
import org.jellyfin.androidtv.constant.ImageType
import org.jellyfin.androidtv.ui.presentation.CardPresenter
import org.jellyfin.androidtv.util.sdk.canPlay
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.LocationType

/*
 * Personal fork: what a click on a card does, ported from Sharkfin's `cardTap` (PlayerCore CardActions.swift) and the
 * web's cardClickAction.ts. Wide episode and film cards play, wherever they appear; everything else, wide shows
 * included, opens its page.
 */

/**
 * Whether clicking a card plays the item instead of opening its page: only a wide Episode or Movie that can play, isn't
 * virtual (a discovery film or a missing episode) and isn't a placeholder (an offline disc stub).
 */
fun cardClickPlays(
	type: BaseItemKind?,
	locationType: LocationType?,
	isPlaceHolder: Boolean?,
	isWide: Boolean,
	canPlay: Boolean,
): Boolean = isWide &&
	(type == BaseItemKind.EPISODE || type == BaseItemKind.MOVIE) &&
	canPlay &&
	locationType != LocationType.VIRTUAL &&
	isPlaceHolder != true

/**
 * Whether a row's cards are wide: the TV's thumb (16:9) card shape, as the Home rows with CardShape Thumb use. Banner
 * cards aren't counted, as the web doesn't count its banner shape.
 */
fun isWideCardPresenter(presenter: Presenter?): Boolean =
	presenter is CardPresenter && presenter.imageType == ImageType.THUMB

/**
 * Whether clicking [rowItem], shown by [rowAdapter]'s presenter, plays it. A row item with an explicit select action
 * (Play, as trailers have) keeps it; a card without a row is never wide.
 */
fun rowCardClickPlays(rowItem: BaseRowItem?, rowAdapter: ObjectAdapter?): Boolean {
	if (rowItem == null || rowAdapter == null) return false
	if (rowItem.baseRowType != BaseRowType.BaseItem) return false
	if (rowItem.selectAction != BaseRowItemSelectAction.ShowDetails) return false
	val item = rowItem.baseItem ?: return false
	return cardClickPlays(
		type = item.type,
		locationType = item.locationType,
		isPlaceHolder = item.isPlaceHolder,
		isWide = isWideCardPresenter(rowAdapter.getPresenter(rowItem)),
		canPlay = item.canPlay(),
	)
}
