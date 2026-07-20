package com.clickassistant.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import com.clickassistant.R
import com.clickassistant.model.ScannedElement

class ScannedElementAdapter(
    private var items: List<ScannedElement>,
    private val onSelectText: ((String) -> Unit)? = null
) : RecyclerView.Adapter<ScannedElementAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvPrimary: TextView = view.findViewById(R.id.tvElementPrimary)
        val tvSummary: TextView = view.findViewById(R.id.tvElementSummary)
        val tvBounds: TextView = view.findViewById(R.id.tvElementBounds)
        val btnCopyText: Button = view.findViewById(R.id.btnCopyText)
        val btnCopyId: Button = view.findViewById(R.id.btnCopyId)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_scanned_element, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.tvPrimary.text = item.primaryLabel
        holder.tvSummary.text = item.fullSummary
        holder.tvBounds.text = item.boundsSummary

        val targetTextToCopy = item.text.ifBlank { item.contentDesc }
        holder.btnCopyText.visibility = if (targetTextToCopy.isNotBlank()) View.VISIBLE else View.GONE
        holder.btnCopyId.visibility = if (item.viewId.isNotBlank()) View.VISIBLE else View.GONE

        holder.btnCopyText.setOnClickListener {
            copyToClipboard(it.context, "文字", targetTextToCopy)
            onSelectText?.invoke(targetTextToCopy)
        }

        holder.btnCopyId.setOnClickListener {
            copyToClipboard(it.context, "View ID", item.viewId)
            onSelectText?.invoke(item.viewId)
        }
    }

    override fun getItemCount(): Int = items.size

    fun updateData(newItems: List<ScannedElement>) {
        items = newItems
        notifyDataSetChanged()
    }

    private fun copyToClipboard(context: Context, label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        clipboard.setPrimaryClip(clip)
        Toast.makeText(context, "✅ 已將$label「$text」複製到剪貼簿", Toast.LENGTH_SHORT).show()
    }
}
