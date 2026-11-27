package org.jellyfin.androidtv.ui.itemhandling

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.jellyfin.androidtv.constant.ImageType
import org.jellyfin.androidtv.ui.presentation.CardPresenter
import org.jellyfin.androidtv.ui.presentation.MutableObjectAdapter
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.LocationType
import java.util.UUID

class CardClickTests : FunSpec({
	test("a wide episode or film that can play plays") {
		cardClickPlays(BaseItemKind.EPISODE, LocationType.FILE_SYSTEM, false, isWide = true, canPlay = true) shouldBe true
		cardClickPlays(BaseItemKind.MOVIE, LocationType.FILE_SYSTEM, null, isWide = true, canPlay = true) shouldBe true
		cardClickPlays(BaseItemKind.MOVIE, null, null, isWide = true, canPlay = true) shouldBe true
	}

	test("a poster card opens its page") {
		cardClickPlays(BaseItemKind.EPISODE, LocationType.FILE_SYSTEM, false, isWide = false, canPlay = true) shouldBe false
		cardClickPlays(BaseItemKind.MOVIE, LocationType.FILE_SYSTEM, false, isWide = false, canPlay = true) shouldBe false
	}

	test("wide cards of other kinds open their page, wide shows included") {
		for (type in listOf(BaseItemKind.SERIES, BaseItemKind.SEASON, BaseItemKind.VIDEO, BaseItemKind.TRAILER, BaseItemKind.BOX_SET, BaseItemKind.PROGRAM)) {
			cardClickPlays(type, LocationType.FILE_SYSTEM, false, isWide = true, canPlay = true) shouldBe false
		}
	}

	test("a virtual film or missing episode opens its page") {
		cardClickPlays(BaseItemKind.MOVIE, LocationType.VIRTUAL, false, isWide = true, canPlay = true) shouldBe false
		cardClickPlays(BaseItemKind.EPISODE, LocationType.VIRTUAL, false, isWide = true, canPlay = true) shouldBe false
	}

	test("a placeholder opens its page") {
		cardClickPlays(BaseItemKind.MOVIE, LocationType.OFFLINE, true, isWide = true, canPlay = true) shouldBe false
	}

	test("an item that can't play opens its page") {
		cardClickPlays(BaseItemKind.EPISODE, LocationType.FILE_SYSTEM, false, isWide = true, canPlay = false) shouldBe false
	}

	test("thumb card presenters are wide; poster, banner and other presenters aren't") {
		isWideCardPresenter(CardPresenter(true, ImageType.THUMB, 150)) shouldBe true
		isWideCardPresenter(CardPresenter(true, ImageType.POSTER, 150)) shouldBe false
		isWideCardPresenter(CardPresenter(true, ImageType.BANNER, 150)) shouldBe false
		isWideCardPresenter(CardPresenter()) shouldBe false
		isWideCardPresenter(null) shouldBe false
	}

	fun episode(locationType: LocationType = LocationType.FILE_SYSTEM) = BaseItemDto(
		id = UUID.randomUUID(),
		type = BaseItemKind.EPISODE,
		locationType = locationType,
	)

	test("a card in a thumb row plays; the same card in a poster row or without a row opens") {
		val item = BaseItemDtoBaseRowItem(episode())
		rowCardClickPlays(item, MutableObjectAdapter<Any>(CardPresenter(true, ImageType.THUMB, 150))) shouldBe true
		rowCardClickPlays(item, MutableObjectAdapter<Any>(CardPresenter(true, ImageType.POSTER, 150))) shouldBe false
		rowCardClickPlays(item, null) shouldBe false
	}

	test("an explicit select action wins over the wide rule") {
		val trailerLike = BaseItemDtoBaseRowItem(episode(), selectAction = BaseRowItemSelectAction.Play)
		rowCardClickPlays(trailerLike, MutableObjectAdapter<Any>(CardPresenter(true, ImageType.THUMB, 150))) shouldBe false
	}

	test("a missing episode in a thumb row opens") {
		val item = BaseItemDtoBaseRowItem(episode(LocationType.VIRTUAL))
		rowCardClickPlays(item, MutableObjectAdapter<Any>(CardPresenter(true, ImageType.THUMB, 150))) shouldBe false
	}
})
