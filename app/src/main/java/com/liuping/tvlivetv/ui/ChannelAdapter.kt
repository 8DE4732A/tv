package com.liuping.tvlivetv.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.liuping.tvlivetv.data.Channel
import com.liuping.tvlivetv.databinding.ItemChannelBinding

class ChannelAdapter(
    private val channels: List<Channel>,
    private val onClick: (Int) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.ChannelViewHolder>() {

    private var selectedIndex = 0

    fun setSelected(index: Int) {
        val old = selectedIndex
        selectedIndex = index
        if (old in channels.indices) notifyItemChanged(old)
        if (index in channels.indices) notifyItemChanged(index)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelViewHolder {
        val binding = ItemChannelBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ChannelViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ChannelViewHolder, position: Int) {
        holder.bind(position)
    }

    override fun getItemCount(): Int = channels.size

    inner class ChannelViewHolder(
        private val binding: ItemChannelBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.root.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    onClick(position)
                }
            }
        }

        fun bind(position: Int) {
            val channel = channels[position]
            binding.channelNumber.text = (position + 1).toString().padStart(2, '0')
            binding.channelTitle.text = channel.title
            binding.root.isSelected = position == selectedIndex
        }
    }
}
