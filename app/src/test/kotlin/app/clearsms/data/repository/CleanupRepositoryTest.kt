package app.clearsms.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.clearsms.data.db.CleanupFactCounts
import app.clearsms.data.db.CleanupStatsRow
import app.clearsms.data.db.ClearSmsDatabase
import app.clearsms.data.db.DraftEntity
import app.clearsms.data.db.MessageEntity
import app.clearsms.data.db.ReminderEntity
import app.clearsms.data.db.ThreadPinEntity
import app.clearsms.data.db.TransactionEntity
import app.clearsms.data.rules.BundledRuleLoader
import app.clearsms.data.rules.RuleEngine
import app.clearsms.domain.categorizer.ContactLookup
import app.clearsms.domain.categorizer.MessageCategorizer
import app.clearsms.domain.categorizer.SenderIdLookup
import app.clearsms.domain.model.Category
import app.clearsms.domain.model.CleanupGroup
import app.clearsms.domain.model.ReminderType
import app.clearsms.domain.model.TransactionType
import app.clearsms.testing.FakeSettingsRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Cleanup grouping, stats, paging badges, manual/auto guards, fact counts,
 * AI candidates and the recycle-bin move/restore path over a real Room
 * database and the real [MessageRepositoryImpl].
 */
@RunWith(RobolectricTestRunner::class)
class CleanupRepositoryTest {
    private lateinit var db: ClearSmsDatabase
    private lateinit var messageRepository: MessageRepositoryImpl
    private lateinit var repository: CleanupRepositoryImpl
    private val settings = FakeSettingsRepository()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db =
            Room
                .inMemoryDatabaseBuilder(context, ClearSmsDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        val json = Json { ignoreUnknownKeys = true }
        messageRepository =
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
        repository =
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

    private fun message(
        id: Long,
        category: Category = Category.IMPORTANT,
        sender: String = "AX-SENDER$id",
        normalizedSender: String = sender,
        body: String = "body $id",
        timestamp: Long = id * 100L,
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

    private suspend fun <T : Any> load(
        source: PagingSource<Int, T>,
        loadSize: Int = 50,
    ): List<T> {
        val result =
            source.load(
                PagingSource.LoadParams.Refresh(key = null, loadSize = loadSize, placeholdersEnabled = false),
            )
        return (result as PagingSource.LoadResult.Page).data
    }

    @Test
    fun `group summaries bucket live incoming messages into the six cleanup groups`() =
        runBlocking<Unit> {
            db.messageDao().insertAll(
                listOf(
                    message(1, category = Category.SPAM, body = "spam one", timestamp = 100),
                    message(2, category = Category.SPAM, body = "spam two", timestamp = 150),
                    message(3, category = Category.OTP, body = "otp", timestamp = 200),
                    message(4, category = Category.PROMOTIONAL, body = "promo", timestamp = 300),
                    message(5, category = Category.PERSONAL, body = "personal", timestamp = 400),
                    message(6, normalizedSender = "9876543210", body = "phone", timestamp = 500),
                    message(7, normalizedSender = "HDFCBK", body = "bank txn", timestamp = 600),
                    message(8, normalizedSender = "AX-BILL", body = "bill", timestamp = 700),
                    message(9, normalizedSender = "567890", body = "short", timestamp = 800),
                    message(10, category = Category.UNKNOWN, body = "business", timestamp = 900),
                    message(11, category = Category.OTP, timestamp = 50, outgoing = true),
                    message(12, category = Category.SPAM, timestamp = 50, deletedAt = 10L),
                ),
            )
            db.transactionDao().insert(transaction(1, rawSmsId = 7))
            db.reminderDao().insert(reminder(1, rawSmsId = 8))

            val rows = repository.groupSummaries().associateBy { it.cleanupGroup }

            assertThat(rows.keys)
                .containsExactly("SPAM", "OTP", "PROMOTIONAL", "PERSONAL", "BANK_BILLS", "BUSINESS")
            assertThat(rows.getValue("SPAM").messageCount).isEqualTo(2)
            assertThat(rows.getValue("SPAM").bodyBytes).isEqualTo("spam one".length.toLong() + "spam two".length)
            assertThat(rows.getValue("SPAM").oldestTimestamp).isEqualTo(100L)
            assertThat(rows.getValue("OTP").messageCount).isEqualTo(1)
            assertThat(rows.getValue("OTP").oldestTimestamp).isEqualTo(200L)
            assertThat(rows.getValue("PROMOTIONAL").messageCount).isEqualTo(1)
            assertThat(rows.getValue("PERSONAL").messageCount).isEqualTo(2)
            assertThat(rows.getValue("PERSONAL").bodyBytes).isEqualTo("personal".length.toLong() + "phone".length)
            assertThat(rows.getValue("PERSONAL").oldestTimestamp).isEqualTo(400L)
            assertThat(rows.getValue("BANK_BILLS").messageCount).isEqualTo(2)
            assertThat(rows.getValue("BANK_BILLS").bodyBytes).isEqualTo("bank txn".length.toLong() + "bill".length)
            assertThat(rows.getValue("BANK_BILLS").oldestTimestamp).isEqualTo(600L)
            assertThat(rows.getValue("BUSINESS").messageCount).isEqualTo(2)
            assertThat(rows.getValue("BUSINESS").bodyBytes).isEqualTo("short".length.toLong() + "business".length)
            assertThat(rows.getValue("BUSINESS").oldestTimestamp).isEqualTo(800L)
            assertThat(rows.values.sumOf { it.messageCount }).isEqualTo(10)
        }

    @Test
    fun `stats use the strict cutoff, body bytes and the group expression`() =
        runBlocking<Unit> {
            db.messageDao().insertAll(
                listOf(
                    message(1, category = Category.OTP, body = "otp one", timestamp = 100),
                    message(2, category = Category.OTP, body = "héllo", timestamp = 200),
                    message(3, category = Category.OTP, body = "otp three", timestamp = 300),
                    message(4, category = Category.OTP, body = "otp outgoing", timestamp = 50, outgoing = true),
                    message(5, category = Category.OTP, body = "otp deleted", timestamp = 50, deletedAt = 10L),
                    message(6, category = Category.SPAM, body = "spam old", timestamp = 50),
                    message(7, normalizedSender = "9876543210", body = "phone", timestamp = 150),
                ),
            )

            // timestamp == cutoff is kept: the boundary is strict `<`.
            val atBoundary = repository.stats(CleanupGroup.OTP, 200L)
            assertThat(atBoundary.messageCount).isEqualTo(1)
            assertThat(atBoundary.bodyBytes).isEqualTo("otp one".length.toLong())

            val upTo300 = repository.stats(CleanupGroup.OTP, 300L)
            assertThat(upTo300.messageCount).isEqualTo(2)
            assertThat(upTo300.bodyBytes)
                .isEqualTo("otp one".toByteArray().size.toLong() + "héllo".toByteArray().size)
            // "héllo" is 5 chars but 6 UTF-8 bytes.
            assertThat("héllo".toByteArray().size).isEqualTo(6)

            val none = repository.stats(CleanupGroup.OTP, 100L)
            assertThat(none.messageCount).isEqualTo(0)
            assertThat(none.bodyBytes).isEqualTo(0L)

            assertThat(repository.stats(CleanupGroup.SPAM, 301L).messageCount).isEqualTo(1)
            assertThat(repository.stats(CleanupGroup.PERSONAL, 301L).messageCount).isEqualTo(1)
            assertThat(repository.stats(CleanupGroup.BUSINESS, 301L).messageCount).isEqualTo(0)
        }

    @Test
    fun `paging lists the group newest first with every badge fact`() =
        runBlocking<Unit> {
            db.messageDao().insertAll(
                listOf(
                    message(1, category = Category.SPAM, timestamp = 100, threadId = 11, normalizedSender = "SPAM1"),
                    message(
                        2,
                        category = Category.SPAM,
                        timestamp = 200,
                        threadId = 22,
                        normalizedSender = "SPAM2",
                        attachmentKinds = "IMAGE",
                    ),
                    message(3, category = Category.SPAM, timestamp = 300, threadId = 33, normalizedSender = "SPAM3"),
                    message(4, category = Category.SPAM, timestamp = 400, threadId = 44, normalizedSender = "SPAM4"),
                    message(5, category = Category.OTP, timestamp = 50, threadId = 55, normalizedSender = "OTP1"),
                ),
            )
            db.transactionDao().insert(transaction(1, rawSmsId = 2))
            db.reminderDao().insertAll(
                listOf(
                    reminder(1, rawSmsId = 1, dismissedAt = 5L),
                    reminder(2, rawSmsId = 2),
                ),
            )
            db.threadPinDao().upsertAll(listOf(ThreadPinEntity(normalizedSender = "SPAM2", pinnedAt = 1L)))
            db.draftDao().upsert(DraftEntity(threadId = 22, text = "half typed", updatedAt = 1L))

            val page = load(repository.pagingMessages(CleanupGroup.SPAM, 400L), loadSize = 10)

            assertThat(page.map { it.message.id }).isEqualTo(listOf(3L, 2L, 1L))
            assertThat(page.map { it.cleanupGroup }).containsExactly("SPAM", "SPAM", "SPAM")
            val byId = page.associateBy { it.message.id }

            val withFacts = byId.getValue(2L)
            assertThat(withFacts.hasTransaction).isTrue()
            assertThat(withFacts.hasReminder).isTrue()
            assertThat(withFacts.hasLiveReminder).isTrue()
            assertThat(withFacts.pinned).isTrue()
            assertThat(withFacts.hasDraft).isTrue()
            assertThat(withFacts.hasAttachment).isTrue()
            assertThat(withFacts.message.body).isEqualTo("body 2")
            assertThat(withFacts.message.attachmentKinds).isEqualTo("IMAGE")

            val dismissedOnly = byId.getValue(1L)
            assertThat(dismissedOnly.hasTransaction).isFalse()
            assertThat(dismissedOnly.hasReminder).isTrue()
            assertThat(dismissedOnly.hasLiveReminder).isFalse()
            assertThat(dismissedOnly.pinned).isFalse()
            assertThat(dismissedOnly.hasDraft).isFalse()
            assertThat(dismissedOnly.hasAttachment).isFalse()

            val plain = byId.getValue(3L)
            assertThat(plain.hasTransaction).isFalse()
            assertThat(plain.hasReminder).isFalse()
            assertThat(plain.hasLiveReminder).isFalse()
            assertThat(plain.pinned).isFalse()
            assertThat(plain.hasDraft).isFalse()
            assertThat(plain.hasAttachment).isFalse()

            val firstWindow = load(repository.pagingMessages(CleanupGroup.SPAM, 400L), loadSize = 2)
            assertThat(firstWindow.map { it.message.id }).isEqualTo(listOf(3L, 2L))
        }

    @Test
    fun `selectable message ids exclude messages owning a live reminder`() =
        runBlocking<Unit> {
            db.messageDao().insertAll(
                listOf(
                    message(1, category = Category.OTP, timestamp = 100),
                    message(2, category = Category.OTP, timestamp = 200),
                    message(3, category = Category.OTP, timestamp = 300),
                    message(4, category = Category.OTP, timestamp = 900),
                    message(5, category = Category.SPAM, timestamp = 150),
                ),
            )
            db.reminderDao().insertAll(
                listOf(
                    reminder(1, rawSmsId = 2),
                    reminder(2, rawSmsId = 3, dismissedAt = 50L),
                ),
            )

            val ids = repository.messageIds(CleanupGroup.OTP, 500L)

            // id 2 is locked by a live reminder; id 3's dismissed reminder does not lock it.
            assertThat(ids).isEqualTo(listOf(3L, 1L))
        }

    @Test
    fun `auto eligible ids apply every database guard and the keep-sender filter`() =
        runBlocking<Unit> {
            db.messageDao().insertAll(
                listOf(
                    message(1, category = Category.SPAM, timestamp = 100, normalizedSender = "SPAM1"),
                    message(2, category = Category.SPAM, timestamp = 200, normalizedSender = "PINNED"),
                    message(3, category = Category.SPAM, timestamp = 300, normalizedSender = "DRAFTED", threadId = 3),
                    message(
                        4,
                        category = Category.SPAM,
                        timestamp = 400,
                        normalizedSender = "ATTACHED",
                        attachmentKinds = "IMAGE",
                    ),
                    message(5, category = Category.SPAM, timestamp = 500, normalizedSender = "LIVE"),
                    message(6, category = Category.SPAM, timestamp = 600, normalizedSender = "DISMISSED"),
                    message(7, category = Category.SPAM, timestamp = 2_000, normalizedSender = "RECENT"),
                    message(8, category = Category.SPAM, timestamp = 700, normalizedSender = "DELETED", deletedAt = 10L),
                    message(9, category = Category.SPAM, timestamp = 800, normalizedSender = "OUTGOING", outgoing = true),
                    message(10, category = Category.OTP, timestamp = 900, normalizedSender = "OTP1"),
                    message(11, category = Category.SPAM, timestamp = 1_000, normalizedSender = "HDFCBK"),
                    message(12, category = Category.SPAM, timestamp = 1_100, normalizedSender = "9876543210"),
                ),
            )
            db.threadPinDao().upsertAll(listOf(ThreadPinEntity(normalizedSender = "PINNED", pinnedAt = 1L)))
            db.draftDao().upsert(DraftEntity(threadId = 3, text = "draft", updatedAt = 1L))
            db.reminderDao().insertAll(
                listOf(
                    reminder(1, rawSmsId = 5),
                    reminder(2, rawSmsId = 6, dismissedAt = 100L),
                ),
            )

            val eligible = repository.autoEligibleIds(CleanupGroup.SPAM, 1_500L, setOf("VM-HDFCBK", "9876543210"))

            assertThat(eligible).containsExactly(1L, 6L)

            // Without keep senders the two kept senders become eligible too.
            val withoutKeep = repository.autoEligibleIds(CleanupGroup.SPAM, 1_500L, emptySet())
            assertThat(withoutKeep).containsExactly(1L, 6L, 11L, 12L)
        }

    @Test
    fun `stats and fact counts sum over chunks and handle empty input`() =
        runBlocking<Unit> {
            db.messageDao().insertAll(
                listOf(
                    message(1, category = Category.OTP, body = "first", timestamp = 100),
                    message(2, category = Category.OTP, body = "second", timestamp = 200),
                ),
            )
            db.transactionDao().insertAll(
                listOf(
                    transaction(1, rawSmsId = 1),
                    transaction(2, rawSmsId = 2),
                    transaction(3, rawSmsId = 1),
                ),
            )
            db.reminderDao().insert(reminder(1, rawSmsId = 1))

            // More than SQLite's 999-variable limit: must be chunked, not sent as one IN list.
            val manyIds = listOf(1L) + (10_000L until 11_200L).toList() + listOf(2L)

            val stats = repository.statsForIds(manyIds)
            assertThat(stats.messageCount).isEqualTo(2)
            assertThat(stats.bodyBytes).isEqualTo("first".length.toLong() + "second".length)

            val facts = repository.factCounts(manyIds)
            assertThat(facts.transactions).isEqualTo(3)
            assertThat(facts.reminders).isEqualTo(1)

            assertThat(repository.statsForIds(emptyList())).isEqualTo(CleanupStatsRow(0, 0))
            assertThat(repository.factCounts(emptyList())).isEqualTo(CleanupFactCounts(0, 0))
            assertThat(repository.statsForIds(listOf(999L))).isEqualTo(CleanupStatsRow(0, 0))
            assertThat(repository.factCounts(listOf(999L))).isEqualTo(CleanupFactCounts(0, 0))
        }

    @Test
    fun `ai candidates take the newest messages of the group up to the limit`() =
        runBlocking<Unit> {
            db.messageDao().insertAll(
                listOf(
                    message(1, category = Category.SPAM, timestamp = 100),
                    message(2, category = Category.SPAM, timestamp = 200),
                    message(3, category = Category.SPAM, timestamp = 300),
                    message(4, category = Category.SPAM, timestamp = 400),
                    message(5, category = Category.SPAM, timestamp = 500),
                    message(6, category = Category.OTP, timestamp = 600),
                    message(7, category = Category.SPAM, timestamp = 1_500),
                    message(8, category = Category.SPAM, timestamp = 50, deletedAt = 1L),
                    message(9, category = Category.SPAM, timestamp = 60, outgoing = true),
                ),
            )

            assertThat(repository.aiCandidates(CleanupGroup.SPAM, 1_000L, 2).map { it.id })
                .isEqualTo(listOf(5L, 4L))
            assertThat(repository.aiCandidates(CleanupGroup.SPAM, 1_000L, 10).map { it.id })
                .isEqualTo(listOf(5L, 4L, 3L, 2L, 1L))
            assertThat(repository.aiCandidates(CleanupGroup.SPAM, 1_000L, 0)).isEmpty()
            assertThat(repository.aiCandidates(CleanupGroup.OTP, 1_000L, 10).map { it.id })
                .isEqualTo(listOf(6L))
        }

    @Test
    fun `bin messages moves rows to the recycle bin and restoreFromBin brings them back`() =
        runBlocking<Unit> {
            db.messageDao().insertAll(listOf(message(1), message(2)))

            assertThat(repository.binMessages(listOf(1L))).isEqualTo(1)
            assertThat(db.messageDao().getById(1)?.deletedAt).isNotNull()
            assertThat(db.messageDao().getById(1)?.providerDeletePending).isFalse()
            assertThat(db.messageDao().getById(2)?.deletedAt).isNull()
            assertThat(db.messageDao().getAll().map { it.id }).containsExactly(1L, 2L)

            // An already binned row stages nothing on a second run.
            assertThat(repository.binMessages(listOf(1L))).isEqualTo(0)
            assertThat(repository.binMessages(emptyList())).isEqualTo(0)

            assertThat(repository.restoreFromBin(listOf(1L))).isEqualTo(1)
            assertThat(db.messageDao().getById(1)?.deletedAt).isNull()
            // Restoring a row that is not in the bin restores nothing.
            assertThat(repository.restoreFromBin(listOf(2L))).isEqualTo(0)
            assertThat(repository.restoreFromBin(emptyList())).isEqualTo(0)
        }

    @Test
    fun `bin messages deletes permanently when the recycle bin is off and keeps derived facts`() =
        runBlocking<Unit> {
            settings.recycleBinEnabled.value = false
            db.messageDao().insertAll(listOf(message(1), message(2)))
            db.transactionDao().insert(transaction(1, rawSmsId = 1))
            db.reminderDao().insert(reminder(1, rawSmsId = 1))

            assertThat(repository.binMessages(listOf(1L))).isEqualTo(1)

            assertThat(db.messageDao().getById(1)).isNull()
            assertThat(db.messageDao().getById(2)).isNotNull()
            // Raw message cleanup never deletes the Finance/Alerts rows derived from it.
            assertThat(repository.factCounts(listOf(1L))).isEqualTo(CleanupFactCounts(transactions = 1, reminders = 1))
            assertThat(repository.restoreFromBin(listOf(1L))).isEqualTo(0)
        }

    private object NoopDataStore : DataStore<Preferences> {
        override val data: Flow<Preferences> = flowOf(emptyPreferences())

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = emptyPreferences()
    }
}
