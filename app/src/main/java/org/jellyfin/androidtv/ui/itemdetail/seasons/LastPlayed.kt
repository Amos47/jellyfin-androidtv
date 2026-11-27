package org.jellyfin.androidtv.ui.itemdetail.seasons

import android.content.Context
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.util.locale
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Personal fork: the date for "Last played <date>" on a watched episode, in the device's short date format, as
 * Sharkfin's lastPlayedDateText. [lastPlayed] is already in the device's zone: the SDK's date serializer converts the
 * server's UTC time on decoding. Null unless played and the date is known.
 */
fun lastPlayedText(played: Boolean, lastPlayed: LocalDateTime?, locale: Locale): String? {
	if (!played || lastPlayed == null) return null
	return DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale).format(lastPlayed)
}

/** "Last played 11/6/26" for a watched episode, null for anything else. */
fun BaseItemDto.getLastPlayedLine(context: Context): String? {
	if (type != BaseItemKind.EPISODE) return null
	val date = lastPlayedText(userData?.played == true, userData?.lastPlayedDate, context.locale)
		?: return null
	return context.getString(R.string.episode_last_played, date)
}

/**
 * An episode card's subtitle: "Last played <date>" for a watched one, then the episode name. The date comes first so a
 * long name can't push it out of the one-line subtitle on an unfocused card.
 */
fun episodeSubText(name: String?, lastPlayedLine: String?): String? =
	listOfNotNull(lastPlayedLine, name).joinToString(" · ").ifEmpty { null }
