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
    private val onDeleteClick: (Int) -> Unit,
    private val onMoveUpClick: (Int) -> Unit,
    private val onMoveDownClick: (Int) -> Unit,
    private val onLocateClick: (Int) -> Unit = {}
) : RecyclerView.Adapter<ScriptActionAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvStepNumber: TextView = view.findViewById(R.id.tvStepNumber)
        val tvActionType: TextView = view.findViewById(R.id.tvActionType)
        val tvActionDetails: TextView = view.findViewById(R.id.tvActionDetails)
        val tvActionDelay: TextView = view.findViewById(R.id.tvActionDelay)
        val btnMoveUp: ImageButton = view.findViewById(R.id.btnMoveUp)
        val btnMoveDown: ImageButton = view.findViewById(R.id.btnMoveDown)
        val btnDeleteAction: ImageButton = view.findViewById(R.id.btnDeleteAction)
        val btnLocateAction: ImageButton = view.findViewById(R.id.btnLocateAction)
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
                val targetDesc = when (action.conditionMode) {
                    com.clickassistant.model.ConditionMatchMode.IMAGE_MATCH ->
                        "🖼 模板圖（相似度≥${action.imageMatchThreshold}%）"
                    com.clickassistant.model.ConditionMatchMode.IMAGE_NOT_MATCH ->
                        "🖼 模板圖不存在（相似度≥${action.imageMatchThreshold}%）"
                    com.clickassistant.model.ConditionMatchMode.COLOR_MATCH,
                    com.clickassistant.model.ConditionMatchMode.COLOR_NOT_MATCH ->
                        "🎨 ${action.targetColor} @ (${action.x1Expr}, ${action.y1Expr})"
                    else -> "搜尋「${action.targetText}」"
                }
                holder.tvActionDetails.text = "$targetDesc ➔ $matchDesc | $missDesc$rmk"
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

        // 上移 / 下移按鈕可按狀態
        val isFirst = (position == 0)
        val isLast = (position == actions.size - 1)

        holder.btnMoveUp.isEnabled = !isFirst
        holder.btnMoveUp.alpha = if (isFirst) 0.3f else 1.0f

        holder.btnMoveDown.isEnabled = !isLast
        holder.btnMoveDown.alpha = if (isLast) 0.3f else 1.0f

        holder.btnMoveUp.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                onMoveUpClick(pos)
            }
        }

        holder.btnMoveDown.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                onMoveDownClick(pos)
            }
        }

        holder.itemView.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                onItemClick(pos)
            }
        }

        holder.btnDeleteAction.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                onDeleteClick(pos)
            }
        }

        // 落點預覽按鈕：僅有座標意義的動作類型才可按
        val hasLocation = action.type == ScriptAction.ActionType.CLICK ||
                action.type == ScriptAction.ActionType.SWIPE ||
                (action.type == ScriptAction.ActionType.CONDITION &&
                        (action.conditionMode == com.clickassistant.model.ConditionMatchMode.COLOR_MATCH ||
                                action.conditionMode == com.clickassistant.model.ConditionMatchMode.COLOR_NOT_MATCH))
        holder.btnLocateAction.isEnabled = hasLocation
        holder.btnLocateAction.alpha = if (hasLocation) 1.0f else 0.25f
        holder.btnLocateAction.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                onLocateClick(pos)
            }
        }
    }

    override fun getItemCount() = actions.size

    fun updateData(newActions: List<ScriptAction>) {
        actions = newActions
        notifyDataSetChanged()
    }
}
