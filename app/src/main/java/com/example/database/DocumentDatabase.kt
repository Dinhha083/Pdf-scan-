package com.example.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.core.PageAnalysisResult
import com.example.core.PdfExportMode
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey val id: String,
    val title: String,
    val sourcePdfPath: String,
    val pageCount: Int,
    val averageConfidence: Float,
    val status: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "page_ocr_results", primaryKeys = ["documentId", "pageIndex"])
data class PageOcrEntity(
    val documentId: String,
    val pageIndex: Int,
    val analysisJson: String,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "export_history")
data class ExportHistoryEntity(
    @PrimaryKey val id: String,
    val documentId: String,
    val documentTitle: String,
    val exportMode: String,
    val outputPdfPath: String,
    val compatibilityScorePct: Int,
    val summaryNote: String,
    val exportedAtMs: Long = System.currentTimeMillis()
)

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents ORDER BY updatedAtMs DESC")
    fun observeAllDocuments(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE id = :docId")
    suspend fun getDocument(docId: String): DocumentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDocument(doc: DocumentEntity)

    @Query("DELETE FROM documents WHERE id = :docId")
    suspend fun deleteDocument(docId: String)

    @Query("SELECT * FROM page_ocr_results WHERE documentId = :docId ORDER BY pageIndex ASC")
    fun observePagesForDocument(docId: String): Flow<List<PageOcrEntity>>

    @Query("SELECT * FROM page_ocr_results WHERE documentId = :docId ORDER BY pageIndex ASC")
    suspend fun getPagesForDocument(docId: String): List<PageOcrEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPage(page: PageOcrEntity)

    @Query("DELETE FROM page_ocr_results WHERE documentId = :docId")
    suspend fun deletePagesForDocument(docId: String)

    @Query("SELECT * FROM export_history ORDER BY exportedAtMs DESC")
    fun observeExportHistory(): Flow<List<ExportHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExportHistory(entry: ExportHistoryEntity)
}

@Database(
    entities = [DocumentEntity::class, PageOcrEntity::class, ExportHistoryEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "repligo_ocr_creator.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

class DocumentRepository(private val dao: DocumentDao) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val allDocuments: Flow<List<DocumentEntity>> = dao.observeAllDocuments()
    val exportHistory: Flow<List<ExportHistoryEntity>> = dao.observeExportHistory()

    fun observePages(documentId: String): Flow<List<PageOcrEntity>> =
        dao.observePagesForDocument(documentId)

    suspend fun saveDocumentWithPages(
        document: DocumentEntity,
        pages: List<PageAnalysisResult>
    ) {
        dao.upsertDocument(document)
        for (p in pages) {
            dao.upsertPage(
                PageOcrEntity(
                    documentId = document.id,
                    pageIndex = p.pageIndex,
                    analysisJson = json.encodeToString(p)
                )
            )
        }
    }

    suspend fun updateSinglePage(documentId: String, page: PageAnalysisResult) {
        dao.upsertPage(
            PageOcrEntity(
                documentId = documentId,
                pageIndex = page.pageIndex,
                analysisJson = json.encodeToString(page)
            )
        )
        dao.getDocument(documentId)?.let { doc ->
            dao.upsertDocument(doc.copy(updatedAtMs = System.currentTimeMillis()))
        }
    }

    suspend fun loadPages(documentId: String): List<PageAnalysisResult> {
        return dao.getPagesForDocument(documentId).mapNotNull { entity ->
            runCatching { json.decodeFromString<PageAnalysisResult>(entity.analysisJson) }.getOrNull()
        }
    }

    fun decodePage(entity: PageOcrEntity): PageAnalysisResult? =
        runCatching { json.decodeFromString<PageAnalysisResult>(entity.analysisJson) }.getOrNull()

    suspend fun recordExport(
        documentId: String,
        documentTitle: String,
        mode: PdfExportMode,
        outputPdfPath: String,
        scorePct: Int,
        summaryNote: String
    ) {
        dao.insertExportHistory(
            ExportHistoryEntity(
                id = "${documentId}_${mode.name}_${System.currentTimeMillis()}",
                documentId = documentId,
                documentTitle = documentTitle,
                exportMode = mode.name,
                outputPdfPath = outputPdfPath,
                compatibilityScorePct = scorePct,
                summaryNote = summaryNote
            )
        )
    }

    suspend fun deleteDocument(documentId: String) {
        dao.deletePagesForDocument(documentId)
        dao.deleteDocument(documentId)
    }
}
