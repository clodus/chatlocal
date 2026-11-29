package com.perso.localllm.vocal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView

class MessageAdapter(
    private val messages: List<ChatMessage>
) : RecyclerView.Adapter<MessageAdapter.MessageViewHolder>() {

    class MessageViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val bubbleContainer: LinearLayout = view.findViewById(R.id.bubbleContainer)
        val roleLabel: TextView = view.findViewById(R.id.roleLabel)
        val messageText: TextView = view.findViewById(R.id.messageText)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_message, parent, false)
        return MessageViewHolder(view)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        val msg = messages[position]
        val isUser = msg.role == "user"

        val params = holder.bubbleContainer.layoutParams as FrameLayout.LayoutParams
        if (isUser) {
            params.gravity = Gravity.END
            holder.bubbleContainer.setBackgroundResource(R.drawable.bg_user_bubble)
            holder.roleLabel.visibility = View.GONE
        } else {
            params.gravity = Gravity.START
            holder.bubbleContainer.setBackgroundResource(R.drawable.bg_assistant_bubble)
            holder.roleLabel.visibility = View.VISIBLE
            holder.roleLabel.text = "LocalLLM"
        }
        holder.bubbleContainer.layoutParams = params
        holder.messageText.text = msg.content.ifEmpty { "…" }

        holder.bubbleContainer.setOnLongClickListener {
            val ctx = it.context
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Message LocalLLM", msg.content))
            Toast.makeText(ctx, "Message copié", Toast.LENGTH_SHORT).show()
            true
        }
    }

    override fun getItemCount(): Int = messages.size
}
