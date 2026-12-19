package com.zero.clean

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView

class AppAdapter(
    context: Context,
    private val inflater: LayoutInflater,
    private val iconLoader: AppIconLoader,
    private val onStopClick: (AppUsage) -> Unit,
    private val onCacheClick: (AppUsage) -> Unit,
    private val onRowClick: (AppUsage) -> Unit
) : ArrayAdapter<AppUsage>(context, 0) {

    private val selectedPackages = mutableSetOf<String>()
    var selectionMode: Boolean = false

    init {
        setNotifyOnChange(false)
    }

    fun replace(items: List<AppUsage>) {
        clear()
        addAll(items)
        notifyDataSetChanged()
    }

    fun toggle(packageName: String) {
        if (!selectedPackages.add(packageName)) {
            selectedPackages.remove(packageName)
        }
        notifyDataSetChanged()
    }

    fun isSelected(packageName: String): Boolean = packageName in selectedPackages

    fun selectedPackageNames(): Set<String> = selectedPackages.toSet()

    fun retainSelection(validPackages: Set<String>) {
        if (selectedPackages.retainAll(validPackages)) {
            notifyDataSetChanged()
        }
    }

    fun selectAll(packageNames: Collection<String>) {
        selectedPackages.addAll(packageNames)
        notifyDataSetChanged()
    }

    fun deselect(packageNames: Collection<String>) {
        if (selectedPackages.removeAll(packageNames.toSet())) {
            notifyDataSetChanged()
        }
    }

    fun clearSelection() {
        selectedPackages.clear()
        notifyDataSetChanged()
    }

    fun selectionCount(): Int = selectedPackages.size

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: inflater.inflate(R.layout.row_app, parent, false)
        val holder = view.tag as? ViewHolder ?: ViewHolder(view).also { view.tag = it }
        val app = getItem(position)!!
        val now = System.currentTimeMillis()

        iconLoader.load(app.packageName, holder.icon)
        holder.name.text = app.label
        holder.packageName.text = app.packageName
        holder.usage.text = "Usage ${
            if (app.usageAvailable) Formatters.usageDuration(app.usageTimeMs) else "-"
        }"
        holder.storage.text = "Storage ${
            if (app.storageBytes != null) Formatters.bytes(app.storageBytes) else "-"
        }"
        holder.lastUsed.text = when {
            !app.usageAccessGranted -> "Usage access is off"
            !app.usageQuerySucceeded -> "Usage unavailable"
            app.lastUsedMs > 0L -> "Last used ${Formatters.relativeTime(app.lastUsedMs, now)}"
            else -> "No usage recorded in this period"
        }

        holder.usage.setTextColor(
            context.getColor(
                if (app.usageAvailable && app.usageTimeMs > 0L) R.color.text_primary
                else R.color.text_secondary
            )
        )
        holder.storage.setTextColor(context.getColor(R.color.text_secondary))
        holder.lastUsed.setTextColor(context.getColor(R.color.text_secondary))
        holder.stopButton.setOnClickListener { onStopClick(app) }
        holder.cacheButton.setOnClickListener { onCacheClick(app) }

        holder.checkBox.visibility = if (selectionMode) View.VISIBLE else View.GONE
        holder.checkBox.isChecked = isSelected(app.packageName)
        holder.stopButton.visibility = if (selectionMode) View.GONE else View.VISIBLE
        holder.cacheButton.visibility = if (selectionMode) View.GONE else View.VISIBLE
        view.setBackgroundResource(
            if (isSelected(app.packageName)) R.drawable.bg_card_selected else R.drawable.bg_card
        )
        view.setOnClickListener { onRowClick(app) }
        return view
    }

    private class ViewHolder(view: View) {
        val checkBox: CheckBox = view.findViewById(R.id.appCheckBox)
        val icon: ImageView = view.findViewById(R.id.appIcon)
        val name: TextView = view.findViewById(R.id.appName)
        val packageName: TextView = view.findViewById(R.id.packageName)
        val usage: TextView = view.findViewById(R.id.usageStats)
        val storage: TextView = view.findViewById(R.id.storageStats)
        val lastUsed: TextView = view.findViewById(R.id.lastUsedStats)
        val stopButton: Button = view.findViewById(R.id.stopButton)
        val cacheButton: Button = view.findViewById(R.id.cacheButton)
    }
}