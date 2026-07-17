package com.clickassistant.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.clickassistant.R
import com.clickassistant.model.ScriptAction

class ScriptActionAdapter(
    private var actions: List<ScriptAction>,
    private val onItemClick: (Int) -> Unit,
    private val onDeleteClick: (Int) -> Unit
) : RecyclerView.Adapter<ScriptActionAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvStepNumber: TextView = view.findViewById(R.id.tvStepNumber)
        val tvActionType: TextView = view.findViewById(R.id.tvActionType)
        val tvActionDetails: TextView = view.findViewById(R.id.tvActionDetails)
        val tvActionDelay: TextView = view.findViewById(R.id.tvActionDelay)
        val btnDeleteAction: ImageButton = view.findViewById(R.id.btnDeleteAction)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_script_action, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val action = actions[position]
        holder.tvStepNumber.text = (position + 1).toString()

        // Traditional Chinese labels
        val baseTypeLabel = when (action.type) {
            ScriptAction.ActionType.CLICK -> {
                holder.tvActionDetails.text = "座標: (${action.x1.toInt()}, ${action.y1.toInt()})"
                "點擊 (CLICK)"
            }
            ScriptAction.ActionType.SWIPE -> {
                holder.tvActionDetails.text = "起點: (${action.x1.toInt()}, ${action.y1.toInt()}) ➔ 終點: (${action.x2.toInt()}, ${action.y2.toInt()}) [${action.duration}ms]"
                "滑動 (SWIPE)"
            }
            ScriptAction.ActionType.WAIT -> {
                holder.tvActionDetails.text = "持續時間: ${action.duration}ms"
                "等待 (WAIT)"
            }
        }
        holder.tvActionType.text = if (action.remark.isNotEmpty()) "$baseTypeLabel · ${action.remark}" else baseTypeLabel

        holder.tvActionDelay.text = "執行後延遲: ${action.delayAfter}ms"

        holder.itemView.setOnClickListener {
            onItemClick(position)
        }

        holder.btnDeleteAction.setOnClickListener {
            onDeleteClick(position)
        }
    }

    override fun getItemCount() = actions.size

    fun updateData(newActions: List<ScriptAction>) {
        actions = newActions
        notifyDataSetChanged()
    }
}
