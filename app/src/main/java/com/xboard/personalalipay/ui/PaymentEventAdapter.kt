package com.xboard.personalalipay.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.xboard.personalalipay.R
import com.xboard.personalalipay.databinding.ItemPaymentEventBinding
import com.xboard.personalalipay.payment.PaymentEventStatus
import com.xboard.personalalipay.storage.PaymentEventEntity
import com.xboard.personalalipay.util.MoneyFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Shows the most recent payment events (time / amount / status) in the "最近通知记录" list. */
class PaymentEventAdapter(
    private val onClick: (PaymentEventEntity) -> Unit,
) : ListAdapter<PaymentEventEntity, PaymentEventAdapter.ViewHolder>(DIFF_CALLBACK) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemPaymentEventBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position), onClick)
    }

    class ViewHolder(private val binding: ItemPaymentEventBinding) : RecyclerView.ViewHolder(binding.root) {
        private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

        fun bind(event: PaymentEventEntity, onClick: (PaymentEventEntity) -> Unit) {
            binding.textEventTime.text = timeFormat.format(Date(event.timestampSeconds * 1000))
            binding.textEventAmount.text = MoneyFormat.centsToYuanDisplay(event.amountCents)

            val (statusText, colorRes) = when (event.status) {
                PaymentEventStatus.SUCCESS -> "SUCCESS" to R.color.status_success
                PaymentEventStatus.PENDING -> "PENDING" to R.color.status_pending
            }
            binding.textEventStatus.text = statusText
            binding.textEventStatus.setTextColor(binding.root.context.getColor(colorRes))

            binding.root.setOnClickListener { onClick(event) }
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<PaymentEventEntity>() {
            override fun areItemsTheSame(oldItem: PaymentEventEntity, newItem: PaymentEventEntity) =
                oldItem.eventId == newItem.eventId

            override fun areContentsTheSame(oldItem: PaymentEventEntity, newItem: PaymentEventEntity) =
                oldItem == newItem
        }
    }
}
