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
                val rmk = if (action.remark.isNotBlank()) " | 備註: ${action.remark}" else ""
                holder.tvActionDetails.text = "座標: (${action.x1Expr}, ${action.y1Expr})$rmk"
                "點擊 (CLICK)"
            }
            ScriptAction.ActionType.SWIPE -> {
                val rmk = if (action.remark.isNotBlank()) " | 備註: ${action.remark}" else ""
                holder.tvActionDetails.text = "起點: (${action.x1Expr}, ${action.y1Expr}) ➔ 終點: (${action.x2Expr}, ${action.y2Expr}) [${action.duration}ms]$rmk"
                "滑動 (SWIPE)"
            }
            ScriptAction.ActionType.WAIT -> {
                val rmk = if (action.remark.isNotBlank()) " | 備註: ${action.remark}" else ""
                holder.tvActionDetails.text = "持續時間: ${action.duration}ms$rmk"
                "等待 (WAIT)"
            }
            ScriptAction.ActionType.CONDITION -> {
                val matchDesc = when (action.onMatchAction) {
                    com.clickassistant.model.MatchResultAction.CLICK_MATCHED_TARGET -> "命中: 點擊目標"
                    com.clickassistant.model.MatchResultAction.GOTO_STEP -> "命中: 跳至第${action.onMatchGotoStep}步"
                    com.clickassistant.model.MatchResultAction.STOP_SCRIPT -> "命中: 停止"
                    com.clickassistant.model.MatchResultAction.CONTINUE -> "命中: 繼續"
                }
                val missDesc = when (action.onMissAction) {
                    com.clickassistant.model.MatchResultAction.GOTO_STEP -> "未命中: 跳至第${action.onMissGotoStep}步"
                    com.clickassistant.model.MatchResultAction.STOP_SCRIPT -> "未命中: 停止"
                    else -> "未命中: 繼續"
                }
                val rmk = if (action.remark.isNotBlank()) " | 備註: ${action.remark}" else ""
                holder.tvActionDetails.text = "搜尋「${action.targetText}」 ➔ $matchDesc | $missDesc$rmk"
                "🔍 條件判斷 (IF)"
            }
        }

        val condTag = when (action.runCondition) {
            com.clickassistant.model.RunCondition.EVERY_RUN -> ""
            com.clickassistant.model.RunCondition.FIRST_RUN_ONLY -> "[僅第1次]"
            com.clickassistant.model.RunCondition.LAST_RUN_ONLY -> "[僅最後1次]"
        }
        val repTag = if (action.repeatCount > 1) "[重複 ${action.repeatCount}次]" else ""

        val extraInfo = listOf(action.remark, repTag, condTag).filter { it.isNotEmpty() }.joinToString(" ")
        holder.tvActionType.text = if (extraInfo.isNotEmpty()) "$baseTypeLabel · $extraInfo" else baseTypeLabel

        holder.tvActionDelay.text = if (action.repeatCount > 1) {
            "執行後延遲: ${action.delayAfter}ms (重複 ${action.repeatCount} 次)"
        } else {
            "執行後延遲: ${action.delayAfter}ms"
        }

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
