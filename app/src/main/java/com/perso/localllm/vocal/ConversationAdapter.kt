package com.perso.localllm.vocal

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ConversationAdapter(
    private val conversations: List<Conversation>,
    private var activeId: String,
    private val onSelect: (Conversation) -> Unit,
    private val onDelete: (Conversation) -> Unit
) : RecyclerView.Adapter<ConversationAdapter.ConvViewHolder>() {

    private val dateFormatter = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())

    class ConvViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val root: LinearLayout = view.findViewById(R.id.convCardRoot)
        val title: TextView = view.findViewById(R.id.convTitle)
        val meta: TextView = view.findViewById(R.id.convMeta)
        val deleteBtn: ImageButton = view.findViewById(R.id.deleteConvButton)
    }

    fun setActiveConversation(id: String) {
        activeId = id
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ConvViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_conversation, parent, false)
        return ConvViewHolder(view)
    }

    override fun onBindViewHolder(holder: ConvViewHolder, position: Int) {
        val conv = conversations[position]
        holder.title.text = conv.title
        val formattedDate = dateFormatter.format(Date(conv.updatedAt))
        holder.meta.text = "$formattedDate • ${conv.messages.size} msg"

        if (conv.id == activeId) {
            holder.root.setBackgroundResource(R.drawable.bg_conv_item_selected)
        } else {
            holder.root.setBackgroundResource(R.drawable.bg_conv_item)
        }

        holder.root.setOnClickListener { onSelect(conv) }
        holder.deleteBtn.setOnClickListener { onDelete(conv) }
    }

    override fun getItemCount(): Int = conversations.size
}
