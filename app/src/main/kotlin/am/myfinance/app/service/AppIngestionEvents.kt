package am.myfinance.app.service

import am.myfinance.app.work.WorkScheduler
import am.myfinance.data.ingest.IngestionEvents
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppIngestionEvents @Inject constructor(private val notifier: Notifier, private val scheduler: WorkScheduler) : IngestionEvents {
    override fun needsReview(transactionId: Long?, title: String, message: String) {
        notifier.post(Notifier.REVIEW, (transactionId ?: System.currentTimeMillis()).toInt(), am.myfinance.core.i18n.tr(title), message, transactionId?.let { "transaction/$it" } ?: "quality")
    }

    override fun transactionRecorded(transactionId: Long) {
        scheduler.checkBudgetsSoon()
    }
}
