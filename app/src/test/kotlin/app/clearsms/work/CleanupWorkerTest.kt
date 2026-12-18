package app.clearsms.work

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import app.clearsms.data.db.ClearSmsDatabase
import app.clearsms.data.db.DraftEntity
import app.clearsms.data.db.MessageEntity
import app.clearsms.data.db.ReminderEntity
import app.clearsms.data.db.ThreadPinEntity
import app.clearsms.data.db.TransactionEntity
import app.clearsms.data.prefs.CleanupLocalStore
import app.clearsms.data.repository.CleanupRepositoryImpl
import app.clearsms.data.repository.MessageRepositoryImpl
import app.clearsms.data.rules.BundledRuleLoader
import app.clearsms.data.rules.RuleEngine
import app.clearsms.domain.categorizer.ContactLookup
import app.clearsms.domain.categorizer.MessageCategorizer
import app.clearsms.domain.categorizer.SenderIdLookup
import app.clearsms.domain.model.Category
import app.clearsms.domain.model.CleanupGroup
import app.clearsms.domain.model.CleanupRetention
import app.clearsms.domain.model.CleanupTrigger
import app.clearsms.domain.model.ReminderType
import app.clearsms.domain.model.TransactionType
import app.clearsms.testing.FakeSettingsRepository
import app.clearsms.testing.InMemoryPreferencesDataStore
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit

/**
 * End-to-end periodic cleanup: the worker applies only non-KEEP rules, keeps
 * the guarded messages and keep senders, records history for what moved, and
 * the OTP default deletes codes older than two days.
 */
@RunWith(RobolectricTestRunner::class)
class CleanupWorkerTest {
    private lateinit var context: Context
    private lateinit var db: ClearSmsDatabase
    private lateinit var cleanupRepository: CleanupRepositoryImpl
    private val settings = FakeSettingsRepository()
    private val localStore = CleanupLocalStore(InMemoryPreferencesDataStore())

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db =
            Room
                .inMemoryDatabaseBuilder(context, ClearSmsDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        val json = Json { ignoreUnknownKeys = true }
        val messageRepository =
            MessageRepositoryImpl(
                database = db,
                categorizer =
                    MessageCategorizer(
                        ruleEngine = RuleEngine(),
                        senderIdLookup = SenderIdLookup { null },
                        contactLookup = ContactLookup { false },
                    ),
                bundledRuleLoader = BundledRuleLoader(context, db.ruleDao(), json, NoopDataStore),
                json = json,
            )
        cleanupRepository =
            CleanupRepositoryImpl(
                messageDao = db.messageDao(),
                messageRepository = messageRepository,
                settingsRepository = settings,
            )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun buildWorker(): CleanupWorker =
        TestListenableWorkerBuilder<CleanupWorker>(context)
            .setWorkerFactory(
                object : WorkerFactory() {
                    override fun createWorker(
                        appContext: Context,
                        workerClassName: String,
                        workerParameters: WorkerParameters,
                    ): ListenableWorker =
                        CleanupWorker(appContext, workerParameters, cleanupRepository, settings, localStore)
                },
            ).build()

    private fun message(
        id: Long,
        category: Category = Category.IMPORTANT,
        sender: String = "AX-SENDER$id",
        normalizedSender: String = sender,
        body: String = "body $id",
        timestamp: Long,
        threadId: Long = id,
        outgoing: Boolean = false,
        deletedAt: Long? = null,
        attachmentKinds: String? = null,
    ) = MessageEntity(
        id = id,
        threadId = threadId,
        sender = sender,
        normalizedSender = normalizedSender,
        body = body,
        timestamp = timestamp,
        category = category,
        isOutgoing = outgoing,
        deletedAt = deletedAt,
        attachmentKinds = attachmentKinds,
    )

    private fun transaction(
        id: Long,
        rawSmsId: Long,
    ) = TransactionEntity(
        id = id,
        amount = 100.0,
        type = TransactionType.DEBIT,
        accountNumber = "1234",
        bankName = "HDFC BANK",
        timestamp = 1_000L,
        rawSmsId = rawSmsId,
    )

    private fun reminder(
        id: Long,
        rawSmsId: Long,
        dismissedAt: Long? = null,
    ) = ReminderEntity(
        id = id,
        type = ReminderType.CREDIT_CARD,
        rawSmsId = rawSmsId,
        createdAt = 1_000L,
        dismissedAt = dismissedAt,
    )

    @Test
    fun `auto rules clean only non-KEEP groups, respect guards and keep senders, and record history`() =
        runBlocking<Unit> {
            settings.setCleanupRetention(CleanupGroup.SPAM, CleanupRetention.DAYS_7)
            localStore.addKeepSender("VM-KEEPME")
            val now = System.currentTimeMillis()
            val old = now - TimeUnit.DAYS.toMillis(30)
            val recent = now - TimeUnit.DAYS.toMillis(1)

            db.messageDao().insertAll(
                listOf(
                    message(1, category = Category.SPAM, timestamp = old, normalizedSender = "SPAM1", body = "old spam"),
                    message(2, category = Category.SPAM, timestamp = recent, normalizedSender = "SPAM1", body = "new spam"),
                    message(3, category = Category.SPAM, timestamp = old, normalizedSender = "KEEPME", body = "kept sender"),
                    message(4, category = Category.SPAM, timestamp = old, normalizedSender = "PINNED", body = "pinned"),
                    message(
                        5,
                        category = Category.SPAM,
                        timestamp = old,
                        normalizedSender = "DRAFTED",
                        body = "drafted",
                        threadId = 5,
                    ),
                    message(
                        6,
                        category = Category.SPAM,
                        timestamp = old,
                        normalizedSender = "ATTACHED",
                        body = "attached",
                        attachmentKinds = "IMAGE",
                    ),
                    message(7, category = Category.SPAM, timestamp = old, normalizedSender = "LIVE", body = "live reminder"),
                    message(
                        8,
                        category = Category.SPAM,
                        timestamp = old,
                        normalizedSender = "DISMISSED",
                        body = "dismissed reminder",
                    ),
                    message(9, category = Category.OTP, timestamp = old, normalizedSender = "OTP1", body = "old otp"),
                    message(10, category = Category.OTP, timestamp = recent, normalizedSender = "OTP1", body = "new otp"),
                    message(11, category = Category.PROMOTIONAL, timestamp = old, normalizedSender = "PROMO1", body = "old promo"),
                    message(12, timestamp = old, normalizedSender = "567890", body = "old business"),
                    message(13, timestamp = old, normalizedSender = "AX-BANK", body = "old bill"),
                    message(14, category = Category.PERSONAL, timestamp = old, normalizedSender = "AX-PERSON", body = "old personal"),
                    message(
                        15,
                        category = Category.SPAM,
                        timestamp = old,
                        normalizedSender = "SPAM1",
                        body = "already deleted",
                        deletedAt = now - 1_000L,
                    ),
                    message(
                        16,
                        category = Category.SPAM,
                        timestamp = old,
                        normalizedSender = "SPAM1",
                        body = "outgoing",
                        outgoing = true,
                    ),
                ),
            )
            db.threadPinDao().upsertAll(
                listOf(ThreadPinEntity(normalizedSender = "PINNED", pinnedAt = 1L)),
            )
            db.draftDao().upsert(
                DraftEntity(threadId = 5, text = "draft", updatedAt = 1L),
            )
            db.reminderDao().insertAll(
                listOf(
                    reminder(1, rawSmsId = 7),
                    reminder(2, rawSmsId = 8, dismissedAt = now - 5_000L),
                ),
            )
            db.transactionDao().insert(transaction(1, rawSmsId = 13))

            val before = System.currentTimeMillis()
            val result = buildWorker().doWork()
            val after = System.currentTimeMillis()

            assertThat(result).isEqualTo(ListenableWorker.Result.success())

            val dao = db.messageDao()
            assertThat(dao.getById(1)?.deletedAt).isNotNull()
            assertThat(dao.getById(2)?.deletedAt).isNull()
            assertThat(dao.getById(3)?.deletedAt).isNull()
            assertThat(dao.getById(4)?.deletedAt).isNull()
            assertThat(dao.getById(5)?.deletedAt).isNull()
            assertThat(dao.getById(6)?.deletedAt).isNull()
            assertThat(dao.getById(7)?.deletedAt).isNull()
            assertThat(dao.getById(8)?.deletedAt).isNotNull()
            assertThat(dao.getById(9)?.deletedAt).isNotNull()
            assertThat(dao.getById(10)?.deletedAt).isNull()
            assertThat(dao.getById(11)?.deletedAt).isNull()
            assertThat(dao.getById(12)?.deletedAt).isNull()
            assertThat(dao.getById(13)?.deletedAt).isNull()
            assertThat(dao.getById(14)?.deletedAt).isNull()
            assertThat(dao.getById(15)?.deletedAt).isEqualTo(now - 1_000L)
            assertThat(dao.getById(16)?.deletedAt).isNull()

            val events = localStore.history.first()
            assertThat(events).hasSize(2)
            val byGroup = events.associateBy { it.group }
            assertThat(byGroup.keys).containsExactly(CleanupGroup.SPAM, CleanupGroup.OTP)

            val spamEvent = byGroup.getValue(CleanupGroup.SPAM)
            assertThat(spamEvent.trigger).isEqualTo(CleanupTrigger.AUTO)
            assertThat(spamEvent.retention).isEqualTo(CleanupRetention.DAYS_7)
            assertThat(spamEvent.count).isEqualTo(2)
            assertThat(spamEvent.bytes).isEqualTo("old spam".length.toLong() + "dismissed reminder".length)
            assertThat(spamEvent.at).isAtLeast(before)
            assertThat(spamEvent.at).isAtMost(after)

            val otpEvent = byGroup.getValue(CleanupGroup.OTP)
            assertThat(otpEvent.trigger).isEqualTo(CleanupTrigger.AUTO)
            assertThat(otpEvent.retention).isEqualTo(CleanupRetention.DAYS_2)
            assertThat(otpEvent.count).isEqualTo(1)
            assertThat(otpEvent.bytes).isEqualTo("old otp".length.toLong())
        }

    @Test
    fun `default policy deletes only OTP messages older than two days`() =
        runBlocking<Unit> {
            val now = System.currentTimeMillis()
            val twoDaysAgo = now - TimeUnit.DAYS.toMillis(2)
            val old = now - TimeUnit.DAYS.toMillis(100)

            db.messageDao().insertAll(
                listOf(
                    message(
                        1,
                        category = Category.OTP,
                        timestamp = twoDaysAgo - TimeUnit.MINUTES.toMillis(1),
                        body = "old otp",
                    ),
                    message(
                        2,
                        category = Category.OTP,
                        timestamp = twoDaysAgo + TimeUnit.MINUTES.toMillis(1),
                        body = "new otp",
                    ),
                    message(3, category = Category.SPAM, timestamp = old, body = "old spam"),
                    message(4, category = Category.PROMOTIONAL, timestamp = old, body = "old promo"),
                    message(5, timestamp = old, body = "old business"),
                    message(6, timestamp = old, normalizedSender = "AX-BANK", body = "old bill"),
                    message(7, category = Category.PERSONAL, timestamp = old, body = "old personal"),
                    message(8, timestamp = old, normalizedSender = "9876543210", body = "old phone"),
                ),
            )
            db.transactionDao().insert(transaction(1, rawSmsId = 6))

            val result = buildWorker().doWork()

            assertThat(result).isEqualTo(ListenableWorker.Result.success())
            val dao = db.messageDao()
            assertThat(dao.getById(1)?.deletedAt).isNotNull()
            assertThat(dao.getById(2)?.deletedAt).isNull()
            assertThat(dao.getById(3)?.deletedAt).isNull()
            assertThat(dao.getById(4)?.deletedAt).isNull()
            assertThat(dao.getById(5)?.deletedAt).isNull()
            assertThat(dao.getById(6)?.deletedAt).isNull()
            assertThat(dao.getById(7)?.deletedAt).isNull()
            assertThat(dao.getById(8)?.deletedAt).isNull()

            val events = localStore.history.first()
            assertThat(events).hasSize(1)
            val event = events.single()
            assertThat(event.group).isEqualTo(CleanupGroup.OTP)
            assertThat(event.trigger).isEqualTo(CleanupTrigger.AUTO)
            assertThat(event.retention).isEqualTo(CleanupRetention.DAYS_2)
            assertThat(event.count).isEqualTo(1)
            assertThat(event.bytes).isEqualTo("old otp".length.toLong())
        }

    @Test
    fun `nothing matched leaves rows untouched and records no history`() =
        runBlocking<Unit> {
            settings.setCleanupRetention(CleanupGroup.SPAM, CleanupRetention.DAYS_7)
            val now = System.currentTimeMillis()

            db.messageDao().insertAll(
                listOf(
                    message(
                        1,
                        category = Category.OTP,
                        timestamp = now - TimeUnit.HOURS.toMillis(1),
                        body = "fresh otp",
                    ),
                    message(
                        2,
                        category = Category.SPAM,
                        timestamp = now - TimeUnit.DAYS.toMillis(1),
                        body = "fresh spam",
                    ),
                ),
            )

            val result = buildWorker().doWork()

            assertThat(result).isEqualTo(ListenableWorker.Result.success())
            assertThat(db.messageDao().getById(1)?.deletedAt).isNull()
            assertThat(db.messageDao().getById(2)?.deletedAt).isNull()
            assertThat(localStore.history.first()).isEmpty()
        }

    @Test
    fun `recycle bin off deletes eligible rows permanently and still records history`() =
        runBlocking<Unit> {
            settings.recycleBinEnabled.value = false
            val now = System.currentTimeMillis()
            db.messageDao().insert(
                message(
                    1,
                    category = Category.OTP,
                    timestamp = now - TimeUnit.DAYS.toMillis(3),
                    body = "old otp",
                ),
            )

            val result = buildWorker().doWork()

            assertThat(result).isEqualTo(ListenableWorker.Result.success())
            assertThat(db.messageDao().getById(1)).isNull()
            val event = localStore.history.first().single()
            assertThat(event.group).isEqualTo(CleanupGroup.OTP)
            assertThat(event.count).isEqualTo(1)
            assertThat(event.bytes).isEqualTo("old otp".length.toLong())
        }

    private object NoopDataStore : DataStore<Preferences> {
        override val data: Flow<Preferences> = flowOf(emptyPreferences())

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = emptyPreferences()
    }
}
