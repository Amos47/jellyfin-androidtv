package org.jellyfin.androidtv.ui.discoverylist

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.leanback.widget.Row
import androidx.leanback.widget.RowPresenter
import org.jellyfin.androidtv.databinding.RowDiscoveryListHeaderBinding

/**
 * The list page's first row: its title and overview, a Watch trailers button, or a message in place of the films (with
 * Retry or Back under it when the list failed or is missing).
 */
class DiscoveryListHeaderRow(
	val title: String,
	val overview: String?,
	val message: String?,
	/** The Watch trailers button, when the list has one; the page owns it so a rebind keeps its view. */
	val button: View?,
	/** Retry or Back under the message, likewise owned by the page. */
	val messageButton: View? = null,
) : Row()

class DiscoveryListHeaderPresenter : RowPresenter() {
	class ViewHolder(val binding: RowDiscoveryListHeaderBinding) : RowPresenter.ViewHolder(binding.root)

	init {
		headerPresenter = null
		selectEffectEnabled = false
	}

	override fun isUsingDefaultSelectEffect() = false

	override fun createRowViewHolder(parent: ViewGroup): RowPresenter.ViewHolder =
		ViewHolder(RowDiscoveryListHeaderBinding.inflate(LayoutInflater.from(parent.context), parent, false))

	override fun onBindRowViewHolder(holder: RowPresenter.ViewHolder, item: Any) {
		super.onBindRowViewHolder(holder, item)
		if (holder !is ViewHolder || item !is DiscoveryListHeaderRow) return

		with(holder.binding) {
			discoveryListTitle.text = item.title
			discoveryListOverview.text = item.overview
			discoveryListOverview.isVisible = !item.overview.isNullOrBlank()
			discoveryListMessage.text = item.message
			discoveryListMessage.isVisible = item.message != null

			discoveryListButtons.removeAllViews()
			item.button?.let { button ->
				(button.parent as? ViewGroup)?.removeView(button)
				discoveryListButtons.addView(button)
			}
			discoveryListButtons.isVisible = item.button != null

			discoveryListMessageButtons.removeAllViews()
			item.messageButton?.let { button ->
				(button.parent as? ViewGroup)?.removeView(button)
				discoveryListMessageButtons.addView(button)
			}
			discoveryListMessageButtons.isVisible = item.messageButton != null
		}
	}

	override fun onUnbindRowViewHolder(holder: RowPresenter.ViewHolder) {
		if (holder is ViewHolder) {
			holder.binding.discoveryListButtons.removeAllViews()
			holder.binding.discoveryListMessageButtons.removeAllViews()
		}
		super.onUnbindRowViewHolder(holder)
	}
}
