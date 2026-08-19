package com.xboard.personalalipay

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.xboard.personalalipay.databinding.ActivityEventDetailBinding
import com.xboard.personalalipay.payment.PaymentEventStatus
import com.xboard.personalalipay.storage.PaymentDatabase
import com.xboard.personalalipay.util.MoneyFormat
import kotlinx.coroutines.launch

/**
 * Read-only detail view for a single stored event: raw_text / event_id / last_error, so the
 * user can debug how a particular Alipay notification was (or wasn't) parsed and uploaded.
 */
class EventDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityEventDetailBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEventDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val eventId = intent.getStringExtra(EXTRA_EVENT_ID)
        if (eventId == null) {
            finish()
            return
        }

        lifecycleScope.launch {
            val dao = PaymentDatabase.getInstance(applicationContext).paymentEventDao()
            val event = dao.getById(eventId)
            if (event == null) {
                finish()
                return@launch
            }

            binding.textDetailStatus.text = when (event.status) {
                PaymentEventStatus.SUCCESS -> getString(R.string.upload_status_success)
                PaymentEventStatus.PENDING -> getString(R.string.upload_status_pending)
            }
            binding.textDetailAmount.text = MoneyFormat.centsToYuanDisplay(event.amountCents)
            binding.textDetailEventId.text = event.eventId
            binding.textDetailRetryCount.text = event.retryCount.toString()
            binding.textDetailRawText.text = event.rawText
            binding.textDetailLastError.text = event.lastError ?: getString(R.string.detail_none)
        }
    }

    companion object {
        const val EXTRA_EVENT_ID = "extra_event_id"
    }
}
