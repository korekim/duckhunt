package com.korekim.duckhunt.ui.log

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import com.korekim.duckhunt.R
import java.util.Locale

class LogAdapter(private val entries: List<LogEntry>) :
    RecyclerView.Adapter<LogAdapter.ViewHolder>() {

    private val expandedPositions = HashSet<Int>()

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvLabel: TextView = view.findViewById(R.id.tvLogLabel)
        val tvTimestamp: TextView = view.findViewById(R.id.tvLogTimestamp)
        val tvCoords: TextView = view.findViewById(R.id.tvLogCoords)
        val tvTags: TextView = view.findViewById(R.id.tvLogTags)
        val btnMap: ImageButton = view.findViewById(R.id.btnLogMap)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_log, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val entry = entries[position]
        holder.tvLabel.text = entry.label
        holder.tvTimestamp.text = entry.timestamp
        holder.tvCoords.text = String.format(Locale.US, "%.5f, %.5f", entry.lat, entry.lon)

        val tagsFormatted = entry.tags.trim()
        holder.tvTags.text = tagsFormatted

        val isExpanded = expandedPositions.contains(position) && tagsFormatted.isNotEmpty()
        holder.tvTags.visibility = if (isExpanded) View.VISIBLE else View.GONE

        holder.itemView.setOnClickListener {
            if (tagsFormatted.isEmpty()) return@setOnClickListener
            val adapterPos = holder.bindingAdapterPosition
            if (adapterPos == RecyclerView.NO_POSITION) return@setOnClickListener
            if (expandedPositions.contains(adapterPos)) {
                expandedPositions.remove(adapterPos)
                holder.tvTags.visibility = View.GONE
            } else {
                expandedPositions.add(adapterPos)
                holder.tvTags.visibility = View.VISIBLE
            }
        }

        holder.btnMap.setOnClickListener { view ->
            val uri = Uri.parse(
                String.format(
                    Locale.US,
                    "https://sunders.uber.space/?zoom=17&lat=%.6f&lon=%.6f",
                    entry.lat,
                    entry.lon
                )
            )
            try {
                view.context.startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(
                    view.context,
                    "No browser app available to open map",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    override fun getItemCount(): Int = entries.size
}
