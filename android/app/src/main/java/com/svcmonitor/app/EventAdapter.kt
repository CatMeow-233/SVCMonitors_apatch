package com.svcmonitor.app

import android.content.res.Resources
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView

class EventAdapter(
    private val onPidClick: (Int) -> Unit,
    private val onEventClick: (StatusParser.SvcEvent) -> Unit
) : ListAdapter<StatusParser.SvcEvent, EventAdapter.VH>(DiffCallback) {

    companion object DiffCallback : DiffUtil.ItemCallback<StatusParser.SvcEvent>() {
        override fun areItemsTheSame(old: StatusParser.SvcEvent, new: StatusParser.SvcEvent) =
            old.seq == new.seq
        override fun areContentsTheSame(old: StatusParser.SvcEvent, new: StatusParser.SvcEvent) =
            old.seq == new.seq && old.nr == new.nr && old.name == new.name && old.tgid == new.tgid &&
                old.pid == new.pid && old.uid == new.uid && old.comm == new.comm && old.ret == new.ret
    }

    private val density = Resources.getSystem().displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val titleTv: TextView
        val catTv: TextView
        val metaTv: TextView
        val descTv: TextView

        init {
            val card = view as LinearLayout
            val row1 = card.getChildAt(0) as LinearLayout
            titleTv = row1.getChildAt(0) as TextView
            catTv = row1.getChildAt(1) as TextView
            metaTv = card.getChildAt(1) as TextView
            descTv = card.getChildAt(2) as TextView
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val ctx = parent.context
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF1E1E2E.toInt())
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }

        val row1 = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row1.addView(TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(0xFFE0E0E0.toInt())
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row1.addView(TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(0xFF4FC3F7.toInt())
            setPadding(dp(6), dp(2), dp(6), dp(2))
        })
        card.addView(row1)

        card.addView(TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(0xFF888888.toInt())
            setOnClickListener {
                val tgid = (it.parent as? View)?.let { p -> ((p.getTag() as? StatusParser.SvcEvent)?.tgid ?: 0) } ?: 0
                if (tgid > 0) onPidClick(tgid)
            }
        })

        card.addView(TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(0xFFCCCCCC.toInt())
            typeface = Typeface.MONOSPACE
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
            visibility = View.GONE
        })

        return VH(card)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val evt = getItem(position) ?: return
        holder.itemView.tag = evt

        holder.titleTv.text = "#${evt.seq}  ${evt.name}(${evt.nr})"
        holder.catTv.text = StatusParser.syscallCategory(evt.nr)
        holder.metaTv.text = "tgid=${evt.tgid} pid=${evt.pid} uid=${evt.uid} ret=${evt.ret} comm=${evt.comm}"

        if (evt.desc.isNotEmpty()) {
            holder.descTv.visibility = View.VISIBLE
            holder.descTv.text = evt.desc.replace('\n', ' ').replace('\r', ' ').take(240)
        } else {
            holder.descTv.visibility = View.GONE
            holder.descTv.text = ""
        }

        holder.itemView.setOnClickListener { onEventClick(evt) }
    }
}
